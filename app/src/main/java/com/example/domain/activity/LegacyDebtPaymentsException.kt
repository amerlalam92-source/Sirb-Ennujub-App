package com.example.domain.activity

import com.example.domain.common.UserFacingException

/**
 * Exception raised when deleting an activity would impact legacy financial records or
 * un-allocated legacy debt payments and explicit main-leader confirmation is required.
 */
class LegacyDebtPaymentsException(
    val legacyCount: Int,
    val legacyTotalAmount: Int,
    message: String = DEFAULT_MESSAGE,
    cause: Throwable? = null
) : UserFacingException(message, cause) {

    companion object {
        const val DEFAULT_MESSAGE =
            "لا يمكن حذف هذا النشاط لاحتوائه على دفعات قديمة. يرجى تصحيح الأرصدة يدوياً أولاً لحماية البيانات."
    }
}
