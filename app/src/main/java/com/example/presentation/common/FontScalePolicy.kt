package com.example.presentation.common

/**
 * سياسة تقييد مقياس خط النظام (Font Scale) بين 1.0f و 1.3f
 * للسماح بتكبير النص بشكل مريح دون كسر أو قص التخطيطات العربية.
 */
object FontScalePolicy {
    const val MIN = 1.0f
    const val MAX = 1.3f

    fun clamp(systemFontScale: Float): Float {
        if (systemFontScale.isNaN()) return MIN
        return systemFontScale.coerceIn(MIN, MAX)
    }
}
