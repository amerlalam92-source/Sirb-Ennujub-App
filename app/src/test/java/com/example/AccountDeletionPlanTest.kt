package com.example

import com.example.domain.auth.AccountDeletionPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountDeletionPlanTest {

    @Test
    fun `plan cleans evaluations, preserves activity_log, and orders leader doc deletion before auth user`() {
        assertTrue(AccountDeletionPlan.COLLECTIONS_TO_CLEAN.contains("evaluations"))
        assertFalse(AccountDeletionPlan.COLLECTIONS_TO_CLEAN.contains("activity_log"))
        assertTrue(AccountDeletionPlan.PRESERVED_COLLECTIONS.contains("activity_log"))

        assertEquals(
            listOf(
                AccountDeletionPlan.Step.CLEAN_EVALUATIONS,
                AccountDeletionPlan.Step.DELETE_LEADER_DOCUMENT,
                AccountDeletionPlan.Step.DELETE_AUTH_USER
            ),
            AccountDeletionPlan.ORDERED_STEPS
        )

        val evalIdx = AccountDeletionPlan.ORDERED_STEPS.indexOf(AccountDeletionPlan.Step.CLEAN_EVALUATIONS)
        val leaderIdx = AccountDeletionPlan.ORDERED_STEPS.indexOf(AccountDeletionPlan.Step.DELETE_LEADER_DOCUMENT)
        val authIdx = AccountDeletionPlan.ORDERED_STEPS.indexOf(AccountDeletionPlan.Step.DELETE_AUTH_USER)
        assertTrue(leaderIdx > evalIdx)
        assertTrue(leaderIdx < authIdx)
    }
}
