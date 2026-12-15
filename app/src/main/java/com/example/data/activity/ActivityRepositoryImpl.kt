package com.example.data.activity

import android.util.Log
import com.example.data.attendance.AttendanceFirestoreDataSource
import com.example.data.finance.DebtPaymentRollbackExecutor
import com.example.data.finance.FirestoreDebtRollbackStore
import com.example.data.finance.RollbackActor
import com.example.data.log.ActivityLogDataSource
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityDeletionGuard
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.ActivityStatus
import com.example.domain.activity.AttendanceFlagDecision
import com.example.domain.activity.AttendanceMaintenancePolicy
import com.example.domain.activity.DeleteActivityOptions
import com.example.domain.activity.LegacyDebtPaymentsException
import com.example.domain.activity.MaintenanceReport
import com.example.domain.auth.AuthRepository
import com.example.domain.common.UserFacingException
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.scout.ScoutRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * تنفيذ مستودع الأنشطة الكشفية (Activity Repository Implementation)
 * يربط مصدر البيانات السحابي بنظام التوثيق وتسجيل عمليات التدقيق (Audit Logging).
 */
class ActivityRepositoryImpl(
    private val dataSource: ActivityFirestoreDataSource,
    private val attendanceFirestoreDataSource: AttendanceFirestoreDataSource,
    private val activityLogDataSource: ActivityLogDataSource,
    private val authRepository: AuthRepository,
    private val financeRepository: FinanceRepository,
    private val scoutRepository: ScoutRepository,
    private val firestore: FirebaseFirestore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val debtRollbackExecutor: DebtPaymentRollbackExecutor = DebtPaymentRollbackExecutor(
        FirestoreDebtRollbackStore(firestore),
        clock
    )
) : ActivityRepository {

    private val _dateSyncWarnings = MutableStateFlow<String?>(null)
    override val dateSyncWarnings: StateFlow<String?> = _dateSyncWarnings.asStateFlow()

    override fun clearDateSyncWarning() {
        _dateSyncWarnings.value = null
    }

    override fun observeActivities(): Flow<List<Activity>> {
        return dataSource.observeActivities()
    }

    override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> {
        return dataSource.observeUpcomingActivities(limit)
    }

    override suspend fun getUpcomingActivitiesOnce(limit: Int): Result<List<Activity>> {
        return try {
            val algiersZone = com.example.domain.common.AppTimeZone.ZONE_ID
            val startOfTodayMillis = LocalDate.now(algiersZone)
                .atStartOfDay(algiersZone)
                .toInstant()
                .toEpochMilli()
            Result.success(dataSource.getUpcomingActivitiesOnce(startOfTodayMillis, limit))
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getActivityById(id: String): Activity? {
        return dataSource.getActivityById(id)
    }

    override suspend fun addActivity(activity: Activity): Result<String> {
        val currentUser = authRepository.currentUser
        val currentUnitId = activity.unitId ?: authRepository.getCurrentLeader()?.unitId
        val preparedActivity = activity.copy(
            unitId = currentUnitId,
            createdBy = currentUser?.uid ?: "",
            updatedBy = currentUser?.uid ?: ""
        )
        val result = dataSource.addActivity(preparedActivity)
        if (result.isSuccess) {
            val activityId = result.getOrNull() ?: ""
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "add",
                targetType = "activity",
                targetId = activityId,
                targetName = preparedActivity.title,
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun updateActivity(activity: Activity): Result<Unit> {
        val currentUser = authRepository.currentUser
        val oldActivity = dataSource.getActivityById(activity.id) ?: return Result.failure(Exception("النشاط غير موجود"))

        val changes = mutableListOf<String>()

        fun isChanged(oldVal: String?, newVal: String?): Boolean {
            return oldVal?.trim().orEmpty() != newVal?.trim().orEmpty()
        }

        if (isChanged(oldActivity.title, activity.title)) {
            changes.add("العنوان: من '${oldActivity.title}' إلى '${activity.title}'")
        }
        if (isChanged(oldActivity.location, activity.location)) {
            changes.add("المكان: من '${oldActivity.location}' إلى '${activity.location}'")
        }
        val oldObjectives = oldActivity.objectivesList.map { it.trim() }.filter { it.isNotEmpty() }
        val newObjectives = activity.objectivesList.map { it.trim() }.filter { it.isNotEmpty() }
        if (oldObjectives != newObjectives) {
            changes.add("الأهداف تم تعديلها")
        }
        val oldTools = oldActivity.toolsList.map { it.trim() }.filter { it.isNotEmpty() }
        val newTools = activity.toolsList.map { it.trim() }.filter { it.isNotEmpty() }
        if (oldTools != newTools) {
            changes.add("الوسائل تم تعديلها")
        }
        val oldResponsible = oldActivity.responsibleNamesList.map { it.trim() }.filter { it.isNotEmpty() }
        val newResponsible = activity.responsibleNamesList.map { it.trim() }.filter { it.isNotEmpty() }
        if (oldResponsible != newResponsible) {
            changes.add("المسؤول: من '${oldResponsible.joinToString("، ")}' إلى '${newResponsible.joinToString("، ")}'")
        }
        val oldNotes = oldActivity.notesList.map { it.trim() }.filter { it.isNotEmpty() }
        val newNotes = activity.notesList.map { it.trim() }.filter { it.isNotEmpty() }
        if (oldNotes != newNotes) {
            changes.add("الملاحظات تم تعديلها")
        }
        if (isChanged(oldActivity.startTime, activity.startTime)) {
            changes.add("وقت البدء: من '${oldActivity.startTime}' إلى '${activity.startTime}'")
        }
        if (isChanged(oldActivity.endTime, activity.endTime)) {
            changes.add("وقت الانتهاء: من '${oldActivity.endTime}' إلى '${activity.endTime}'")
        }
        if (isChanged(oldActivity.type, activity.type)) {
            changes.add("نوع النشاط: من '${oldActivity.activityType.arabicLabel}' إلى '${activity.activityType.arabicLabel}'")
        }
        if (isChanged(oldActivity.status, activity.status)) {
            changes.add("الحالة: من '${oldActivity.activityStatus.arabicLabel}' إلى '${activity.activityStatus.arabicLabel}'")
        }
        if (isChanged(oldActivity.finalReport, activity.finalReport)) {
            changes.add("التقرير النهائي تم تعديله")
        }

        // Dates, Ints, Booleans, Lists
        if (oldActivity.startDate != activity.startDate) changes.add("تاريخ البدء تم تعديله")
        if (oldActivity.endDate != activity.endDate) changes.add("تاريخ الانتهاء تم تعديله")
        if (oldActivity.collectSubscriptions != activity.collectSubscriptions) {
            changes.add("تحصيل الاشتراكات: من ${oldActivity.collectSubscriptions} إلى ${activity.collectSubscriptions}")
        }
        if (oldActivity.customSubscriptionAmount != activity.customSubscriptionAmount) {
            changes.add("قيمة الاشتراك المخصصة: من ${oldActivity.customSubscriptionAmount ?: 0} إلى ${activity.customSubscriptionAmount ?: 0}")
        }
        val oldTopics = oldActivity.meetingTopics.map { it.trim() }.filter { it.isNotEmpty() }
        val newTopics = activity.meetingTopics.map { it.trim() }.filter { it.isNotEmpty() }
        if (oldTopics != newTopics) changes.add("جدول الأعمال تم تعديله")

        // إذا لم يتم تغيير أي حقل، لا يتم حفظ أي شيء في Firestore ولا يسجل أي عملية في سجل الأنشطة
        if (changes.isEmpty()) {
            return Result.success(Unit)
        }

        val currentUnitId = activity.unitId ?: oldActivity.unitId ?: authRepository.getCurrentLeader()?.unitId
        val preparedActivity = activity.copy(
            unitId = currentUnitId,
            hasAttendanceRecorded = oldActivity.hasAttendanceRecorded,
            updatedBy = currentUser?.uid ?: ""
        )
        val result = dataSource.updateActivity(preparedActivity)
        if (result.isSuccess) {
            if (oldActivity.startDate != activity.startDate && activity.startDate > 0L) {
                try {
                    val attendanceSnapshot = firestore.collection(ActivityFirestoreDataSource.COLLECTION_ACTIVITIES)
                        .document(activity.id)
                        .collection(AttendanceFirestoreDataSource.SUBCOLLECTION_ATTENDANCE)
                        .get(Source.SERVER)
                        .await()
                    if (!attendanceSnapshot.isEmpty) {
                        val now = System.currentTimeMillis()
                        attendanceSnapshot.documents.chunked(500).forEach { chunk ->
                            val batch = firestore.batch()
                            chunk.forEach { doc ->
                                batch.update(
                                    doc.reference,
                                    mapOf(
                                        "activityDate" to activity.startDate,
                                        "updatedAt" to now
                                    )
                                )
                            }
                            batch.commit().await()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ActivityRepository", "تعذر مزامنة تواريخ الحضور للنشاط ${activity.id}", e)
                    _dateSyncWarnings.value =
                        "تم حفظ تعديل النشاط، لكن تعذر مزامنة تواريخ سجلات الحضور مع التاريخ الجديد. يمكن للقائد الرئيسي إصلاحها من الإعدادات عبر «إصلاح حالة الحضور للأنشطة»."
                }
            }

            val detailsText = changes.joinToString(" | ")
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "update",
                targetType = "activity",
                targetId = activity.id,
                targetName = activity.title,
                details = detailsText,
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun markAsDone(id: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val existing = dataSource.getActivityById(id)
        val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId
        val result = dataSource.updateStatus(
            id = id,
            newStatus = ActivityStatus.DONE.key,
            updatedBy = currentUser?.uid ?: ""
        )
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "mark_done",
                targetType = "activity",
                targetId = id,
                targetName = existing?.title ?: "نشاط",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun markAsDoneWithReport(id: String, report: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val existing = dataSource.getActivityById(id)
        val title = existing?.title ?: "نشاط"
        val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId

        val result = dataSource.markAsDoneWithReport(
            id = id,
            report = report,
            updatedBy = currentUser?.uid ?: ""
        )
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "mark_done",
                targetType = "activity",
                targetId = id,
                targetName = title,
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun updateReport(id: String, report: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val existing = dataSource.getActivityById(id)
        val title = existing?.title ?: "نشاط"
        val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId

        val result = dataSource.updateReport(
            id = id,
            report = report,
            updatedBy = currentUser?.uid ?: ""
        )
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "update_report",
                targetType = "activity",
                targetId = id,
                targetName = title,
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun cancelActivity(id: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val existing = dataSource.getActivityById(id)
        val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId
        val result = dataSource.updateStatus(
            id = id,
            newStatus = ActivityStatus.CANCELLED.key,
            updatedBy = currentUser?.uid ?: ""
        )
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "cancel",
                targetType = "activity",
                targetId = id,
                targetName = existing?.title ?: "نشاط",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun deleteActivity(id: String): Result<Unit> =
        deleteActivity(id, DeleteActivityOptions())

    override suspend fun deleteActivity(id: String, options: DeleteActivityOptions): Result<Unit> {
        if (authRepository.getCurrentLeader()?.isMainLeader != true) {
            return Result.failure(UserFacingException("حذف النشاط متاح للقائد الرئيسي فقط"))
        }
        val currentUser = authRepository.currentUser
        val existing = dataSource.getActivityById(id)
        val title = existing?.title ?: "نشاط"
        val currentUnitId = existing?.unitId ?: authRepository.getCurrentLeader()?.unitId

        var cascadedAttendanceCount = 0
        var cascadedSubscriptionsCount = 0
        var cascadedTransactionsCount = 0
        var legacyPaymentsCount = 0
        var rollbackMismatchTotal = 0

        try {
            // 1) Pre-flight read of linked financial records BEFORE any rollback or deletion
            val subsSnapshot = firestore.collection("finance_subscriptions")
                .whereEqualTo("activityId", id)
                .get()
                .await()

            val txByRelatedActivityId = firestore.collection("finance_transactions")
                .whereEqualTo("relatedActivityId", id)
                .get()
                .await()
            val txByActivityId = firestore.collection("finance_transactions")
                .whereEqualTo("activityId", id)
                .get()
                .await()
            val txByTargetId = firestore.collection("finance_transactions")
                .whereEqualTo("targetId", id)
                .get()
                .await()
            val allTxDocs = (txByRelatedActivityId.documents + txByActivityId.documents + txByTargetId.documents)
                .distinctBy { it.id }

            val hasSubPayments = subsSnapshot.documents.any { doc ->
                val paid = (doc.get("paidAmount") as? Number)?.toInt()
                    ?: doc.getLong("paidAmount")?.toInt()
                    ?: 0
                paid > 0
            }
            val hasTxMoney = allTxDocs.any { doc ->
                if (doc.getBoolean("isRolledBack") == true) return@any false
                val amount = (doc.get("amount") as? Number)?.toInt()
                    ?: doc.getLong("amount")?.toInt()
                    ?: 0
                amount > 0
            }
            val hasMoneyRecorded = hasSubPayments || hasTxMoney

            var legacyTotalAmount = 0
            for (doc in txByRelatedActivityId.documents) {
                if (doc.getBoolean("isRolledBack") == true) continue
                val txType = FinanceTransactionType.fromKey(doc.getString("type"))
                val scoutId = doc.getString("scoutId")?.takeIf { it.isNotBlank() }
                val amount = (doc.get("amount") as? Number)?.toInt()
                    ?: doc.getLong("amount")?.toInt()
                    ?: 0
                if (txType == FinanceTransactionType.DEBT_PAYMENT && scoutId != null && amount > 0) {
                    val breakdown = parseAllocationBreakdown(doc.get("allocationBreakdown"))
                    if (breakdown.isEmpty()) {
                        legacyPaymentsCount++
                        legacyTotalAmount += amount
                    }
                }
            }

            val subActivityDate = subsSnapshot.documents
                .mapNotNull { doc ->
                    ((doc.get("activityDate") as? Number)?.toLong() ?: doc.getLong("activityDate"))
                        ?.takeIf { it > 0L }
                }
                .minOrNull() ?: 0L
            val effectiveStartDate = (existing?.startDate ?: 0L).takeIf { it > 0L } ?: subActivityDate

            if (hasMoneyRecorded && effectiveStartDate > 0L) {
                authRepository.verifyDeviceClock().getOrElse { return Result.failure(it) }
            }

            val nowMillis = clock()
            when (
                val decision = ActivityDeletionGuard.decide(
                    activityStartDateMillis = effectiveStartDate,
                    nowMillis = nowMillis,
                    hasMoneyRecorded = hasMoneyRecorded,
                    isLegacyActivity = existing?.isLegacy() == true,
                    legacyPaymentsCount = legacyPaymentsCount,
                    legacyTotalAmount = legacyTotalAmount,
                    allowLegacyOverride = options.allowLegacyOverride
                )
            ) {
                ActivityDeletionGuard.Decision.Allowed -> Unit
                ActivityDeletionGuard.Decision.Locked -> {
                    return Result.failure(
                        UserFacingException("لا يمكن حذف نشاط مضى عليه أكثر من أسبوع بعد تسجيل معاملات مالية.")
                    )
                }
                is ActivityDeletionGuard.Decision.LegacyRequiresOverride -> {
                    return Result.failure(
                        LegacyDebtPaymentsException(
                            legacyCount = decision.legacyPaymentsCount,
                            legacyTotalAmount = decision.legacyTotalAmount
                        )
                    )
                }
            }

            /**
             * Rollback ordering & partial-failure safety:
             * - ADVANCE_PAYMENT rollback and DEBT_PAYMENT rollback are performed in separate transactions.
             * - If DEBT_PAYMENT rollback fails after ADVANCE_PAYMENT succeeded, the activity remains
             *   undeleted with partially rolled-back payments.
             * - This is SAFE because both operations are idempotent via `isRolledBack`: re-running
             *   deleteActivity will skip already-rolled-back transactions (returning
             *   AlreadyRolledBackOrMissing) and only retry the failed one.
             * - The user sees a clear error message on the failed transaction.
             * - Merging them into a single transaction would be complex and risky; deferred to v1.4.0
             *   if ever needed.
             */
            // 2) Rollback advance credits & DEBT_PAYMENT allocations linked via relatedActivityId BEFORE deletions,
            // marking isRolledBack = true atomically in the same transaction so retries never double-rollback.
            val debtPaymentTxIds = mutableListOf<String>()
            for (doc in txByRelatedActivityId.documents) {
                if (doc.getBoolean("isRolledBack") == true) continue
                val txType = FinanceTransactionType.fromKey(doc.getString("type"))
                val scoutId = doc.getString("scoutId")?.takeIf { it.isNotBlank() }
                val amount = (doc.get("amount") as? Number)?.toInt()
                    ?: doc.getLong("amount")?.toInt()
                    ?: 0
                if (scoutId == null || amount <= 0) continue

                when (txType) {
                    FinanceTransactionType.ADVANCE_PAYMENT -> {
                        firestore.runTransaction { tx ->
                            val freshSnap = tx.get(doc.reference)
                            if (!freshSnap.exists() || freshSnap.getBoolean("isRolledBack") == true) {
                                return@runTransaction null
                            }
                            val freshType = FinanceTransactionType.fromKey(freshSnap.getString("type"))
                            val freshScoutId = freshSnap.getString("scoutId")?.takeIf { it.isNotBlank() }
                            val freshAmount = (freshSnap.get("amount") as? Number)?.toInt()
                                ?: freshSnap.getLong("amount")?.toInt()
                                ?: 0
                            if (freshType == FinanceTransactionType.ADVANCE_PAYMENT && freshScoutId != null && freshAmount > 0) {
                                val scoutRef = firestore.collection("scouts").document(freshScoutId)
                                val scoutSnap = tx.get(scoutRef)
                                if (!scoutSnap.exists()) {
                                    throw IllegalStateException("الشبل غير موجود")
                                }
                                val currentBalance = (scoutSnap.get("creditBalance") as? Number)?.toInt()
                                    ?: scoutSnap.getLong("creditBalance")?.toInt()
                                    ?: 0
                                val newBalance = (currentBalance - freshAmount).coerceAtLeast(0)
                                if (newBalance != currentBalance) {
                                    val scoutUpdates = mutableMapOf<String, Any>(
                                        "creditBalance" to newBalance,
                                        "updatedAt" to clock()
                                    )
                                    val uid = currentUser?.uid.orEmpty()
                                    if (uid.isNotBlank()) {
                                        scoutUpdates["updatedBy"] = uid
                                    }
                                    tx.update(scoutRef, scoutUpdates)
                                }
                                tx.update(doc.reference, "isRolledBack", true)
                            }
                            null
                        }.await()
                    }
                    FinanceTransactionType.DEBT_PAYMENT -> debtPaymentTxIds.add(doc.id)
                    else -> Unit
                }
            }

            if (debtPaymentTxIds.isNotEmpty()) {
                val rollbackResult = debtRollbackExecutor.execute(
                    txIds = debtPaymentTxIds,
                    excludeActivityId = id,
                    allowLegacyOverride = options.allowLegacyOverride,
                    actor = RollbackActor(
                        uid = currentUser?.uid.orEmpty(),
                        displayName = currentUser?.displayName ?: "قائد كشفي",
                        unitId = currentUnitId
                    )
                )
                if (rollbackResult.isFailure) {
                    val err = rollbackResult.exceptionOrNull()
                    if (err is CancellationException) throw err
                    if (err is UserFacingException) return Result.failure(err)
                    return Result.failure(
                        Exception("فشل التراجع عن العمليات المالية. لم يتم حذف النشاط لحماية البيانات.", err)
                    )
                }
                val outcome = rollbackResult.getOrThrow()
                rollbackMismatchTotal = outcome.mismatches.sumOf { (it.requestedAmount - it.appliedAmount).coerceAtLeast(0) }
                if (outcome.mismatches.isNotEmpty()) {
                    Log.w(
                        "ActivityRepository",
                        "Rollback mismatches while deleting activity $id: count=${outcome.mismatches.size}, total=$rollbackMismatchTotal, mismatches=${outcome.mismatches}"
                    )
                    try {
                        activityLogDataSource.logActivity(
                            userId = currentUser?.uid.orEmpty(),
                            userName = currentUser?.displayName ?: "قائد كشفي",
                            action = "update",
                            targetType = "finance_subscription",
                            targetId = id,
                            targetName = "فروق في التراجع عن تسديد الديون",
                            details = "تعذر استرجاع $rollbackMismatchTotal دج عبر ${outcome.mismatches.size} اشتراك(ات) أثناء حذف النشاط $title",
                            meta = mapOf(
                                "activityId" to id,
                                "mismatchCount" to outcome.mismatches.size,
                                "rollbackMismatchTotal" to rollbackMismatchTotal
                            ),
                            unitId = currentUnitId
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("ActivityRepository", "Error logging rollback mismatches for $id: ${e.message}", e)
                    }
                }
            }

            // 3) Delete financial records first (subscriptions, then transactions) so interruptions never leave
            // orphaned active financial entries, while keeping the activity document until the end for safe retries.
            cascadedSubscriptionsCount = subsSnapshot.size()
            if (cascadedSubscriptionsCount > 0) {
                subsSnapshot.documents.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.delete(doc.reference)
                    }
                    batch.commit().await()
                }
            }

            // 4) Delete finance_transactions for this activity (activityId == id OR targetId == id OR relatedActivityId == id)
            cascadedTransactionsCount = allTxDocs.size
            if (cascadedTransactionsCount > 0) {
                allTxDocs.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.delete(doc.reference)
                    }
                    batch.commit().await()
                }
            }

            // 5) Delete attendance subcollection
            val attendanceCollection = firestore.collection("activities")
                .document(id)
                .collection("attendance")
            val attendanceSnapshot = attendanceCollection.get().await()
            cascadedAttendanceCount = attendanceSnapshot.size()
            if (cascadedAttendanceCount > 0) {
                attendanceSnapshot.documents.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.delete(doc.reference)
                    }
                    batch.commit().await()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UserFacingException) {
            return Result.failure(e)
        } catch (e: Exception) {
            return Result.failure(
                Exception("فشل التراجع عن العمليات المالية. لم يتم حذف النشاط لحماية البيانات.", e)
            )
        }

        // 6) Delete activity document last so any earlier interruption can be safely retried
        val result = dataSource.deleteActivity(id)
        if (!result.isSuccess) {
            return result
        }

        val logMeta = linkedMapOf<String, Any>(
            "cascadedAttendanceCount" to cascadedAttendanceCount,
            "cascadedSubscriptionsCount" to cascadedSubscriptionsCount,
            "cascadedTransactionsCount" to cascadedTransactionsCount
        )
        if (options.allowLegacyOverride) {
            logMeta["legacyOverride"] = true
            logMeta["legacyPaymentsCount"] = legacyPaymentsCount
        }
        if (rollbackMismatchTotal > 0) {
            logMeta["rollbackMismatchTotal"] = rollbackMismatchTotal
        }

        activityLogDataSource.logActivity(
            userId = currentUser?.uid ?: "",
            userName = currentUser?.displayName ?: "قائد كشفي",
            action = "delete",
            targetType = "activity",
            targetId = id,
            targetName = title,
            unitId = currentUnitId,
            meta = logMeta
        )

        return Result.success(Unit)
    }

    private fun parseAllocationBreakdown(raw: Any?): Map<String, Int> {
        val rawMap = raw as? Map<*, *> ?: return emptyMap()
        val parsed = linkedMapOf<String, Int>()
        for ((k, v) in rawMap) {
            val key = (k as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val amount = (v as? Number)?.toInt() ?: (v as? String)?.trim()?.toIntOrNull() ?: continue
            if (amount > 0) {
                parsed[key] = (parsed[key] ?: 0) + amount
            }
        }
        return parsed
    }

    override suspend fun updateSubscriptionOverride(activityId: String, override: Map<String, Int>?): Result<Unit> {
        val currentUser = authRepository.currentUser
        val result = dataSource.updateSubscriptionOverride(activityId, override)
        if (result.isSuccess) {
            val existing = dataSource.getActivityById(activityId)
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "update_subscription_override",
                targetType = "activity",
                targetId = activityId,
                targetName = existing?.title ?: "نشاط"
            )
        }
        return result
    }

    override suspend fun recalculateAllAttendanceFlags(): Result<MaintenanceReport> {
        return try {
            val activities = dataSource.getAllActivities(fromServer = true)
            var flagsFixed = 0
            var attendanceDatesFixed = 0

            // الخطوة 1: فحص وتصحيح علم وجود الحضور (hasAttendanceRecorded) من الخادم
            for (activity in activities) {
                val hasAttendance = attendanceFirestoreDataSource.hasAnyAttendanceForActivity(activity.id)
                when (val decision = AttendanceMaintenancePolicy.decideAttendanceFlagUpdate(
                    currentFlag = activity.hasAttendanceRecorded,
                    hasAttendanceOnServer = hasAttendance
                )) {
                    is AttendanceFlagDecision.Update -> {
                        val updateResult = dataSource.updateHasAttendanceRecorded(
                            activityId = activity.id,
                            hasRecorded = decision.hasAttendanceRecorded,
                            awaitServer = true
                        )
                        if (updateResult.isFailure) {
                            throw updateResult.exceptionOrNull()
                                ?: IllegalStateException("فشل تحديث حالة الحضور للنشاط ${activity.title}")
                        }
                        flagsFixed++
                    }
                    AttendanceFlagDecision.NoChange,
                    AttendanceFlagDecision.UnknownSkip -> Unit
                }
            }

            // الخطوة 2: مزامنة وإصلاح حقل activityDate المفقود أو غير المتطابق في سجلات الحضور
            val now = System.currentTimeMillis()
            for (activity in activities) {
                if (activity.startDate <= 0L) continue
                val attendanceDocs = attendanceFirestoreDataSource
                    .getAttendanceDocumentsForActivityFromServer(activity.id)
                val docsToUpdate = attendanceDocs.filter { doc ->
                    val currentActivityDate = (doc.get("activityDate") as? Number)?.toLong()
                    AttendanceMaintenancePolicy.shouldUpdateAttendanceActivityDate(
                        currentActivityDate = currentActivityDate,
                        activityStartDate = activity.startDate
                    )
                }
                if (docsToUpdate.isNotEmpty()) {
                    attendanceDatesFixed += attendanceFirestoreDataSource.updateAttendanceActivityDateBatch(
                        documents = docsToUpdate,
                        newActivityDate = activity.startDate,
                        updatedAt = now
                    )
                }
            }

            Result.success(
                MaintenanceReport(
                    activitiesChecked = activities.size,
                    flagsFixed = flagsFixed,
                    attendanceDatesFixed = attendanceDatesFixed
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
}
