package com.example.presentation.scout

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.common.DataLoadErrorReporter
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.ActivityType
import com.example.domain.common.AppTimeZone
import com.example.domain.attendance.ScoutStatistics
import com.example.domain.attendance.usecases.ComputeScoutStatisticsUseCase
import com.example.domain.scout.AcademicLevels
import com.example.domain.scout.DuplicateScoutException
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.domain.scout.usecases.AddScoutUseCase
import com.example.domain.scout.usecases.ArchiveScoutUseCase
import com.example.domain.scout.usecases.DeleteScoutUseCase
import com.example.domain.scout.usecases.UpdateScoutUseCase
import com.example.domain.progress.BadgeLevel
import com.example.presentation.common.InFlightGuard
import com.example.presentation.common.UserErrorMapper
import com.example.presentation.common.launchGuarded
import java.text.Collator
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * نموذج العرض لإدارة الأشبال (Scout ViewModel)
 * يدير تدفق البيانات المباشر، البحث، الفرز، إجراءات CRUD الكاملة، وإحصائيات الحضور.
 */
class ScoutViewModel(
    private val repository: ScoutRepository,
    private val addScoutUseCase: AddScoutUseCase,
    private val updateScoutUseCase: UpdateScoutUseCase,
    private val archiveScoutUseCase: ArchiveScoutUseCase,
    private val deleteScoutUseCase: DeleteScoutUseCase,
    private val computeScoutStatisticsUseCase: ComputeScoutStatisticsUseCase? = null,
    private val activityRepository: ActivityRepository? = null,
    private val observeBadgeProgressForScoutUseCase: com.example.domain.progress.usecases.ObserveBadgeProgressForScoutUseCase? = null,
    private val setRequirementCompletedUseCase: com.example.domain.progress.usecases.SetRequirementCompletedUseCase? = null,
    private val grantBadgeUseCase: com.example.domain.progress.usecases.GrantBadgeUseCase? = null,
    private val revokeBadgeUseCase: com.example.domain.progress.usecases.RevokeBadgeUseCase? = null,
    private val authRepository: com.example.domain.auth.AuthRepository? = null,
    private val observeHobbyBadgeProgressForScoutUseCase: com.example.domain.hobby.usecases.ObserveHobbyBadgeProgressForScoutUseCase? = null,
    private val financeRepository: com.example.domain.finance.FinanceRepository? = null,
    private val progressRepository: com.example.domain.progress.ProgressRepository? = null,
    private val dataLoadErrorReporter: DataLoadErrorReporter? = null
) : ViewModel() {

    private companion object {
        const val TAG = "ScoutViewModel"
    }

    private val reportedErrorSources = ConcurrentHashMap.newKeySet<String>()

    private fun reportLoadError(source: String, throwable: Throwable, logMessage: String) {
        Log.w(TAG, logMessage, throwable)
        reportedErrorSources.add(source)
        dataLoadErrorReporter?.report(source, throwable)
    }

    private fun clearLoadError(source: String) {
        if (reportedErrorSources.remove(source)) {
            dataLoadErrorReporter?.clear(source)
        } else {
            dataLoadErrorReporter?.clear(source)
        }
    }

    private val _scoutStats = MutableStateFlow<ScoutStatistics?>(null)
    val scoutStats: StateFlow<ScoutStatistics?> = _scoutStats.asStateFlow()

    private val _scoutDebt = MutableStateFlow<com.example.domain.finance.ScoutDebt?>(null)
    val scoutDebt: StateFlow<com.example.domain.finance.ScoutDebt?> = _scoutDebt.asStateFlow()

    private val _scoutSubscriptions = MutableStateFlow<List<com.example.domain.finance.FinanceSubscription>>(emptyList())
    val scoutSubscriptions: StateFlow<List<com.example.domain.finance.FinanceSubscription>> = _scoutSubscriptions.asStateFlow()

    private val _badgeProgressList = MutableStateFlow<List<com.example.domain.progress.BadgeProgress>>(emptyList())
    val badgeProgressList: StateFlow<List<com.example.domain.progress.BadgeProgress>> = _badgeProgressList.asStateFlow()

    private val _hobbyBadgeProgressList = MutableStateFlow<List<com.example.domain.hobby.HobbyBadgeProgress>>(emptyList())
    val hobbyBadgeProgressList: StateFlow<List<com.example.domain.hobby.HobbyBadgeProgress>> = _hobbyBadgeProgressList.asStateFlow()

    private val _progressMessage = MutableStateFlow<String?>(null)
    val progressMessage: StateFlow<String?> = _progressMessage.asStateFlow()

    private val _activities = MutableStateFlow<List<Activity>>(emptyList())
    val activities: StateFlow<List<Activity>> = _activities.asStateFlow()

    private val _grantedBadgesByScout = MutableStateFlow<Map<String, Set<BadgeLevel>>>(emptyMap())
    val grantedBadgesByScout: StateFlow<Map<String, Set<BadgeLevel>>> = _grantedBadgesByScout.asStateFlow()

    private val _inProgressBadgesByScout = MutableStateFlow<Map<String, Set<BadgeLevel>>>(emptyMap())
    val inProgressBadgesByScout: StateFlow<Map<String, Set<BadgeLevel>>> = _inProgressBadgesByScout.asStateFlow()

    private val inFlightGuard = InFlightGuard()

    private val _isActionBusy = MutableStateFlow(false)
    val isActionBusy: StateFlow<Boolean> = _isActionBusy.asStateFlow()

    private val _isMainLeader = MutableStateFlow(false)
    val isMainLeader: StateFlow<Boolean> = _isMainLeader.asStateFlow()

    init {
        if (authRepository != null) {
            viewModelScope.launch {
                authRepository.observeCurrentLeader()
                    .catch { _isMainLeader.value = false }
                    .collect { leader ->
                        _isMainLeader.value = leader?.isMainLeader == true
                    }
            }
        }
        if (activityRepository != null) {
            viewModelScope.launch {
                activityRepository.observeActivities().collect { list ->
                    _activities.value = list.filter {
                        it.type == ActivityType.TRAINING_MEETING.key || it.activityType == ActivityType.TRAINING_MEETING
                    }
                }
            }
        }

        // تحميل ومراقبة الشارات الممنوحة وقيد الإنجاز عبر مستودع التقدم
        if (progressRepository != null) {
            viewModelScope.launch {
                combine(
                    progressRepository.observeAllScoutBadges(),
                    progressRepository.observeAllRequirements(),
                    progressRepository.observeAllScoutProgress()
                ) { allBadges, allRequirements, allProgress ->
                    val grantedMap = mutableMapOf<String, MutableSet<BadgeLevel>>()
                    for (badge in allBadges) {
                        if (badge.isActive()) {
                            val level = BadgeLevel.fromKey(badge.badgeLevel) ?: continue
                            if (badge.scoutId.isNotBlank()) {
                                grantedMap.getOrPut(badge.scoutId) { mutableSetOf() }.add(level)
                            }
                        }
                    }

                    val reqsMap = mutableMapOf<String, BadgeLevel>()
                    for (req in allRequirements) {
                        if (req.isActive() && req.id.isNotBlank()) {
                            val level = BadgeLevel.fromKey(req.badgeLevel) ?: continue
                            reqsMap[req.id] = level
                        }
                    }

                    val inProgressMap = mutableMapOf<String, MutableSet<BadgeLevel>>()
                    for (entry in allProgress) {
                        if (entry.completed && entry.scoutId.isNotBlank()) {
                            val level = reqsMap[entry.requirementId] ?: continue
                            val scoutGranted = grantedMap[entry.scoutId].orEmpty()
                            if (!scoutGranted.contains(level)) {
                                inProgressMap.getOrPut(entry.scoutId) { mutableSetOf() }.add(level)
                            }
                        }
                    }

                    grantedMap to inProgressMap
                }
                    .catch { /* الاحتفاظ بالقيم الحالية عند حدوث خطأ */ }
                    .collect { (grantedMap, inProgressMap) ->
                        _grantedBadgesByScout.value = grantedMap
                        _inProgressBadgesByScout.value = inProgressMap
                    }
            }
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(ScoutFilter.ACTIVE)
    val selectedFilter: StateFlow<ScoutFilter> = _selectedFilter.asStateFlow()

    // تدفق قائمة الأشبال المجمعة من المستودع مع تطبيق البحث والفلتر والشارات
    val listUiState: StateFlow<ScoutListUiState> = combine(
        repository.observeScouts(),
        _searchQuery,
        _selectedFilter,
        _grantedBadgesByScout,
        _inProgressBadgesByScout
    ) { allScouts, query, filter, grantedMap, inProgressMap ->
        val filtered = allScouts.filter { scout ->
            val matchesFilter = when (filter) {
                ScoutFilter.ALL -> true
                ScoutFilter.ACTIVE -> scout.isActive
                ScoutFilter.ARCHIVED -> !scout.isActive
            }

            val q = query.trim().lowercase()
            val matchesQuery = if (q.isBlank()) true else {
                scout.fullName.lowercase().contains(q) ||
                        scout.name.lowercase().contains(q) ||
                        scout.surname.lowercase().contains(q) ||
                        scout.guardianName.lowercase().contains(q) ||
                        scout.guardianPhone.contains(q) ||
                        scout.additionalPhones.any { it.contains(q) } ||
                        scout.school.lowercase().contains(q)
            }

            matchesFilter && matchesQuery
        }

        val collator = Collator.getInstance(Locale("ar", "DZ"))
        val sortedScouts = filtered.sortedWith(
            compareBy(collator) { it.fullName.ifBlank { "${it.name} ${it.surname}".trim() } }
        )

        val activeCount = allScouts.count { it.isActive }

        ScoutListUiState.Success(
            allScouts = allScouts,
            filteredScouts = sortedScouts,
            activeCount = activeCount,
            totalCount = allScouts.size,
            searchQuery = query,
            filter = filter,
            grantedBadgesByScout = grantedMap,
            inProgressBadgesByScout = inProgressMap
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ScoutListUiState.Loading
    )

    // حالة حوار اختيار رقم الهاتف
    private val _phonePickerScout = MutableStateFlow<Scout?>(null)
    val phonePickerScout: StateFlow<Scout?> = _phonePickerScout.asStateFlow()

    fun onRequestPhonePicker(scout: Scout) {
        _phonePickerScout.value = scout
    }

    fun onDismissPhonePicker() {
        _phonePickerScout.value = null
    }

    // حالة تفاصيل الشبل
    private val _detailUiState = MutableStateFlow<ScoutDetailUiState>(ScoutDetailUiState.Loading)
    val detailUiState: StateFlow<ScoutDetailUiState> = _detailUiState.asStateFlow()

    // حالة استمارة إضافة / تعديل الشبل
    private val _formUiState = MutableStateFlow(ScoutFormUiState())
    val formUiState: StateFlow<ScoutFormUiState> = _formUiState.asStateFlow()

    fun onSearchQueryChanged(newQuery: String) {
        _searchQuery.value = newQuery
    }

    fun onFilterSelected(filter: ScoutFilter) {
        _selectedFilter.value = filter
    }

    /**
     * تحميل تفاصيل شبل محدد مع معالجة شاملة للأخطاء والاستثناءات
     */
    fun loadScoutDetail(id: String) {
        _detailUiState.value = ScoutDetailUiState.Loading
        _scoutStats.value = null
        viewModelScope.launch {
            try {
                val scout = repository.getScoutById(id)
                if (scout != null) {
                    _detailUiState.value = ScoutDetailUiState.Success(scout)
                } else {
                    _detailUiState.value = ScoutDetailUiState.Error("تعذر العثور على بيانات الشبل")
                }
            } catch (e: Exception) {
                _detailUiState.value = ScoutDetailUiState.Error(
                    UserErrorMapper.toArabic(e, "حدث خطأ أثناء تحميل بيانات الشبل")
                )
            }
        }
        if (computeScoutStatisticsUseCase != null) {
            viewModelScope.launch {
                try {
                    val statsFlow = if (activityRepository != null) {
                        combine(
                            computeScoutStatisticsUseCase(id),
                            activityRepository.observeActivities().catch { emit(emptyList()) }
                        ) { stats, allActivities ->
                            val trainingMeetingIds = allActivities
                                .filter { it.type == ActivityType.TRAINING_MEETING.key || it.activityType == ActivityType.TRAINING_MEETING }
                                .map { it.id }
                                .toSet()
                            stats.copy(
                                missedActivities = stats.missedActivities.filter { it.activityId in trainingMeetingIds }
                            )
                        }
                    } else {
                        computeScoutStatisticsUseCase(id)
                    }
                    statsFlow
                        .catch {
                            _scoutStats.value = ScoutStatistics(
                                totalActivities = 0,
                                presentCount = 0,
                                lateCount = 0,
                                veryLateCount = 0,
                                absentExcusedCount = 0,
                                absentUnexcusedCount = 0,
                                attendancePercentage = 0.0,
                                totalPoints = 0,
                                missedActivities = emptyList()
                            )
                        }
                        .collect { stats ->
                            _scoutStats.value = stats
                        }
                } catch (e: Exception) {
                    _scoutStats.value = ScoutStatistics(
                        totalActivities = 0,
                        presentCount = 0,
                        lateCount = 0,
                        veryLateCount = 0,
                        absentExcusedCount = 0,
                        absentUnexcusedCount = 0,
                        attendancePercentage = 0.0,
                        totalPoints = 0,
                        missedActivities = emptyList()
                    )
                }
            }
        }
        if (observeBadgeProgressForScoutUseCase != null) {
            val source = "scout_badge_progress:$id"
            viewModelScope.launch {
                try {
                    observeBadgeProgressForScoutUseCase(id)
                        .catch { throwable ->
                            reportLoadError(source, throwable, "Error observing badge progress for scout=$id")
                        }
                        .collect { progressList ->
                            clearLoadError(source)
                            _badgeProgressList.value = progressList
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportLoadError(source, e, "Failed collecting badge progress for scout=$id")
                }
            }
        }
        if (observeHobbyBadgeProgressForScoutUseCase != null) {
            val source = "scout_hobby_progress:$id"
            viewModelScope.launch {
                try {
                    observeHobbyBadgeProgressForScoutUseCase(id)
                        .catch { throwable ->
                            reportLoadError(source, throwable, "Error observing hobby badge progress for scout=$id")
                        }
                        .collect { progressList ->
                            clearLoadError(source)
                            _hobbyBadgeProgressList.value = progressList
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportLoadError(source, e, "Failed collecting hobby badge progress for scout=$id")
                }
            }
        }
        if (financeRepository != null) {
            val subsSource = "scout_subscriptions:$id"
            viewModelScope.launch {
                try {
                    financeRepository.observeSubscriptionsForScout(id)
                        .catch { throwable ->
                            reportLoadError(subsSource, throwable, "Error observing subscriptions for scout=$id")
                        }
                        .collect { subs ->
                            clearLoadError(subsSource)
                            _scoutSubscriptions.value = subs
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportLoadError(subsSource, e, "Failed collecting subscriptions for scout=$id")
                }
            }
            val debtsSource = "scout_debts:$id"
            viewModelScope.launch {
                try {
                    financeRepository.observeScoutDebts()
                        .catch { throwable ->
                            reportLoadError(debtsSource, throwable, "Error observing scout debts for scout=$id")
                        }
                        .collect { debts ->
                            clearLoadError(debtsSource)
                            _scoutDebt.value = debts.firstOrNull { it.scoutId == id }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportLoadError(debtsSource, e, "Failed collecting scout debts for scout=$id")
                }
            }
        }
    }

    /**
     * تهيئة الاستمارة للإضافة أو التعديل
     */
    fun initForm(scoutId: String?) {
        val currentYear = AppTimeZone.newCalendar().get(Calendar.YEAR)
        if (scoutId.isNullOrBlank()) {
            _formUiState.value = ScoutFormUiState(
                joinYear = currentYear,
                guardianRelation = Scout.RELATION_FATHER,
                additionalPhones = emptyList()
            )
        } else {
            _formUiState.value = ScoutFormUiState(isLoading = true)
            viewModelScope.launch {
                val scout = repository.getScoutById(scoutId)
                if (scout != null) {
                    _formUiState.value = ScoutFormUiState(
                        id = scout.id,
                        name = scout.name,
                        surname = scout.surname,
                        birthDate = scout.birthDate,
                        guardianName = scout.guardianName,
                        guardianPhone = scout.guardianPhone,
                        additionalPhones = scout.additionalPhones,
                        guardianRelation = scout.guardianRelation,
                        address = scout.address,
                        school = scout.school,
                        academicStage = scout.academicStage,
                        academicLevelCode = scout.academicLevelCode,
                        joinYear = if (scout.joinYear in 2000..currentYear) scout.joinYear else currentYear,
                        status = scout.status,
                        notes = scout.notes,
                        isLoading = false
                    )
                } else {
                    _formUiState.value = ScoutFormUiState(
                        isLoading = false,
                        generalError = "تعذر تحميل بيانات الشبل"
                    )
                }
            }
        }
    }

    fun onFormNameChanged(name: String) {
        _formUiState.update { it.copy(name = name, nameError = null, generalError = null) }
    }

    fun onFormSurnameChanged(surname: String) {
        _formUiState.update { it.copy(surname = surname, surnameError = null, generalError = null) }
    }

    fun onFormBirthDateChanged(dateMillis: Long) {
        _formUiState.update { it.copy(birthDate = dateMillis, birthDateError = null, generalError = null) }
    }

    fun onFormGuardianNameChanged(name: String) {
        _formUiState.update { it.copy(guardianName = name) }
    }

    fun onFormGuardianPhoneChanged(phone: String) {
        _formUiState.update { it.copy(guardianPhone = phone, guardianPhoneError = null, generalError = null) }
    }

    fun onAddAdditionalPhone() {
        _formUiState.update { it.copy(additionalPhones = it.additionalPhones + "", generalError = null) }
    }

    fun onRemoveAdditionalPhone(index: Int) {
        _formUiState.update {
            val list = it.additionalPhones.toMutableList()
            if (index in list.indices) {
                list.removeAt(index)
            }
            it.copy(additionalPhones = list, generalError = null)
        }
    }

    fun onAdditionalPhoneChanged(index: Int, phone: String) {
        _formUiState.update {
            val list = it.additionalPhones.toMutableList()
            if (index in list.indices) {
                list[index] = phone
            }
            it.copy(additionalPhones = list, generalError = null)
        }
    }

    fun onFormGuardianRelationChanged(relation: String) {
        _formUiState.update { it.copy(guardianRelation = relation, guardianRelationError = null, generalError = null) }
    }

    fun onFormAddressChanged(address: String) {
        _formUiState.update { it.copy(address = address) }
    }

    fun onFormSchoolChanged(school: String) {
        _formUiState.update { it.copy(school = school) }
    }

    fun onFormAcademicStageChanged(stage: String) {
        _formUiState.update { current ->
            val nextLevel = AcademicLevels.resolveLevelOnStageChange(
                previousStage = current.academicStage,
                newStage = stage,
                currentLevelCode = current.academicLevelCode
            )
            current.copy(
                academicStage = stage,
                academicLevelCode = nextLevel,
                academicLevelError = null,
                generalError = null
            )
        }
    }

    fun onFormAcademicLevelCodeChanged(levelCode: String) {
        _formUiState.update {
            it.copy(
                academicLevelCode = levelCode,
                academicLevelError = null,
                generalError = null
            )
        }
    }

    fun onFormJoinYearChanged(year: Int) {
        _formUiState.update { it.copy(joinYear = year, joinYearError = null, generalError = null) }
    }

    fun onFormNotesChanged(notes: String) {
        _formUiState.update { it.copy(notes = notes) }
    }

    /**
     * حفظ استمارة الشبل مع التحقق الدقيق وفق الشروط الجديدة
     */
    fun saveScout() {
        val state = _formUiState.value
        val name = state.name.trim()
        val surname = state.surname.trim()
        val birthDate = state.birthDate
        val phone = state.guardianPhone.trim().replace("+", "").replace("-", "").replace(" ", "")
        val relation = state.guardianRelation
        val joinYear = state.joinYear

        var hasError = false
        var nameErr: Int? = null
        var surnameErr: Int? = null
        var birthErr: Int? = null
        var phoneErr: Int? = null
        var relationErr: Int? = null
        var joinYearErr: Int? = null
        var academicLevelErr: Int? = null

        // التحقق من الاسم
        if (name.isBlank()) {
            nameErr = R.string.error_scout_name_required
            hasError = true
        } else if (name.length < 2) {
            nameErr = R.string.error_name_short
            hasError = true
        }

        // التحقق من اللقب
        if (surname.isBlank()) {
            surnameErr = R.string.error_surname_required
            hasError = true
        } else if (surname.length < 2) {
            surnameErr = R.string.error_surname_short
            hasError = true
        }

        // التحقق من تاريخ الميلاد
        val nowCal = AppTimeZone.newCalendar()
        val minCal = AppTimeZone.newCalendar().apply { set(2000, Calendar.JANUARY, 1) }

        if (birthDate <= 0L) {
            birthErr = R.string.error_birth_date_required
            hasError = true
        } else {
            val birthCal = AppTimeZone.newCalendar(birthDate)
            if (birthCal.after(nowCal) || birthCal.before(minCal)) {
                birthErr = R.string.error_birth_date_invalid
                hasError = true
            }
        }

        // التحقق من هاتف الولي (9-10 أرقام)
        if (phone.isBlank()) {
            phoneErr = R.string.error_guardian_phone_required
            hasError = true
        } else if (phone.length !in 9..10 || !phone.all { it.isDigit() }) {
            phoneErr = R.string.error_guardian_phone_invalid
            hasError = true
        }

        // التحقق من الأرقام الإضافية (9-10 أرقام أو فارغة)
        for ((idx, extra) in state.additionalPhones.withIndex()) {
            val clean = extra.trim().replace("+", "").replace("-", "").replace(" ", "")
            if (clean.isNotBlank()) {
                if (clean.length !in 9..10 || !clean.all { it.isDigit() }) {
                    _formUiState.update {
                        it.copy(
                            generalError = "الرقم الإضافي (${idx + 1}) غير صحيح: يجب أن يتكون من 9 إلى 10 أرقام"
                        )
                    }
                    return
                }
            }
        }

        // التحقق من صلة القرابة
        if (relation.isBlank() || relation !in Scout.GUARDIAN_RELATIONS) {
            relationErr = R.string.error_guardian_relation_required
            hasError = true
        }

        // التحقق من سنة الالتحاق
        val currentYear = AppTimeZone.newCalendar().get(Calendar.YEAR)
        if (joinYear < 2000 || joinYear > currentYear) {
            joinYearErr = R.string.error_join_year_required
            hasError = true
        }

        // التحقق من المستوى الدراسي: إذا حُددت المرحلة يجب اختيار المستوى، وإذا تُرك كلاهما فارغاً فمسموح
        val academicStage = state.academicStage.trim().uppercase()
        val academicLevelCode = state.academicLevelCode.trim().uppercase()
        if (academicStage.isNotBlank() && academicLevelCode.isBlank()) {
            academicLevelErr = R.string.error_academic_level_required
            hasError = true
        }

        if (hasError) {
            _formUiState.update {
                it.copy(
                    nameError = nameErr,
                    surnameError = surnameErr,
                    birthDateError = birthErr,
                    guardianPhoneError = phoneErr,
                    guardianRelationError = relationErr,
                    joinYearError = joinYearErr,
                    academicLevelError = academicLevelErr
                )
            }
            return
        }

        if (inFlightGuard.isInFlight("saveScout")) return

        _formUiState.update { it.copy(isSaving = true, generalError = null) }

        val cleanedAdditional = state.additionalPhones
            .map { it.trim().replace("+", "").replace("-", "").replace(" ", "") }
            .filter { it.isNotBlank() }

        val job = viewModelScope.launchGuarded(inFlightGuard, key = "saveScout") {
            try {
                val scoutToSave = Scout(
                    id = state.id,
                    name = name,
                    surname = surname,
                    birthDate = birthDate,
                    guardianName = state.guardianName.trim(),
                    guardianPhone = phone,
                    additionalPhones = cleanedAdditional,
                    guardianRelation = relation,
                    address = state.address.trim(),
                    school = state.school.trim(),
                    academicStage = academicStage,
                    academicLevelCode = if (academicStage.isBlank()) "" else academicLevelCode,
                    joinYear = joinYear,
                    status = state.status,
                    notes = state.notes.trim()
                )

                val result = if (state.id.isBlank()) {
                    addScoutUseCase(scoutToSave).map { }
                } else {
                    updateScoutUseCase(scoutToSave)
                }

                result.fold(
                    onSuccess = {
                        _formUiState.update { it.copy(isSaving = false, isSavedSuccess = true) }
                    },
                    onFailure = { error ->
                        val errorMsg = if (error is DuplicateScoutException) {
                            "هذا الشبل مسجّل بالفعل: ${error.existingFullName}"
                        } else {
                            UserErrorMapper.toArabic(error, "حدث خطأ أثناء حفظ البيانات")
                        }
                        _formUiState.update {
                            it.copy(
                                isSaving = false,
                                generalError = errorMsg
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                _formUiState.update { it.copy(isSaving = false) }
                throw e
            }
        }
        if (job == null) {
            _formUiState.update { it.copy(isSaving = false) }
        }
    }

    fun resetFormSuccess() {
        _formUiState.update { it.copy(isSavedSuccess = false) }
    }

    /**
     * أرشفة شبل
     */
    fun archiveScout(id: String, onComplete: () -> Unit = {}) {
        viewModelScope.launchGuarded(inFlightGuard, key = "scoutLifecycle:$id") {
            _isActionBusy.value = true
            try {
                val result = archiveScoutUseCase(id)
                if (result.isSuccess) {
                    onComplete()
                } else {
                    _progressMessage.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر أرشفة الشبل"
                    )
                }
            } finally {
                _isActionBusy.value = false
            }
        }
    }

    /**
     * إلغاء أرشفة شبل وإعادته للحالة النشطة
     */
    fun unarchiveScout(id: String, onComplete: () -> Unit = {}) {
        viewModelScope.launchGuarded(inFlightGuard, key = "scoutLifecycle:$id") {
            _isActionBusy.value = true
            try {
                val scout = repository.getScoutById(id)
                if (scout != null) {
                    val result = updateScoutUseCase(scout.copy(status = Scout.STATUS_ACTIVE))
                    if (result.isSuccess) {
                        onComplete()
                    } else {
                        _progressMessage.value = UserErrorMapper.toArabic(
                            result.exceptionOrNull(),
                            "تعذر إلغاء أرشفة الشبل"
                        )
                    }
                } else {
                    _progressMessage.value = "الشبل غير موجود"
                }
            } finally {
                _isActionBusy.value = false
            }
        }
    }

    /**
     * حذف شبل نهائياً
     */
    fun deleteScout(
        id: String,
        onFinished: () -> Unit = {},
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launchGuarded(inFlightGuard, key = "scoutLifecycle:$id") {
            _isActionBusy.value = true
            try {
                val result = deleteScoutUseCase(id)
                onFinished()
                if (result.isSuccess) {
                    _detailUiState.value = ScoutDetailUiState.Deleted
                    onComplete()
                } else {
                    _progressMessage.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر حذف الشبل"
                    )
                }
            } finally {
                _isActionBusy.value = false
            }
        }
    }

    fun clearProgressMessage() {
        _progressMessage.value = null
    }

    fun updateCreditManually(scoutId: String, newBalance: Int) {
        if (!_isMainLeader.value) return
        val sanitizedBalance = newBalance.coerceAtLeast(0)
        viewModelScope.launchGuarded(inFlightGuard, key = "credit:$scoutId") {
            val result = repository.updateCreditManually(scoutId, sanitizedBalance)
            if (result.isSuccess) {
                val currentState = _detailUiState.value
                if (currentState is ScoutDetailUiState.Success && currentState.scout.id == scoutId) {
                    _detailUiState.value = ScoutDetailUiState.Success(
                        currentState.scout.copy(creditBalance = sanitizedBalance)
                    )
                }
                _progressMessage.value = "تم تحديث الرصيد المقدم بنجاح"
            } else {
                _progressMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "فشل تحديث الرصيد المقدم"
                )
            }
        }
    }

    fun updateSubscriptionDebtManually(subscriptionId: String, newDebtAmount: Int) {
        if (!_isMainLeader.value) return
        val financeRepo = financeRepository ?: return
        val sanitizedDebt = newDebtAmount.coerceAtLeast(0)
        viewModelScope.launchGuarded(inFlightGuard, key = "subDebt:$subscriptionId") {
            val result = financeRepo.updateSubscriptionDebtManually(subscriptionId, sanitizedDebt)
            if (result.isSuccess) {
                _progressMessage.value = "تم تحديث دين الاشتراك بنجاح"
            } else {
                _progressMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "فشل تحديث دين الاشتراك"
                )
            }
        }
    }

    fun toggleRequirementCompleted(
        scoutId: String,
        requirementId: String,
        currentCompleted: Boolean,
        onSuccess: (isNowCompleted: Boolean) -> Unit = {}
    ) {
        val useCase = setRequirementCompletedUseCase ?: return
        val user = authRepository?.currentUser
        val leaderName = user?.displayName ?: "قائد"
        viewModelScope.launch {
            val newCompleted = !currentCompleted
            val result = useCase(
                scoutId = scoutId,
                requirementId = requirementId,
                completed = newCompleted,
                completedByName = leaderName
            )
            if (result.isSuccess) {
                onSuccess(newCompleted)
            } else {
                _progressMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "حدث خطأ أثناء حفظ الإنجاز"
                )
            }
        }
    }

    fun grantBadge(
        scoutId: String,
        level: com.example.domain.progress.BadgeLevel,
        notes: String = "",
        onSuccess: () -> Unit = {}
    ) {
        val useCase = grantBadgeUseCase ?: return
        val user = authRepository?.currentUser
        val leaderName = user?.displayName ?: "قائد"
        viewModelScope.launch {
            val result = useCase(
                scoutId = scoutId,
                level = level,
                notes = notes,
                grantedByName = leaderName
            )
            if (result.isSuccess) {
                onSuccess()
            } else {
                _progressMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "حدث خطأ أثناء منح الشارة"
                )
            }
        }
    }

    fun revokeBadge(
        scoutId: String,
        level: com.example.domain.progress.BadgeLevel,
        onSuccess: () -> Unit = {}
    ) {
        val useCase = revokeBadgeUseCase ?: return
        val user = authRepository?.currentUser
        val leaderName = user?.displayName ?: "قائد"
        viewModelScope.launch {
            val result = useCase(
                scoutId = scoutId,
                level = level,
                revokedByName = leaderName
            )
            if (result.isSuccess) {
                onSuccess()
            } else {
                _progressMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "حدث خطأ أثناء سحب الشارة"
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        reportedErrorSources.forEach { source ->
            dataLoadErrorReporter?.clear(source)
        }
        reportedErrorSources.clear()
    }

    class Factory(
        private val repository: ScoutRepository,
        private val addScoutUseCase: AddScoutUseCase,
        private val updateScoutUseCase: UpdateScoutUseCase,
        private val archiveScoutUseCase: ArchiveScoutUseCase,
        private val deleteScoutUseCase: DeleteScoutUseCase,
        private val computeScoutStatisticsUseCase: ComputeScoutStatisticsUseCase? = null,
        private val activityRepository: ActivityRepository? = null,
        private val observeBadgeProgressForScoutUseCase: com.example.domain.progress.usecases.ObserveBadgeProgressForScoutUseCase? = null,
        private val setRequirementCompletedUseCase: com.example.domain.progress.usecases.SetRequirementCompletedUseCase? = null,
        private val grantBadgeUseCase: com.example.domain.progress.usecases.GrantBadgeUseCase? = null,
        private val revokeBadgeUseCase: com.example.domain.progress.usecases.RevokeBadgeUseCase? = null,
        private val authRepository: com.example.domain.auth.AuthRepository? = null,
        private val observeHobbyBadgeProgressForScoutUseCase: com.example.domain.hobby.usecases.ObserveHobbyBadgeProgressForScoutUseCase? = null,
        private val financeRepository: com.example.domain.finance.FinanceRepository? = null,
        private val progressRepository: com.example.domain.progress.ProgressRepository? = null,
        private val dataLoadErrorReporter: DataLoadErrorReporter? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ScoutViewModel(
                repository,
                addScoutUseCase,
                updateScoutUseCase,
                archiveScoutUseCase,
                deleteScoutUseCase,
                computeScoutStatisticsUseCase,
                activityRepository,
                observeBadgeProgressForScoutUseCase,
                setRequirementCompletedUseCase,
                grantBadgeUseCase,
                revokeBadgeUseCase,
                authRepository,
                observeHobbyBadgeProgressForScoutUseCase,
                financeRepository,
                progressRepository,
                dataLoadErrorReporter
            ) as T
        }
    }
}

typealias ScoutListViewModel = ScoutViewModel

