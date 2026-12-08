package com.example

import com.example.domain.auth.LeadershipTransferPolicy
import com.example.domain.common.UserFacingException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LeadershipTransferPolicyTest {

    @Test
    fun `validate allows approved main leader transferring to distinct approved leader`() {
        val result = LeadershipTransferPolicy.validate(
            currentUid = "main-1",
            currentIsApproved = true,
            currentIsMain = true,
            targetUid = "leader-2",
            targetExists = true,
            targetStatus = "approved"
        )
        assertTrue(result.isSuccess)
    }

    @Test
    fun `validate rejects invalid transfer preconditions with Arabic UserFacingException`() {
        val sameUid = LeadershipTransferPolicy.validate(
            currentUid = "main-1",
            currentIsApproved = true,
            currentIsMain = true,
            targetUid = "main-1",
            targetExists = true,
            targetStatus = "approved"
        )
        assertFailureMessage("لا يمكن نقل الرئاسة إلى نفس الحساب", sameUid)

        val notMain = LeadershipTransferPolicy.validate(
            currentUid = "leader-1",
            currentIsApproved = true,
            currentIsMain = false,
            targetUid = "leader-2",
            targetExists = true,
            targetStatus = "approved"
        )
        assertFailureMessage("نقل الرئاسة متاح للقائد الرئيسي فقط", notMain)

        val notApproved = LeadershipTransferPolicy.validate(
            currentUid = "main-1",
            currentIsApproved = false,
            currentIsMain = true,
            targetUid = "leader-2",
            targetExists = true,
            targetStatus = "approved"
        )
        assertFailureMessage("نقل الرئاسة متاح للقائد الرئيسي فقط", notApproved)

        val targetMissing = LeadershipTransferPolicy.validate(
            currentUid = "main-1",
            currentIsApproved = true,
            currentIsMain = true,
            targetUid = "leader-2",
            targetExists = false,
            targetStatus = null
        )
        assertFailureMessage("القائد المحدد غير موجود", targetMissing)

        val targetPending = LeadershipTransferPolicy.validate(
            currentUid = "main-1",
            currentIsApproved = true,
            currentIsMain = true,
            targetUid = "leader-2",
            targetExists = true,
            targetStatus = "pending"
        )
        assertFailureMessage("يجب أن يكون القائد الجديد معتمدًا", targetPending)

        val targetRejected = LeadershipTransferPolicy.validate(
            currentUid = "main-1",
            currentIsApproved = true,
            currentIsMain = true,
            targetUid = "leader-2",
            targetExists = true,
            targetStatus = "rejected"
        )
        assertFailureMessage("يجب أن يكون القائد الجديد معتمدًا", targetRejected)
    }

    private fun assertFailureMessage(expected: String, result: Result<Unit>) {
        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull()
        assertTrue(ex is UserFacingException)
        assertEquals(expected, ex?.message)
    }
}
