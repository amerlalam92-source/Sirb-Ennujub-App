package com.example.data.finance

import com.example.domain.activity.LegacyDebtPaymentsException
import com.example.domain.common.UserFacingException
import com.example.domain.finance.DebtAllocationCalculator
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.finance.RollbackMismatch
import com.example.domain.finance.SubscriptionPaidDelta
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * Snapshot of a financial transaction participating in an atomic debt-payment rollback.
 */
data class RollbackTxDoc(
    val txId: String,
    val scoutId: String,
    val type: FinanceTransactionType,
    val amount: Int,
    val isRolledBack: Boolean,
    val allocationBreakdown: Map<String, Int>,
    val relatedActivityId: String? = null
)

/**
 * Read-all-before-write transaction abstraction for rolling back DEBT_PAYMENT transactions atomically.
 */
interface DebtRollbackTransaction {
    fun getTransaction(txId: String): RollbackTxDoc?
    fun getSubscription(docId: String): FinanceSubscription?
    fun applySubscriptionDelta(docId: String, delta: SubscriptionPaidDelta)
    fun markTransactionRolledBack(txId: String, updatedAt: Long)
}

/**
 * Store seam backing [DebtPaymentRollbackExecutor] for pure JVM testing and Firestore production execution.
 */
interface DebtRollbackStore {
    suspend fun peekTransactions(txIds: List<String>): List<RollbackTxDoc>
    suspend fun findScoutSubscriptionIds(scoutId: String): List<String>
    suspend fun <T> runTransaction(block: (DebtRollbackTransaction) -> T): T
}

data class RollbackActor(
    val uid: String = "",
    val displayName: String = "قائد كشفي",
    val unitId: String? = null
)

data class RollbackOutcome(
    val appliedTotal: Int = 0,
    val updatedCount: Int = 0,
    val mismatches: List<RollbackMismatch> = emptyList(),
    val legacyRolledBackCount: Int = 0
)

/**
 * Production Firestore implementation of [DebtRollbackStore].
 */
class FirestoreDebtRollbackStore(
    private val firestore: FirebaseFirestore,
    private val dataSource: FinanceFirestoreDataSource = FinanceFirestoreDataSource(firestore)
) : DebtRollbackStore {

    private val txCollection
        get() = firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)

    private val subCollection
        get() = firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)

    override suspend fun peekTransactions(txIds: List<String>): List<RollbackTxDoc> {
        if (txIds.isEmpty()) return emptyList()
        return txIds.distinct().mapNotNull { txId ->
            if (txId.isBlank()) return@mapNotNull null
            val snap = txCollection.document(txId).get().await()
            if (!snap.exists()) null else mapSnapshotToRollbackTxDoc(snap, dataSource)
        }
    }

    override suspend fun findScoutSubscriptionIds(scoutId: String): List<String> {
        if (scoutId.isBlank()) return emptyList()
        val snap = subCollection.whereEqualTo("scoutId", scoutId).get().await()
        return snap.documents.map { it.id }
    }

    override suspend fun <T> runTransaction(block: (DebtRollbackTransaction) -> T): T {
        return firestore.runTransaction { tx ->
            val adapter = object : DebtRollbackTransaction {
                override fun getTransaction(txId: String): RollbackTxDoc? {
                    val snap = tx.get(txCollection.document(txId))
                    return if (snap.exists()) mapSnapshotToRollbackTxDoc(snap, dataSource) else null
                }

                override fun getSubscription(docId: String): FinanceSubscription? {
                    val snap = tx.get(subCollection.document(docId))
                    return if (snap.exists()) dataSource.mapDocumentToSubscription(snap) else null
                }

                override fun applySubscriptionDelta(docId: String, delta: SubscriptionPaidDelta) {
                    tx.update(
                        subCollection.document(docId),
                        FinanceFirestoreDataSource.buildSubscriptionPaidDeltaUpdateMap(delta)
                    )
                }

                override fun markTransactionRolledBack(txId: String, updatedAt: Long) {
                    tx.update(
                        txCollection.document(txId),
                        mapOf(
                            "isRolledBack" to true,
                            "updatedAt" to updatedAt
                        )
                    )
                }
            }
            block(adapter)
        }.await()
    }

    private fun mapSnapshotToRollbackTxDoc(
        snap: com.google.firebase.firestore.DocumentSnapshot,
        dataSource: FinanceFirestoreDataSource
    ): RollbackTxDoc {
        val rawAmount = (snap.get("amount") as? Number)?.toInt()
            ?: snap.getLong("amount")?.toInt()
            ?: 0
        return RollbackTxDoc(
            txId = snap.id,
            scoutId = snap.getString("scoutId").orEmpty().trim(),
            type = FinanceTransactionType.fromKey(snap.getString("type")),
            amount = rawAmount,
            isRolledBack = snap.getBoolean("isRolledBack") == true,
            allocationBreakdown = dataSource.parseAllocationBreakdown(snap.get("allocationBreakdown")),
            relatedActivityId = snap.getString("relatedActivityId")
        )
    }
}

