package com.example.domain.auth

import com.example.domain.common.UserFacingException

/**
 * سياسة التحقق من شروط نقل الرئاسة الكشفية بشكل آمن وذري.
 */
object LeadershipTransferPolicy {
    const val ERROR_SAME_UID = "لا يمكن نقل الرئاسة إلى نفس الحساب"
    const val ERROR_NOT_MAIN_LEADER = "نقل الرئاسة متاح للقائد الرئيسي فقط"
    const val ERROR_TARGET_MISSING = "القائد المحدد غير موجود"
    const val ERROR_TARGET_NOT_APPROVED = "يجب أن يكون القائد الجديد معتمدًا"

    fun validate(
        currentUid: String,
        currentIsApproved: Boolean,
        currentIsMain: Boolean,
        targetUid: String,
        targetExists: Boolean,
        targetStatus: String?
    ): Result<Unit> {
        if (currentUid == targetUid) {
            return Result.failure(UserFacingException(ERROR_SAME_UID))
        }
        if (!currentIsApproved || !currentIsMain) {
            return Result.failure(UserFacingException(ERROR_NOT_MAIN_LEADER))
        }
        if (!targetExists) {
            return Result.failure(UserFacingException(ERROR_TARGET_MISSING))
        }
        if (targetStatus != "approved") {
            return Result.failure(UserFacingException(ERROR_TARGET_NOT_APPROVED))
        }
        return Result.success(Unit)
    }
}
