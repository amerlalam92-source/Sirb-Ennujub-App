package com.example.support

import com.example.data.finance.DebtRollbackStore
import com.example.data.finance.DebtRollbackTransaction
import com.example.data.finance.RollbackTxDoc
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.finance.SubscriptionPaidDelta

/**
 * Pure JVM in-memory [DebtRollbackStore] that enforces Firestore's read-before-write transaction rule
 * and commits subscription deltas + transaction rollbacks atomically (all-or-nothing on exception).
 */
class InMemoryDebtRollbackStore(
    initialTransactions: List<RollbackTxDoc> = emptyList(),
    initialSubscriptions: List<FinanceSubscription> = emptyList()
) : DebtRollbackStore {

    val transactions = linkedMapOf<String, RollbackTxDoc>().apply {
        initialTransactions.forEach { put(it.txId, it) }
    }

    val subscriptions = linkedMapOf<String, FinanceSubscription>().apply {
        initialSubscriptions.forEach { sub ->
            val docId = sub.id.ifBlank { "${sub.activityId}_${sub.scoutId}" }
            put(docId, sub.copy(id = docId))
        }
    }

    var transactionAttempts: Int = 0
        private set

    var lastTransactionWriteCount: Int = 0
        private set

    var failAfterWriteIndex: Int? = null
    var failBeforeCommit: Throwable? = null

    override suspend fun peekTransactions(txIds: List<String>): List<RollbackTxDoc> {
        return txIds.distinct().mapNotNull { transactions[it] }
    }

    override suspend fun findScoutSubscriptionIds(scoutId: String): List<String> {
        return subscriptions.values
            .filter { it.scoutId == scoutId }
            .sortedBy { it.activityDate }
            .map { it.id }
    }

    override suspend fun <T> runTransaction(block: (DebtRollbackTransaction) -> T): T {
        transactionAttempts++
        val workingTxs = LinkedHashMap(transactions)
        val workingSubs = LinkedHashMap(subscriptions)
        var hasWritten = false
        var writesInTx = 0

        val adapter = object : DebtRollbackTransaction {
            override fun getTransaction(txId: String): RollbackTxDoc? {
                check(!hasWritten) { "Firestore rule violation: read getTransaction($txId) after write" }
                return workingTxs[txId]
            }

            override fun getSubscription(docId: String): FinanceSubscription? {
                check(!hasWritten) { "Firestore rule violation: read getSubscription($docId) after write" }
                return workingSubs[docId]
            }

            override fun applySubscriptionDelta(docId: String, delta: SubscriptionPaidDelta) {
                hasWritten = true
                writesInTx++
                failAfterWriteIndex?.let { failAt ->
                    if (writesInTx == failAt) {
                        throw IllegalStateException("Injected write failure at write #$writesInTx")
                    }
                }
                val existing = workingSubs[docId]
                    ?: throw NoSuchElementException("Subscription $docId does not exist")
                val newPaid = (existing.paidAmount + delta.paidDelta).coerceAtLeast(0)
                val newDebt = (existing.requiredAmount - newPaid).coerceAtLeast(0)
                workingSubs[docId] = existing.copy(
                    paidAmount = newPaid,
                    debtAmount = newDebt,
                    updatedAt = delta.updatedAt,
                    unitId = existing.unitId ?: delta.unitId,
                    recordedBy = existing.recordedBy.ifBlank { delta.recordedBy.orEmpty() },
                    recordedByName = existing.recordedByName.ifBlank { delta.recordedByName.orEmpty() }
                )
            }

            override fun markTransactionRolledBack(txId: String, updatedAt: Long) {
                hasWritten = true
                writesInTx++
                failAfterWriteIndex?.let { failAt ->
                    if (writesInTx == failAt) {
                        throw IllegalStateException("Injected write failure at write #$writesInTx")
                    }
                }
                val existing = workingTxs[txId]
                    ?: throw NoSuchElementException("Transaction $txId does not exist")
                if (existing.isRolledBack) {
                    throw IllegalStateException("Cannot un-roll or double-mark transaction $txId")
                }
                workingTxs[txId] = existing.copy(isRolledBack = true)
            }
        }

        val result = block(adapter)
        failBeforeCommit?.let { throw it }

        lastTransactionWriteCount = writesInTx
        transactions.clear()
        transactions.putAll(workingTxs)
        subscriptions.clear()
        subscriptions.putAll(workingSubs)
        return result
    }

    companion object {
        fun debtTx(
            txId: String,
            scoutId: String = "s1",
            amount: Int,
            breakdown: Map<String, Int> = emptyMap(),
            isRolledBack: Boolean = false
        ): RollbackTxDoc = RollbackTxDoc(
            txId = txId,
            scoutId = scoutId,
            type = FinanceTransactionType.DEBT_PAYMENT,
            amount = amount,
            isRolledBack = isRolledBack,
            allocationBreakdown = breakdown,
            relatedActivityId = "deleted_act"
        )
    }
}
