package com.example.domain.auth

/**
 * Pure policy governing when a leader's lastSeenMillis heartbeat should be written.
 */
object HeartbeatPolicy {
    const val MIN_INTERVAL_MILLIS = 15L * 60 * 1000
    const val BACKOFF_AFTER_FAILURE_MILLIS = 5L * 60 * 1000

    fun shouldSend(
        uid: String,
        lastSuccessUid: String?,
        lastSuccessAtMillis: Long,
        lastAttemptAtMillis: Long,
        lastAttemptFailed: Boolean,
        nowMillis: Long,
        force: Boolean,
        inFlight: Boolean
    ): Boolean {
        if (inFlight) return false
        if (force) return true
        if (lastAttemptFailed &&
            nowMillis >= lastAttemptAtMillis &&
            (nowMillis - lastAttemptAtMillis) < BACKOFF_AFTER_FAILURE_MILLIS
        ) {
            return false
        }
        if (uid != lastSuccessUid) return true
        if (nowMillis < lastSuccessAtMillis) return true
        return (nowMillis - lastSuccessAtMillis) >= MIN_INTERVAL_MILLIS
    }
}
