package com.example.presentation.finance.subscriptions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.finance.FinanceRepositoryImpl
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.auth.AuthRepository
import com.example.domain.common.ScoutSorter
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSettings
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.SubscriptionStatus
import com.example.presentation.common.InFlightGuard
import com.example.presentation.common.UserErrorMapper
import com.example.presentation.common.launchGuarded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * نموذج العرض لشاشة تفاصيل اشتراكات النشاط التدريبي (SubscriptionDetailViewModel)
 * يدير تحديث اشتراك كل شبل، حفظ المبالغ المدفوعة، تصفية القائمة، وتخصيص مبالغ الاشتراكات للنشاط.
 */
class SubscriptionDetailViewModel(
    private val activityId: String,
    private val repository: FinanceRepository,
    private val activityRepository: ActivityRepository,
    private val authRepository: AuthRepository? = null
) : ViewModel() {

    private val guard = InFlightGuard()

    private val _selectedFilter = MutableStateFlow(SubscriptionDetailFilter.ALL)
    private val _savingScoutId = MutableStateFlow<String?>(null)
    private val _successMessage = MutableStateFlow<String?>(null)
    private val _errorMessage = MutableStateFlow<String?>(null)

    // حالة تخصيص مبالغ الاشتراكات
    private val _showOverrideDialog = MutableStateFlow(false)
    private val _isCustomOverride = MutableStateFlow(false)
    private val _overridePresentText = MutableStateFlow("50")
    private val _overrideLateText = MutableStateFlow("50")
    private val _overrideExcusedText = MutableStateFlow("0")
    private val _overrideUnexcusedText = MutableStateFlow("100")
    private val _isSavingOverride = MutableStateFlow(false)
    private val _isDeletingCollections = MutableStateFlow(false)

    private val isMainLeaderFlow = authRepository
        ?.observeCurrentLeader()
        ?.map { it?.isMainLeader == true }
        ?: flowOf(false)

    private val activityFlow: Flow<Activity?> = runCatching {
        val upstream: Flow<List<Activity>>? = activityRepository.observeActivities()
        upstream?.map { list -> list.firstOrNull { it.id == activityId } }
            ?.catch { emit(null) }
    }.getOrNull() ?: flow {
        emit(runCatching { activityRepository.getActivityById(activityId) }.getOrNull())
    }

    val uiState: StateFlow<SubscriptionDetailUiState> = combine(
        repository.observeSubscriptionsForActivity(activityId),
        repository.observeSettings(),
        _selectedFilter,
        _savingScoutId,
        _successMessage,
        _errorMessage,
        _showOverrideDialog,
        _isCustomOverride,
        _overridePresentText,
        _overrideLateText,
        _overrideExcusedText,
        _overrideUnexcusedText,
        _isSavingOverride,
        isMainLeaderFlow,
        _isDeletingCollections,
        activityFlow
    ) { args: Array<Any?> ->
        @Suppress("UNCHECKED_CAST")
        val subs = (args[0] as List<FinanceSubscription>).sortedWith { a, b ->
            ScoutSorter.compareNames(a.scoutFullName, b.scoutFullName)
        }
        val settings = args[1] as FinanceSettings
        val filter = args[2] as SubscriptionDetailFilter
        val savingId = args[3] as String?
        val successMsg = args[4] as String?
        val errorMsg = args[5] as String?
        val showDialog = args[6] as Boolean
        val isCustom = args[7] as Boolean
        val pText = args[8] as String
        val lText = args[9] as String
        val eText = args[10] as String
        val uText = args[11] as String
        val isSavingOv = args[12] as Boolean
        val isMainLeader = args[13] as Boolean
        val isDeletingCols = args[14] as Boolean
        val activity = args[15] as? Activity

        val first = subs.firstOrNull()
        val resolvedTitle = activity?.title?.takeIf { it.isNotBlank() } ?: first?.activityTitle.orEmpty()
        val resolvedActivityDate = activity?.startDate?.takeIf { it > 0L } ?: (first?.activityDate ?: 0L)
        val isEditLocked = FinanceRepositoryImpl.isFinancialEditLocked(resolvedActivityDate)
        val totalRequired = subs.sumOf { it.requiredAmount }
        val totalPaid = subs.sumOf { it.paidAmount }
        val totalDebt = subs.sumOf { it.debtAmount }
        val debtorsCount = subs.count { it.debtAmount > 0 }
        val paidCount = subs.count { it.debtAmount == 0 }

        val filtered = when (filter) {
            SubscriptionDetailFilter.ALL -> subs
            SubscriptionDetailFilter.DEBTORS -> subs.filter { it.debtAmount > 0 }
            SubscriptionDetailFilter.PAID -> subs.filter { it.debtAmount == 0 }
        }

        SubscriptionDetailUiState(
            activityId = activityId,
            activityTitle = resolvedTitle,
            activityDate = resolvedActivityDate,
            subscriptions = subs,
            filteredSubscriptions = filtered,
            selectedFilter = filter,
            totalRequired = totalRequired,
            totalPaid = totalPaid,
            totalDebt = totalDebt,
            scoutsCount = subs.size,
            totalCount = subs.size,
            debtorsCount = debtorsCount,
            paidCount = paidCount,
            isLoading = false,
            isSaving = savingId != null,
            savingScoutId = savingId,
            errorMessage = errorMsg,
            successMessage = successMsg,
            showOverrideDialog = showDialog,
            isCustomOverride = isCustom,
            overridePresentText = pText,
            overrideLateText = lText,
            overrideExcusedText = eText,
            overrideUnexcusedText = uText,
            defaultPresent = settings.presentAmount,
            defaultLate = settings.lateAmount,
            defaultExcused = settings.absentExcusedAmount,
            defaultUnexcused = settings.absentUnexcusedAmount,
            isSavingOverride = isSavingOv,
            isMainLeader = isMainLeader,
            isDeletingCollections = isDeletingCols,
            isEditLocked = isEditLocked
        )
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(
            SubscriptionDetailUiState(
                activityId = activityId,
                isLoading = false,
                errorMessage = "فشل تحميل البيانات"
            )
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SubscriptionDetailUiState(activityId = activityId, isLoading = true)
    )

    fun setFilter(filter: SubscriptionDetailFilter) {
        _selectedFilter.value = filter
    }

    fun onFilterSelected(filter: SubscriptionDetailFilter) {
        _selectedFilter.value = filter
    }

    fun savePayment(subscription: FinanceSubscription, newPaid: Int) {
        val effectiveDate = uiState.value.activityDate.takeIf { it > 0L } ?: subscription.activityDate
        if (uiState.value.isEditLocked || FinanceRepositoryImpl.isFinancialEditLocked(effectiveDate)) {
            _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
            return
        }
        viewModelScope.launchGuarded(guard, key = "payment_${subscription.scoutId}") {
            val docId = subscription.id.ifBlank { "${subscription.activityId}_${subscription.scoutId}" }
            _savingScoutId.value = subscription.scoutId
            val result = repository.applyManualPayment(
                subscriptionId = docId,
                newPaidAmount = newPaid,
                expectedPaidAmount = subscription.paidAmount
            )
            _savingScoutId.value = null
            if (result.isSuccess) {
                _successMessage.value = "تم حفظ الدفع"
            } else {
                _errorMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "حدث خطأ أثناء حفظ الدفع"
                )
            }
        }
    }

    // --- تخصيص مبالغ الاشتراكات لهذا النشاط ---

    fun onOpenOverrideDialog() {
        if (uiState.value.isEditLocked) {
            _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
            return
        }
        viewModelScope.launchGuarded(guard, key = "open_override") {
            val activity = activityRepository.getActivityById(activityId)
            val effectiveDate = (activity?.startDate?.takeIf { it > 0L }) ?: uiState.value.activityDate
            if (FinanceRepositoryImpl.isFinancialEditLocked(effectiveDate)) {
                _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
                return@launchGuarded
            }
            val settings = repository.observeSettings().firstOrNull() ?: FinanceSettings()

            val override = activity?.subscriptionOverride
            if (override != null && override.isNotEmpty()) {
                _isCustomOverride.value = true
                _overridePresentText.value = (override["present"] ?: settings.presentAmount).toString()
                _overrideLateText.value = (override["late"] ?: settings.lateAmount).toString()
                _overrideExcusedText.value = (override["absent_excused"] ?: settings.absentExcusedAmount).toString()
                _overrideUnexcusedText.value = (override["absent_unexcused"] ?: settings.absentUnexcusedAmount).toString()
            } else {
                _isCustomOverride.value = false
                _overridePresentText.value = settings.presentAmount.toString()
                _overrideLateText.value = settings.lateAmount.toString()
                _overrideExcusedText.value = settings.absentExcusedAmount.toString()
                _overrideUnexcusedText.value = settings.absentUnexcusedAmount.toString()
            }

            _showOverrideDialog.value = true
        }
    }

    fun onDismissOverrideDialog() {
        if (_isSavingOverride.value) return
        _showOverrideDialog.value = false
    }

    fun onToggleCustomOverride(isCustom: Boolean) {
        _isCustomOverride.value = isCustom
    }

    fun onOverridePresentChanged(value: String) {
        _overridePresentText.value = value.filter { it.isDigit() }
    }

    fun onOverrideLateChanged(value: String) {
        _overrideLateText.value = value.filter { it.isDigit() }
    }

    fun onOverrideExcusedChanged(value: String) {
        _overrideExcusedText.value = value.filter { it.isDigit() }
    }

    fun onOverrideUnexcusedChanged(value: String) {
        _overrideUnexcusedText.value = value.filter { it.isDigit() }
    }

    fun onSaveOverride() {
        if (uiState.value.isEditLocked) {
            _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
            return
        }
        viewModelScope.launchGuarded(guard, key = "save_override") {
            val activity = activityRepository.getActivityById(activityId)
            val effectiveDate = (activity?.startDate?.takeIf { it > 0L }) ?: uiState.value.activityDate
            if (FinanceRepositoryImpl.isFinancialEditLocked(effectiveDate)) {
                _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
                return@launchGuarded
            }
            _isSavingOverride.value = true

            val isCustom = _isCustomOverride.value
            val overrideMap: Map<String, Int>? = if (isCustom) {
                mapOf(
                    "present" to (_overridePresentText.value.toIntOrNull() ?: 0),
                    "late" to (_overrideLateText.value.toIntOrNull() ?: 0),
                    "absent_excused" to (_overrideExcusedText.value.toIntOrNull() ?: 0),
                    "absent_unexcused" to (_overrideUnexcusedText.value.toIntOrNull() ?: 0)
                )
            } else {
                null
            }

            // 1) تحديث النشاط في مستودع الأنشطة
            val updateRes = activityRepository.updateSubscriptionOverride(activityId, overrideMap)
            if (updateRes.isFailure) {
                _isSavingOverride.value = false
                _errorMessage.value = UserErrorMapper.toArabic(
                    updateRes.exceptionOrNull(),
                    "فشل في تحديث مبالغ الاشتراكات"
                )
                return@launchGuarded
            }

            // 2) إعادة حساب المبالغ المطلوبة فقط مع قراءة المدفوع والحالة الحديثة من الخادم
            val settings = repository.observeSettings().firstOrNull() ?: FinanceSettings()
            val requiredByStatus = SubscriptionStatus.entries.associate { status ->
                val amount = if (overrideMap != null && overrideMap.containsKey(status.key)) {
                    overrideMap[status.key] ?: settings.requiredAmountFor(status)
                } else {
                    settings.requiredAmountFor(status)
                }
                status.key to amount
            }

            val currentSubs = uiState.value.subscriptions
            var firstFailure: Throwable? = null
            currentSubs.forEach { sub ->
                val docId = sub.id.ifBlank { "${sub.activityId}_${sub.scoutId}" }
                val newRequired = requiredByStatus[sub.attendanceStatus.key]
                    ?: settings.requiredAmountFor(sub.attendanceStatus)
                val res = repository.updateSubscriptionRequiredAmount(
                    subscriptionId = docId,
                    newRequiredAmount = newRequired,
                    requiredByStatus = requiredByStatus
                )
                if (res.isFailure && firstFailure == null) {
                    firstFailure = res.exceptionOrNull()
                }
            }

            _isSavingOverride.value = false
            if (firstFailure != null) {
                _errorMessage.value = UserErrorMapper.toArabic(
                    firstFailure,
                    "حدث خطأ أثناء تحديث مبالغ الاشتراكات"
                )
            } else {
                _showOverrideDialog.value = false
                _successMessage.value = "تم حفظ مبالغ الاشتراكات لهذا النشاط"
            }
        }
    }

    fun deleteAllCollectionsForActivity(onDeleted: () -> Unit) {
        if (uiState.value.isEditLocked) {
            _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
            return
        }
        viewModelScope.launchGuarded(guard, key = "delete_collections") {
            val isMain = if (authRepository != null) {
                uiState.value.isMainLeader || authRepository.getCurrentLeader()?.isMainLeader == true
            } else {
                true
            }
            if (!isMain) {
                _errorMessage.value = "حذف تحصيلات النشاط متاح للقائد الرئيسي فقط"
                return@launchGuarded
            }
            val activity = activityRepository.getActivityById(activityId)
            val effectiveDate = (activity?.startDate?.takeIf { it > 0L }) ?: uiState.value.activityDate
            if (FinanceRepositoryImpl.isFinancialEditLocked(effectiveDate)) {
                _errorMessage.value = FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED
                return@launchGuarded
            }
            _isDeletingCollections.value = true
            val result = repository.deleteCollectionsForActivity(activityId)
            _isDeletingCollections.value = false
            if (result.isSuccess) {
                onDeleted()
            } else {
                _errorMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "فشل حذف التحصيلات"
                )
            }
        }
    }

    fun clearMessages() {
        _successMessage.value = null
        _errorMessage.value = null
    }

    class Factory(
        private val activityId: String,
        private val repository: FinanceRepository,
        private val activityRepository: ActivityRepository,
        private val authRepository: AuthRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SubscriptionDetailViewModel(activityId, repository, activityRepository, authRepository) as T
        }
    }
}
