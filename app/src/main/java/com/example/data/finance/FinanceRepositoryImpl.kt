package com.example.data.finance

import com.example.data.common.CompositeServerResultNotifier
import com.example.data.common.DataLoadErrorReporter
import com.example.data.common.attachServerResultListeners
import com.example.data.common.singleShotResultCallback
import com.example.data.firestore.safeInt
import com.example.data.firestore.safeLong
import com.example.data.firestore.safeNullableInt
import com.example.data.firestore.safeNullableString
import com.example.data.firestore.safeString
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.activity.ActivityDeletionGuard
import com.example.domain.auth.AuthRepository
import com.example.domain.common.ScoutSorter
import com.example.domain.finance.DebtAllocationCalculator
import com.example.domain.finance.DebtAllocationResult
import com.example.domain.finance.FinanceMaintenancePolicy
import com.example.domain.finance.FinanceMaintenanceReport
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSettings
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceSummary
import com.example.domain.finance.FinanceTransaction
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.common.UserFacingException
import com.example.domain.finance.ManualPaymentPlanner
import com.example.domain.finance.OfflineDebtBatchOp
import com.example.domain.finance.OfflineDebtPaymentBatchPlanner
import com.example.domain.finance.OfflineReversalBatchOp
import com.example.domain.finance.OfflineReversalBatchPlanner
import com.example.domain.finance.ScoutDebt
import com.example.domain.finance.StoredScoutCreditState
import com.example.domain.finance.StoredSubscriptionState
import com.example.domain.finance.SubscriptionDeltaPlanner
import com.example.domain.finance.SubscriptionStatus
import com.example.domain.scout.Scout
import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * تنفيذ مستودع الإدارة المالية (Finance Repository Implementation)
 * يدير العمليات المالية وحساب الإحصائيات التراكمية وديون الأشبال والاشتراكات.
 */
