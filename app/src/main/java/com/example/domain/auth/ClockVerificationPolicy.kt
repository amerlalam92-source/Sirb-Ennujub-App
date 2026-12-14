package com.example.domain.auth

import kotlin.math.abs

/**
 * Pure policy verifying whether a previous server-validated wall-clock check
 * can still be trusted using monotonic elapsed time drift and max age bounds.
 */
object ClockVerificationPolicy {

    const val DEFAULT_MAX_AGE_MILLIS: Long = 15L * 60 * 1000
    const val DEFAULT_TOLERANCE_MILLIS: Long = 60_000L

    fun isStillValid(
        verifiedAtWallMillis: Long,
        verifiedAtElapsedMillis: Long,
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
        toleranceMillis: Long = DEFAULT_TOLERANCE_MILLIS
    ): Boolean {
        if (verifiedAtWallMillis <= 0L || verifiedAtElapsedMillis < 0L) return false
        val elapsedDelta = nowElapsedMillis - verifiedAtElapsedMillis
        if (elapsedDelta < 0L || elapsedDelta > maxAgeMillis) return false
        val wallDelta = nowWallMillis - verifiedAtWallMillis
        return abs(wallDelta - elapsedDelta) <= toleranceMillis
    }
}
