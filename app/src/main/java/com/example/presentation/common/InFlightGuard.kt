package com.example.presentation.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * حارس لمنع تكرار تنفيذ العمليات غير المتزامنة (Double-submit / In-flight concurrency guard).
 */
class InFlightGuard {
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()

    fun tryAcquire(key: String = DEFAULT_KEY): Boolean = inFlightKeys.add(key)

    fun release(key: String = DEFAULT_KEY) {
        inFlightKeys.remove(key)
    }

    fun isInFlight(key: String = DEFAULT_KEY): Boolean = inFlightKeys.contains(key)

    suspend inline fun <T> run(
        key: String = DEFAULT_KEY,
        onBusy: () -> Unit = {},
        crossinline block: suspend () -> T
    ): T? {
        if (!tryAcquire(key)) {
            onBusy()
            return null
        }
        return try {
            block()
        } finally {
            release(key)
        }
    }

    companion object {
        const val DEFAULT_KEY = "default"
    }
}

/**
 * إطلاق عملية في [CoroutineScope] محمية عبر [InFlightGuard] لمنع النقر المتكرر أو التداخل.
 */
fun CoroutineScope.launchGuarded(
    guard: InFlightGuard,
    key: String = InFlightGuard.DEFAULT_KEY,
    onBusy: () -> Unit = {},
    block: suspend CoroutineScope.() -> Unit
): Job? {
    if (!guard.tryAcquire(key)) {
        onBusy()
        return null
    }
    val released = AtomicBoolean(false)
    fun releaseOnce() {
        if (released.compareAndSet(false, true)) {
            guard.release(key)
        }
    }
    return try {
        val job = launch {
            try {
                block()
            } finally {
                releaseOnce()
            }
        }
        job.invokeOnCompletion { releaseOnce() }
        job
    } catch (t: Throwable) {
        releaseOnce()
        throw t
    }
}
