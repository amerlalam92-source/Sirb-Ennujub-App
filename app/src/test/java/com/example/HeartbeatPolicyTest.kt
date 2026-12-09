package com.example

import com.example.domain.auth.HeartbeatPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartbeatPolicyTest {

    private val t0 = 1_800_000_000_000L

    @Test
    fun `never sends while inFlight even if forced or first heartbeat`() {
        assertFalse(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = null,
                lastSuccessAtMillis = 0L,
                lastAttemptAtMillis = 0L,
                lastAttemptFailed = false,
                nowMillis = t0,
                force = true,
                inFlight = true
            )
        )
    }

    @Test
    fun `force sends when not inFlight and UID mismatch sends immediately`() {
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = t0 - 1_000L,
                lastAttemptAtMillis = t0 - 1_000L,
                lastAttemptFailed = true,
                nowMillis = t0,
                force = true,
                inFlight = false
            )
        )
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u2",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = t0 - 1_000L,
                lastAttemptAtMillis = t0 - 1_000L,
                lastAttemptFailed = false,
                nowMillis = t0,
                force = false,
                inFlight = false
            )
        )
    }

    @Test
    fun `failure before first success applies backoff`() {
        assertFalse(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = null,
                lastSuccessAtMillis = 0L,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = true,
                nowMillis = t0 + 1_000L,
                force = false,
                inFlight = false
            )
        )
        assertFalse(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = null,
                lastSuccessAtMillis = 0L,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = true,
                nowMillis = t0 + HeartbeatPolicy.BACKOFF_AFTER_FAILURE_MILLIS - 1L,
                force = false,
                inFlight = false
            )
        )
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = null,
                lastSuccessAtMillis = 0L,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = true,
                nowMillis = t0 + HeartbeatPolicy.BACKOFF_AFTER_FAILURE_MILLIS,
                force = false,
                inFlight = false
            )
        )
    }

    @Test
    fun `respects 15 minute interval after success`() {
        assertFalse(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = t0,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = false,
                nowMillis = t0 + HeartbeatPolicy.MIN_INTERVAL_MILLIS - 1L,
                force = false,
                inFlight = false
            )
        )
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = t0,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = false,
                nowMillis = t0 + HeartbeatPolicy.MIN_INTERVAL_MILLIS,
                force = false,
                inFlight = false
            )
        )
    }

    @Test
    fun `respects 5 minute backoff after failure even when 15m success window elapsed`() {
        val oldSuccess = t0 - HeartbeatPolicy.MIN_INTERVAL_MILLIS - 60_000L
        assertFalse(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = oldSuccess,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = true,
                nowMillis = t0 + HeartbeatPolicy.BACKOFF_AFTER_FAILURE_MILLIS - 1L,
                force = false,
                inFlight = false
            )
        )
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = oldSuccess,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = true,
                nowMillis = t0 + HeartbeatPolicy.BACKOFF_AFTER_FAILURE_MILLIS,
                force = false,
                inFlight = false
            )
        )
    }

    @Test
    fun `clock moving backwards triggers send on retry or success comparison`() {
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = t0,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = false,
                nowMillis = t0 - 1_000L,
                force = false,
                inFlight = false
            )
        )
        assertTrue(
            HeartbeatPolicy.shouldSend(
                uid = "u1",
                lastSuccessUid = "u1",
                lastSuccessAtMillis = t0 - HeartbeatPolicy.MIN_INTERVAL_MILLIS - 10_000L,
                lastAttemptAtMillis = t0,
                lastAttemptFailed = true,
                nowMillis = t0 - 1_000L,
                force = false,
                inFlight = false
            )
        )
    }
}
