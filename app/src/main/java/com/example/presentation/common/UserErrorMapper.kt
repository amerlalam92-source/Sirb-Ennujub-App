package com.example.presentation.common

import com.example.domain.common.UserFacingException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/**
 * محوّل أخطاء موحد إلى رسائل عربية واضحة ومفهومة للمستخدم.
 */
object UserErrorMapper {

    fun toArabic(throwable: Throwable?, fallback: String): String {
        if (throwable == null) return fallback

        findUserFacingException(throwable)?.let { userFacing ->
            val msg = userFacing.message?.trim()
            if (!msg.isNullOrEmpty()) return msg
            return fallback
        }

        val mappedDirect = mapException(throwable)
        if (mappedDirect != null) return mappedDirect

        val root = unwrapCause(throwable)
        if (root !== throwable) {
            val mappedRoot = mapException(root)
            if (mappedRoot != null) return mappedRoot
        }

        return fallback
    }

    private fun mapException(t: Throwable): String? = when (t) {
        is FirebaseFirestoreException -> when (t.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "ليس لديك صلاحية تنفيذ هذه العملية"
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "تعذر الاتصال بالخادم، يرجى التحقق من الإنترنت والمحاولة مجدداً"
            FirebaseFirestoreException.Code.NOT_FOUND ->
                "العنصر المطلوب غير موجود أو تم حذفه مسبقاً"
            FirebaseFirestoreException.Code.FAILED_PRECONDITION,
            FirebaseFirestoreException.Code.ABORTED ->
                "تعارض في البيانات، يرجى تحديث الصفحة والمحاولة مجدداً"
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "انتهت جلستك، يرجى تسجيل الدخول مجدداً"
            else -> null
        }
        is FirebaseNetworkException,
        is UnknownHostException,
        is SocketTimeoutException,
        is TimeoutException,
        is IOException ->
            "تعذر الاتصال بالشبكة، يرجى التحقق من الإنترنت والمحاولة لاحقاً"
        else -> null
    }

    private fun findUserFacingException(t: Throwable): UserFacingException? {
        var cur: Throwable? = t
        val seen = HashSet<Throwable>()
        while (cur != null && seen.add(cur)) {
            if (cur is UserFacingException) return cur
            cur = cur.cause
        }
        return null
    }

    private fun unwrapCause(t: Throwable): Throwable {
        var cur = t
        val seen = HashSet<Throwable>()
        while (cur.cause != null && cur.cause !== cur && seen.add(cur)) {
            cur = cur.cause!!
        }
        return cur
    }
}
