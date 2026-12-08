package com.example

import com.example.domain.auth.AccountDeletionPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountDeletionPolicyTest {

    @Test
    fun `main leader decision requires transfer and non-main leader proceeds`() {
        assertEquals(
            AccountDeletionPolicy.Decision.RequireTransfer,
            AccountDeletionPolicy.decide(isMainLeader = true)
        )
        assertEquals(
            AccountDeletionPolicy.Decision.Proceed,
            AccountDeletionPolicy.decide(isMainLeader = false)
        )
        assertEquals(
            "يجب نقل الرئاسة إلى قائد آخر قبل حذف الحساب",
            AccountDeletionPolicy.REQUIRE_TRANSFER_MESSAGE
        )
    }
}
