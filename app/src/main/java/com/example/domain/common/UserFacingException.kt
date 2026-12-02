package com.example.domain.common

/**
 * استثناء برسالة عربية واضحة موجهة مباشرة للمستخدم دون تفاصيل تقنية داخلية.
 */
class UserFacingException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
