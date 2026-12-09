package com.example

import com.example.domain.auth.SuccessionCheckThrottle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuccessionCheckThrottleTest {

    @Test
    fun `initial check is allowed and respects 6h cooldown after success`() {
        val throttle = SuccessionCheckThrottle()
        val t0 = 1_000_000_000L

        assertTrue(throttle.shouldCheck("uid-1", t0))

        throttle.record("uid-1", t0, success = true)
        assertFalse(throttle.shouldCheck("uid-1", t0))
        assertFalse(throttle.shouldCheck("uid-1", t0 + 6L * 60 * 60 * 1000 - 1L))
        assertTrue(throttle.shouldCheck("uid-1", t0 + 6L * 60 * 60 * 1000))
    }

    @Test
    fun `uses 60s retry interval after failure`() {
        val throttle = SuccessionCheckThrottle()
        val t0 = 1_000_000_000L

        throttle.record("uid-1", t0, success = false)
        assertFalse(throttle.shouldCheck("uid-1", t0))
        assertFalse(throttle.shouldCheck("uid-1", t0 + 59_999L))
        assertTrue(throttle.shouldCheck("uid-1", t0 + 60_000L))
    }

    @Test
    fun `uid change, backwards clock jump, and reset immediately allow check`() {
        val throttle = SuccessionCheckThrottle()
        val t0 = 1_000_000_000L

        throttle.record("uid-1", t0, success = true)
        assertFalse(throttle.shouldCheck("uid-1", t0 + 1_000L))

        // Different user
        assertTrue(throttle.shouldCheck("uid-2", t0 + 1_000L))

        // Clock jumped backwards
        assertTrue(throttle.shouldCheck("uid-1", t0 - 1L))

        // Reset clears previous record
        throttle.reset()
        assertTrue(throttle.shouldCheck("uid-1", t0 + 1_000L))
    }
}
