package com.example

import com.example.presentation.common.InFlightGuard
import com.example.presentation.common.launchGuarded
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InFlightGuardTest {

    @Test
    fun `tryAcquire and release track distinct keys independently`() {
        val guard = InFlightGuard()

        assertTrue(guard.tryAcquire("k1"))
        assertTrue(guard.isInFlight("k1"))
        assertFalse(guard.tryAcquire("k1"))

        assertTrue(guard.tryAcquire("k2"))
        assertTrue(guard.isInFlight("k2"))

        guard.release("k1")
        assertFalse(guard.isInFlight("k1"))
        assertTrue(guard.isInFlight("k2"))
        assertTrue(guard.tryAcquire("k1"))
    }

    @Test
    fun `run skips duplicate key, invokes onBusy, and releases on exception`() = runTest {
        val guard = InFlightGuard()
        val gate = CompletableDeferred<Unit>()
        var busyCount = 0

        val first = async {
            guard.run(key = "save") {
                gate.await()
                "done"
            }
        }
        runCurrent()

        val duplicate = guard.run(key = "save", onBusy = { busyCount++ }) {
            "should_not_run"
        }
        assertNull(duplicate)
        assertEquals(1, busyCount)
        assertTrue(guard.isInFlight("save"))

        gate.complete(Unit)
        assertEquals("done", first.await())
        assertFalse(guard.isInFlight("save"))

        val failure = runCatching {
            guard.run<Unit>(key = "save") {
                throw IllegalStateException("boom")
            }
        }
        assertTrue(failure.isFailure)
        assertFalse(guard.isInFlight("save"))

        val afterError = guard.run(key = "save") { "recovered" }
        assertEquals("recovered", afterError)
    }

    @Test
    fun `launchGuarded blocks concurrent same-key launch and releases on completion and failure`() = runTest {
        val guard = InFlightGuard()
        val gate = CompletableDeferred<Unit>()
        var executed = 0
        var busyCount = 0

        val job1 = launchGuarded(guard, key = "op_a", onBusy = { busyCount++ }) {
            executed++
            gate.await()
        }
        assertNotNull(job1)
        runCurrent()
        assertTrue(guard.isInFlight("op_a"))

        val job2 = launchGuarded(guard, key = "op_a", onBusy = { busyCount++ }) {
            executed++
        }
        assertNull(job2)
        assertEquals(1, busyCount)

        var otherExecuted = false
        val jobOther = launchGuarded(guard, key = "op_b") {
            otherExecuted = true
        }
        assertNotNull(jobOther)
        runCurrent()
        assertTrue(otherExecuted)
        assertFalse(guard.isInFlight("op_b"))

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, executed)
        assertFalse(guard.isInFlight("op_a"))

        // Cancelled coroutine must also release the key
        val neverEnding = CompletableDeferred<Unit>()
        val jobCancel = launchGuarded(guard, key = "op_cancel") {
            neverEnding.await()
        }
        assertNotNull(jobCancel)
        runCurrent()
        assertTrue(guard.isInFlight("op_cancel"))
        jobCancel!!.cancel()
        advanceUntilIdle()
        assertFalse(guard.isInFlight("op_cancel"))

        val jobReacquire = launchGuarded(guard, key = "op_cancel") {
            executed++
        }
        assertNotNull(jobReacquire)
        advanceUntilIdle()
        assertEquals(2, executed)
        assertFalse(guard.isInFlight("op_cancel"))
    }
}
