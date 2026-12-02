package com.example

import com.example.domain.common.UserFacingException
import com.example.domain.finance.ManualPaymentPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualPaymentPlannerTest {

    @Test
    fun `planPayment fails with UserFacingException when server paid differs from expected`() {
        val result = ManualPaymentPlanner.planPayment(
            currentServerPaid = 150,
            currentServerRequired = 200,
            expectedPaid = 100,
            targetPaid = 200
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull()
        assertTrue(err is UserFacingException)
        assertTrue(err?.message.orEmpty().contains(ManualPaymentPlanner.MESSAGE_CONCURRENT_PAYMENT_CONFLICT))
        assertTrue(err?.message.orEmpty().contains("150"))
    }

    @Test
    fun `planPayment computes positive delta and remaining debt when paid matches expected`() {
        val result = ManualPaymentPlanner.planPayment(
            currentServerPaid = 100,
            currentServerRequired = 250,
            expectedPaid = 100,
            targetPaid = 180
        )

        assertTrue(result.isSuccess)
        val plan = result.getOrThrow()
        assertEquals(180, plan.newPaidAmount)
        assertEquals(80, plan.paidDelta)
        assertEquals(70, plan.newDebtAmount)
        assertTrue(plan.changed)
    }

    @Test
    fun `planPayment computes negative delta and increased debt when lowering paid amount`() {
        val result = ManualPaymentPlanner.planPayment(
            currentServerPaid = 200,
            currentServerRequired = 250,
            expectedPaid = 200,
            targetPaid = 50
        )

        assertTrue(result.isSuccess)
        val plan = result.getOrThrow()
        assertEquals(50, plan.newPaidAmount)
        assertEquals(-150, plan.paidDelta)
        assertEquals(200, plan.newDebtAmount)
        assertTrue(plan.changed)
    }

    @Test
    fun `planPayment coerces debt to zero on overpayment and marks unchanged when target equals current`() {
        val overpay = ManualPaymentPlanner.planPayment(
            currentServerPaid = 100,
            currentServerRequired = 200,
            expectedPaid = 100,
            targetPaid = 300
        ).getOrThrow()
        assertEquals(300, overpay.newPaidAmount)
        assertEquals(200, overpay.paidDelta)
        assertEquals(0, overpay.newDebtAmount)
        assertTrue(overpay.changed)

        val noChange = ManualPaymentPlanner.planPayment(
            currentServerPaid = 100,
            currentServerRequired = 200,
            expectedPaid = 100,
            targetPaid = 100
        ).getOrThrow()
        assertEquals(0, noChange.paidDelta)
        assertEquals(100, noChange.newDebtAmount)
        assertFalse(noChange.changed)

        val negativeTarget = ManualPaymentPlanner.planPayment(
            currentServerPaid = 50,
            currentServerRequired = 100,
            expectedPaid = 50,
            targetPaid = -25
        ).getOrThrow()
        assertEquals(0, negativeTarget.newPaidAmount)
        assertEquals(-50, negativeTarget.paidDelta)
        assertEquals(100, negativeTarget.newDebtAmount)
    }

    @Test
    fun `planRequiredAmountUpdate recalculates debt and detects changes`() {
        val increased = ManualPaymentPlanner.planRequiredAmountUpdate(
            currentServerPaid = 100,
            currentServerRequired = 150,
            currentServerDebt = 50,
            newRequiredAmount = 300
        )
        assertEquals(300, increased.newRequiredAmount)
        assertEquals(200, increased.newDebtAmount)
        assertTrue(increased.changed)

        val loweredBelowPaid = ManualPaymentPlanner.planRequiredAmountUpdate(
            currentServerPaid = 150,
            currentServerRequired = 200,
            currentServerDebt = 50,
            newRequiredAmount = 80
        )
        assertEquals(80, loweredBelowPaid.newRequiredAmount)
        assertEquals(0, loweredBelowPaid.newDebtAmount)
        assertTrue(loweredBelowPaid.changed)

        val unchanged = ManualPaymentPlanner.planRequiredAmountUpdate(
            currentServerPaid = 100,
            currentServerRequired = 200,
            currentServerDebt = 100,
            newRequiredAmount = 200
        )
        assertFalse(unchanged.changed)
    }
}
