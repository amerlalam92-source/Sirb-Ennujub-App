package com.example.domain.finance

/**
 * تفصيل فروق التراجع الدقيق عند تعذر استرجاع كامل المبلغ المطلوب من اشتراك محدد
 */
data class RollbackMismatch(
    val activityId: String,
    val requestedAmount: Int,
    val appliedAmount: Int,
    val reason: Reason
) {
    enum class Reason {
        SUBSCRIPTION_MISSING,
        NOTHING_PAID,
        PAID_LESS_THAN_REQUESTED
    }
}

/**
 * نتيجة توزيع مبلغ السداد أو التراجع على اشتراكات الشبل
 */
data class DebtAllocationResult(
    val updatedSubscriptions: List<FinanceSubscription>,
    val totalApplied: Int,
    val unallocatedAmount: Int,
    val mismatches: List<RollbackMismatch> = emptyList()
)

/**
 * حاسبة توزيع سداد الديون والتراجع عنها بترتيب الأقدم فالأحدث (Oldest First)
 */
object DebtAllocationCalculator {

    fun allocatePayment(
        subscriptions: List<FinanceSubscription>,
        amountToPay: Int,
        now: Long = System.currentTimeMillis()
    ): DebtAllocationResult {
        if (amountToPay <= 0 || subscriptions.isEmpty()) {
            return DebtAllocationResult(
                updatedSubscriptions = emptyList(),
                totalApplied = 0,
                unallocatedAmount = amountToPay.coerceAtLeast(0)
            )
        }

        val unpaid = subscriptions
            .filter { it.paidAmount < it.requiredAmount && it.debtAmount > 0 }
            .sortedBy { it.activityDate }

        val updated = mutableListOf<FinanceSubscription>()
        var remaining = amountToPay
        var totalApplied = 0

        for (sub in unpaid) {
            if (remaining <= 0) break
            val currentDebt = (sub.requiredAmount - sub.paidAmount).coerceAtLeast(0)
            if (currentDebt <= 0) continue

            val toPay = minOf(remaining, currentDebt)
            val newPaid = sub.paidAmount + toPay
            val newDebt = (sub.requiredAmount - newPaid).coerceAtLeast(0)

            updated.add(
                sub.copy(
                    paidAmount = newPaid,
                    debtAmount = newDebt,
                    recordedAt = now,
                    updatedAt = now
                )
            )
            remaining -= toPay
            totalApplied += toPay
        }

        return DebtAllocationResult(
            updatedSubscriptions = updated,
            totalApplied = totalApplied,
            unallocatedAmount = remaining
        )
    }

    fun allocateRollback(
        subscriptions: List<FinanceSubscription>,
        amountToRollback: Int,
        excludeActivityId: String? = null,
        now: Long = System.currentTimeMillis()
    ): DebtAllocationResult {
        if (amountToRollback <= 0 || subscriptions.isEmpty()) {
            return DebtAllocationResult(
                updatedSubscriptions = emptyList(),
                totalApplied = 0,
                unallocatedAmount = amountToRollback.coerceAtLeast(0)
            )
        }

        val paidSubs = subscriptions
            .filter {
                it.paidAmount > 0 &&
                    (excludeActivityId.isNullOrBlank() || it.activityId != excludeActivityId)
            }
            .sortedBy { it.activityDate }

        val updated = mutableListOf<FinanceSubscription>()
        var remaining = amountToRollback
        var totalApplied = 0

        for (sub in paidSubs) {
            if (remaining <= 0) break
            val toRollback = minOf(sub.paidAmount, remaining)
            if (toRollback <= 0) continue

            val newPaid = (sub.paidAmount - toRollback).coerceAtLeast(0)
            val newDebt = (sub.requiredAmount - newPaid).coerceAtLeast(0)

            updated.add(
                sub.copy(
                    paidAmount = newPaid,
                    debtAmount = newDebt,
                    recordedAt = if (sub.recordedAt > 0L) sub.recordedAt else now,
                    updatedAt = now
                )
            )
            remaining -= toRollback
            totalApplied += toRollback
        }

        return DebtAllocationResult(
            updatedSubscriptions = updated,
            totalApplied = totalApplied,
            unallocatedAmount = remaining
        )
    }

