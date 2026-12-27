package com.example.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.activity.ActivityRepository
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.usecases.ObservePointsSettingsUseCase
import com.example.domain.attendance.usecases.UpdatePointsSettingsUseCase
import com.example.domain.auth.AccountDeletionPolicy
import com.example.domain.auth.AuthRepository
import com.example.domain.evaluation.CriteriaType
import com.example.domain.evaluation.EvaluationCriteria
import com.example.domain.evaluation.usecases.AddCriteriaUseCase
import com.example.domain.evaluation.usecases.ArchiveCriteriaUseCase
import com.example.domain.evaluation.usecases.DeleteCriteriaUseCase
import com.example.domain.evaluation.usecases.ObserveCriteriaUseCase
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSettings
import com.example.domain.scout.ScoutRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import com.example.domain.settings.BrandingRepository
import com.example.domain.settings.CustomTerms
import com.example.domain.settings.TermsRepository
import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.example.data.preferences.ReminderPreferences
import com.example.data.settings.LocalSettingsCache
import com.example.presentation.common.InFlightGuard
import com.example.presentation.common.UserErrorMapper
import com.example.presentation.common.launchGuarded
import com.example.reminders.ActivityReminderScheduler
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val observePointsSettingsUseCase: ObservePointsSettingsUseCase,
    private val updatePointsSettingsUseCase: UpdatePointsSettingsUseCase,
    private val financeRepository: FinanceRepository,
    private val observeCriteriaUseCase: ObserveCriteriaUseCase,
    private val addCriteriaUseCase: AddCriteriaUseCase,
    private val archiveCriteriaUseCase: ArchiveCriteriaUseCase,
    private val deleteCriteriaUseCase: DeleteCriteriaUseCase,
    private val authRepository: AuthRepository,
    private val brandingRepository: BrandingRepository,
    private val termsRepository: TermsRepository,
    private val activityRepository: ActivityRepository,
    private val reminderPreferences: ReminderPreferences? = null,
    private val reminderScheduler: ActivityReminderScheduler? = null,
    private val notificationsAllowedProvider: () -> Boolean = { true },
    private val scoutRepository: ScoutRepository? = null
) : ViewModel() {

    private val _isMainLeader = MutableStateFlow(false)
    val isMainLeader: StateFlow<Boolean> = _isMainLeader.asStateFlow()

    private val _currentTerms = MutableStateFlow(CustomTerms())
    val currentTerms: StateFlow<CustomTerms> = _currentTerms.asStateFlow()

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            isLoading = true,
            isLoadingPoints = true,
            isLoadingFinance = true,
            isLoadingCriteria = true
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SettingsEvent>()
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    private val actionGuard = InFlightGuard()

    init {
        // مراقبة حالة القائد الحالي (هل هو قائد رئيسي وخليفته المحدد)
        viewModelScope.launch {
            authRepository.observeCurrentLeader().collect { leader ->
                val isMain = leader?.isMainLeader == true
                val uid = leader?.uid.orEmpty()
                val successorUid = leader?.successorUid.orEmpty()
                _isMainLeader.value = isMain
                _uiState.update { current ->
                    current.copy(
                        isMainLeader = isMain,
                        currentLeaderUid = uid,
                        successorUid = successorUid,
                        approvedLeadersForSuccession = current.approvedLeadersForSuccession.filter { it.uid != uid }
                    )
                }
            }
        }
        // مراقبة قائمة القادة المعتمدين لاختيار خليفة القائد الرئيسي
        viewModelScope.launch {
            try {
                authRepository.observeApprovedLeaders()
                    .catch { /* تجاهل خطأ دفق القادة عند عدم التوفر */ }
                    .collect { approved ->
                        _uiState.update { current ->
                            current.copy(
                                approvedLeadersForSuccession = approved.filter {
                                    it.uid.isNotBlank() && it.uid != current.currentLeaderUid
                                }
                            )
                        }
                    }
            } catch (_: Exception) {
                // تجاهل عند عدم توفر الدفق في الاختبارات الوهمية
            }
        }
        // مراقبة الكلمات والمصطلحات المخصصة
        viewModelScope.launch {
            termsRepository.observeTerms().collect { terms ->
                _currentTerms.value = terms
            }
        }
        // مراقبة إعدادات سلم التنقيط الكشفي (Base 10 + Modifiers)
        viewModelScope.launch {
            observePointsSettingsUseCase().collect { settings ->
                _uiState.update {
                    it.copy(
                        basePoints = settings.basePoints,
                        earlyBonus = settings.earlyBonus,
                        lateDeduction = settings.lateDeduction,
                        veryLateDeduction = settings.veryLateDeduction,
                        excusedDeduction = settings.excusedDeduction,
                        unexcusedDeduction = settings.unexcusedDeduction,
                        kafaaBadgePoints = settings.kafaaBadgePoints,
                        extraHobbyBadgePoints = settings.extraHobbyBadgePoints,
                        isLoadingPoints = false,
                        isLoading = false
                    )
                }
            }
        }

        // مراقبة معايير التقييم الديناميكية للأشبال
        viewModelScope.launch {
            observeCriteriaUseCase().collect { criteria ->
                _uiState.update {
                    it.copy(
                        criteriaList = criteria,
                        isLoadingCriteria = false
                    )
                }
            }
        }

        // مراقبة إعدادات المالية ومبالغ الاشتراكات الافتراضية
        viewModelScope.launch {
            financeRepository.observeSettings().collect { financeSettings ->
                _uiState.update {
                    it.copy(
                        presentAmount = financeSettings.presentAmount.toString(),
                        lateAmount = financeSettings.lateAmount.toString(),
                        veryLateAmount = financeSettings.veryLateAmount.toString(),
                        absentExcusedAmount = if (financeSettings.absentExcusedAmount == 40) "20" else financeSettings.absentExcusedAmount.toString(),
                        absentUnexcusedAmount = financeSettings.absentUnexcusedAmount.toString(),
                        openingBalance = financeSettings.openingBalance.toString(),
                        isLoadingFinance = false
                    )
                }
            }
        }

        refreshReminderState()
    }

    // === دوال سلم التنقيط (Base 10 + Modifiers) ===

    fun onBasePointsChanged(value: Int) {
        _uiState.update { it.copy(basePoints = value.coerceAtLeast(0)) }
    }

    fun onEarlyBonusChanged(value: Int) {
        _uiState.update { it.copy(earlyBonus = value.coerceAtLeast(0)) }
    }

    fun onLateDeductionChanged(value: Int) {
        _uiState.update { it.copy(lateDeduction = value.coerceAtLeast(0)) }
    }

    fun onVeryLateDeductionChanged(value: Int) {
        _uiState.update { it.copy(veryLateDeduction = value.coerceAtLeast(0)) }
    }

    fun onExcusedDeductionChanged(value: Int) {
        _uiState.update { it.copy(excusedDeduction = value.coerceAtLeast(0)) }
    }

    fun onUnexcusedDeductionChanged(value: Int) {
        _uiState.update { it.copy(unexcusedDeduction = value.coerceAtLeast(0)) }
    }

    // للتوافق العكسي مع أي اختبارات أو استدعاءات قديمة
    fun onPresentPointsChanged(value: Int) {
        val diff = value - _uiState.value.basePoints
        _uiState.update { it.copy(earlyBonus = diff.coerceAtLeast(0)) }
    }

    fun onLatePointsChanged(value: Int) {
        val diff = _uiState.value.basePoints - value
        _uiState.update { it.copy(lateDeduction = diff.coerceAtLeast(0)) }
    }

    fun onVeryLatePointsChanged(value: Int) {
        val diff = _uiState.value.basePoints - value
        _uiState.update { it.copy(veryLateDeduction = diff.coerceAtLeast(0)) }
    }

    fun onAbsentExcusedPointsChanged(value: Int) {
        val diff = _uiState.value.basePoints - value
        _uiState.update { it.copy(excusedDeduction = diff.coerceAtLeast(0)) }
    }

    fun onAbsentUnexcusedPointsChanged(value: Int) {
        val diff = _uiState.value.basePoints - value
        _uiState.update { it.copy(unexcusedDeduction = diff.coerceAtLeast(0)) }
    }

    fun onKafaaBadgePointsChanged(value: Int) {
        _uiState.update { it.copy(kafaaBadgePoints = value.coerceAtLeast(0)) }
    }

    fun onExtraHobbyBadgePointsChanged(value: Int) {
        _uiState.update { it.copy(extraHobbyBadgePoints = value.coerceAtLeast(0)) }
    }

    fun resetToDefaults() {
        _uiState.update {
            it.copy(
                basePoints = 10,
                earlyBonus = 2,
                lateDeduction = 3,
                veryLateDeduction = 8,
                excusedDeduction = 6,
                unexcusedDeduction = 10,
                kafaaBadgePoints = 10,
                extraHobbyBadgePoints = 5
            )
        }
    }

    fun saveSettings() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "save_settings") {
            val current = _uiState.value
            _uiState.update { it.copy(isSaving = true, isSavingPoints = true) }
            try {
                val settings = AttendancePointsSettings(
                    basePoints = current.basePoints,
                    earlyBonus = current.earlyBonus,
                    lateDeduction = current.lateDeduction,
                    veryLateDeduction = current.veryLateDeduction,
                    excusedDeduction = current.excusedDeduction,
                    unexcusedDeduction = current.unexcusedDeduction,
                    kafaaBadgePoints = current.kafaaBadgePoints,
                    extraHobbyBadgePoints = current.extraHobbyBadgePoints
                )
                val result = updatePointsSettingsUseCase(settings)
                if (result.isSuccess) {
                    _events.emit(SettingsEvent.ShowMessage("تم حفظ الإعدادات بنجاح"))
                } else {
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                result.exceptionOrNull(),
                                "فشل حفظ الإعدادات، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isSaving = false, isSavingPoints = false) }
            }
        }
    }

    // === دوال معايير التقييم الديناميكية ===

    fun openAddCriteriaDialog() {
        _uiState.update { it.copy(isAddCriteriaDialogOpen = true) }
    }

    fun closeAddCriteriaDialog() {
        if (_uiState.value.isSavingCriteria) return
        _uiState.update { it.copy(isAddCriteriaDialogOpen = false) }
    }

    fun addCriteria(name: String, maxScore: Int, type: CriteriaType) {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط"))
            }
            return
        }
        if (name.isBlank()) return
        viewModelScope.launchGuarded(actionGuard, "add_criteria") {
            _uiState.update { it.copy(isSavingCriteria = true) }
            try {
                val highestOrder = _uiState.value.criteriaList.maxOfOrNull { it.order } ?: 0
                val criterion = EvaluationCriteria(
                    id = "",
                    name = name.trim(),
                    maxScore = maxScore,
                    type = type.value,
                    order = highestOrder + 1,
                    archived = false
                )
                val result = addCriteriaUseCase(criterion)
                if (result.isSuccess) {
                    _uiState.update { it.copy(isAddCriteriaDialogOpen = false) }
                    _events.emit(SettingsEvent.ShowMessage("تمت إضافة معيار التقييم بنجاح"))
                } else {
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                result.exceptionOrNull(),
                                "فشل إضافة المعيار، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isSavingCriteria = false) }
            }
        }
    }

    fun onDeleteCriteriaClicked(criteria: EvaluationCriteria) {
        _uiState.update { it.copy(pendingDeleteCriteria = criteria) }
    }

    fun onDeleteCriteriaConfirmed() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط"))
            }
            return
        }
        val target = _uiState.value.pendingDeleteCriteria ?: return
        archiveOrDeleteCriteria(target.id) {
            _uiState.update { it.copy(pendingDeleteCriteria = null) }
        }
    }

    fun onDeleteCriteriaDismissed() {
        if (_uiState.value.isDeletingCriteria) return
        _uiState.update { it.copy(pendingDeleteCriteria = null) }
    }

    fun archiveOrDeleteCriteria(criterionId: String, onFinished: () -> Unit = {}) {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "delete_criteria_$criterionId") {
            _uiState.update { it.copy(isDeletingCriteria = true) }
            try {
                val result = archiveCriteriaUseCase(criterionId)
                if (result.isSuccess) {
                    _events.emit(SettingsEvent.ShowMessage("تم حذف المعيار بنجاح"))
                    onFinished()
                } else {
                    // محاولة الحذف النهائي إن لم يكن للأرشفة
                    val delResult = deleteCriteriaUseCase(criterionId)
                    if (delResult.isSuccess) {
                        _events.emit(SettingsEvent.ShowMessage("تم حذف المعيار نهائياً"))
                        onFinished()
                    } else {
                        _events.emit(
                            SettingsEvent.ShowMessage(
                                UserErrorMapper.toArabic(
                                    delResult.exceptionOrNull(),
                                    "فشل حذف المعيار"
                                )
                            )
                        )
                    }
                }
            } finally {
                _uiState.update { it.copy(isDeletingCriteria = false) }
            }
        }
    }

    // === دوال إعدادات المالية ===

    fun onFinanceFieldChanged(field: FinanceField, value: String) {
        val digitsOnly = value.filter { it.isDigit() }
        _uiState.update { current ->
            when (field) {
                FinanceField.PRESENT_AMOUNT -> current.copy(presentAmount = digitsOnly)
                FinanceField.LATE_AMOUNT -> current.copy(lateAmount = digitsOnly)
                FinanceField.VERY_LATE_AMOUNT -> current.copy(veryLateAmount = digitsOnly)
                FinanceField.ABSENT_EXCUSED_AMOUNT -> current.copy(absentExcusedAmount = digitsOnly)
                FinanceField.ABSENT_UNEXCUSED_AMOUNT -> current.copy(absentUnexcusedAmount = digitsOnly)
                FinanceField.OPENING_BALANCE -> current.copy(openingBalance = digitsOnly)
            }
        }
    }

    fun onFinanceFieldChanged(field: String, value: String) {
        val enumField = when (field.lowercase()) {
            "present_amount", "present", "presentamount" -> FinanceField.PRESENT_AMOUNT
            "late_amount", "late", "lateamount" -> FinanceField.LATE_AMOUNT
            "very_late_amount", "very_late", "verylate", "verylateamount" -> FinanceField.VERY_LATE_AMOUNT
            "absent_excused_amount", "excused", "absent_excused", "absentexcusedamount" -> FinanceField.ABSENT_EXCUSED_AMOUNT
            "absent_unexcused_amount", "unexcused", "absent_unexcused", "absentunexcusedamount" -> FinanceField.ABSENT_UNEXCUSED_AMOUNT
            "opening_balance", "openingbalance", "balance" -> FinanceField.OPENING_BALANCE
            else -> null
        }
        if (enumField != null) {
            onFinanceFieldChanged(enumField, value)
        }
    }

    fun resetFinanceToDefaults() {
        _uiState.update {
            it.copy(
                presentAmount = "20",
                lateAmount = "30",
                veryLateAmount = "40",
                absentExcusedAmount = "20",
                absentUnexcusedAmount = "50",
                openingBalance = "0"
            )
        }
    }

    fun saveFinanceSettings() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "save_finance") {
            val current = _uiState.value
            _uiState.update { it.copy(isSavingFinance = true) }
            try {
                val newSettings = FinanceSettings(
                    presentAmount = current.presentAmount.toIntOrNull() ?: 20,
                    lateAmount = current.lateAmount.toIntOrNull() ?: 30,
                    veryLateAmount = current.veryLateAmount.toIntOrNull() ?: 40,
                    absentExcusedAmount = current.absentExcusedAmount.toIntOrNull() ?: 20,
                    absentUnexcusedAmount = current.absentUnexcusedAmount.toIntOrNull() ?: 50,
                    openingBalance = current.openingBalance.toIntOrNull() ?: 0,
                    currency = "دج",
                    updatedAt = System.currentTimeMillis()
                )
                val result = financeRepository.updateSettings(newSettings)
                if (result.isSuccess) {
                    _events.emit(SettingsEvent.ShowMessage("تم حفظ إعدادات المالية"))
                } else {
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                result.exceptionOrNull(),
                                "فشل حفظ إعدادات المالية، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isSavingFinance = false) }
            }
        }
    }

    fun onOpenCleanOrphanedDialog() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        _uiState.update { it.copy(isCleanOrphanedDialogOpen = true) }
    }

    fun onDismissCleanOrphanedDialog() {
        if (_uiState.value.isCleaningOrphanedRecords) return
        _uiState.update { it.copy(isCleanOrphanedDialogOpen = false) }
    }

    fun onConfirmCleanOrphanedRecords() {
        if (!_isMainLeader.value) {
            _uiState.update { it.copy(isCleanOrphanedDialogOpen = false) }
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "clean_orphaned") {
            _uiState.update { it.copy(isCleaningOrphanedRecords = true) }
            try {
                val result = financeRepository.cleanupOrphanedRecords()
                result.onSuccess { count ->
                    _uiState.update { it.copy(isCleanOrphanedDialogOpen = false) }
                    _events.emit(SettingsEvent.ShowMessage("تم حذف $count سجل معلق"))
                }.onFailure { e ->
                    _uiState.update { it.copy(isCleanOrphanedDialogOpen = false) }
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                e,
                                "فشل تنظيف السجلات المعلقة، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isCleaningOrphanedRecords = false) }
            }
        }
    }

    fun onDismissDeleteAccountDialog() {
        if (_uiState.value.isDeletingAccount) return
        _uiState.update { it.copy(showDeleteAccountDialog = false) }
    }

    fun onDismissTransferLeadershipDialog() {
        if (_uiState.value.isDeletingAccount) return
        _uiState.update { it.copy(showTransferLeadershipDialog = false) }
    }

    fun onDeleteAccountClicked() {
        val currentUser = authRepository.currentUser
        if (currentUser == null) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("المستخدم غير مسجل"))
            }
            return
        }

        viewModelScope.launchGuarded(actionGuard, "prepare_delete_account") {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val leader = authRepository.getCurrentLeader()
                if (leader?.isMainLeader == true) {
                    val allLeadersResult = authRepository.getAllLeaders(currentUser.uid)
                    if (allLeadersResult.isFailure) {
                        _events.emit(
                            SettingsEvent.ShowMessage(
                                UserErrorMapper.toArabic(
                                    allLeadersResult.exceptionOrNull(),
                                    "تعذر تحميل قائمة القادة"
                                )
                            )
                        )
                        return@launchGuarded
                    }
                    val leaders = allLeadersResult.getOrDefault(emptyList())
                    if (leaders.isEmpty()) {
                        _events.emit(SettingsEvent.ShowMessage("يجب أن ينضم قائد آخر أولاً لتتمكن من نقل الرئاسة."))
                    } else {
                        _uiState.update {
                            it.copy(
                                availableLeadersForTransfer = leaders,
                                showTransferLeadershipDialog = true
                            )
                        }
                    }
                } else {
                    _uiState.update { it.copy(showDeleteAccountDialog = true) }
                }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun onConfirmDelete(newLeaderId: String? = null) {
        val currentUser = authRepository.currentUser ?: return
        viewModelScope.launchGuarded(actionGuard, "delete_account") {
            val leader = authRepository.getCurrentLeader()
            if (AccountDeletionPolicy.decide(leader?.isMainLeader == true) is AccountDeletionPolicy.Decision.RequireTransfer &&
                newLeaderId == null
            ) {
                _events.emit(SettingsEvent.ShowMessage(AccountDeletionPolicy.REQUIRE_TRANSFER_MESSAGE))
                return@launchGuarded
            }

            _uiState.update {
                it.copy(
                    isDeletingAccount = true,
                    showDeleteAccountDialog = false,
                    showTransferLeadershipDialog = false
                )
            }
            var transferredLeadership = false
            try {
                if (newLeaderId != null) {
                    val updateResult = authRepository.updateMainLeader(newLeaderId)
                    if (updateResult.isFailure) {
                        _events.emit(
                            SettingsEvent.ShowMessage(
                                UserErrorMapper.toArabic(
                                    updateResult.exceptionOrNull(),
                                    "فشل نقل الرئاسة"
                                )
                            )
                        )
                        return@launchGuarded
                    }
                    transferredLeadership = true
                }

                val deleteResult = authRepository.deleteAccount(currentUser)
                deleteResult.onSuccess {
                    _events.emit(SettingsEvent.AccountDeleted("تم حذف الحساب بنجاح"))
                }.onFailure { e ->
                    val errorMsg = if (transferredLeadership) {
                        "تم نقل الرئاسة بنجاح لكن تعذّر حذف الحساب. أعد المحاولة."
                    } else {
                        UserErrorMapper.toArabic(
                            e,
                            "يرجى تسجيل الخروج والدخول مرة أخرى قبل الحذف."
                        )
                    }
                    _events.emit(SettingsEvent.ShowMessage(errorMsg))
                }
            } finally {
                _uiState.update { it.copy(isDeletingAccount = false) }
            }
        }
    }

    fun resizeBitmap(bitmap: Bitmap, maxWidth: Int = 600, maxHeight: Int = 600): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxWidth && height <= maxHeight) return bitmap
        val ratio = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height)
        val newWidth = (width * ratio).toInt().coerceAtLeast(1)
        val newHeight = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
    }

    fun processLogoImage(bitmap: Bitmap): String {
        val scaledBitmap = resizeBitmap(bitmap, 600, 600)
        val outputStream = ByteArrayOutputStream()
        scaledBitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
        val byteArray = outputStream.toByteArray()
        return Base64.encodeToString(byteArray, Base64.NO_WRAP)
    }

    suspend fun processAndUploadLogo(bitmap: Bitmap): Result<Unit> {
        val base64 = processLogoImage(bitmap)
        return updateLogo(base64)
    }

    suspend fun updateLogo(base64: String): Result<Unit> {
        if (!_isMainLeader.value) {
            return Result.failure(Exception("غير مصرح"))
        }
        return brandingRepository.updateLogo(base64)
    }

    fun updateSuccessor(successorUid: String) {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "update_successor") {
            _uiState.update { it.copy(isSavingSuccessor = true) }
            try {
                val result = authRepository.updateSuccessor(successorUid)
                if (result.isSuccess) {
                    _uiState.update { it.copy(successorUid = successorUid.trim()) }
                    _events.emit(SettingsEvent.ShowMessage("تم حفظ خليفة القائد الرئيسي بنجاح"))
                } else {
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                result.exceptionOrNull(),
                                "فشل حفظ خليفة القائد الرئيسي، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isSavingSuccessor = false) }
            }
        }
    }

    fun updateCustomTerms(newTerms: CustomTerms, context: Context? = null) {
        if (!_isMainLeader.value) return
        viewModelScope.launchGuarded(actionGuard, "save_terms") {
            _uiState.update { it.copy(isSavingTerms = true) }
            try {
                val result = termsRepository.updateTerms(newTerms)
                if (result.isSuccess) {
                    context?.let { LocalSettingsCache.saveTerms(it, newTerms) }
                    _events.emit(SettingsEvent.ShowMessage("تم حفظ الكلمات بنجاح"))
                } else {
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                result.exceptionOrNull(),
                                "فشل حفظ الكلمات، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isSavingTerms = false) }
            }
        }
    }

    fun resetToDefault(context: Context? = null, onFinished: () -> Unit = {}) {
        if (!_isMainLeader.value) {
            onFinished()
            return
        }
        viewModelScope.launchGuarded(actionGuard, "save_terms") {
            _uiState.update { it.copy(isSavingTerms = true) }
            try {
                val defaultTerms = CustomTerms()
                val result = termsRepository.updateTerms(defaultTerms)
                if (result.isSuccess) {
                    _currentTerms.value = defaultTerms
                    context?.let { LocalSettingsCache.saveTerms(it, defaultTerms) }
                    _events.emit(SettingsEvent.ShowMessage("تمت إعادة الكلمات الافتراضية بنجاح"))
                    onFinished()
                } else {
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                result.exceptionOrNull(),
                                "فشل إعادة الكلمات الافتراضية، يرجى المحاولة لاحقاً"
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isSavingTerms = false) }
            }
        }
    }

    fun recalculateAllAttendanceFlags() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "recalc_attendance") {
            _uiState.update { it.copy(isRecalculatingAttendance = true) }
            try {
                val result = activityRepository.recalculateAllAttendanceFlags()
                result.onSuccess { report ->
                    val message = "تم فحص ${report.activitiesChecked} نشاط، تصحيح ${report.flagsFixed} علم حضور، وتصحيح ${report.attendanceDatesFixed} تاريخ حضور"
                    _events.emit(SettingsEvent.ShowMessage(message))
                }.onFailure { e ->
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                e,
                                "فشل صيانة بيانات الحضور: تتطلب العملية اتصالاً مستقراً بالإنترنت، ويمكنك إعادة المحاولة بأمان."
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isRecalculatingAttendance = false) }
            }
        }
    }

    fun reconcileFinancialBalances() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "reconcile_finance") {
            _uiState.update { it.copy(isReconcilingFinance = true) }
            try {
                val result = financeRepository.reconcileFinancialBalances()
                result.onSuccess { report ->
                    _uiState.update { it.copy(financeMaintenanceReport = report) }
                }.onFailure { e ->
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                e,
                                "فشل فحص وتصحيح الأرصدة المالية: تتطلب هذه العملية اتصالاً مستقراً بالإنترنت، ويمكنك إعادة المحاولة بأمان."
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isReconcilingFinance = false) }
            }
        }
    }

    fun dismissFinanceMaintenanceReport() {
        _uiState.update { it.copy(financeMaintenanceReport = null) }
    }

    fun removeSchoolFieldFromAllScouts() {
        if (!_isMainLeader.value) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("هذه العملية متاحة للقائد الرئيسي فقط"))
            }
            return
        }
        val repo = scoutRepository ?: run {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("تعذر الوصول إلى مستودع الأشبال"))
            }
            return
        }
        viewModelScope.launchGuarded(actionGuard, "remove_school_field") {
            _uiState.update { it.copy(isRemovingSchoolField = true) }
            try {
                val result = repo.removeSchoolFieldFromAllScouts()
                result.onSuccess { count ->
                    _events.emit(
                        SettingsEvent.ShowMessage("تم حذف حقل المدرسة من $count شبل.")
                    )
                }.onFailure { e ->
                    _events.emit(
                        SettingsEvent.ShowMessage(
                            UserErrorMapper.toArabic(
                                e,
                                "فشل حذف حقل المدرسة: تتطلب هذه العملية اتصالاً مستقراً بالإنترنت، ويمكنك إعادة المحاولة بأمان."
                            )
                        )
                    )
                }
            } finally {
                _uiState.update { it.copy(isRemovingSchoolField = false) }
            }
        }
    }

    // === دوال تذكيرات الأنشطة القادمة ===

    fun refreshReminderState() {
        val allowed = notificationsAllowedProvider()
        val prefs = reminderPreferences
        _uiState.update { current ->
            current.copy(
                remindersEnabled = prefs?.enabled ?: current.remindersEnabled,
                remindDayBefore = prefs?.remindDayBefore ?: current.remindDayBefore,
                remindSameDay = prefs?.remindSameDay ?: current.remindSameDay,
                notificationsAllowed = allowed,
                remindersPermissionDenied = if (allowed) false else current.remindersPermissionDenied
            )
        }
    }

    fun setRemindersEnabled(enabled: Boolean) {
        if (enabled) {
            val allowed = notificationsAllowedProvider()
            if (!allowed) {
                reminderPreferences?.enabled = false
                reminderScheduler?.cancel()
                _uiState.update {
                    it.copy(
                        remindersEnabled = false,
                        notificationsAllowed = false,
                        remindersPermissionDenied = true
                    )
                }
                return
            }
            reminderPreferences?.let { prefs ->
                prefs.enabled = true
                if (!prefs.remindDayBefore && !prefs.remindSameDay) {
                    prefs.remindDayBefore = true
                }
            }
            reminderScheduler?.schedule()
            _uiState.update {
                it.copy(
                    remindersEnabled = true,
                    remindDayBefore = reminderPreferences?.remindDayBefore ?: it.remindDayBefore,
                    remindSameDay = reminderPreferences?.remindSameDay ?: it.remindSameDay,
                    notificationsAllowed = true,
                    remindersPermissionDenied = false
                )
            }
        } else {
            reminderPreferences?.enabled = false
            reminderPreferences?.clear()
            reminderScheduler?.cancel()
            _uiState.update {
                it.copy(
                    remindersEnabled = false,
                    remindersPermissionDenied = false
                )
            }
        }
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        if (granted) {
            setRemindersEnabled(true)
        } else {
            reminderPreferences?.enabled = false
            reminderScheduler?.cancel()
            _uiState.update {
                it.copy(
                    remindersEnabled = false,
                    notificationsAllowed = false,
                    remindersPermissionDenied = true
                )
            }
        }
    }

    fun onRemindDayBeforeChanged(checked: Boolean) {
        if (!checked && !_uiState.value.remindSameDay) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("يجب الإبقاء على خيار تذكير واحد على الأقل"))
            }
            return
        }
        reminderPreferences?.remindDayBefore = checked
        _uiState.update { it.copy(remindDayBefore = checked) }
        if (_uiState.value.remindersEnabled && notificationsAllowedProvider()) {
            reminderScheduler?.schedule()
        }
    }

    fun onRemindSameDayChanged(checked: Boolean) {
        if (!checked && !_uiState.value.remindDayBefore) {
            viewModelScope.launch {
                _events.emit(SettingsEvent.ShowMessage("يجب الإبقاء على خيار تذكير واحد على الأقل"))
            }
            return
        }
        reminderPreferences?.remindSameDay = checked
        _uiState.update { it.copy(remindSameDay = checked) }
        if (_uiState.value.remindersEnabled && notificationsAllowedProvider()) {
            reminderScheduler?.schedule()
        }
    }

    class Factory(
        private val observePointsSettingsUseCase: ObservePointsSettingsUseCase,
        private val updatePointsSettingsUseCase: UpdatePointsSettingsUseCase,
        private val financeRepository: FinanceRepository,
        private val observeCriteriaUseCase: ObserveCriteriaUseCase,
        private val addCriteriaUseCase: AddCriteriaUseCase,
        private val archiveCriteriaUseCase: ArchiveCriteriaUseCase,
        private val deleteCriteriaUseCase: DeleteCriteriaUseCase,
        private val authRepository: AuthRepository,
        private val brandingRepository: BrandingRepository,
        private val termsRepository: TermsRepository,
        private val activityRepository: ActivityRepository,
        private val reminderPreferences: ReminderPreferences? = null,
        private val reminderScheduler: ActivityReminderScheduler? = null,
        private val notificationsAllowedProvider: () -> Boolean = { true },
        private val scoutRepository: ScoutRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(
                observePointsSettingsUseCase,
                updatePointsSettingsUseCase,
                financeRepository,
                observeCriteriaUseCase,
                addCriteriaUseCase,
                archiveCriteriaUseCase,
                deleteCriteriaUseCase,
                authRepository,
                brandingRepository,
                termsRepository,
                activityRepository,
                reminderPreferences,
                reminderScheduler,
                notificationsAllowedProvider,
                scoutRepository
            ) as T
        }
    }
}

