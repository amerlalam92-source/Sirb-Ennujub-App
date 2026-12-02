package com.example

import com.example.domain.common.UserFacingException
import com.example.presentation.common.UserErrorMapper
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.mockito.Mockito.mock

class UserErrorMapperTest {

    private val fallback = "حدث خطأ غير متوقع"

    @Test
    fun `null throwable returns fallback`() {
        assertEquals(fallback, UserErrorMapper.toArabic(null, fallback))
    }

    @Test
    fun `UserFacingException direct and nested preserve Arabic message and blank falls back`() {
        assertEquals(
            "لا يمكن حذف النشاط",
            UserErrorMapper.toArabic(UserFacingException("  لا يمكن حذف النشاط "), fallback)
        )
        assertEquals(
            "رسالة داخلية واضحة",
            UserErrorMapper.toArabic(
                RuntimeException("Raw technical wrapper", UserFacingException("رسالة داخلية واضحة")),
                fallback
            )
        )
        assertEquals(fallback, UserErrorMapper.toArabic(UserFacingException("   "), fallback))
    }

    @Test
    fun `Firestore exceptions map to Arabic and never leak English exception messages`() {
        val codesAndExpected = listOf(
            Code.PERMISSION_DENIED to "ليس لديك صلاحية تنفيذ هذه العملية",
            Code.UNAVAILABLE to "تعذر الاتصال بالخادم، يرجى التحقق من الإنترنت والمحاولة مجدداً",
            Code.DEADLINE_EXCEEDED to "تعذر الاتصال بالخادم، يرجى التحقق من الإنترنت والمحاولة مجدداً",
            Code.NOT_FOUND to "العنصر المطلوب غير موجود أو تم حذفه مسبقاً",
            Code.FAILED_PRECONDITION to "تعارض في البيانات، يرجى تحديث الصفحة والمحاولة مجدداً",
            Code.ABORTED to "تعارض في البيانات، يرجى تحديث الصفحة والمحاولة مجدداً",
            Code.UNAUTHENTICATED to "انتهت جلستك، يرجى تسجيل الدخول مجدداً"
        )

        codesAndExpected.forEach { (code, expected) ->
            val ex = FirebaseFirestoreException("English internal error for $code", code)
            assertEquals(expected, UserErrorMapper.toArabic(ex, fallback))
            assertEquals(expected, UserErrorMapper.toArabic(RuntimeException("outer", ex), fallback))
        }

        val unmapped = FirebaseFirestoreException("Internal SQL error", Code.INTERNAL)
        val unmappedMsg = UserErrorMapper.toArabic(unmapped, fallback)
        assertEquals(fallback, unmappedMsg)
        assertFalse(unmappedMsg.contains("SQL"))
    }

    @Test
    fun `network exceptions map to Arabic network message and unknown English errors return fallback`() {
        val expectedNet = "تعذر الاتصال بالشبكة، يرجى التحقق من الإنترنت والمحاولة لاحقاً"
        listOf(
            IOException("broken pipe"),
            UnknownHostException("firestore.googleapis.com"),
            SocketTimeoutException("read timed out"),
            TimeoutException("timeout"),
            mock(FirebaseNetworkException::class.java)
        ).forEach { ex ->
            assertEquals(expectedNet, UserErrorMapper.toArabic(ex, fallback))
        }

        val unknown = IllegalStateException("NullPointerException at Foo.bar(Foo.kt:42)")
        assertEquals(fallback, UserErrorMapper.toArabic(unknown, fallback))
    }
}
