package com.example

import com.example.data.finance.DebtPaymentRollbackExecutor
import com.example.data.finance.RollbackActor
import com.example.domain.activity.LegacyDebtPaymentsException
import com.example.domain.common.UserFacingException
import com.example.domain.finance.DebtAllocationCalculator
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.RollbackMismatch
import com.example.support.InMemoryDebtRollbackStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DebtPaymentRollbackExecutorTest {

    private val fixedClock = { 1_760_000_000_000L }
    private val actor = RollbackActor(uid = "leader_1", displayName = "القائد أحمد", unitId = "u1")

    @Test
    fun `allocateExactRollback records missing, zero-paid, and paid-less mismatches while skipping excluded activity`() {
        val subs = listOf(
            sub(activityId = "a1", scoutId = "s1", required = 100, paid = 0),
            sub(activityId = "a2", scoutId = "s1", required = 100, paid = 15),
            sub(activityId = "a3", scoutId = "s1", required = 100, paid = 40),
            sub(activityId = "a_excluded", scoutId = "s1", required = 100, paid = 50)
        )
        val breakdown = mapOf(
            "a1" to 30,
            "a2" to 25,
            "a3" to 40,
            "a_missing" to 20,
            "a_excluded" to 50
        )

        val result = DebtAllocationCalculator.allocateExactRollback(
            subscriptions = subs,
            allocationBreakdown = breakdown,
            excludeActivityId = "a_excluded",
            now = 999L
        )

        assertEquals(55, result.totalApplied) // 15 from a2 + 40 from a3
        assertEquals(60, result.unallocatedAmount) // 30 (a1) + 10 (a2 remainder) + 20 (a_missing)
        assertEquals(
            listOf(
                RollbackMismatch("a1", requestedAmount = 30, appliedAmount = 0, reason = RollbackMismatch.Reason.NOTHING_PAID),
                RollbackMismatch("a2", requestedAmount = 25, appliedAmount = 15, reason = RollbackMismatch.Reason.PAID_LESS_THAN_REQUESTED),
                RollbackMismatch("a_missing", requestedAmount = 20, appliedAmount = 0, reason = RollbackMismatch.Reason.SUBSCRIPTION_MISSING)
            ),
            result.mismatches
        )
        assertEquals(0, result.updatedSubscriptions.first { it.activityId == "a2" }.paidAmount)
        assertEquals(0, result.updatedSubscriptions.first { it.activityId == "a3" }.paidAmount)
        assertTrue(result.updatedSubscriptions.none { it.activityId == "a_excluded" })
    }

    @Test
    fun `execute rolls back exact breakdown and sets isRolledBack in one transaction`() = runTest {
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx(
                    txId = "tx1",
                    scoutId = "s1",
                    amount = 50,
                    breakdown = mapOf("a1" to 20, "a2" to 30)
                )
            ),
            initialSubscriptions = listOf(
                sub("a1", "s1", required = 40, paid = 20, unitId = null),
                sub("a2", "s1", required = 50, paid = 40, unitId = "u1")
            )
        )
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val result = executor.execute(
            txIds = listOf("tx1"),
            excludeActivityId = "deleted_act",
            allowLegacyOverride = false,
            actor = actor
        )

        assertTrue(result.isSuccess)
        val outcome = result.getOrThrow()
        assertEquals(50, outcome.appliedTotal)
        assertEquals(2, outcome.updatedCount)
        assertTrue(outcome.mismatches.isEmpty())
        assertEquals(1, store.transactionAttempts)
        assertEquals(3, store.lastTransactionWriteCount) // 2 subs + 1 tx
        assertEquals(0, store.subscriptions["a1_s1"]?.paidAmount)
        assertEquals(40, store.subscriptions["a1_s1"]?.debtAmount)
        assertEquals("u1", store.subscriptions["a1_s1"]?.unitId)
        assertEquals(10, store.subscriptions["a2_s1"]?.paidAmount)
        assertTrue(store.transactions["tx1"]?.isRolledBack == true)
    }

    @Test
    fun `execute skips transactions already marked isRolledBack on retry`() = runTest {
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx(
                    txId = "tx1",
                    scoutId = "s1",
                    amount = 30,
                    breakdown = mapOf("a1" to 30),
                    isRolledBack = true
                )
            ),
            initialSubscriptions = listOf(sub("a1", "s1", required = 50, paid = 30))
        )
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val result = executor.execute(listOf("tx1"), "deleted_act", allowLegacyOverride = false, actor = actor)

        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrThrow().appliedTotal)
        assertEquals(30, store.subscriptions["a1_s1"]?.paidAmount)
    }

    @Test
    fun `mid-transaction failure leaves neither subscription paidAmount nor isRolledBack mutated and retry recovers`() = runTest {
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx(
                    txId = "tx1",
                    scoutId = "s1",
                    amount = 50,
                    breakdown = mapOf("a1" to 20, "a2" to 30)
                )
            ),
            initialSubscriptions = listOf(
                sub("a1", "s1", required = 40, paid = 20),
                sub("a2", "s1", required = 50, paid = 30)
            )
        ).apply {
            // Fail on write #3 (right after 2 subscription updates, before tx markRolledBack)
            failAfterWriteIndex = 3
        }
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val failed = executor.execute(listOf("tx1"), "deleted_act", allowLegacyOverride = false, actor = actor)
        assertTrue(failed.isFailure)
        // Atomicity check: untouched state on failure!
        assertEquals(20, store.subscriptions["a1_s1"]?.paidAmount)
        assertEquals(30, store.subscriptions["a2_s1"]?.paidAmount)
        assertFalse(store.transactions["tx1"]!!.isRolledBack)

        // Retry after transient failure clears: rolls back cleanly once
        store.failAfterWriteIndex = null
        val retried = executor.execute(listOf("tx1"), "deleted_act", allowLegacyOverride = false, actor = actor)
        assertTrue(retried.isSuccess)
        assertEquals(0, store.subscriptions["a1_s1"]?.paidAmount)
        assertEquals(0, store.subscriptions["a2_s1"]?.paidAmount)
        assertTrue(store.transactions["tx1"]!!.isRolledBack)
    }

    @Test
    fun `multiple transactions sharing overlapping subscription accumulate sequential deltas cleanly`() = runTest {
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx("tx1", scoutId = "s1", amount = 30, breakdown = mapOf("a1" to 30)),
                InMemoryDebtRollbackStore.debtTx("tx2", scoutId = "s1", amount = 25, breakdown = mapOf("a1" to 25))
            ),
            initialSubscriptions = listOf(
                sub("a1", "s1", required = 50, paid = 45) // 10 short of 30+25=55!
            )
        )
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val result = executor.execute(listOf("tx1", "tx2"), "deleted_act", allowLegacyOverride = false, actor = actor)

        assertTrue(result.isSuccess)
        val outcome = result.getOrThrow()
        assertEquals(45, outcome.appliedTotal)
        assertEquals(1, outcome.updatedCount)
        assertEquals(1, outcome.mismatches.size)
        assertEquals(RollbackMismatch("a1", requestedAmount = 25, appliedAmount = 15, reason = RollbackMismatch.Reason.PAID_LESS_THAN_REQUESTED), outcome.mismatches.single())
        assertEquals(0, store.subscriptions["a1_s1"]?.paidAmount)
        assertEquals(50, store.subscriptions["a1_s1"]?.debtAmount)
        assertTrue(store.transactions["tx1"]!!.isRolledBack)
        assertTrue(store.transactions["tx2"]!!.isRolledBack)
    }

    @Test
    fun `legacy transaction without breakdown aborts with LegacyDebtPaymentsException when override is false`() = runTest {
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx("tx_legacy", scoutId = "s1", amount = 40, breakdown = emptyMap())
            ),
            initialSubscriptions = listOf(sub("a1", "s1", required = 50, paid = 40))
        )
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val result = executor.execute(listOf("tx_legacy"), "deleted_act", allowLegacyOverride = false, actor = actor)

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as LegacyDebtPaymentsException
        assertEquals(1, err.legacyCount)
        assertEquals(40, err.legacyTotalAmount)
        assertEquals(40, store.subscriptions["a1_s1"]?.paidAmount)
        assertFalse(store.transactions["tx_legacy"]!!.isRolledBack)
    }

    @Test
    fun `legacy transaction with allowLegacyOverride true falls back greedily and marks rolled back atomically`() = runTest {
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx("tx_legacy", scoutId = "s1", amount = 35, breakdown = emptyMap())
            ),
            initialSubscriptions = listOf(
                sub("a1", "s1", required = 30, paid = 20, activityDate = 100L),
                sub("a2", "s1", required = 30, paid = 25, activityDate = 200L),
                sub("deleted_act", "s1", required = 30, paid = 30, activityDate = 50L)
            )
        )
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val result = executor.execute(listOf("tx_legacy"), "deleted_act", allowLegacyOverride = true, actor = actor)

        assertTrue(result.isSuccess)
        val outcome = result.getOrThrow()
        assertEquals(35, outcome.appliedTotal)
        assertEquals(1, outcome.legacyRolledBackCount)
        assertEquals(0, store.subscriptions["a1_s1"]?.paidAmount)
        assertEquals(10, store.subscriptions["a2_s1"]?.paidAmount)
        assertEquals(30, store.subscriptions["deleted_act_s1"]?.paidAmount) // excluded
        assertTrue(store.transactions["tx_legacy"]!!.isRolledBack)
    }

    @Test
    fun `exceeding MAX_TRANSACTION_WRITES aborts cleanly before any writes occur`() = runTest {
        // 500 transactions -> 500 markTransactionRolledBack writes > MAX_TRANSACTION_WRITES (499)
        val txs = (1..500).map { idx ->
            InMemoryDebtRollbackStore.debtTx(
                txId = "tx_$idx",
                scoutId = "s1",
                amount = 1,
                breakdown = mapOf("a1" to 1)
            )
        }
        val store = InMemoryDebtRollbackStore(
            initialTransactions = txs,
            initialSubscriptions = listOf(sub("a1", "s1", required = 1000, paid = 600))
        )
        val executor = DebtPaymentRollbackExecutor(store, fixedClock)

        val result = executor.execute(txs.map { it.txId }, "deleted_act", allowLegacyOverride = false, actor = actor)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UserFacingException)
        assertEquals(600, store.subscriptions["a1_s1"]?.paidAmount)
        assertTrue(store.transactions.values.none { it.isRolledBack })
    }

    private fun sub(
        activityId: String,
        scoutId: String,
        required: Int,
        paid: Int,
        activityDate: Long = 100L,
        unitId: String? = "u1"
    ) = FinanceSubscription(
        id = "${activityId}_${scoutId}",
        scoutId = scoutId,
        scoutFullName = "كشاف $scoutId",
        activityId = activityId,
        activityTitle = "نشاط $activityId",
        activityDate = activityDate,
        requiredAmount = required,
        paidAmount = paid,
        debtAmount = (required - paid).coerceAtLeast(0),
        unitId = unitId
    )
}
