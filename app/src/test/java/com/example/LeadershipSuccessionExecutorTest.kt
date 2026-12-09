package com.example

import com.example.data.auth.LeaderFields
import com.example.data.auth.LeadershipSuccessionExecutor
import com.example.domain.auth.Leader
import com.example.domain.auth.LeadershipSuccessionPolicy
import com.example.support.InMemoryLeaderStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LeadershipSuccessionExecutorTest {

    private var currentTime = 1_800_000_000_000L
    private val expiredLastSeen = currentTime - LeadershipSuccessionPolicy.SEVEN_DAYS_MILLIS - 10_000L

    private fun mainLeader(
        uid: String = "main-1",
        successorUid: String = "leader-2",
        lastSeenMillis: Long = expiredLastSeen,
        isMainLeader: Boolean = true,
        status: String = LeaderFields.STATUS_APPROVED
    ) = Leader(
        uid = uid,
        fullName = "القائد الرئيسي",
        status = status,
        isMainLeader = isMainLeader,
        successorUid = successorUid,
        lastSeenMillis = lastSeenMillis
    )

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

    private fun assertSingleMainLeaderInvariant(store: InMemoryLeaderStore) {
        val all = store.getAllSnapshots()
        val mainLeaders = all.filter { it.isMainLeader }
        assertEquals("Expected exactly one main leader, found $mainLeaders", 1, mainLeaders.size)
        all.filter { !it.isMainLeader }.forEach { nonMain ->
            assertEquals(
                "Non-main leader ${nonMain.uid} must not retain successorUid",
                "",
                nonMain.successorUid
            )
        }
    }

    @Test
    fun `happy path transfers leadership atomically, sets succeededFromUid, and preserves invariants`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2", successorUid = "stale-uid"))

        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertEquals(Result.success(true), result)
        assertEquals(1, store.commitLog.size)
        val oldAfter = store.getSnapshot("main-1")!!
        val newAfter = store.getSnapshot("leader-2")!!
        assertFalse(oldAfter.isMainLeader)
        assertEquals("", oldAfter.successorUid)
        assertTrue(newAfter.isMainLeader)
        assertEquals("", newAfter.successorUid)
        assertEquals("main-1", store.getExtraField("leader-2", LeaderFields.SUCCEEDED_FROM_UID))
        assertSingleMainLeaderInvariant(store)
    }

    @Test
    fun `returns false without writes when current leader is missing, pending, or already main`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-pending"))
        store.seedLeader(leader(uid = "leader-pending", status = LeaderFields.STATUS_PENDING))
        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })

        assertEquals(Result.success(false), executor.checkAndExecute("missing-uid"))
        assertEquals(Result.success(false), executor.checkAndExecute("leader-pending"))
        assertEquals(Result.success(false), executor.checkAndExecute("main-1"))
        assertTrue(store.commitLog.isEmpty())
    }

    @Test
    fun `returns false without writes when old main is active or lastSeen is zero or caller not successor`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2", lastSeenMillis = currentTime - 1_000L))
        store.seedLeader(leader(uid = "leader-2"))
        store.seedLeader(leader(uid = "leader-3"))
        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })

        assertEquals(Result.success(false), executor.checkAndExecute("leader-2"))
        assertEquals(Result.success(false), executor.checkAndExecute("leader-3"))

        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2", lastSeenMillis = 0L))
        assertEquals(Result.success(false), executor.checkAndExecute("leader-2"))
        assertTrue(store.commitLog.isEmpty())
    }

    @Test
    fun `Race A - old main wakes up and writes fresh lastSeen before transaction re-read`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))

        // Simulate getMainLeaders returning stale server view while transaction reads fresh store
        val stalePreCheckStore = object : com.example.data.auth.LeaderStore by store {
            override suspend fun getMainLeaders(fromServer: Boolean): List<Leader> {
                val snapshot = store.getMainLeaders(fromServer)
                // Mutate backing store AFTER pre-check snapshot is captured
                store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2", lastSeenMillis = currentTime))
                return snapshot
            }
        }

        val executor = LeadershipSuccessionExecutor(stalePreCheckStore, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertEquals(Result.success(false), result)
        assertTrue(store.commitLog.isEmpty())
        assertTrue(store.getSnapshot("main-1")!!.isMainLeader)
        assertFalse(store.getSnapshot("leader-2")!!.isMainLeader)
        assertSingleMainLeaderInvariant(store)
    }

    @Test
    fun `Race B - manual leadership transfer happens before transaction re-read`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))
        store.seedLeader(leader(uid = "leader-3"))

        val racingStore = object : com.example.data.auth.LeaderStore by store {
            override suspend fun getMainLeaders(fromServer: Boolean): List<Leader> {
                val snapshot = store.getMainLeaders(fromServer)
                // Manual transfer completes before transaction starts
                store.seedLeader(mainLeader(uid = "main-1", successorUid = "", isMainLeader = false))
                store.seedLeader(leader(uid = "leader-3", isMainLeader = true))
                return snapshot
            }
        }

        val executor = LeadershipSuccessionExecutor(racingStore, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertEquals(Result.success(false), result)
        assertTrue(store.commitLog.isEmpty())
        assertSingleMainLeaderInvariant(store)
        assertTrue(store.getSnapshot("leader-3")!!.isMainLeader)
    }

    @Test
    fun `Race C - main leader changes successorUid to someone else before transaction re-read`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))
        store.seedLeader(leader(uid = "leader-3"))

        val racingStore = object : com.example.data.auth.LeaderStore by store {
            override suspend fun getMainLeaders(fromServer: Boolean): List<Leader> {
                val snapshot = store.getMainLeaders(fromServer)
                store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-3"))
                return snapshot
            }
        }

        val executor = LeadershipSuccessionExecutor(racingStore, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertEquals(Result.success(false), result)
        assertTrue(store.commitLog.isEmpty())
        assertTrue(store.getSnapshot("main-1")!!.isMainLeader)
        assertFalse(store.getSnapshot("leader-2")!!.isMainLeader)
        assertSingleMainLeaderInvariant(store)
    }

    @Test
    fun `two main leaders exist and only the second names caller`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "someone-else"))
        store.seedLeader(mainLeader(uid = "main-2", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))

        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertEquals(Result.success(true), result)
        assertFalse(store.getSnapshot("main-2")!!.isMainLeader)
        assertTrue(store.getSnapshot("leader-2")!!.isMainLeader)
        assertEquals("main-2", store.getExtraField("leader-2", LeaderFields.SUCCEEDED_FROM_UID))
    }

    @Test
    fun `retries on single transaction version conflict when state remains eligible and succeeds`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))

        var hookedOnce = false
        store.beforeCommitHook = { s ->
            if (!hookedOnce) {
                hookedOnce = true
                // External update touches main-1 with still-expired timestamp, causing version bump
                s.seedLeader(
                    mainLeader(
                        uid = "main-1",
                        successorUid = "leader-2",
                        lastSeenMillis = expiredLastSeen + 1_000L
                    )
                )
            }
        }

        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertEquals(Result.success(true), result)
        assertEquals(1, store.commitLog.size)
        assertSingleMainLeaderInvariant(store)
    }

    @Test
    fun `returns failure and preserves store when conflicts exhaust max retries`() = runTest {
        val store = InMemoryLeaderStore(maxRetries = 3)
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))

        store.beforeCommitHook = { s ->
            val prev = s.getSnapshot("main-1")!!
            s.seedLeader(prev.copy(lastSeenMillis = prev.lastSeenMillis + 1L))
        }

        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertTrue(result.isFailure)
        assertTrue(store.commitLog.isEmpty())
        assertTrue(store.getSnapshot("main-1")!!.isMainLeader)
        assertFalse(store.getSnapshot("leader-2")!!.isMainLeader)
    }

    @Test
    fun `returns failure and rolls back buffered writes when hook throws runtime exception`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))
        store.beforeCommitHook = { throw IllegalStateException("Simulated network error") }

        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })
        val result = executor.checkAndExecute("leader-2")

        assertTrue(result.isFailure)
        assertTrue(store.commitLog.isEmpty())
        assertTrue(store.getSnapshot("main-1")!!.isMainLeader)
        assertFalse(store.getSnapshot("leader-2")!!.isMainLeader)
    }

    @Test
    fun `rethrows CancellationException without wrapping in Result failure`() = runTest {
        val store = InMemoryLeaderStore()
        store.seedLeader(mainLeader(uid = "main-1", successorUid = "leader-2"))
        store.seedLeader(leader(uid = "leader-2"))
        store.beforeCommitHook = { throw CancellationException("Coroutine cancelled") }

        val executor = LeadershipSuccessionExecutor(store, clock = { currentTime })
        try {
            executor.checkAndExecute("leader-2")
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }
        assertTrue(store.commitLog.isEmpty())
    }
}
