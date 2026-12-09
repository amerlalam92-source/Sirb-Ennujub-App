package com.example

import com.example.data.auth.LeaderFields
import com.example.data.auth.LeadershipTransferExecutor
import com.example.domain.auth.Leader
import com.example.domain.auth.LeadershipTransferPolicy
import com.example.domain.common.UserFacingException
import com.example.support.InMemoryLeaderStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LeadershipTransferExecutorTest {

    private fun leader(
        uid: String,
        status: String = LeaderFields.STATUS_APPROVED,
        isMainLeader: Boolean = false,
        successorUid: String = ""
    ) = Leader(
        uid = uid,
        fullName = "قائد",
        status = status,
        isMainLeader = isMainLeader,
        successorUid = successorUid
    )

    @Test
    fun `atomic transfer promotes target, demotes current, and clears successorUid on both documents`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(leader(uid = "main-1", isMainLeader = true, successorUid = "leader-3"))
        store.seedLeader(leader(uid = "leader-2", isMainLeader = false, successorUid = "stale-target-successor"))

        val executor = LeadershipTransferExecutor(store)
        val result = executor.transfer(currentUid = "main-1", newLeaderId = "leader-2")

        assertEquals(Result.success(Unit), result)
        assertEquals(1, store.commitLog.size)

        val oldAfter = store.getSnapshot("main-1")!!
        val newAfter = store.getSnapshot("leader-2")!!
        assertFalse(oldAfter.isMainLeader)
        assertEquals("", oldAfter.successorUid)
        assertTrue(newAfter.isMainLeader)
        assertEquals("", newAfter.successorUid)

        val atomicWrites = store.commitLog.single()
        assertEquals(setOf("leader-2", "main-1"), atomicWrites.keys)
        assertEquals("", atomicWrites["leader-2"]!![LeaderFields.SUCCESSOR_UID])
        assertEquals("", atomicWrites["main-1"]!![LeaderFields.SUCCESSOR_UID])
    }

    @Test
    fun `rejects invalid transfer preconditions with Arabic UserFacingException and writes nothing`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(leader(uid = "main-1", isMainLeader = true, successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2", isMainLeader = false))
        store.seedLeader(leader(uid = "pending-1", status = LeaderFields.STATUS_PENDING))
        store.seedLeader(leader(uid = "unapproved-main", status = LeaderFields.STATUS_PENDING, isMainLeader = true))

        val executor = LeadershipTransferExecutor(store)

        val sameUid = executor.transfer("main-1", "main-1")
        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_SAME_UID, sameUid)

        val notMain = executor.transfer("leader-2", "main-1")
        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_NOT_MAIN_LEADER, notMain)

        val unapprovedCaller = executor.transfer("unapproved-main", "leader-2")
        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_NOT_MAIN_LEADER, unapprovedCaller)

        val missingCaller = executor.transfer("ghost-uid", "leader-2")
        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_NOT_MAIN_LEADER, missingCaller)

        val missingTarget = executor.transfer("main-1", "missing-target")
        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_TARGET_MISSING, missingTarget)

        val pendingTarget = executor.transfer("main-1", "pending-1")
        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_TARGET_NOT_APPROVED, pendingTarget)

        assertTrue(store.commitLog.isEmpty())
        assertTrue(store.getSnapshot("main-1")!!.isMainLeader)
        assertEquals("leader-2", store.getSnapshot("main-1")!!.successorUid)
    }

    @Test
    fun `concurrent target demotion to pending before commit triggers retry and rejects without writes`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(leader(uid = "main-1", isMainLeader = true, successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2", status = LeaderFields.STATUS_APPROVED))

        var mutatedOnce = false
        store.beforeCommitHook = { s ->
            if (!mutatedOnce) {
                mutatedOnce = true
                s.seedLeader(leader(uid = "leader-2", status = LeaderFields.STATUS_PENDING))
            }
        }

        val executor = LeadershipTransferExecutor(store)
        val result = executor.transfer("main-1", "leader-2")

        assertUserFacingFailure(LeadershipTransferPolicy.ERROR_TARGET_NOT_APPROVED, result)
        assertTrue(store.commitLog.isEmpty())
        assertTrue(store.getSnapshot("main-1")!!.isMainLeader)
        assertFalse(store.getSnapshot("leader-2")!!.isMainLeader)
    }

    @Test
    fun `rethrows CancellationException without wrapping in Result failure`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(leader(uid = "main-1", isMainLeader = true))
        store.seedLeader(leader(uid = "leader-2", status = LeaderFields.STATUS_APPROVED))
        store.beforeCommitHook = { throw CancellationException("Cancelled") }

        val executor = LeadershipTransferExecutor(store)
        try {
            executor.transfer("main-1", "leader-2")
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }
        assertTrue(store.commitLog.isEmpty())
    }

    private fun assertUserFacingFailure(expectedMessage: String, result: Result<Unit>) {
        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull()
        assertTrue("Expected UserFacingException, got $ex", ex is UserFacingException)
        assertEquals(expectedMessage, ex?.message)
    }
}
