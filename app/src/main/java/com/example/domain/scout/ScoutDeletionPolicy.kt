package com.example.domain.scout

import com.example.domain.common.UserFacingException

/**
 * سياسة التحقق قبل الحذف النهائي للشبل لحماية السجلات المرتبطة (المالية، التقييمات، القرآن، الحضور).
 */
object ScoutDeletionPolicy {

    data class LinkedRecordsSummary(
        val hasSubscriptions: Boolean = false,
        val hasTransactions: Boolean = false,
        val hasEvaluations: Boolean = false,
        val hasQuranEnrollment: Boolean = false,
        val hasAttendance: Boolean = false,
        val hasAcademicResults: Boolean = false
    ) {
        val hasAnyLinkedRecord: Boolean
            get() = hasSubscriptions ||
                hasTransactions ||
                hasEvaluations ||
                hasQuranEnrollment ||
                hasAttendance ||
                hasAcademicResults
    }

    const val MESSAGE_BLOCKED_BY_LINKED_RECORDS =
        "لا يمكن حذف هذا الشبل نهائياً لوجود سجلات مرتبطة به (حضور أو مالية أو تقييمات أو مدرسة قرآنية أو نتائج دراسية). يرجى أرشفة الشبل بدلاً من الحذف للحفاظ على سلامة السجلات."

    const val MESSAGE_SERVER_CHECK_FAILED =
        "تعذر التحقق من سجلات الشبل على الخادم قبل الحذف، يرجى التحقق من اتصال الإنترنت والمحاولة مجدداً أو استخدام خيار الأرشفة."

    fun validateCanDelete(summary: LinkedRecordsSummary): Result<Unit> {
        return if (summary.hasAnyLinkedRecord) {
            Result.failure(UserFacingException(MESSAGE_BLOCKED_BY_LINKED_RECORDS))
        } else {
            Result.success(Unit)
        }
    }

    fun serverCheckFailure(cause: Throwable? = null): UserFacingException {
        return UserFacingException(MESSAGE_SERVER_CHECK_FAILED, cause)
    }
}
