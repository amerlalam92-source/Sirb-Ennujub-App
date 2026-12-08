package com.example.domain.auth

/**
 * سياسة التحقق من حداثة تسجيل الدخول قبل تنفيذ إجراءات حساسة مثل حذف الحساب.
 */
object RecentLoginPolicy {
    const val WINDOW_MS = 240_000L

    fun isRecentEnough(
        authTimestampMillis: Long,
        nowMillis: Long,
        windowMs: Long = WINDOW_MS
    ): Boolean {
        if (authTimestampMillis <= 0L) return false
        return nowMillis - authTimestampMillis <= windowMs
    }
}
