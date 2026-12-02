package com.example.domain.finance

import com.example.domain.common.UserFacingException

/**
 * مخطط نقي لحساب تحديثات الدفع اليدوي وتحديث المبلغ المطلوب دون استبدال حقول قديمة (Stale Overwrite Prevention).
 */
object ManualPaymentPlanner {

    data class PaymentPlan(
        val newPaidAmount: Int,
        val paidDelta: Int,
        val newDebtAmount: Int,
        val changed: Boolean
    )

    data class RequiredAmountPlan(
        val newRequiredAmount: Int,
        val newDebtAmount: Int,
        val changed: Boolean
    )

    const val MESSAGE_CONCURRENT_PAYMENT_CONFLICT =
        "تم تعديل مدفوعات هذا الشبل من قبل قائد آخر، يرجى مراجعة الرصيد المحدّث والمحاولة مجدداً"

    fun planPayment(
        currentServerPaid: Int,
        currentServerRequired: Int,
        expectedPaid: Int,
        targetPaid: Int
    ): Result<PaymentPlan> {
        val sanitizedServerPaid = currentServerPaid.coerceAtLeast(0)
        val sanitizedServerRequired = currentServerRequired.coerceAtLeast(0)
        val sanitizedExpected = expectedPaid.coerceAtLeast(0)
        val sanitizedTarget = targetPaid.coerceAtLeast(0)

        if (sanitizedServerPaid != sanitizedExpected) {
            return Result.failure(
                UserFacingException(
                    "$MESSAGE_CONCURRENT_PAYMENT_CONFLICT (المدفوع الحالي: $sanitizedServerPaid دج)"
                )
            )
        }

        val paidDelta = sanitizedTarget - sanitizedServerPaid
        val newDebtAmount = (sanitizedServerRequired - sanitizedTarget).coerceAtLeast(0)
        return Result.success(
            PaymentPlan(
                newPaidAmount = sanitizedTarget,
                paidDelta = paidDelta,
                newDebtAmount = newDebtAmount,
                changed = paidDelta != 0
            )
        )
    }

    fun planRequiredAmountUpdate(
        currentServerPaid: Int,
        currentServerRequired: Int,
        currentServerDebt: Int,
        newRequiredAmount: Int
    ): RequiredAmountPlan {
        val sanitizedPaid = currentServerPaid.coerceAtLeast(0)
        val sanitizedRequired = newRequiredAmount.coerceAtLeast(0)
        val newDebt = (sanitizedRequired - sanitizedPaid).coerceAtLeast(0)
        val changed = sanitizedRequired != currentServerRequired || newDebt != currentServerDebt
        return RequiredAmountPlan(
            newRequiredAmount = sanitizedRequired,
            newDebtAmount = newDebt,
            changed = changed
        )
    }
}
