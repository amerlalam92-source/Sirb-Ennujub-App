package com.example.domain.auth

/**
 * Throttles automatic leadership succession checks per user session.
 * Not thread-safe; intended for main-thread UI/effect usage.
 */
class SuccessionCheckThrottle(
    private val minIntervalMillis: Long = 6L * 60 * 60 * 1000,   // after a SUCCESSFUL check
    private val retryAfterFailureMillis: Long = 60_000L          // after a FAILED check
) {
    private var lastUid: String? = null
    private var lastRecordedAtMillis: Long = 0L
    private var lastSucceeded: Boolean = false

    fun shouldCheck(uid: String, nowMillis: Long): Boolean {
        val recordedUid = lastUid ?: return true
        if (recordedUid != uid) return true
        if (nowMillis < lastRecordedAtMillis) return true
        val elapsed = nowMillis - lastRecordedAtMillis
        val requiredInterval = if (lastSucceeded) minIntervalMillis else retryAfterFailureMillis
        return elapsed >= requiredInterval
    }

    fun record(uid: String, nowMillis: Long, success: Boolean) {
        lastUid = uid
        lastRecordedAtMillis = nowMillis
        lastSucceeded = success
    }

    fun reset() {
        lastUid = null
        lastRecordedAtMillis = 0L
        lastSucceeded = false
    }
}