class FinanceRepositoryImpl(
    private val dataSource: FinanceFirestoreDataSource,
    private val scoutDataSource: ScoutFirestoreDataSource,
    private val activityLogDataSource: ActivityLogDataSource,
    private val authRepository: AuthRepository,
    private val firestore: FirebaseFirestore,
    private val errorReporter: DataLoadErrorReporter? = null
) : FinanceRepository {

    internal data class ValidActivityIdsState(
        val isLoaded: Boolean = false,
        val ids: Set<String> = emptySet(),
        val hasError: Boolean = false
    ) {
        fun onSnapshot(newIds: Set<String>): ValidActivityIdsState = ValidActivityIdsState(
            isLoaded = true,
            ids = newIds,
            hasError = false
        )

        fun onError(): ValidActivityIdsState = ValidActivityIdsState(
            isLoaded = isLoaded,
            ids = if (isLoaded) ids else emptySet(),
            hasError = true
        )
    }

    companion object {
        internal const val SEVEN_DAYS_MILLIS = ActivityDeletionGuard.SEVEN_DAYS_MILLIS
        internal const val MESSAGE_FINANCIAL_EDIT_LOCKED =
            "لا يمكن تعديل التحصيلات المالية لنشاط مضى عليه أكثر من أسبوع."
        internal const val MESSAGE_VALID_ACTIVITIES_CHECK_FAILED =
            "تعذر التحقق من الأنشطة الصالحة. تأكد من الاتصال ثم أعد المحاولة."

        internal fun validateValidActivityIdsForWrite(
            state: ValidActivityIdsState
        ): Result<Set<String>> {
            if (!state.isLoaded || state.hasError) {
                return Result.failure(IllegalStateException(MESSAGE_VALID_ACTIVITIES_CHECK_FAILED))
            }
            return Result.success(state.ids)
        }

        internal fun isFinancialEditLocked(
            activityDate: Long,
            now: Long = System.currentTimeMillis()
        ): Boolean = ActivityDeletionGuard.isLocked(activityDate, now)

        internal fun resolveAuditTransactionId(
            requestedId: String,
            existingIds: Set<String>,
            fallbackGenerator: () -> String
        ): String {
            val base = requestedId.trim()
            if (base.isBlank()) {
                var generated = fallbackGenerator()
                while (generated in existingIds) {
                    generated = fallbackGenerator()
                }
                return generated
            }
            if (base !in existingIds) return base
            var suffix = 2
            while ("${base}_$suffix" in existingIds) {
                suffix++
            }
            return "${base}_$suffix"
        }

        private fun isAuditTxType(type: FinanceTransactionType): Boolean {
            return type == FinanceTransactionType.DEBT_PAYMENT ||
                type == FinanceTransactionType.ADVANCE_PAYMENT
        }

        internal fun computeScoutDebts(
            subscriptions: List<FinanceSubscription>,
            scouts: List<Scout>,
            validActivityIds: Set<String>
        ): List<ScoutDebt> {
            val activeScouts = scouts.filter { it.isActive }
            val activeScoutIds = activeScouts.map { it.id }.toSet()
            val scoutsMap = activeScouts.associateBy { it.id }

            val validSubs = subscriptions.filter {
                it.activityId.isNotBlank() &&
                    it.scoutId in activeScoutIds &&
                    it.activityId in validActivityIds
            }
            val scoutIds = validSubs.map { it.scoutId }.distinct()
            return scoutIds.mapNotNull { scoutId ->
                val subsForScout = validSubs.filter { it.scoutId == scoutId }
                val fullName = subsForScout.firstOrNull()?.scoutFullName ?: ""
                val totalReq = subsForScout.sumOf { it.requiredAmount }
                val totalPaid = subsForScout.sumOf { it.paidAmount }
                val unpaidCount = subsForScout.count { it.debtAmount > 0 }
                val scout = scoutsMap[scoutId]
                val creditBalance = (scout?.creditBalance ?: 0).coerceAtLeast(0)
                val netDebt = (totalReq - totalPaid - creditBalance).coerceAtLeast(0)
                if (netDebt <= 0) {
                    null
                } else {
                    ScoutDebt(
                        scoutId = scoutId,
                        scoutFullName = fullName,
                        totalRequired = totalReq,
                        totalPaid = totalPaid,
                        totalDebt = netDebt,
                        unpaidActivitiesCount = unpaidCount,
                        creditBalance = creditBalance
                    )
                }
            }.filter { it.totalDebt > 0 }.sortedWith { a, b ->
                val debtDiff = b.totalDebt.compareTo(a.totalDebt)
                if (debtDiff != 0) debtDiff else ScoutSorter.compareNames(a.scoutFullName, b.scoutFullName)
            }
        }
    }

    private fun observeActiveScoutIds(): Flow<Set<String>> {
        return scoutDataSource.observeScouts().map { scouts ->
            scouts.filter { it.isActive }.map { it.id }.toSet()
        }
    }

    // =============================================================
    // Transactions (المعاملات المالية)
    // =============================================================

    override fun observeAllTransactions(): Flow<List<FinanceTransaction>> {
        return dataSource.observeAllTransactions()
    }

    override fun observeTransactionsBetween(from: Long, to: Long): Flow<List<FinanceTransaction>> {
        return dataSource.observeTransactionsBetween(from, to)
    }

    override fun observeTransactionsByType(type: FinanceTransactionType): Flow<List<FinanceTransaction>> {
        return dataSource.observeTransactionsByType(type.key)
    }

    override suspend fun addTransaction(tx: FinanceTransaction): Result<String> {
        val currentUser = authRepository.currentUser
        val currentUnitId = tx.unitId ?: authRepository.getCurrentLeader()?.unitId
        val prepared = tx.copy(
            unitId = currentUnitId,
            createdBy = currentUser?.uid ?: "",
            createdByName = currentUser?.displayName ?: "قائد كشفي",
            createdAt = if (tx.createdAt > 0) tx.createdAt else System.currentTimeMillis()
        )
        val result = dataSource.addTransaction(prepared)
        if (result.isSuccess) {
            val generatedId = result.getOrNull() ?: prepared.id
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "add",
                targetType = "finance_transaction",
                targetId = generatedId,
                targetName = "${prepared.type.arabicLabel}: ${prepared.amount} دج",
                details = "المبلغ: ${prepared.amount} دج | البيان: ${prepared.description.ifBlank { prepared.type.arabicLabel }}",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun updateTransaction(
        tx: FinanceTransaction,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        val currentUser = authRepository.currentUser
        val currentUnitId = tx.unitId ?: authRepository.getCurrentLeader()?.unitId
        val prepared = tx.copy(unitId = currentUnitId)
        val result = dataSource.updateTransaction(
            tx = prepared,
            awaitServer = awaitServer,
            onAsyncFailure = onAsyncFailure,
            onServerResult = safeOnServerResult
        )
        if (result.isSuccess) {
            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = "update",
                    targetType = "finance_transaction",
                    targetId = tx.id,
                    targetName = "${tx.type.arabicLabel}: ${tx.amount} دج",
                    details = "المبلغ المحدث: ${tx.amount} دج | البيان: ${tx.description.ifBlank { tx.type.arabicLabel }}",
                    unitId = currentUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging updateTransaction: ${e.message}", e)
            }
        } else {
            val err = result.exceptionOrNull() ?: Exception("فشل تحديث المعاملة المالية")
            safeOnServerResult?.invoke(Result.failure(err))
        }
        return result
    }

    override suspend fun upsertTransaction(
        transaction: FinanceTransaction,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        return try {
            val currentUser = authRepository.currentUser
            val currentUnitId = transaction.unitId ?: authRepository.getCurrentLeader()?.unitId
            val txCollection = firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)
            val docRef = if (transaction.id.isNotBlank()) {
                txCollection.document(transaction.id)
            } else {
                txCollection.document()
            }
            val now = System.currentTimeMillis()

            val (exists, prepared) = if (!awaitServer) {
                val allExistingTxs = try {
                    dataSource.observeAllTransactions().first()
                } catch (_: Exception) {
                    emptyList()
                }
                val existingTx = allExistingTxs.find { it.id == docRef.id }
                val isAudit = existingTx != null && isAuditTxType(existingTx.type)
                if (isAudit && transaction.isRolledBack) {
                    val preparedTx = prepareTransactionForUpsertOffline(
                        transaction = transaction,
                        docId = docRef.id,
                        currentUnitId = currentUnitId,
                        currentUser = currentUser,
                        now = now,
                        existingTx = existingTx
                    ).second
                    val task = docRef.update(
                        mapOf(
                            "isRolledBack" to true,
                            "updatedAt" to now
                        )
                    )
                    task.attachServerResultListeners(
                        logTag = "FinanceRepo",
                        failureMessage = "Async failure marking audit tx rolled back ${preparedTx.id}",
                        onAsyncFailure = onAsyncFailure,
                        onServerResult = safeOnServerResult
                    )
                    true to preparedTx
                } else {
                    val targetId = if (isAudit || (existingTx != null && isAuditTxType(transaction.type))) {
                        resolveAuditTransactionId(
                            requestedId = docRef.id,
                            existingIds = allExistingTxs.map { it.id }.toSet(),
                            fallbackGenerator = { txCollection.document().id }
                        )
                    } else {
                        docRef.id
                    }
                    val targetRef = txCollection.document(targetId)
                    val targetExisting = if (targetId == docRef.id) existingTx else null
                    val (docExists, preparedTx) = prepareTransactionForUpsertOffline(
                        transaction = transaction,
                        docId = targetId,
                        currentUnitId = currentUnitId,
                        currentUser = currentUser,
                        now = now,
                        existingTx = targetExisting
                    )
                    val task = targetRef.set(dataSource.mapTransactionToMap(preparedTx))
                    task.attachServerResultListeners(
                        logTag = "FinanceRepo",
                        failureMessage = "Async failure upserting transaction ${preparedTx.id}",
                        onAsyncFailure = onAsyncFailure,
                        onServerResult = safeOnServerResult
                    )
                    docExists to preparedTx
                }
            } else {
                val res = firestore.runTransaction { tx ->
                    val snapshot = tx.get(docRef)
                    val docExists = snapshot.exists()
                    val existingTypeKey = if (docExists) snapshot.getString("type").orEmpty() else ""
                    val existingType = FinanceTransactionType.fromKey(existingTypeKey)
                    val isExistingAudit = docExists && (
                        existingTypeKey.equals(FinanceTransactionType.DEBT_PAYMENT.key, ignoreCase = true) ||
                            existingTypeKey.equals(FinanceTransactionType.ADVANCE_PAYMENT.key, ignoreCase = true)
                        )
                    val existingCreatedBy = if (docExists) snapshot.getString("createdBy").orEmpty() else ""
                    val existingCreatedByName = if (docExists) snapshot.getString("createdByName").orEmpty() else ""
                    val existingCreatedAt = if (docExists) (snapshot.getLong("createdAt") ?: 0L) else 0L

                    if (isExistingAudit && transaction.isRolledBack) {
                        val preparedTx = transaction.copy(
                            id = docRef.id,
                            type = existingType,
                            unitId = currentUnitId,
                            createdBy = existingCreatedBy.ifBlank { currentUser?.uid ?: "" },
                            createdByName = existingCreatedByName.ifBlank { currentUser?.displayName ?: "قائد كشفي" },
                            createdAt = if (existingCreatedAt > 0L) existingCreatedAt else now,
                            isRolledBack = true
                        )
                        if (snapshot.getBoolean("isRolledBack") != true) {
                            tx.update(
                                docRef,
                                mapOf(
                                    "isRolledBack" to true,
                                    "updatedAt" to now
                                )
                            )
                        }
                        true to preparedTx
                    } else {
                        val targetRef = if (isExistingAudit) txCollection.document() else docRef
                        val targetExists = docExists && !isExistingAudit
                        val effectiveType = if (targetExists) existingType else transaction.type
                        val preparedTx = transaction.copy(
                            id = targetRef.id,
                            type = effectiveType,
                            unitId = currentUnitId,
                            createdBy = when {
                                transaction.createdBy.isNotBlank() -> transaction.createdBy
                                targetExists && existingCreatedBy.isNotBlank() -> existingCreatedBy
                                else -> currentUser?.uid ?: ""
                            },
                            createdByName = when {
                                transaction.createdByName.isNotBlank() -> transaction.createdByName
                                targetExists && existingCreatedByName.isNotBlank() -> existingCreatedByName
                                else -> currentUser?.displayName ?: "قائد كشفي"
                            },
                            createdAt = when {
                                transaction.createdAt > 0 -> transaction.createdAt
                                targetExists && existingCreatedAt > 0 -> existingCreatedAt
                                else -> now
                            }
                        )
                        val txMap = dataSource.mapTransactionToMap(preparedTx)
                        tx.set(targetRef, txMap)
                        targetExists to preparedTx
                    }
                }.await()
                safeOnServerResult?.invoke(Result.success(Unit))
                res
            }

            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = if (exists) "update" else "add",
                    targetType = "finance_transaction",
                    targetId = prepared.id,
                    targetName = "${prepared.type.arabicLabel}: ${prepared.amount} دج",
                    details = if (exists) {
                        "المبلغ المحدث: ${prepared.amount} دج | البيان: ${prepared.description.ifBlank { prepared.type.arabicLabel }}"
                    } else {
                        "المبلغ: ${prepared.amount} دج | البيان: ${prepared.description.ifBlank { prepared.type.arabicLabel }}"
                    },
                    unitId = currentUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging upsertTransaction: ${e.message}", e)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    private suspend fun prepareTransactionForUpsertOffline(
        transaction: FinanceTransaction,
        docId: String,
        currentUnitId: String?,
        currentUser: com.google.firebase.auth.FirebaseUser?,
        now: Long,
        existingTx: FinanceTransaction? = null
    ): Pair<Boolean, FinanceTransaction> {
        val resolvedExisting = existingTx ?: try {
            dataSource.observeAllTransactions().first().find { it.id == docId }
        } catch (_: Exception) {
            null
        }
        val docExists = resolvedExisting != null
        val preparedTx = transaction.copy(
            id = docId,
            unitId = currentUnitId,
            createdBy = when {
                transaction.createdBy.isNotBlank() -> transaction.createdBy
                !resolvedExisting?.createdBy.isNullOrBlank() -> resolvedExisting!!.createdBy
                else -> currentUser?.uid ?: ""
            },
            createdByName = when {
                transaction.createdByName.isNotBlank() -> transaction.createdByName
                !resolvedExisting?.createdByName.isNullOrBlank() -> resolvedExisting!!.createdByName
                else -> currentUser?.displayName ?: "قائد كشفي"
            },
            createdAt = when {
                transaction.createdAt > 0 -> transaction.createdAt
                (resolvedExisting?.createdAt ?: 0L) > 0 -> resolvedExisting!!.createdAt
                else -> now
            }
        )
        return docExists to preparedTx
    }

    override suspend fun deleteTransaction(id: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val existingTx = dataSource.getTransactionById(id)
        val result = dataSource.deleteTransaction(id)
        if (result.isSuccess) {
            val currentUnitId = existingTx?.unitId ?: authRepository.getCurrentLeader()?.unitId
            val targetName: String
            val details: String
            val meta: Map<String, Any?>
            if (existingTx != null) {
                val formattedDate = com.example.domain.common.AppTimeZone.newDateFormat("yyyy-MM-dd", Locale.US).format(Date(existingTx.date))
                val categoryLabel = existingTx.category?.arabicLabel ?: "غير محدد"
                val descText = existingTx.description.ifBlank { "بدون بيان" }
                targetName = "${existingTx.type.arabicLabel}: ${existingTx.amount} دج"
                details = "تم حذف المعاملة المالية | النوع: ${existingTx.type.arabicLabel} | المبلغ: ${existingTx.amount} دج | التاريخ: $formattedDate | التصنيف: $categoryLabel | البيان: $descText"
                meta = mapOf(
                    "transactionId" to id,
                    "amount" to existingTx.amount,
                    "type" to existingTx.type.key,
                    "date" to existingTx.date,
                    "formattedDate" to formattedDate,
                    "description" to existingTx.description,
                    "category" to existingTx.category?.key
                )
            } else {
                targetName = "معاملة مالية ($id)"
                details = "تم حذف المعاملة المالية (تعذر قراءة تفاصيل المعاملة قبل الحذف | المعرف: $id)"
                meta = mapOf(
                    "transactionId" to id,
                    "readBeforeDeleteFailed" to true
                )
            }
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "delete",
                targetType = "finance_transaction",
                targetId = id,
                targetName = targetName,
                details = details,
                meta = meta,
                unitId = currentUnitId
            )
        }
        return result
    }

    // =============================================================
    // Subscriptions (اشتراكات الأشبال)
    // =============================================================

    override fun observeSubscriptionsForActivity(activityId: String): Flow<List<FinanceSubscription>> {
        return combine(
            dataSource.observeSubscriptionsForActivity(activityId),
            observeActiveScoutIds()
        ) { subscriptions, activeScoutIds ->
            subscriptions.filter { it.scoutId in activeScoutIds }
        }
    }

    override fun observeSubscriptionsForScout(scoutId: String): Flow<List<FinanceSubscription>> {
        return combine(
            dataSource.observeSubscriptionsForScout(scoutId),
            observeValidActivityIds(unitId = null)
        ) { subscriptions, validActivityIds ->
            subscriptions.filter {
                it.activityId.isNotBlank() && it.activityId in validActivityIds
            }
        }
    }

    override fun observeAllSubscriptions(): Flow<List<FinanceSubscription>> {
        return combine(
            dataSource.observeAllSubscriptions(),
            observeActiveScoutIds(),
            observeValidActivityIds(unitId = null)
        ) { subscriptions, activeScoutIds, validActivityIds ->
            subscriptions.filter {
                it.activityId.isNotBlank() &&
                    it.scoutId in activeScoutIds &&
                    it.activityId in validActivityIds
            }
        }
    }

    private data class SubscriptionUpsertOutcome(
        val changed: Boolean,
        val isNew: Boolean,
        val prepared: FinanceSubscription,
        val changes: List<String>,
        val unitId: String?
    )

    private fun buildSubscriptionUpsertOutcome(
        sub: FinanceSubscription,
        existing: FinanceSubscription?,
        docId: String,
        fallbackLeaderUnitId: String?,
        currentUser: com.google.firebase.auth.FirebaseUser?,
        now: Long
    ): SubscriptionUpsertOutcome {
        val currentUnitId = sub.unitId ?: existing?.unitId ?: fallbackLeaderUnitId
        val prepared = sub.copy(
            id = docId,
            unitId = currentUnitId,
            debtAmount = (sub.requiredAmount - sub.paidAmount).coerceAtLeast(0),
            recordedBy = if (sub.recordedBy.isNotBlank()) sub.recordedBy else (currentUser?.uid ?: ""),
            recordedByName = if (sub.recordedByName.isNotBlank()) sub.recordedByName else (currentUser?.displayName ?: "قائد كشفي"),
            updatedAt = now
        )

        val changes = mutableListOf<String>()

        fun isChanged(oldVal: String?, newVal: String?): Boolean {
            return oldVal?.trim().orEmpty() != newVal?.trim().orEmpty()
        }

        if (existing != null) {
            if (existing.paidAmount != prepared.paidAmount) {
                changes.add("المدفوع: من ${existing.paidAmount} دج إلى ${prepared.paidAmount} دج")
            }
            if (existing.requiredAmount != prepared.requiredAmount) {
                changes.add("المطلوب: من ${existing.requiredAmount} دج إلى ${prepared.requiredAmount} دج")
            }
            if (existing.debtAmount != prepared.debtAmount) {
                changes.add("المتبقي: من ${existing.debtAmount} دج إلى ${prepared.debtAmount} دج")
            }
            if (existing.attendanceStatus != prepared.attendanceStatus) {
                changes.add("حالة الحضور: من '${existing.attendanceStatus.arabicLabel}' إلى '${prepared.attendanceStatus.arabicLabel}'")
            }
            if (isChanged(existing.notes, prepared.notes)) {
                changes.add("الملاحظات: من '${existing.notes.orEmpty()}' إلى '${prepared.notes.orEmpty()}'")
            }
            // إذا لم يتم تغيير أي حقل، لا يتم حفظ أي شيء في Firestore ولا يسجل أي عملية في سجل الأنشطة
            if (changes.isEmpty()) {
                return SubscriptionUpsertOutcome(
                    changed = false,
                    isNew = false,
                    prepared = prepared,
                    changes = emptyList(),
                    unitId = currentUnitId
                )
            }
        }

        return SubscriptionUpsertOutcome(
            changed = true,
            isNew = existing == null,
            prepared = prepared,
            changes = changes,
            unitId = currentUnitId
        )
    }

    override suspend fun upsertSubscription(
        sub: FinanceSubscription,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        return try {
            val currentUser = authRepository.currentUser
            val fallbackLeaderUnitId = if (sub.unitId == null) authRepository.getCurrentLeader()?.unitId else null
            val docId = if (sub.id.isNotBlank()) sub.id else "${sub.activityId}_${sub.scoutId}"
            val docRef = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS).document(docId)
            val now = System.currentTimeMillis()

            val outcome = if (!awaitServer) {
                val existing = try {
                    dataSource.observeSubscriptionsForActivity(sub.activityId).first()
                        .find { it.id == docId || it.scoutId == sub.scoutId }
                } catch (_: Exception) {
                    null
                }
                val computed = buildSubscriptionUpsertOutcome(
                    sub = sub,
                    existing = existing,
                    docId = docId,
                    fallbackLeaderUnitId = fallbackLeaderUnitId,
                    currentUser = currentUser,
                    now = now
                )
                if (computed.changed) {
                    val task = if (existing != null) {
                        val paidDelta = computed.prepared.paidAmount - existing.paidAmount
                        docRef.update(
                            FinanceFirestoreDataSource.buildExistingSubscriptionUpdateMap(
                                prepared = computed.prepared,
                                existing = existing,
                                paidDelta = paidDelta
                            )
                        )
                    } else {
                        docRef.set(
                            FinanceFirestoreDataSource.buildNewSubscriptionMergeMap(computed.prepared),
                            SetOptions.merge()
                        )
                    }
                    task.attachServerResultListeners(
                        logTag = "FinanceRepo",
                        failureMessage = "Async failure upserting subscription ${computed.prepared.id}",
                        onAsyncFailure = onAsyncFailure,
                        onServerResult = safeOnServerResult
                    )
                } else {
                    safeOnServerResult?.invoke(Result.success(Unit))
                }
                computed
            } else {
                val res = firestore.runTransaction { tx ->
                    val snapshot = tx.get(docRef)
                    val existing = if (snapshot.exists()) dataSource.mapDocumentToSubscription(snapshot) else null
                    val computed = buildSubscriptionUpsertOutcome(
                        sub = sub,
                        existing = existing,
                        docId = docId,
                        fallbackLeaderUnitId = fallbackLeaderUnitId,
                        currentUser = currentUser,
                        now = now
                    )
                    if (computed.changed) {
                        if (existing != null) {
                            val paidDelta = computed.prepared.paidAmount - existing.paidAmount
                            tx.update(
                                docRef,
                                FinanceFirestoreDataSource.buildExistingSubscriptionUpdateMap(
                                    prepared = computed.prepared,
                                    existing = existing,
                                    paidDelta = paidDelta
                                )
                            )
                        } else {
                            tx.set(
                                docRef,
                                FinanceFirestoreDataSource.buildNewSubscriptionMergeMap(computed.prepared),
                                SetOptions.merge()
                            )
                        }
                    }
                    computed
                }.await()
                safeOnServerResult?.invoke(Result.success(Unit))
                res
            }

            if (!outcome.changed) {
                return Result.success(Unit)
            }

            val prepared = outcome.prepared
            val statusLabel = when {
                prepared.paidAmount >= prepared.requiredAmount -> "مسدد"
                prepared.paidAmount > 0 -> "مدفوع جزئياً"
                else -> "غير مدفوع"
            }
            val detailsText = if (!outcome.isNew) {
                outcome.changes.joinToString(" | ")
            } else {
                "تسجيل اشتراك جديد: المطلوب: ${prepared.requiredAmount} دج | المدفوع: ${prepared.paidAmount} دج | الحالة: $statusLabel"
            }
            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = if (outcome.isNew) "add" else "update",
                    targetType = "finance_subscription",
                    targetId = prepared.id,
                    targetName = "اشتراك: ${prepared.scoutFullName}",
                    details = detailsText,
                    unitId = outcome.unitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging upsertSubscription: ${e.message}", e)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    override suspend fun deleteSubscription(activityId: String, scoutId: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val existing = dataSource.getSubscription(activityId, scoutId)
        val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId
        val result = dataSource.deleteSubscription(activityId, scoutId)
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "delete",
                targetType = "finance_subscription",
                targetId = "${activityId}_${scoutId}",
                targetName = "اشتراك شبل",
                details = "تم حذف سجل اشتراك الشبل في النشاط",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun getRequiredAmountFor(activityId: String, status: SubscriptionStatus): Int {
        val currentUnitId = authRepository.getCurrentLeader()?.unitId
        return try {
            if (activityId.isNotBlank()) {
                val doc = firestore.collection("activities").document(activityId).get().await()
                if (doc.exists()) {
                    val overrideMap = (doc.get("subscriptionOverride") ?: doc.get("subscriptionAmountOverride")) as? Map<*, *>
                    if (overrideMap != null && overrideMap.containsKey(status.key)) {
                        val value = overrideMap[status.key]
                        val amount = when (value) {
                            is Number -> value.toInt()
                            is String -> value.toIntOrNull()
                            else -> null
                        }
                        if (amount != null) return amount
                    }
                }
            }
            val settings = dataSource.getSettings(currentUnitId)
            settings.requiredAmountFor(status)
        } catch (_: Exception) {
            val settings = dataSource.getSettings(currentUnitId)
            settings.requiredAmountFor(status)
        }
    }

    override suspend fun ensureSubscriptionForAttendance(
        activityId: String,
        scoutId: String,
        scoutFullName: String,
        activityTitle: String,
        activityDate: Long,
        attendanceStatus: SubscriptionStatus,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        return try {
            val existing = if (awaitServer) {
                dataSource.getSubscription(activityId, scoutId)
            } else {
                dataSource.observeSubscriptionsForActivity(activityId).first()
                    .find { it.scoutId == scoutId }
            }
            val required = if (awaitServer) {
                getRequiredAmountFor(activityId, attendanceStatus)
            } else {
                val settings = dataSource.observeSettings().first()
                val cachedAct = try {
                    firestore.collection("activities").document(activityId).get(Source.CACHE).await()
                } catch (_: Exception) {
                    null
                }
                val overrideMap = if (cachedAct != null && cachedAct.exists()) {
                    (cachedAct.get("subscriptionOverride") ?: cachedAct.get("subscriptionAmountOverride")) as? Map<*, *>
                } else null
                val overrideVal = overrideMap?.get(attendanceStatus.key)?.let { v ->
                    when (v) {
                        is Number -> v.toInt()
                        is String -> v.toIntOrNull()
                        else -> null
                    }
                }
                overrideVal ?: settings.requiredAmountFor(attendanceStatus)
            }
            val currentUser = authRepository.currentUser
            val leaderUid = currentUser?.uid ?: ""
            val leaderName = currentUser?.displayName ?: "قائد كشفي"

            val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId
            val subToSave = if (existing == null) {
                FinanceSubscription(
                    id = "${activityId}_${scoutId}",
                    scoutId = scoutId,
                    scoutFullName = scoutFullName,
                    activityId = activityId,
                    activityTitle = activityTitle,
                    activityDate = activityDate,
                    attendanceStatus = attendanceStatus,
                    requiredAmount = required,
                    paidAmount = 0,
                    debtAmount = required,
                    notes = null,
                    unitId = currentUnitId,
                    recordedAt = System.currentTimeMillis(),
                    recordedBy = leaderUid,
                    recordedByName = leaderName,
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                val updatedDebt = (required - existing.paidAmount).coerceAtLeast(0)
                existing.copy(
                    attendanceStatus = attendanceStatus,
                    requiredAmount = required,
                    debtAmount = updatedDebt,
                    unitId = existing.unitId ?: currentUnitId,
                    updatedAt = System.currentTimeMillis()
                )
            }
            val upsertResult = upsertSubscription(
                sub = subToSave,
                awaitServer = awaitServer,
                onAsyncFailure = onAsyncFailure,
                onServerResult = safeOnServerResult
            )
            if (upsertResult.isFailure) {
                val err = upsertResult.exceptionOrNull() ?: Exception("فشل حفظ اشتراك الشبل")
                safeOnServerResult?.invoke(Result.failure(err))
            }
            upsertResult
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    private data class TransactionDebtResult(
        val appliedAmount: Int,
        val updatedCount: Int,
        val firstUpdated: FinanceSubscription?
    )

    override suspend fun payScoutDebts(
        scoutId: String,
        amountToPay: Int,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?,
        auditTransaction: FinanceTransaction?,
        creditDelta: Int,
        auditTransactions: List<FinanceTransaction>
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        val mergedAuditTxs = (listOfNotNull(auditTransaction) + auditTransactions)
            .distinctBy { tx -> if (tx.id.isNotBlank()) tx.id else System.identityHashCode(tx).toString() }
        if (scoutId.isBlank() || (amountToPay <= 0 && (awaitServer || (mergedAuditTxs.isEmpty() && creditDelta == 0)))) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        return try {
            if (!awaitServer) {
                val currentUser = authRepository.currentUser
                val leaderUnitId = authRepository.getCurrentLeader()?.unitId
                val now = System.currentTimeMillis()

                val cachedSubs = if (amountToPay > 0) {
                    val validActivityIds = resolveValidActivityIdsForWrite().getOrElse { error ->
                        safeOnServerResult?.invoke(Result.failure(error))
                        return Result.failure(error)
                    }
                    dataSource.observeSubscriptionsForScout(scoutId).first()
                        .filter {
                            it.activityId.isNotBlank() &&
                                it.activityId in validActivityIds &&
                                it.paidAmount < it.requiredAmount &&
                                it.debtAmount > 0
                        }
                        .sortedBy { it.activityDate }
                } else {
                    emptyList()
                }
                val allocation = if (cachedSubs.isNotEmpty() && amountToPay > 0) {
                    DebtAllocationCalculator.allocatePayment(
                        subscriptions = cachedSubs,
                        amountToPay = amountToPay,
                        now = now
                    )
                } else {
                    DebtAllocationResult(emptyList(), 0, amountToPay.coerceAtLeast(0))
                }
                val deltas = SubscriptionDeltaPlanner.planFromAllocation(
                    originalSubscriptions = cachedSubs,
                    allocation = allocation,
                    fallbackUnitId = leaderUnitId,
                    fallbackRecordedBy = currentUser?.uid,
                    fallbackRecordedByName = currentUser?.displayName ?: "قائد كشفي"
                )
                val allocationBreakdown = DebtAllocationCalculator.computeActivityBreakdown(
                    originalSubscriptions = cachedSubs,
                    allocation = allocation
                )
                val txCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)
                val existingTxIds = try {
                    dataSource.observeAllTransactions().first().map { it.id }.toMutableSet()
                } catch (_: Exception) {
                    mutableSetOf()
                }
                val preparedAuditTxs = mergedAuditTxs.map { tx ->
                    val txDocId = resolveAuditTransactionId(
                        requestedId = tx.id,
                        existingIds = existingTxIds,
                        fallbackGenerator = { txCol.document().id }
                    )
                    existingTxIds.add(txDocId)
                    val txWithBreakdown = if (tx.type == FinanceTransactionType.DEBT_PAYMENT && allocationBreakdown.isNotEmpty()) {
                        tx.copy(allocationBreakdown = allocationBreakdown)
                    } else {
                        tx
                    }
                    val txUnitId = txWithBreakdown.unitId ?: leaderUnitId
                    prepareTransactionForUpsertOffline(
                        transaction = txWithBreakdown,
                        docId = txDocId,
                        currentUnitId = txUnitId,
                        currentUser = currentUser,
                        now = now
                    ).second
                }
                val plannedBatches = OfflineDebtPaymentBatchPlanner.planBatches(
                    subscriptionDeltas = deltas,
                    auditTransactions = preparedAuditTxs,
                    scoutId = scoutId,
                    creditDelta = creditDelta
                )
                if (plannedBatches.isEmpty()) {
                    safeOnServerResult?.invoke(Result.success(Unit))
                    return Result.success(Unit)
                }

                val subCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)
                val scoutCol = firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)
                val notifier = safeOnServerResult?.let { CompositeServerResultNotifier(plannedBatches.size, it) }
                val batchCallbacks = plannedBatches.map { notifier?.childCallback() }

                plannedBatches.forEachIndexed { index, ops ->
                    val batch = firestore.batch()
                    for (op in ops) {
                        when (op) {
                            is OfflineDebtBatchOp.SubscriptionIncrement -> {
                                batch.update(
                                    subCol.document(op.delta.docId),
                                    FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(op.delta)
                                )
                            }
                            is OfflineDebtBatchOp.AuditTransactionSet -> {
                                batch.set(
                                    txCol.document(op.transaction.id),
                                    dataSource.mapTransactionToMap(op.transaction)
                                )
                            }
                            is OfflineDebtBatchOp.ScoutCreditIncrement -> {
                                batch.update(
                                    scoutCol.document(op.scoutId),
                                    ScoutFirestoreDataSource.buildAdjustCreditBalanceUpdateMap(
                                        delta = op.delta,
                                        updatedAt = now,
                                        updatedBy = currentUser?.uid ?: ""
                                    )
                                )
                            }
                        }
                    }
                    val commitTask = batch.commit()
                    commitTask.attachServerResultListeners(
                        logTag = "FinanceRepo",
                        failureMessage = "Async failure paying scout debts batch for $scoutId",
                        onAsyncFailure = onAsyncFailure,
                        onServerResult = batchCallbacks[index]
                    )
                }

                val firstUpdatedSub = allocation.updatedSubscriptions.firstOrNull()
                if (deltas.isNotEmpty() && firstUpdatedSub != null) {
                    try {
                        activityLogDataSource.logActivity(
                            userId = currentUser?.uid ?: "",
                            userName = currentUser?.displayName ?: "قائد كشفي",
                            action = "update",
                            targetType = "finance_subscription",
                            targetId = firstUpdatedSub.id,
                            targetName = "تسديد ديون: ${firstUpdatedSub.scoutFullName}",
                            details = "تسديد مبلغ ${allocation.totalApplied} دج عبر ${deltas.size} اشتراك(ات)",
                            unitId = firstUpdatedSub.unitId ?: leaderUnitId
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("FinanceRepo", "Error logging payScoutDebts: ${e.message}", e)
                    }
                }
                for (preparedTx in preparedAuditTxs) {
                    try {
                        activityLogDataSource.logActivity(
                            userId = currentUser?.uid ?: "",
                            userName = currentUser?.displayName ?: "قائد كشفي",
                            action = "add",
                            targetType = "finance_transaction",
                            targetId = preparedTx.id,
                            targetName = "${preparedTx.type.arabicLabel}: ${preparedTx.amount} دج",
                            details = "المبلغ: ${preparedTx.amount} دج | البيان: ${preparedTx.description.ifBlank { preparedTx.type.arabicLabel }}",
                            unitId = preparedTx.unitId ?: leaderUnitId
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("FinanceRepo", "Error logging batch auditTransaction: ${e.message}", e)
                    }
                }
                if (creditDelta != 0) {
                    try {
                        activityLogDataSource.logActivity(
                            userId = currentUser?.uid ?: "",
                            userName = currentUser?.displayName ?: "قائد كشفي",
                            action = "update",
                            targetType = "scout",
                            targetId = scoutId,
                            targetName = preparedAuditTxs.firstOrNull()?.source ?: firstUpdatedSub?.scoutFullName ?: scoutId,
                            details = "إضافة رصيد مقدم: +$creditDelta دج",
                            unitId = leaderUnitId
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("FinanceRepo", "Error logging batch creditDelta: ${e.message}", e)
                    }
                }
                return Result.success(Unit)
            }

            val validActivityIds = resolveValidActivityIdsForWrite().getOrElse { error ->
                safeOnServerResult?.invoke(Result.failure(error))
                return Result.failure(error)
            }
            val candidateRefs = dataSource.getSubscriptionReferencesForScout(scoutId)
                .filter { (_, sub) ->
                    sub.activityId.isNotBlank() &&
                        sub.activityId in validActivityIds &&
                        sub.paidAmount < sub.requiredAmount &&
                        sub.debtAmount > 0
                }
                .sortedBy { (_, sub) -> sub.activityDate }
                .map { (ref, _) -> ref }

            if (candidateRefs.isEmpty()) {
                safeOnServerResult?.invoke(Result.success(Unit))
                return Result.success(Unit)
            }

            val currentUser = authRepository.currentUser
            val leaderUnitId = authRepository.getCurrentLeader()?.unitId
            val now = System.currentTimeMillis()
            var remainingPayment = amountToPay
            var totalPaidApplied = 0
            var totalUpdatedCount = 0
            var firstUpdatedSub: FinanceSubscription? = null

            for (chunk in candidateRefs.chunked(500)) {
                if (remainingPayment <= 0) break
                val chunkTarget = remainingPayment

                val chunkResult = firestore.runTransaction { tx ->
                    // 1. Re-read all candidate documents in this chunk before any writes
                    val freshPairs = chunk.mapNotNull { ref ->
                        val snap = tx.get(ref)
                        if (!snap.exists()) {
                            null
                        } else {
                            dataSource.mapDocumentToSubscription(snap)?.let { sub -> ref to sub }
                        }
                    }
                    val refsById = freshPairs.associate { (ref, sub) -> sub.id to ref }

                    // 2. Allocate payment on fresh snapshot data (oldest first, skips externally paid docs)
                    val allocation = DebtAllocationCalculator.allocatePayment(
                        subscriptions = freshPairs.map { it.second },
                        amountToPay = chunkTarget,
                        now = now
                    )

                    // 3. Apply all writes after all reads using atomic paidAmount increments
                    val freshSubs = freshPairs.map { it.second }
                    val deltasById = SubscriptionDeltaPlanner.planFromAllocation(
                        originalSubscriptions = freshSubs,
                        allocation = allocation,
                        fallbackUnitId = leaderUnitId,
                        fallbackRecordedBy = currentUser?.uid,
                        fallbackRecordedByName = currentUser?.displayName ?: "قائد كشفي"
                    ).associateBy { it.docId }

                    val preparedSubs = allocation.updatedSubscriptions.mapNotNull { updated ->
                        val ref = refsById[updated.id] ?: return@mapNotNull null
                        val delta = deltasById[updated.id] ?: return@mapNotNull null
                        val prepared = updated.copy(
                            unitId = updated.unitId ?: leaderUnitId,
                            recordedBy = updated.recordedBy.ifBlank { currentUser?.uid ?: "" },
                            recordedByName = updated.recordedByName.ifBlank { currentUser?.displayName ?: "قائد كشفي" }
                        )
                        tx.update(ref, FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(delta))
                        prepared
                    }

                    TransactionDebtResult(
                        appliedAmount = allocation.totalApplied,
                        updatedCount = preparedSubs.size,
                        firstUpdated = preparedSubs.firstOrNull()
                    )
                }.await()

                remainingPayment -= chunkResult.appliedAmount
                totalPaidApplied += chunkResult.appliedAmount
                totalUpdatedCount += chunkResult.updatedCount
                if (firstUpdatedSub == null) {
                    firstUpdatedSub = chunkResult.firstUpdated
                }
            }

            if (totalUpdatedCount > 0 && firstUpdatedSub != null) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = firstUpdatedSub.id,
                        targetName = "تسديد ديون: ${firstUpdatedSub.scoutFullName}",
                        details = "تسديد مبلغ $totalPaidApplied دج عبر $totalUpdatedCount اشتراك(ات)",
                        unitId = firstUpdatedSub.unitId ?: leaderUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging payScoutDebts: ${e.message}", e)
                }
            }

            safeOnServerResult?.invoke(Result.success(Unit))
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error paying scout debts: ${e.message}", e)
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    override suspend fun rollbackScoutDebts(
        scoutId: String,
        amountToRollback: Int,
        excludeActivityId: String?,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        if (amountToRollback <= 0 || scoutId.isBlank()) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        return try {
            if (!awaitServer) {
                val validActivityIds = resolveValidActivityIdsForWrite().getOrElse { error ->
                    safeOnServerResult?.invoke(Result.failure(error))
                    return Result.failure(error)
                }
                val cachedSubs = dataSource.observeSubscriptionsForScout(scoutId).first()
                    .filter {
                        it.activityId.isNotBlank() &&
                            it.activityId in validActivityIds &&
                            it.paidAmount > 0 &&
                            (excludeActivityId.isNullOrBlank() || it.activityId != excludeActivityId)
                    }
                    .sortedBy { it.activityDate }
                if (cachedSubs.isEmpty()) {
                    safeOnServerResult?.invoke(Result.success(Unit))
                    return Result.success(Unit)
                }

                val currentUser = authRepository.currentUser
                val leaderUnitId = authRepository.getCurrentLeader()?.unitId
                val now = System.currentTimeMillis()
                val allocation = DebtAllocationCalculator.allocateRollback(
                    subscriptions = cachedSubs,
                    amountToRollback = amountToRollback,
                    excludeActivityId = excludeActivityId,
                    now = now
                )
                val deltas = SubscriptionDeltaPlanner.planFromAllocation(
                    originalSubscriptions = cachedSubs,
                    allocation = allocation,
                    fallbackUnitId = leaderUnitId,
                    fallbackRecordedBy = currentUser?.uid,
                    fallbackRecordedByName = currentUser?.displayName ?: "قائد كشفي"
                )
                if (deltas.isEmpty()) {
                    safeOnServerResult?.invoke(Result.success(Unit))
                    return Result.success(Unit)
                }

                val subCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)
                val chunks = deltas.chunked(500)
                val notifier = safeOnServerResult?.let { CompositeServerResultNotifier(chunks.size, it) }
                val chunkCallbacks = chunks.map { notifier?.childCallback() }
                chunks.forEachIndexed { index, chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { delta ->
                        batch.update(
                            subCol.document(delta.docId),
                            FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(delta)
                        )
                    }
                    val commitTask = batch.commit()
                    commitTask.attachServerResultListeners(
                        logTag = "FinanceRepo",
                        failureMessage = "Async failure rolling back scout debts for $scoutId",
                        onAsyncFailure = onAsyncFailure,
                        onServerResult = chunkCallbacks[index]
                    )
                }
                val firstUpdatedSub = allocation.updatedSubscriptions.first()
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = firstUpdatedSub.id,
                        targetName = "التراجع عن تسديد ديون: ${firstUpdatedSub.scoutFullName}",
                        details = "استرجاع مبلغ ${allocation.totalApplied} دج عبر ${deltas.size} اشتراك(ات)",
                        unitId = firstUpdatedSub.unitId ?: leaderUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging rollbackScoutDebts: ${e.message}", e)
                }
                return Result.success(Unit)
            }

            val validActivityIds = resolveValidActivityIdsForWrite().getOrElse { error ->
                safeOnServerResult?.invoke(Result.failure(error))
                return Result.failure(error)
            }
            val candidateRefs = dataSource.getSubscriptionReferencesForScout(scoutId)
                .filter { (_, sub) ->
                    sub.activityId.isNotBlank() &&
                        sub.activityId in validActivityIds &&
                        sub.paidAmount > 0 &&
                        (excludeActivityId.isNullOrBlank() || sub.activityId != excludeActivityId)
                }
                .sortedBy { (_, sub) -> sub.activityDate }
                .map { (ref, _) -> ref }

            if (candidateRefs.isEmpty()) {
                safeOnServerResult?.invoke(Result.success(Unit))
                return Result.success(Unit)
            }

            val currentUser = authRepository.currentUser
            val leaderUnitId = authRepository.getCurrentLeader()?.unitId
            val now = System.currentTimeMillis()
            var remainingRollback = amountToRollback
            var totalRolledBack = 0
            var totalUpdatedCount = 0
            var firstUpdatedSub: FinanceSubscription? = null

            for (chunk in candidateRefs.chunked(500)) {
                if (remainingRollback <= 0) break
                val chunkTarget = remainingRollback

                val chunkResult = firestore.runTransaction { tx ->
                    // 1. Re-read all candidate documents in this chunk before any writes
                    val freshPairs = chunk.mapNotNull { ref ->
                        val snap = tx.get(ref)
                        if (!snap.exists()) {
                            null
                        } else {
                            dataSource.mapDocumentToSubscription(snap)?.let { sub -> ref to sub }
                        }
                    }
                    val refsById = freshPairs.associate { (ref, sub) -> sub.id to ref }

                    // 2. Allocate rollback on fresh snapshot data (oldest first, preserves excludeActivityId)
                    val allocation = DebtAllocationCalculator.allocateRollback(
                        subscriptions = freshPairs.map { it.second },
                        amountToRollback = chunkTarget,
                        excludeActivityId = excludeActivityId,
                        now = now
                    )

                    // 3. Apply all writes after all reads using atomic paidAmount increments
                    val freshSubs = freshPairs.map { it.second }
                    val deltasById = SubscriptionDeltaPlanner.planFromAllocation(
                        originalSubscriptions = freshSubs,
                        allocation = allocation,
                        fallbackUnitId = leaderUnitId,
                        fallbackRecordedBy = currentUser?.uid,
                        fallbackRecordedByName = currentUser?.displayName ?: "قائد كشفي"
                    ).associateBy { it.docId }

                    val preparedSubs = allocation.updatedSubscriptions.mapNotNull { updated ->
                        val ref = refsById[updated.id] ?: return@mapNotNull null
                        val delta = deltasById[updated.id] ?: return@mapNotNull null
                        val prepared = updated.copy(
                            unitId = updated.unitId ?: leaderUnitId,
                            recordedBy = updated.recordedBy.ifBlank { currentUser?.uid ?: "" },
                            recordedByName = updated.recordedByName.ifBlank { currentUser?.displayName ?: "قائد كشفي" }
                        )
                        tx.update(ref, FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(delta))
                        prepared
                    }

                    TransactionDebtResult(
                        appliedAmount = allocation.totalApplied,
                        updatedCount = preparedSubs.size,
                        firstUpdated = preparedSubs.firstOrNull()
                    )
                }.await()

                remainingRollback -= chunkResult.appliedAmount
                totalRolledBack += chunkResult.appliedAmount
                totalUpdatedCount += chunkResult.updatedCount
                if (firstUpdatedSub == null) {
                    firstUpdatedSub = chunkResult.firstUpdated
                }
            }

            if (totalUpdatedCount > 0 && firstUpdatedSub != null) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = firstUpdatedSub.id,
                        targetName = "التراجع عن تسديد ديون: ${firstUpdatedSub.scoutFullName}",
                        details = "استرجاع مبلغ $totalRolledBack دج عبر $totalUpdatedCount اشتراك(ات)",
                        unitId = firstUpdatedSub.unitId ?: leaderUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging rollbackScoutDebts: ${e.message}", e)
                }
            }

            safeOnServerResult?.invoke(Result.success(Unit))
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error rolling back scout debts: ${e.message}", e)
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    @Deprecated("Use DebtPaymentRollbackExecutor for atomic single-transaction debt rollback + isRolledBack marking")
    override suspend fun rollbackExactScoutDebts(
        scoutId: String,
        allocationBreakdown: Map<String, Int>,
        excludeActivityId: String?
    ): Result<Unit> {
        if (scoutId.isBlank()) return Result.success(Unit)
        val filteredEntries = allocationBreakdown.entries.filter { (actId, amount) ->
            actId.isNotBlank() && amount > 0 && (excludeActivityId.isNullOrBlank() || actId != excludeActivityId)
        }
        if (filteredEntries.isEmpty()) return Result.success(Unit)

        return try {
            val currentUser = authRepository.currentUser
            val leaderUnitId = authRepository.getCurrentLeader()?.unitId
            val now = System.currentTimeMillis()
            val subCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)
            var totalRolledBack = 0
            var totalUpdatedCount = 0
            var firstUpdatedSub: FinanceSubscription? = null

            for (chunk in filteredEntries.chunked(500)) {
                val chunkMap = chunk.associate { it.key to it.value }
                val refs = chunk.map { (targetActivityId, _) ->
                    subCol.document("${targetActivityId}_${scoutId}")
                }
                val chunkResult = firestore.runTransaction { tx ->
                    val freshPairs = refs.mapNotNull { ref ->
                        val snap = tx.get(ref)
                        if (!snap.exists()) {
                            null
                        } else {
                            dataSource.mapDocumentToSubscription(snap)?.let { sub -> ref to sub }
                        }
                    }
                    val refsById = freshPairs.associate { (ref, sub) -> sub.id to ref }
                    val freshSubs = freshPairs.map { it.second }
                    val allocation = DebtAllocationCalculator.allocateExactRollback(
                        subscriptions = freshSubs,
                        allocationBreakdown = chunkMap,
                        excludeActivityId = excludeActivityId,
                        now = now
                    )
                    val deltasById = SubscriptionDeltaPlanner.planFromAllocation(
                        originalSubscriptions = freshSubs,
                        allocation = allocation,
                        fallbackUnitId = leaderUnitId,
                        fallbackRecordedBy = currentUser?.uid,
                        fallbackRecordedByName = currentUser?.displayName ?: "قائد كشفي"
                    ).associateBy { it.docId }

                    val preparedSubs = allocation.updatedSubscriptions.mapNotNull { updated ->
                        val ref = refsById[updated.id] ?: return@mapNotNull null
                        val delta = deltasById[updated.id] ?: return@mapNotNull null
                        val prepared = updated.copy(
                            unitId = updated.unitId ?: leaderUnitId,
                            recordedBy = updated.recordedBy.ifBlank { currentUser?.uid ?: "" },
                            recordedByName = updated.recordedByName.ifBlank { currentUser?.displayName ?: "قائد كشفي" }
                        )
                        tx.update(ref, FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(delta))
                        prepared
                    }

                    TransactionDebtResult(
                        appliedAmount = allocation.totalApplied,
                        updatedCount = preparedSubs.size,
                        firstUpdated = preparedSubs.firstOrNull()
                    )
                }.await()

                totalRolledBack += chunkResult.appliedAmount
                totalUpdatedCount += chunkResult.updatedCount
                if (firstUpdatedSub == null) {
                    firstUpdatedSub = chunkResult.firstUpdated
                }
            }

            if (totalUpdatedCount > 0 && firstUpdatedSub != null) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = firstUpdatedSub.id,
                        targetName = "التراجع عن تسديد ديون: ${firstUpdatedSub.scoutFullName}",
                        details = "استرجاع مبلغ $totalRolledBack دج عبر $totalUpdatedCount اشتراك(ات)",
                        unitId = firstUpdatedSub.unitId ?: leaderUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging rollbackExactScoutDebts: ${e.message}", e)
                }
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error rolling back exact scout debts: ${e.message}", e)
            Result.failure(e)
        }
    }

    override suspend fun reversePaymentTransactionAtomically(
        transaction: FinanceTransaction,
        excludeActivityId: String?,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        if (transaction.isRolledBack || transaction.id.isBlank()) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        return try {
            val currentUser = authRepository.currentUser
            val leaderUnitId = authRepository.getCurrentLeader()?.unitId
            val effectiveUnitId = transaction.unitId ?: leaderUnitId
            val now = System.currentTimeMillis()
            val scoutId = transaction.scoutId.orEmpty()

            var deltas = emptyList<com.example.domain.finance.SubscriptionPaidDelta>()
            var debtAllocation: DebtAllocationResult? = null
            var creditDelta = 0

            when (transaction.type) {
                FinanceTransactionType.DEBT_PAYMENT -> {
                    if (transaction.amount > 0 && scoutId.isNotBlank()) {
                        val validActivityIds = resolveValidActivityIdsForWrite().getOrElse { error ->
                            safeOnServerResult?.invoke(Result.failure(error))
                            return Result.failure(error)
                        }
                        val cachedSubs = dataSource.observeSubscriptionsForScout(scoutId).first()
                            .filter {
                                it.activityId.isNotBlank() &&
                                    it.activityId in validActivityIds &&
                                    it.paidAmount > 0 &&
                                    (excludeActivityId.isNullOrBlank() || it.activityId != excludeActivityId)
                            }
                            .sortedBy { it.activityDate }
                        if (cachedSubs.isNotEmpty()) {
                            val allocation = if (transaction.allocationBreakdown.isNotEmpty()) {
                                DebtAllocationCalculator.allocateExactRollback(
                                    subscriptions = cachedSubs,
                                    allocationBreakdown = transaction.allocationBreakdown,
                                    excludeActivityId = excludeActivityId,
                                    now = now
                                )
                            } else {
                                DebtAllocationCalculator.allocateRollback(
                                    subscriptions = cachedSubs,
                                    amountToRollback = transaction.amount,
                                    excludeActivityId = excludeActivityId,
                                    now = now
                                )
                            }
                            debtAllocation = allocation
                            deltas = SubscriptionDeltaPlanner.planFromAllocation(
                                originalSubscriptions = cachedSubs,
                                allocation = allocation,
                                fallbackUnitId = effectiveUnitId,
                                fallbackRecordedBy = currentUser?.uid,
                                fallbackRecordedByName = currentUser?.displayName ?: "قائد كشفي"
                            )
                        }
                    }
                }
                FinanceTransactionType.ADVANCE_PAYMENT -> {
                    if (transaction.amount > 0 && scoutId.isNotBlank()) {
                        val cachedCredit = try {
                            scoutDataSource.observeScouts().first().find { it.id == scoutId }?.creditBalance ?: 0
                        } catch (_: Exception) {
                            0
                        }
                        creditDelta = OfflineReversalBatchPlanner.computeAdvanceReversalCreditDelta(
                            transactionAmount = transaction.amount,
                            cachedCreditBalance = cachedCredit
                        )
                    }
                }
                else -> Unit
            }

            val plannedBatches = OfflineReversalBatchPlanner.planBatches(
                transactionId = transaction.id,
                updatedAt = now,
                subscriptionDeltas = deltas,
                scoutId = scoutId,
                creditDelta = creditDelta
            )
            if (plannedBatches.isEmpty()) {
                safeOnServerResult?.invoke(Result.success(Unit))
                return Result.success(Unit)
            }

            val subCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)
            val txCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)
            val scoutCol = firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)
            val notifier = if (!awaitServer) {
                safeOnServerResult?.let { CompositeServerResultNotifier(plannedBatches.size, it) }
            } else null
            val batchCallbacks = plannedBatches.map { notifier?.childCallback() }

            plannedBatches.forEachIndexed { index, ops ->
                val batch = firestore.batch()
                for (op in ops) {
                    when (op) {
                        is OfflineReversalBatchOp.SubscriptionIncrement -> {
                            batch.update(
                                subCol.document(op.delta.docId),
                                FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(op.delta)
                            )
                        }
                        is OfflineReversalBatchOp.ScoutCreditIncrement -> {
                            batch.update(
                                scoutCol.document(op.scoutId),
                                ScoutFirestoreDataSource.buildAdjustCreditBalanceUpdateMap(
                                    delta = op.delta,
                                    updatedAt = now,
                                    updatedBy = currentUser?.uid ?: ""
                                )
                            )
                        }
                        is OfflineReversalBatchOp.TransactionMarkRolledBackUpdate -> {
                            batch.update(
                                txCol.document(op.transactionId),
                                mapOf(
                                    "isRolledBack" to true,
                                    "updatedAt" to op.updatedAt
                                )
                            )
                        }
                    }
                }
                val commitTask = batch.commit()
                if (awaitServer) {
                    commitTask.await()
                } else {
                    commitTask.attachServerResultListeners(
                        logTag = "FinanceRepo",
                        failureMessage = "Async failure reversing payment transaction ${transaction.id}",
                        onAsyncFailure = onAsyncFailure,
                        onServerResult = batchCallbacks[index]
                    )
                }
            }
            if (awaitServer) {
                safeOnServerResult?.invoke(Result.success(Unit))
            }

            val firstUpdatedSub = debtAllocation?.updatedSubscriptions?.firstOrNull()
            if (deltas.isNotEmpty() && firstUpdatedSub != null) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = firstUpdatedSub.id,
                        targetName = "التراجع عن تسديد ديون: ${firstUpdatedSub.scoutFullName}",
                        details = "استرجاع مبلغ ${debtAllocation?.totalApplied ?: 0} دج عبر ${deltas.size} اشتراك(ات)",
                        unitId = firstUpdatedSub.unitId ?: effectiveUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging atomic reversal subs: ${e.message}", e)
                }
            }
            val mismatches = debtAllocation?.mismatches.orEmpty()
            if (mismatches.isNotEmpty()) {
                val mismatchTotal = mismatches.sumOf { (it.requestedAmount - it.appliedAmount).coerceAtLeast(0) }
                Log.w(
                    "FinanceRepo",
                    "Rollback mismatches in reversePaymentTransactionAtomically(${transaction.id}): count=${mismatches.size}, total=$mismatchTotal, details=$mismatches"
                )
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = transaction.id,
                        targetName = "فروق في التراجع عن تسديد الديون",
                        details = "تعذر استرجاع $mismatchTotal دج عبر ${mismatches.size} اشتراك(ات) عند التراجع عن المعاملة ${transaction.id}",
                        meta = mapOf(
                            "transactionId" to transaction.id,
                            "mismatchCount" to mismatches.size,
                            "rollbackMismatchTotal" to mismatchTotal
                        ),
                        unitId = effectiveUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging rollback mismatches for ${transaction.id}: ${e.message}", e)
                }
            }
            if (creditDelta < 0 && scoutId.isNotBlank()) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "scout",
                        targetId = scoutId,
                        targetName = transaction.source ?: scoutId,
                        details = "التراجع عن رصيد مقدم: $creditDelta دج",
                        unitId = effectiveUnitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging atomic reversal credit: ${e.message}", e)
                }
            }
            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = "update",
                    targetType = "finance_transaction",
                    targetId = transaction.id,
                    targetName = "${transaction.type.arabicLabel}: ${transaction.amount} دج",
                    details = "تم التراجع عن المعاملة المالية | المبلغ: ${transaction.amount} دج",
                    unitId = effectiveUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging atomic reversal tx: ${e.message}", e)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error reversing payment transaction atomically: ${e.message}", e)
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    override suspend fun applyAdvancePaymentAtomically(
        scoutId: String,
        amount: Int,
        transaction: FinanceTransaction,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        if (scoutId.isBlank() || amount <= 0) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        return try {
            val currentUser = authRepository.currentUser
            val leaderUnitId = authRepository.getCurrentLeader()?.unitId
            val now = System.currentTimeMillis()
            val txCol = firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)
            val scoutCol = firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)
            val existingTxIds = try {
                dataSource.observeAllTransactions().first().map { it.id }.toSet()
            } catch (_: Exception) {
                emptySet()
            }
            val txDocId = resolveAuditTransactionId(
                requestedId = transaction.id,
                existingIds = existingTxIds,
                fallbackGenerator = { txCol.document().id }
            )
            val effectiveUnitId = transaction.unitId ?: leaderUnitId
            val (_, preparedTx) = prepareTransactionForUpsertOffline(
                transaction = transaction,
                docId = txDocId,
                currentUnitId = effectiveUnitId,
                currentUser = currentUser,
                now = now
            )

            val plannedBatches = OfflineDebtPaymentBatchPlanner.planBatches(
                subscriptionDeltas = emptyList(),
                auditTransactions = listOf(preparedTx),
                scoutId = scoutId,
                creditDelta = amount
            )
            val ops = plannedBatches.firstOrNull().orEmpty()
            val batch = firestore.batch()
            for (op in ops) {
                when (op) {
                    is OfflineDebtBatchOp.AuditTransactionSet -> {
                        batch.set(
                            txCol.document(op.transaction.id),
                            dataSource.mapTransactionToMap(op.transaction)
                        )
                    }
                    is OfflineDebtBatchOp.ScoutCreditIncrement -> {
                        batch.update(
                            scoutCol.document(op.scoutId),
                            ScoutFirestoreDataSource.buildAdjustCreditBalanceUpdateMap(
                                delta = op.delta,
                                updatedAt = now,
                                updatedBy = currentUser?.uid ?: ""
                            )
                        )
                    }
                    is OfflineDebtBatchOp.SubscriptionIncrement -> Unit
                }
            }
            val commitTask = batch.commit()
            if (awaitServer) {
                commitTask.await()
                safeOnServerResult?.invoke(Result.success(Unit))
            } else {
                commitTask.attachServerResultListeners(
                    logTag = "FinanceRepo",
                    failureMessage = "Async failure applying advance payment for $scoutId",
                    onAsyncFailure = onAsyncFailure,
                    onServerResult = safeOnServerResult
                )
            }

            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = "update",
                    targetType = "scout",
                    targetId = scoutId,
                    targetName = preparedTx.source ?: scoutId,
                    details = "إضافة رصيد مقدم: +$amount دج",
                    unitId = effectiveUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging advance payment credit: ${e.message}", e)
            }
            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = "add",
                    targetType = "finance_transaction",
                    targetId = preparedTx.id,
                    targetName = "${preparedTx.type.arabicLabel}: ${preparedTx.amount} دج",
                    details = "المبلغ: ${preparedTx.amount} دج | البيان: ${preparedTx.description.ifBlank { preparedTx.type.arabicLabel }}",
                    unitId = effectiveUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging advance payment tx: ${e.message}", e)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error applying advance payment atomically: ${e.message}", e)
            safeOnServerResult?.invoke(Result.failure(e))
            Result.failure(e)
        }
    }

    private data class ManualDebtAdjustmentOutcome(
        val existing: FinanceSubscription,
        val sanitizedDebt: Int,
        val oldDebt: Int,
        val unitId: String?
    )

    override suspend fun updateSubscriptionDebtManually(subscriptionId: String, newDebtAmount: Int): Result<Unit> {
        if (subscriptionId.isBlank()) {
            return Result.failure(IllegalArgumentException("معرف الاشتراك مفقود"))
        }
        return try {
            val currentUser = authRepository.currentUser
            val fallbackLeaderUnitId = authRepository.getCurrentLeader()?.unitId
            val docRef = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS).document(subscriptionId)
            val sanitizedDebt = newDebtAmount.coerceAtLeast(0)
            val now = System.currentTimeMillis()

            val outcome = firestore.runTransaction { tx ->
                val snapshot = tx.get(docRef)
                val existing = if (snapshot.exists()) dataSource.mapDocumentToSubscription(snapshot) else null
                if (existing == null) {
                    throw IllegalStateException("الاشتراك غير موجود")
                }

                val currentUnitId = existing.unitId ?: fallbackLeaderUnitId
                val newPaidAmount = (existing.requiredAmount - sanitizedDebt).coerceAtLeast(0)
                val paidDelta = newPaidAmount - existing.paidAmount
                val oldDebt = existing.debtAmount

                val updates = mutableMapOf<String, Any?>(
                    "updatedAt" to now
                )
                if (paidDelta != 0) {
                    updates["paidAmount"] = FieldValue.increment(paidDelta.toLong())
                }
                if (existing.unitId.isNullOrBlank() && !currentUnitId.isNullOrBlank()) {
                    updates["unitId"] = currentUnitId
                }
                tx.update(docRef, updates)
                ManualDebtAdjustmentOutcome(
                    existing = existing,
                    sanitizedDebt = sanitizedDebt,
                    oldDebt = oldDebt,
                    unitId = currentUnitId
                )
            }.await()

            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "manual_finance_adjustment",
                targetType = "finance_subscription",
                targetId = subscriptionId,
                targetName = "${outcome.existing.scoutFullName} - ${outcome.existing.activityTitle.ifBlank { "نشاط" }}",
                details = "تعديل يدوي: من ${outcome.oldDebt} إلى ${outcome.sanitizedDebt}",
                unitId = outcome.unitId
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error updating subscription debt manually: ${e.message}", e)
            Result.failure(e)
        }
    }

    private data class ManualPaymentTxOutcome(
        val existing: FinanceSubscription,
        val plan: ManualPaymentPlanner.PaymentPlan,
        val unitId: String?
    )

    override suspend fun applyManualPayment(
        subscriptionId: String,
        newPaidAmount: Int,
        expectedPaidAmount: Int
    ): Result<Unit> {
        if (subscriptionId.isBlank()) {
            return Result.failure(UserFacingException("معرف الاشتراك مفقود"))
        }
        return try {
            authRepository.verifyDeviceClock().getOrElse { return Result.failure(it) }
            val currentUser = authRepository.currentUser
            val fallbackLeaderUnitId = authRepository.getCurrentLeader()?.unitId
            val docRef = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS).document(subscriptionId)
            val now = System.currentTimeMillis()

            val outcome = firestore.runTransaction { tx ->
                val snapshot = tx.get(docRef)
                val existing = if (snapshot.exists()) dataSource.mapDocumentToSubscription(snapshot) else null
                if (existing == null) {
                    throw UserFacingException("لم يتم العثور على اشتراك هذا الشبل")
                }

                val resolvedActivityDate = if (existing.activityDate > 0L) {
                    existing.activityDate
                } else if (existing.activityId.isNotBlank()) {
                    val actSnap = tx.get(firestore.collection("activities").document(existing.activityId))
                    if (actSnap.exists()) actSnap.safeLong("startDate", 0L) else 0L
                } else {
                    0L
                }
                if (isFinancialEditLocked(resolvedActivityDate, now)) {
                    throw UserFacingException(MESSAGE_FINANCIAL_EDIT_LOCKED)
                }

                val plan = ManualPaymentPlanner.planPayment(
                    currentServerPaid = existing.paidAmount,
                    currentServerRequired = existing.requiredAmount,
                    expectedPaid = expectedPaidAmount,
                    targetPaid = newPaidAmount
                ).getOrElse { throw it }

                val currentUnitId = existing.unitId ?: fallbackLeaderUnitId
                if (plan.changed) {
                    val updates = mutableMapOf<String, Any?>(
                        "paidAmount" to FieldValue.increment(plan.paidDelta.toLong()),
                        "debtAmount" to plan.newDebtAmount,
                        "updatedAt" to now
                    )
                    if (existing.unitId.isNullOrBlank() && !currentUnitId.isNullOrBlank()) {
                        updates["unitId"] = currentUnitId
                    }
                    tx.update(docRef, updates)
                }
                ManualPaymentTxOutcome(
                    existing = existing,
                    plan = plan,
                    unitId = currentUnitId
                )
            }.await()

            if (outcome.plan.changed) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = subscriptionId,
                        targetName = "اشتراك: ${outcome.existing.scoutFullName}",
                        details = "المدفوع: من ${outcome.existing.paidAmount} دج إلى ${outcome.plan.newPaidAmount} دج | المتبقي: ${outcome.plan.newDebtAmount} دج",
                        unitId = outcome.unitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging applyManualPayment: ${e.message}", e)
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error applying manual payment: ${e.message}", e)
            Result.failure(e)
        }
    }

    private data class RequiredAmountTxOutcome(
        val existing: FinanceSubscription,
        val plan: ManualPaymentPlanner.RequiredAmountPlan,
        val unitId: String?
    )

    override suspend fun updateSubscriptionRequiredAmount(
        subscriptionId: String,
        newRequiredAmount: Int,
        requiredByStatus: Map<String, Int>?
    ): Result<Unit> {
        if (subscriptionId.isBlank()) {
            return Result.failure(UserFacingException("معرف الاشتراك مفقود"))
        }
        return try {
            authRepository.verifyDeviceClock().getOrElse { return Result.failure(it) }
            val currentUser = authRepository.currentUser
            val fallbackLeaderUnitId = authRepository.getCurrentLeader()?.unitId
            val docRef = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS).document(subscriptionId)
            val now = System.currentTimeMillis()

            val outcome = firestore.runTransaction { tx ->
                val snapshot = tx.get(docRef)
                val existing = if (snapshot.exists()) dataSource.mapDocumentToSubscription(snapshot) else null
                if (existing == null) {
                    throw UserFacingException("لم يتم العثور على اشتراك هذا الشبل")
                }

                val resolvedActivityDate = if (existing.activityDate > 0L) {
                    existing.activityDate
                } else if (existing.activityId.isNotBlank()) {
                    val actSnap = tx.get(firestore.collection("activities").document(existing.activityId))
                    if (actSnap.exists()) actSnap.safeLong("startDate", 0L) else 0L
                } else {
                    0L
                }
                if (isFinancialEditLocked(resolvedActivityDate, now)) {
                    throw UserFacingException(MESSAGE_FINANCIAL_EDIT_LOCKED)
                }

                val resolvedRequired = requiredByStatus?.get(existing.attendanceStatus.key) ?: newRequiredAmount
                val plan = ManualPaymentPlanner.planRequiredAmountUpdate(
                    currentServerPaid = existing.paidAmount,
                    currentServerRequired = existing.requiredAmount,
                    currentServerDebt = existing.debtAmount,
                    newRequiredAmount = resolvedRequired
                )

                val currentUnitId = existing.unitId ?: fallbackLeaderUnitId
                if (plan.changed) {
                    val updates = mutableMapOf<String, Any?>(
                        "requiredAmount" to plan.newRequiredAmount,
                        "debtAmount" to plan.newDebtAmount,
                        "updatedAt" to now
                    )
                    if (existing.unitId.isNullOrBlank() && !currentUnitId.isNullOrBlank()) {
                        updates["unitId"] = currentUnitId
                    }
                    tx.update(docRef, updates)
                }
                RequiredAmountTxOutcome(
                    existing = existing,
                    plan = plan,
                    unitId = currentUnitId
                )
            }.await()

            if (outcome.plan.changed) {
                try {
                    activityLogDataSource.logActivity(
                        userId = currentUser?.uid ?: "",
                        userName = currentUser?.displayName ?: "قائد كشفي",
                        action = "update",
                        targetType = "finance_subscription",
                        targetId = subscriptionId,
                        targetName = "اشتراك: ${outcome.existing.scoutFullName}",
                        details = "المطلوب: من ${outcome.existing.requiredAmount} دج إلى ${outcome.plan.newRequiredAmount} دج | المتبقي: ${outcome.plan.newDebtAmount} دج",
                        unitId = outcome.unitId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("FinanceRepo", "Error logging updateSubscriptionRequiredAmount: ${e.message}", e)
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceRepo", "Error updating required amount: ${e.message}", e)
            Result.failure(e)
        }
    }

    // =============================================================
    // Settings (إعدادات المالية)
    // =============================================================

    override fun observeSettings(): Flow<FinanceSettings> {
        return dataSource.observeSettings()
    }

    override suspend fun updateSettings(settings: FinanceSettings): Result<Unit> {
        val currentUser = authRepository.currentUser
        val currentUnitId = authRepository.getCurrentLeader()?.unitId
        val prepared = settings.copy(
            updatedBy = currentUser?.displayName ?: "قائد كشفي",
            updatedAt = System.currentTimeMillis()
        )
        val result = dataSource.updateSettings(prepared, currentUnitId)
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "update",
                targetType = "finance_settings",
                targetId = if (!currentUnitId.isNullOrBlank()) "${currentUnitId}_defaults" else "defaults",
                targetName = "إعدادات المالية وسلّم الاشتراكات",
                unitId = currentUnitId
            )
        }
        return result
    }

    // =============================================================
    // Computed (الإحصائيات والملخصات المحسوبة)
    // =============================================================

    internal fun observeValidActivityIdsState(unitId: String?): Flow<ValidActivityIdsState> = callbackFlow {
        var currentState = ValidActivityIdsState()
        val baseQuery = if (!unitId.isNullOrBlank()) {
            firestore.collection("activities").whereEqualTo("unitId", unitId)
        } else {
            firestore.collection("activities")
        }
        val listenerRegistration = baseQuery
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("FinanceRepo", "Failed loading valid activity IDs", error)
                    errorReporter?.report("activities", error)
                    currentState = currentState.onError()
                    trySend(currentState)
                    return@addSnapshotListener
                }
                errorReporter?.clear("activities")
                val ids = snapshot?.documents?.map { it.id }?.toSet() ?: emptySet()
                currentState = currentState.onSnapshot(ids)
                trySend(currentState)
            }
        awaitClose { listenerRegistration.remove() }
    }

    private fun observeValidActivityIds(unitId: String?): Flow<Set<String>> =
        observeValidActivityIdsState(unitId)
            .filter { it.isLoaded }
            .map { it.ids }

    private suspend fun resolveValidActivityIdsForWrite(): Result<Set<String>> {
        val state = observeValidActivityIdsState(unitId = null).first()
        return validateValidActivityIdsForWrite(state)
    }

    override fun observeSummary(): Flow<FinanceSummary> {
        return combine(
            dataSource.observeAllTransactions(),
            dataSource.observeAllSubscriptions(),
            dataSource.observeSettings(),
            scoutDataSource.observeScouts(),
            observeValidActivityIds(unitId = null)
        ) { transactions, subscriptions, settings, scouts, validActivityIds ->
            val validSubscriptions = subscriptions.filter { it.activityId.isNotBlank() }
            val unifiedTotalDebt = computeScoutDebts(
                subscriptions = validSubscriptions,
                scouts = scouts,
                validActivityIds = validActivityIds
            ).sumOf { it.totalDebt }
            computeSummaryInMemory(transactions, validSubscriptions, settings, unifiedTotalDebt)
        }
    }

    override fun observeScoutDebts(): Flow<List<ScoutDebt>> {
        return combine(
            dataSource.observeAllSubscriptions(),
            scoutDataSource.observeScouts(),
            observeValidActivityIds(unitId = null)
        ) { subscriptions, scouts, validActivityIds ->
            computeScoutDebts(subscriptions, scouts, validActivityIds)
        }
    }

    override fun observeTotalOutstandingDebt(): Flow<Int> {
        return observeScoutDebts().map { debts ->
            debts.sumOf { it.totalDebt }
        }
    }

    private fun computeSummaryInMemory(
        transactions: List<FinanceTransaction>,
        subscriptions: List<FinanceSubscription>,
        settings: FinanceSettings,
        unifiedTotalDebt: Int
    ): FinanceSummary {
        val activeTransactions = transactions.filter { !it.isRolledBack }

        val donations = activeTransactions
            .filter { it.type == FinanceTransactionType.DONATION }
            .sumOf { it.amount }

        val advancePayments = activeTransactions
            .filter { it.type == FinanceTransactionType.ADVANCE_PAYMENT }
            .sumOf { it.amount }

        val contributions = activeTransactions
            .filter { it.type == FinanceTransactionType.CONTRIBUTION }
            .sumOf { it.amount }

        val txOpeningBalance = activeTransactions
            .filter { it.type == FinanceTransactionType.OPENING_BALANCE }
            .sumOf { it.amount }

        val effectiveOpeningBalance = if (txOpeningBalance > 0) txOpeningBalance else settings.openingBalance

        // إجمالي مبالغ الاشتراكات المدفوعة يظل يشمل السجلات التاريخية للحفاظ على رصيد الخزينة العام دقيقاً
        // (ويتضمن تلقائياً تسديدات الديون DEBT_PAYMENT عبر تحديث paidAmount للاشتراكات القديمة)
        val subscriptionsPaid = subscriptions.sumOf { it.paidAmount }

        val totalIncome = donations + effectiveOpeningBalance + subscriptionsPaid + advancePayments + contributions
        val totalExpenses = activeTransactions
            .filter { it.type == FinanceTransactionType.EXPENSE }
            .sumOf { it.amount }

        val balance = totalIncome - totalExpenses
        val totalDebt = unifiedTotalDebt

        val cal = com.example.domain.common.AppTimeZone.newCalendar()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val startOfMonth = cal.timeInMillis

        cal.add(Calendar.MONTH, 1)
        val endOfMonth = cal.timeInMillis

        val monthlyExpenses = activeTransactions
            .filter { it.type == FinanceTransactionType.EXPENSE && it.date in startOfMonth until endOfMonth }
            .sumOf { it.amount }

        val monthlyTxIncome = activeTransactions
            .filter {
                (it.type == FinanceTransactionType.DONATION ||
                    it.type == FinanceTransactionType.ADVANCE_PAYMENT ||
                    it.type == FinanceTransactionType.CONTRIBUTION) &&
                    it.date in startOfMonth until endOfMonth
            }
            .sumOf { it.amount }

        val monthlySubsPaid = subscriptions
            .filter { (it.activityDate in startOfMonth until endOfMonth) || (it.recordedAt in startOfMonth until endOfMonth) }
            .sumOf { it.paidAmount }

        val monthlyIncome = monthlyTxIncome + monthlySubsPaid

        return FinanceSummary(
            totalIncome = totalIncome,
            totalExpenses = totalExpenses,
            balance = balance,
            totalOutstandingDebt = totalDebt,
            monthlyIncome = monthlyIncome,
            monthlyExpenses = monthlyExpenses
        )
    }

    // =============================================================
    // Maintenance & Cascade Deletion (الصيانة والحذف المتتالي)
    // =============================================================

    override suspend fun cleanupOrphanedRecords(): Result<Int> {
        return try {
            // 1. Read all collections from Source.SERVER before any deletes.
            // If any read fails, abort cleanly and delete nothing.
            val activitiesSnapshot = firestore.collection("activities").get(Source.SERVER).await()
            val subsSnapshot = firestore.collection("finance_subscriptions").get(Source.SERVER).await()
            val txSnapshot = firestore.collection("finance_transactions").get(Source.SERVER).await()

            val validActivityIds = activitiesSnapshot.documents.map { it.id }.toSet()

            val subsToDelete = subsSnapshot.documents.filter {
                val actId = it.getString("activityId")
                actId != null && !validActivityIds.contains(actId)
            }

            val txToDelete = txSnapshot.documents.filter { doc ->
                val actId = doc.getString("activityId") ?: doc.getString("targetId")
                !actId.isNullOrBlank() && !validActivityIds.contains(actId)
            }

            var deletedCount = 0

            // 2. Batch delete orphaned subscriptions
            if (subsToDelete.isNotEmpty()) {
                subsToDelete.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
                deletedCount += subsToDelete.size
            }

            // 3. Batch delete orphaned transactions
            if (txToDelete.isNotEmpty()) {
                txToDelete.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
                deletedCount += txToDelete.size
            }

            // 4. Record cleanup in activity_log
            val currentUser = authRepository.currentUser
            val currentUnitId = authRepository.getCurrentLeader()?.unitId
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "cleanup",
                targetType = "finance",
                targetId = "orphaned_records",
                targetName = "تنظيف السجلات المالية المعلقة",
                details = "تم حذف $deletedCount سجل معلق (اشتراكات: ${subsToDelete.size}، معاملات: ${txToDelete.size})",
                meta = mapOf(
                    "deletedCount" to deletedCount,
                    "deletedSubscriptionsCount" to subsToDelete.size,
                    "deletedTransactionsCount" to txToDelete.size
                ),
                unitId = currentUnitId
            )

            Result.success(deletedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FinanceCleanup", "Error cleaning orphaned records", e)
            Result.failure(e)
        }
    }

    override suspend fun reconcileFinancialBalances(): Result<FinanceMaintenanceReport> {
        return try {
            val subsSnapshot = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)
                .get(Source.SERVER)
                .await()
            val scoutsSnapshot = firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)
                .get(Source.SERVER)
                .await()

            val subRefsById = mutableMapOf<String, DocumentReference>()
            val storedSubs = subsSnapshot.documents.map { doc ->
                subRefsById[doc.id] = doc.reference
                val rawReq = doc.safeInt("requiredAmount", 0)
                val rawPaid = doc.safeInt("paidAmount", 0)
                val rawDebt = doc.safeNullableInt("debtAmount")
                val scoutName = (doc.safeNullableString("scoutFullName") ?: doc.safeString("scoutName"))
                val actTitle = (doc.safeNullableString("activityTitle") ?: doc.safeString("title"))
                StoredSubscriptionState(
                    id = doc.id,
                    scoutFullName = scoutName,
                    activityTitle = actTitle,
                    requiredAmount = rawReq,
                    storedPaidAmount = rawPaid,
                    storedDebtAmount = rawDebt
                )
            }

            val scoutRefsById = mutableMapOf<String, DocumentReference>()
            val storedScouts = scoutsSnapshot.documents.map { doc ->
                scoutRefsById[doc.id] = doc.reference
                val name = doc.safeString("name")
                val surname = doc.safeString("surname")
                val fullName = "$name $surname".trim().ifBlank { doc.safeString("fullName") }
                StoredScoutCreditState(
                    id = doc.id,
                    fullName = fullName,
                    storedCreditBalance = doc.safeInt("creditBalance", 0)
                )
            }

            val plan = FinanceMaintenancePolicy.planReconciliation(storedSubs, storedScouts)
            val now = System.currentTimeMillis()
            val pendingUpdates = mutableListOf<Pair<DocumentReference, Map<String, Any>>>()

            var negativePaidFixed = 0
            var debtMismatchFixed = 0
            for (fix in plan.subscriptionFixes) {
                val ref = subRefsById[fix.subscriptionId] ?: continue
                val fields = mutableMapOf<String, Any>("updatedAt" to now)
                if (fix.newPaidAmount != null) {
                    fields["paidAmount"] = fix.newPaidAmount
                    negativePaidFixed++
                }
                if (fix.newDebtAmount != null) {
                    fields["debtAmount"] = fix.newDebtAmount
                    debtMismatchFixed++
                }
                if (fields.size > 1) {
                    pendingUpdates.add(ref to fields)
                }
            }

            var negativeCreditFixed = 0
            for (fix in plan.creditFixes) {
                val ref = scoutRefsById[fix.scoutId] ?: continue
                pendingUpdates.add(
                    ref to mapOf(
                        "creditBalance" to fix.newCreditBalance,
                        "updatedAt" to now
                    )
                )
                negativeCreditFixed++
            }

            pendingUpdates.chunked(500).forEach { chunk ->
                val batch = firestore.batch()
                chunk.forEach { (ref, fields) ->
                    batch.update(ref, fields)
                }
                batch.commit().await()
            }

            val currentUser = authRepository.currentUser
            val currentUnitId = authRepository.getCurrentLeader()?.unitId
            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = "reconcile_finance_balances",
                    targetType = "finance",
                    targetId = "balances_maintenance",
                    targetName = "فحص وتصحيح الأرصدة المالية",
                    details = "فحص ${storedSubs.size} اشتراكاً و ${storedScouts.size} شبلاً | مدفوعات سالبة مصححة: $negativePaidFixed | ديون محدثة: $debtMismatchFixed | أرصدة سالبة مصححة: $negativeCreditFixed | مدفوعات زائدة للمراجعة: ${plan.overpayments.size}",
                    meta = mapOf(
                        "subscriptionsChecked" to storedSubs.size,
                        "scoutsChecked" to storedScouts.size,
                        "negativePaidFixed" to negativePaidFixed,
                        "debtMismatchFixed" to debtMismatchFixed,
                        "negativeCreditFixed" to negativeCreditFixed,
                        "overpaymentsCount" to plan.overpayments.size
                    ),
                    unitId = currentUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FinanceRepo", "Error logging reconcileFinancialBalances: ${e.message}", e)
            }

            Result.success(
                FinanceMaintenanceReport(
                    subscriptionsChecked = storedSubs.size,
                    scoutsChecked = storedScouts.size,
                    negativePaidFixed = negativePaidFixed,
                    debtMismatchFixed = debtMismatchFixed,
                    negativeCreditFixed = negativeCreditFixed,
                    overpayments = plan.overpayments
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(
                Exception(
                    "تتطلب هذه العملية اتصالاً مستقراً بالإنترنت. تم إيقاف الصيانة لحماية البيانات، وأي تغييرات تم تطبيقها مسبقاً آمنة ويمكنك إعادة تشغيل العملية بأمان.",
                    e
                )
            )
        }
    }

    override suspend fun deleteCollectionsForActivity(activityId: String): Result<Unit> {
        if (authRepository.getCurrentLeader()?.isMainLeader != true) {
            return Result.failure(UserFacingException("حذف تحصيلات النشاط متاح للقائد الرئيسي فقط"))
        }
        if (activityId.isBlank()) return Result.success(Unit)
        return try {
            val subsSnapshot = firestore.collection("finance_subscriptions")
                .whereEqualTo("activityId", activityId)
                .get()
                .await()

            val actSnap = try {
                firestore.collection("activities")
                    .document(activityId)
                    .get()
                    .await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val activityStartDate = if (actSnap != null && actSnap.exists()) {
                actSnap.safeLong("startDate", 0L)
            } else {
                0L
            }
            val subActivityDate = subsSnapshot.documents
                .mapNotNull { dataSource.mapDocumentToSubscription(it)?.activityDate?.takeIf { d -> d > 0L } }
                .minOrNull() ?: 0L
            val effectiveActivityDate = activityStartDate.takeIf { it > 0L } ?: subActivityDate
            if (effectiveActivityDate > 0L) {
                authRepository.verifyDeviceClock().getOrElse { return Result.failure(it) }
            }
            if (isFinancialEditLocked(effectiveActivityDate)) {
                return Result.failure(UserFacingException(MESSAGE_FINANCIAL_EDIT_LOCKED))
            }



            val txByActivityId = firestore.collection("finance_transactions")
                .whereEqualTo("activityId", activityId)
                .get()
                .await()

            val txByTargetId = firestore.collection("finance_transactions")
                .whereEqualTo("targetId", activityId)
                .get()
                .await()

            val allDocs = (subsSnapshot.documents + txByActivityId.documents + txByTargetId.documents)
                .distinctBy { it.id }

            if (allDocs.isNotEmpty()) {
                allDocs.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.delete(doc.reference)
                    }
                    batch.commit().await()
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
