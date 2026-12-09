package com.example

import com.example.domain.auth.Leader
import com.example.domain.auth.LeadershipSuccessionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LeadershipSuccessionPolicyTest {

    private val now = 1_800_000_000_000L

    private fun mainLeader(
        uid: String = "main-1",
        successorUid: String = "leader-2",
        lastSeenMillis: Long = now - LeadershipSuccessionPolicy.SEVEN_DAYS_MILLIS - 1_000L,
        isMainLeader: Boolean = true
    ) = Leader(
        uid = uid,
        fullName = "القائد الرئيسي",
        status = "approved",
        isMainLeader = isMainLeader,
        successorUid = successorUid,
        lastSeenMillis = lastSeenMillis
    )

    private fun candidateLeader(
        uid: String = "leader-2",
        status: String = "approved",
        isMainLeader: Boolean = false
    ) = Leader(
        uid = uid,
        fullName = "الخليفة",
        status = status,
        isMainLeader = isMainLeader
    )

    @Test
    fun `returns TransferToCurrentLeader when main leader is inactive over 7 days and successor matches`() {
        val decision = LeadershipSuccessionPolicy.evaluate(
            currentLeader = candidateLeader(),
            mainLeaders = listOf(mainLeader()),
            nowMillis = now
        )

        assertEquals(
            LeadershipSuccessionPolicy.Decision.TransferToCurrentLeader("main-1"),
            decision
        )
    }

    @Test
    fun `returns NotEligible when inactivity is exactly 7 days or less`() {
        val exactSevenDays = mainLeader(
            lastSeenMillis = now - LeadershipSuccessionPolicy.SEVEN_DAYS_MILLIS
        )
        val sixDays = mainLeader(
            lastSeenMillis = now - (6L * 24L * 60L * 60L * 1000L)
        )

        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(candidateLeader(), listOf(exactSevenDays), now)
        )
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(candidateLeader(), listOf(sixDays), now)
        )
    }

    @Test
    fun `returns NotEligible when main leader lastSeenMillis is zero or negative`() {
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(
                candidateLeader(),
                listOf(mainLeader(lastSeenMillis = 0L)),
                now
            )
        )
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(
                candidateLeader(),
                listOf(mainLeader(lastSeenMillis = -10L)),
                now
            )
        )
    }

    @Test
    fun `returns NotEligible when current leader is not designated successor or unapproved or already main`() {
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(
                candidateLeader(uid = "leader-3"),
                listOf(mainLeader(successorUid = "leader-2")),
                now
            )
        )
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(
                candidateLeader(uid = "leader-2"),
                listOf(mainLeader(successorUid = "")),
                now
            )
        )
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(
                candidateLeader(status = "pending"),
                listOf(mainLeader()),
                now
            )
        )
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(
                candidateLeader(isMainLeader = true),
                listOf(mainLeader()),
                now
            )
        )
        assertEquals(
            LeadershipSuccessionPolicy.Decision.NotEligible,
            LeadershipSuccessionPolicy.evaluate(null, listOf(mainLeader()), now)
        )
    }

    @Test
    fun `succession notice message matches Arabic requirement`() {
        assertTrue(
            LeadershipSuccessionPolicy.SUCCESSION_NOTICE_MESSAGE.contains(
                "لقد تم نقل الرئاسة إليك تلقائياً بسبب غياب القائد السابق لأكثر من أسبوع"
            )
        )
    }
}
