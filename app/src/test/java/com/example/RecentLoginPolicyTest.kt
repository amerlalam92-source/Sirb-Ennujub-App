package com.example

import com.example.domain.auth.RecentLoginPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentLoginPolicyTest {

    @Test
    fun `isRecentEnough enforces recent login window boundaries and clock skew`() {
        val now = 1_700_000_000_000L
        val window = RecentLoginPolicy.WINDOW_MS

        assertTrue(RecentLoginPolicy.isRecentEnough(now - 60_000L, now))
        assertTrue(RecentLoginPolicy.isRecentEnough(now - window, now))
        assertFalse(RecentLoginPolicy.isRecentEnough(now - window - 1L, now))
        assertFalse(RecentLoginPolicy.isRecentEnough(0L, now))
        assertFalse(RecentLoginPolicy.isRecentEnough(-5_000L, now))
        assertTrue(RecentLoginPolicy.isRecentEnough(now + 10_000L, now))
    }
}
