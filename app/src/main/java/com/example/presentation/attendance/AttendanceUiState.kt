package com.example.presentation.attendance

import com.example.domain.activity.Activity
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceStatus
import com.example.domain.scout.Scout

/**
 * حالات واجهة اختيار النشاط لتسجيل الحضور
 */
sealed interface AttendancePickerUiState {
    data object Loading : AttendancePickerUiState
    data class Success(
        val activities: List<Activity> = emptyList(),
        val recordedActivityIds: Set<String> = emptySet()
    ) : AttendancePickerUiState
    data class Error(val message: String) : AttendancePickerUiState
}

enum class FinishOutcome {
    CONFIRMED,
    PENDING_SYNC
}

/**
 * حالة استمارة الحضور المتسلسلة (Wizard)
 */
data class AttendanceEntryUiState(
    val activity: Activity? = null,
    val scoutsQueue: List<Scout> = emptyList(),
    val currentIndex: Int = 0,
    val recordedStatuses: Map<String, AttendanceStatus> = emptyMap(),
    val pointsSettings: AttendancePointsSettings = AttendancePointsSettings(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isFinishing: Boolean = false,
    val localWritesDispatched: Boolean = true,
    val pendingServerConfirmationCount: Int = 0,
    val pendingSyncCount: Int = 0,
    val isFinished: Boolean = false,
    val errorMessage: String? = null,
    val isFinanceSectionVisible: Boolean = false,
    val previousDebtRequired: Int = 0,
    val previousDebtPaid: Int = 0,
    val todaySubRequired: Int = 0,
    val todaySubPaid: Int = 0,
    val totalPaidToday: Int = 0,
    val overpaymentCredit: Int = 0,
    val quickInputAmount: String = "",
    val selectedStatus: AttendanceStatus? = null,
    val canPay: Boolean = false,
    val snackbarMessage: String? = null,
    val failedSaveCount: Int = 0,
    val failedSaveError: String? = null,
    val pendingStatusChange: AttendanceStatus? = null,
    val statusChangeWarningAmount: Int = 0
) {
    val currentScoutDebt: Int
        get() = previousDebtRequired

    val todayRequiredAmount: Int
        get() = todaySubRequired

    val paidAmountInput: String
        get() = if (totalPaidToday > 0) totalPaidToday.toString() else ""
    val currentScout: Scout?
        get() = scoutsQueue.getOrNull(currentIndex)

    val currentStatus: AttendanceStatus?
        get() = selectedStatus ?: currentScout?.let { recordedStatuses[it.id] }

    val totalScouts: Int
        get() = scoutsQueue.size

    val isFirst: Boolean
        get() = currentIndex == 0

    val isLast: Boolean
        get() = scoutsQueue.isNotEmpty() && currentIndex >= scoutsQueue.size - 1
}