    fun computeActivityBreakdown(
        originalSubscriptions: List<FinanceSubscription>,
        allocation: DebtAllocationResult
    ): Map<String, Int> {
        if (allocation.updatedSubscriptions.isEmpty()) return emptyMap()
        val originalsById = originalSubscriptions.associateBy { sub ->
            if (sub.id.isNotBlank()) sub.id else "${sub.activityId}_${sub.scoutId}"
        }
        val breakdown = linkedMapOf<String, Int>()
        for (updated in allocation.updatedSubscriptions) {
            val docId = if (updated.id.isNotBlank()) updated.id else "${updated.activityId}_${updated.scoutId}"
            val oldPaid = originalsById[docId]?.paidAmount ?: 0
            val applied = updated.paidAmount - oldPaid
            if (applied > 0 && updated.activityId.isNotBlank()) {
                breakdown[updated.activityId] = (breakdown[updated.activityId] ?: 0) + applied
            }
        }
        return breakdown
    }

    fun allocateExactRollback(
        subscriptions: List<FinanceSubscription>,
        allocationBreakdown: Map<String, Int>,
        excludeActivityId: String? = null,
        now: Long = System.currentTimeMillis()
    ): DebtAllocationResult {
        if (allocationBreakdown.isEmpty()) {
            return DebtAllocationResult(
                updatedSubscriptions = emptyList(),
                totalApplied = 0,
                unallocatedAmount = 0,
                mismatches = emptyList()
            )
        }

        val subsByActivityId = subscriptions.associateBy { it.activityId }
        val updated = mutableListOf<FinanceSubscription>()
        val mismatches = mutableListOf<RollbackMismatch>()
        var totalApplied = 0
        var unallocated = 0

        for ((targetActivityId, targetAmount) in allocationBreakdown) {
            if (targetActivityId.isBlank() || targetAmount <= 0 || targetActivityId == excludeActivityId) continue
            val sub = subsByActivityId[targetActivityId]
            if (sub == null) {
                mismatches.add(
                    RollbackMismatch(
                        activityId = targetActivityId,
                        requestedAmount = targetAmount,
                        appliedAmount = 0,
                        reason = RollbackMismatch.Reason.SUBSCRIPTION_MISSING
                    )
                )
                unallocated += targetAmount
                continue
            }
            if (sub.paidAmount <= 0) {
                mismatches.add(
                    RollbackMismatch(
                        activityId = targetActivityId,
                        requestedAmount = targetAmount,
                        appliedAmount = 0,
                        reason = RollbackMismatch.Reason.NOTHING_PAID
                    )
                )
                unallocated += targetAmount
                continue
            }
            val toRollback = minOf(sub.paidAmount, targetAmount)
            if (toRollback < targetAmount) {
                mismatches.add(
                    RollbackMismatch(
                        activityId = targetActivityId,
                        requestedAmount = targetAmount,
                        appliedAmount = toRollback,
                        reason = RollbackMismatch.Reason.PAID_LESS_THAN_REQUESTED
                    )
                )
            }
            val newPaid = (sub.paidAmount - toRollback).coerceAtLeast(0)
            val newDebt = (sub.requiredAmount - newPaid).coerceAtLeast(0)

            updated.add(
                sub.copy(
                    paidAmount = newPaid,
                    debtAmount = newDebt,
                    recordedAt = if (sub.recordedAt > 0L) sub.recordedAt else now,
                    updatedAt = now
                )
            )
            totalApplied += toRollback
            unallocated += (targetAmount - toRollback)
        }

        return DebtAllocationResult(
            updatedSubscriptions = updated,
            totalApplied = totalApplied,
            unallocatedAmount = unallocated,
            mismatches = mismatches
        )
    }
}
