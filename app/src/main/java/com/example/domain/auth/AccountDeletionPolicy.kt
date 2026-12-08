package com.example.domain.auth

/**
 * سياسة التحقق من أهلية حذف الحساب الكشفي (Account Deletion Policy).
 * تمنع حذف حساب القائد الرئيسي قبل نقل الرئاسة لقائد آخر.
 */
object AccountDeletionPolicy {
    const val REQUIRE_TRANSFER_MESSAGE = "يجب نقل الرئاسة إلى قائد آخر قبل حذف الحساب"

    sealed interface Decision {
        object Proceed : Decision
        object RequireTransfer : Decision
    }

    fun decide(isMainLeader: Boolean): Decision {
        return if (isMainLeader) Decision.RequireTransfer else Decision.Proceed
    }
}
