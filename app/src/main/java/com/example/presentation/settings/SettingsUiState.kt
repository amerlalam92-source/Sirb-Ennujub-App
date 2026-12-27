package com.example.presentation.settings

import com.example.domain.auth.Leader
import com.example.domain.evaluation.EvaluationCriteria
import com.example.domain.finance.FinanceMaintenanceReport

enum class FinanceField {
    PRESENT_AMOUNT,
    LATE_AMOUNT,
    VERY_LATE_AMOUNT,
    ABSENT_EXCUSED_AMOUNT,
    ABSENT_UNEXCUSED_AMOUNT,
    OPENING_BALANCE
}

data class SettingsUiState(
    // سلم التنقيط الكشفي الجديد (Base 10 + Modifiers)
    val basePoints: Int = 10,
    val earlyBonus: Int = 2,
    val lateDeduction: Int = 3,
    val veryLateDeduction: Int = 8,
    val excusedDeduction: Int = 6,
    val unexcusedDeduction: Int = 10,
    val kafaaBadgePoints: Int = 10,
    val extraHobbyBadgePoints: Int = 5,
    val isLoadingPoints: Boolean = false,
    val isSavingPoints: Boolean = false,

    // معايير التقييم الديناميكية (Dynamic Evaluation Criteria)
    val criteriaList: List<EvaluationCriteria> = emptyList(),
    val isLoadingCriteria: Boolean = false,
    val isSavingCriteria: Boolean = false,
    val isAddCriteriaDialogOpen: Boolean = false,
    val pendingDeleteCriteria: EvaluationCriteria? = null,
    val isDeletingCriteria: Boolean = false,

    // إعدادات المالية والاشتراكات (Finance settings)
    val presentAmount: String = "20",
    val lateAmount: String = "30",
    val veryLateAmount: String = "40",
    val absentExcusedAmount: String = "20",
    val absentUnexcusedAmount: String = "50",
    val openingBalance: String = "0",
    val isLoadingFinance: Boolean = false,
    val isSavingFinance: Boolean = false,
    val isCleaningOrphanedRecords: Boolean = false,
    val isCleanOrphanedDialogOpen: Boolean = false,

    // حذف الحساب ونقل الرئاسة
    val showDeleteAccountDialog: Boolean = false,
    val showTransferLeadershipDialog: Boolean = false,
    val availableLeadersForTransfer: List<Leader> = emptyList(),
    val isDeletingAccount: Boolean = false,

    // صيانة البيانات والحالات العامة
    val isRecalculatingAttendance: Boolean = false,
    val isReconcilingFinance: Boolean = false,
    val isRemovingSchoolField: Boolean = false,
    val financeMaintenanceReport: FinanceMaintenanceReport? = null,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isSavingTerms: Boolean = false,

    // صلاحية القائد الرئيسي وخليفته
    val isMainLeader: Boolean = false,
    val currentLeaderUid: String = "",
    val successorUid: String = "",
    val approvedLeadersForSuccession: List<Leader> = emptyList(),
    val isSavingSuccessor: Boolean = false,

    // تذكيرات الأنشطة القادمة
    val remindersEnabled: Boolean = false,
    val remindDayBefore: Boolean = true,
    val remindSameDay: Boolean = true,
    val notificationsAllowed: Boolean = true,
    val remindersPermissionDenied: Boolean = false
) {
    // خصائص مشتقة للمجموع النهائي لكل حالة حضور
    val presentPoints: Int get() = basePoints + earlyBonus
    val latePoints: Int get() = basePoints - lateDeduction
    val veryLatePoints: Int get() = basePoints - veryLateDeduction
    val absentExcusedPoints: Int get() = basePoints - excusedDeduction
    val absentUnexcusedPoints: Int get() = basePoints - unexcusedDeduction
}

sealed interface SettingsEvent {
    data class ShowMessage(val message: String) : SettingsEvent
    data class AccountDeleted(val message: String = "تم حذف الحساب بنجاح") : SettingsEvent
}