/**
 * Executes all DEBT_PAYMENT rollbacks for an activity deletion inside ONE atomic transaction:
 * all transaction and subscription documents are read first, allocations and mismatches are
 * computed in memory (and guarded against the 499-write transaction limit), and then all
 * subscription `paidAmount` increments + `isRolledBack = true` updates commit together.
 *
 * **Invariant:** Never split subscription updates and `isRolledBack = true` across separate
 * transactions; doing so risks double-rollback on retry or partial failure.
 */
class DebtPaymentRollbackExecutor(
    private val store: DebtRollbackStore,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        const val MAX_TRANSACTION_WRITES = 499
    }

    suspend fun execute(
        txIds: List<String>,
        excludeActivityId: String?,
        allowLegacyOverride: Boolean,
        actor: RollbackActor
    ): Result<RollbackOutcome> {
        val distinctTxIds = txIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctTxIds.isEmpty()) {
            return Result.success(RollbackOutcome())
        }

        return try {
            // Pre-fetch candidate scout subscription IDs only when legacy override might need greedy fallback.
            val legacySubIdsByScout = if (allowLegacyOverride) {
                val peeked = store.peekTransactions(distinctTxIds)
                val legacyScoutIds = peeked
                    .filter {
                        !it.isRolledBack &&
                            it.type == FinanceTransactionType.DEBT_PAYMENT &&
                            it.scoutId.isNotBlank() &&
                            it.amount > 0 &&
                            it.allocationBreakdown.isEmpty()
                    }
                    .map { it.scoutId }
                    .distinct()
                legacyScoutIds.associateWith { scoutId -> store.findScoutSubscriptionIds(scoutId) }
            } else {
                emptyMap()
            }

            val now = clock()
            val outcome = store.runTransaction { tx ->
                // 1) Read all transaction documents inside the transaction
                val freshTxs = distinctTxIds.mapNotNull { txId -> tx.getTransaction(txId) }
                val activeDebtTxs = freshTxs.filter { doc ->
                    !doc.isRolledBack &&
                        doc.type == FinanceTransactionType.DEBT_PAYMENT &&
                        doc.scoutId.isNotBlank() &&
                        doc.amount > 0
                }
                if (activeDebtTxs.isEmpty()) {
                    return@runTransaction RollbackOutcome()
                }

                // 2) Reject legacy DEBT_PAYMENTs before reading/writing any subscriptions if override is false
                val legacyTxs = activeDebtTxs.filter { it.allocationBreakdown.isEmpty() }
                if (legacyTxs.isNotEmpty() && !allowLegacyOverride) {
                    throw LegacyDebtPaymentsException(
                        legacyCount = legacyTxs.size,
                        legacyTotalAmount = legacyTxs.sumOf { it.amount }
                    )
                }

                // 3) Collect and read all target subscription documents BEFORE any write
                val targetSubDocIds = linkedSetOf<String>()
                for (txDoc in activeDebtTxs) {
                    if (txDoc.allocationBreakdown.isNotEmpty()) {
                        for ((actId, amount) in txDoc.allocationBreakdown) {
                            if (actId.isNotBlank() && amount > 0 && actId != excludeActivityId) {
                                targetSubDocIds.add("${actId}_${txDoc.scoutId}")
                            }
                        }
                    } else {
                        legacySubIdsByScout[txDoc.scoutId].orEmpty().forEach { subDocId ->
                            if (subDocId.isNotBlank()) {
                                targetSubDocIds.add(subDocId)
                            }
                        }
                    }
                }

                val workingSubs = linkedMapOf<String, FinanceSubscription>()
                for (subDocId in targetSubDocIds) {
                    val sub = tx.getSubscription(subDocId)
                    if (sub != null) {
                        val effectiveDocId = sub.id.ifBlank { subDocId }
                        workingSubs[effectiveDocId] = sub.copy(id = effectiveDocId)
                    }
                }

                // 4) Plan deltas purely in memory, threading sequential allocations across workingSubs
                val accumulatedDeltas = linkedMapOf<String, Int>()
                val subsMissingUnitId = mutableSetOf<String>()
                val allMismatches = mutableListOf<RollbackMismatch>()
                var appliedTotal = 0
                var legacyRolledBackCount = 0

                for (txDoc in activeDebtTxs) {
                    val scoutSubs = workingSubs.values
                        .filter { it.scoutId == txDoc.scoutId }
                        .sortedBy { it.activityDate }

                    val allocation = if (txDoc.allocationBreakdown.isNotEmpty()) {
                        DebtAllocationCalculator.allocateExactRollback(
                            subscriptions = scoutSubs,
                            allocationBreakdown = txDoc.allocationBreakdown,
                            excludeActivityId = excludeActivityId,
                            now = now
                        )
                    } else {
                        legacyRolledBackCount++
                        DebtAllocationCalculator.allocateRollback(
                            subscriptions = scoutSubs,
                            amountToRollback = txDoc.amount,
                            excludeActivityId = excludeActivityId,
                            now = now
                        )
                    }

                    appliedTotal += allocation.totalApplied
                    allMismatches.addAll(allocation.mismatches)

                    for (updatedSub in allocation.updatedSubscriptions) {
                        val docId = updatedSub.id.ifBlank { "${updatedSub.activityId}_${updatedSub.scoutId}" }
                        val previous = workingSubs[docId] ?: continue
                        val stepDelta = updatedSub.paidAmount - previous.paidAmount
                        if (stepDelta != 0) {
                            if (previous.unitId.isNullOrBlank() && !actor.unitId.isNullOrBlank()) {
                                subsMissingUnitId.add(docId)
                            }
                            accumulatedDeltas[docId] = (accumulatedDeltas[docId] ?: 0) + stepDelta
                            workingSubs[docId] = updatedSub.copy(
                                unitId = updatedSub.unitId ?: actor.unitId,
                                recordedBy = updatedSub.recordedBy.ifBlank { actor.uid },
                                recordedByName = updatedSub.recordedByName.ifBlank { actor.displayName }
                            )
                        }
                    }
                }

                // Filter out any no-op accumulated deltas
                val nonZeroDeltas = accumulatedDeltas.filterValues { it != 0 }
                val totalWrites = nonZeroDeltas.size + activeDebtTxs.size
                if (totalWrites > MAX_TRANSACTION_WRITES) {
                    throw UserFacingException(
                        "عدد التحديثات المالية ($totalWrites) يتجاوز الحد الأقصى للمعاملة الواحدة ($MAX_TRANSACTION_WRITES). يرجى التواصل مع الدعم للمعالجة على دفعات."
                    )
                }

                // 5) Perform ALL writes only after all reads & validation have succeeded
                for ((docId, netDelta) in nonZeroDeltas) {
                    tx.applySubscriptionDelta(
                        docId = docId,
                        delta = SubscriptionPaidDelta(
                            docId = docId,
                            paidDelta = netDelta,
                            updatedAt = now,
                            recordedAt = null,
                            unitId = if (docId in subsMissingUnitId) actor.unitId else null,
                            recordedBy = null,
                            recordedByName = null
                        )
                    )
                }

                for (txDoc in activeDebtTxs) {
                    tx.markTransactionRolledBack(txDoc.txId, now)
                }

                RollbackOutcome(
                    appliedTotal = appliedTotal,
                    updatedCount = nonZeroDeltas.size,
                    mismatches = allMismatches,
                    legacyRolledBackCount = legacyRolledBackCount
                )
            }

            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UserFacingException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(
                Exception("فشل التراجع عن العمليات المالية. لم يتم حذف النشاط لحماية البيانات.", e)
            )
        }
    }
}
