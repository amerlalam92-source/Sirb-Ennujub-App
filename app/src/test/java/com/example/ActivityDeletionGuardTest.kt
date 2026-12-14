package com.example

import com.example.domain.activity.ActivityDeletionGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityDeletionGuardTest {

    private val now = 1_765_000_000_000L

    @Test
    fun `isLocked enforces exact 7-day boundary`() {
        assertFalse(ActivityDeletionGuard.isLocked(0L, now))
        assertFalse(ActivityDeletionGuard.isLocked(-1L, now))
        assertFalse(ActivityDeletionGuard.isLocked(now, now))
        assertFalse(ActivityDeletionGuard.isLocked(now - ActivityDeletionGuard.SEVEN_DAYS_MILLIS, now))
        assertTrue(ActivityDeletionGuard.isLocked(now - ActivityDeletionGuard.SEVEN_DAYS_MILLIS - 1L, now))
    }

    @Test
    fun `decide allows deletion when no money recorded regardless of age or legacy flag`() {
        val oldStart = now - 30L * 86_400_000L
        val decision = ActivityDeletionGuard.decide(
            activityStartDateMillis = oldStart,
            nowMillis = now,
            hasMoneyRecorded = false,
            isLegacyActivity = true,
            legacyPaymentsCount = 0,
            legacyTotalAmount = 0,
            allowLegacyOverride = false
        )
        assertEquals(ActivityDeletionGuard.Decision.Allowed, decision)
    }

    @Test
    fun `decide locks activity older than 7 days with money recorded even if override is requested`() {
        val oldStart = now - ActivityDeletionGuard.SEVEN_DAYS_MILLIS - 1L
        val withoutOverride = ActivityDeletionGuard.decide(
            activityStartDateMillis = oldStart,
            nowMillis = now,
            hasMoneyRecorded = true,
            isLegacyActivity = true,
            legacyPaymentsCount = 2,
            legacyTotalAmount = 150,
            allowLegacyOverride = false
        )
        val withOverride = ActivityDeletionGuard.decide(
            activityStartDateMillis = oldStart,
            nowMillis = now,
            hasMoneyRecorded = true,
            isLegacyActivity = true,
            legacyPaymentsCount = 2,
            legacyTotalAmount = 150,
            allowLegacyOverride = true
        )
        assertEquals(ActivityDeletionGuard.Decision.Locked, withoutOverride)
        assertEquals(ActivityDeletionGuard.Decision.Locked, withOverride)
    }

    @Test
    fun `decide requires legacy override within 7 days when legacy activity or legacy payments exist`() {
        val recentStart = now - 2L * 86_400_000L

        val legacyActivityDecision = ActivityDeletionGuard.decide(
            activityStartDateMillis = recentStart,
            nowMillis = now,
            hasMoneyRecorded = true,
            isLegacyActivity = true,
            legacyPaymentsCount = 0,
            legacyTotalAmount = 0,
            allowLegacyOverride = false
        )
        assertEquals(
            ActivityDeletionGuard.Decision.LegacyRequiresOverride(legacyPaymentsCount = 0, legacyTotalAmount = 0),
            legacyActivityDecision
        )

        val legacyPaymentsDecision = ActivityDeletionGuard.decide(
            activityStartDateMillis = recentStart,
            nowMillis = now,
            hasMoneyRecorded = true,
            isLegacyActivity = false,
            legacyPaymentsCount = 3,
            legacyTotalAmount = 450,
            allowLegacyOverride = false
        )
        assertEquals(
            ActivityDeletionGuard.Decision.LegacyRequiresOverride(legacyPaymentsCount = 3, legacyTotalAmount = 450),
            legacyPaymentsDecision
        )
    }

    @Test
    fun `decide allows recent activity with override or modern records`() {
        val recentStart = now - 2L * 86_400_000L

        val overridden = ActivityDeletionGuard.decide(
            activityStartDateMillis = recentStart,
            nowMillis = now,
            hasMoneyRecorded = true,
            isLegacyActivity = true,
            legacyPaymentsCount = 2,
            legacyTotalAmount = 200,
            allowLegacyOverride = true
        )
        val modern = ActivityDeletionGuard.decide(
            activityStartDateMillis = recentStart,
            nowMillis = now,
            hasMoneyRecorded = true,
            isLegacyActivity = false,
            legacyPaymentsCount = 0,
            legacyTotalAmount = 0,
            allowLegacyOverride = false
        )
        assertEquals(ActivityDeletionGuard.Decision.Allowed, overridden)
        assertEquals(ActivityDeletionGuard.Decision.Allowed, modern)
    }
}
