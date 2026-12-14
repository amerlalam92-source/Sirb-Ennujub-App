package com.example.domain.activity

/**
 * Pure policy governing whether an activity may be deleted based on financial
 * edits lock (7-day cutoff), recorded financial activity, legacy status, and override.
 */
object ActivityDeletionGuard {

    const val SEVEN_DAYS_MILLIS: Long = 604_800_000L

    sealed interface Decision {
        data object Allowed : Decision
        data object Locked : Decision
        data class LegacyRequiresOverride(
            val legacyPaymentsCount: Int,
            val legacyTotalAmount: Int
        ) : Decision
    }

    fun isLocked(activityDateMillis: Long, nowMillis: Long): Boolean {
        return activityDateMillis > 0L && activityDateMillis < nowMillis - SEVEN_DAYS_MILLIS
    }

    fun decide(
        activityStartDateMillis: Long,
        nowMillis: Long,
        hasMoneyRecorded: Boolean,
        isLegacyActivity: Boolean,
        legacyPaymentsCount: Int,
        legacyTotalAmount: Int,
        allowLegacyOverride: Boolean
    ): Decision {
        if (!hasMoneyRecorded) return Decision.Allowed
        if (isLocked(activityStartDateMillis, nowMillis)) return Decision.Locked
        if ((isLegacyActivity || legacyPaymentsCount > 0) && !allowLegacyOverride) {
            return Decision.LegacyRequiresOverride(
                legacyPaymentsCount = legacyPaymentsCount.coerceAtLeast(0),
                legacyTotalAmount = legacyTotalAmount.coerceAtLeast(0)
            )
        }
        return Decision.Allowed
    }
}
