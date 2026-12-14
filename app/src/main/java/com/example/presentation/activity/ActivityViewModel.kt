package com.example.presentation.activity

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.ActivityStatus
import com.example.domain.activity.ActivityType
import com.example.domain.activity.DeleteActivityOptions
import com.example.domain.activity.LegacyDebtPaymentsException
import com.example.domain.activity.usecases.AddActivityUseCase
import com.example.domain.activity.usecases.CancelActivityUseCase
import com.example.domain.activity.usecases.DeleteActivityUseCase
import com.example.domain.activity.usecases.GetActivityByIdUseCase
import com.example.domain.activity.usecases.MarkActivityDoneUseCase
import com.example.domain.activity.usecases.MarkActivityDoneWithReportUseCase
import com.example.domain.activity.usecases.ObserveActivitiesUseCase
import com.example.domain.activity.usecases.UpdateActivityReportUseCase
import com.example.domain.activity.usecases.UpdateActivityUseCase
import com.example.domain.attendance.Attendance
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.AttendanceRow
import com.example.domain.attendance.usecases.GetAttendanceForActivityUseCase
import com.example.domain.attendance.usecases.GetAttendanceRowsForActivityUseCase
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.settings.CustomTerms
import com.example.domain.settings.TermsRepository
import com.example.presentation.common.InFlightGuard
import com.example.presentation.common.UserErrorMapper
import com.example.presentation.common.launchGuarded
import java.util.Calendar
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * نموذج العرض لإدارة الأنشطة الكشفية (Activity ViewModel)
 * يدير تدفق قائمة الأنشطة، التجميع الذكي، تفاصيل النشاط، مواضيع الاجتماعات، والتقرير الأدبي النهائي، وحالة وقائمة تسجيل الحضور.
 */
class ActivityViewModel(
    private val repository: ActivityRepository,
    private val observeActivitiesUseCase: ObserveActivitiesUseCase,
    private val getActivityByIdUseCase: GetActivityByIdUseCase,
    private val addActivityUseCase: AddActivityUseCase,
    private val updateActivityUseCase: UpdateActivityUseCase,
    private val markActivityDoneUseCase: MarkActivityDoneUseCase,
    private val markActivityDoneWithReportUseCase: MarkActivityDoneWithReportUseCase,
    private val updateActivityReportUseCase: UpdateActivityReportUseCase,
    private val cancelActivityUseCase: CancelActivityUseCase,
    private val deleteActivityUseCase: DeleteActivityUseCase,
    private val attendanceRepository: AttendanceRepository? = null,
    private val getAttendanceForActivityUseCase: GetAttendanceForActivityUseCase? = null,
    private val getAttendanceRowsForActivityUseCase: GetAttendanceRowsForActivityUseCase? = null,
    private val termsRepository: TermsRepository? = null,
    private val authRepository: AuthRepository? = null
) : ViewModel() {

    private val inFlightGuard = InFlightGuard()
    private var currentTerms = CustomTerms()

    val isMainLeader: StateFlow<Boolean> = (authRepository
        ?.observeCurrentLeader()
        ?.map { it?.isMainLeader == true }
        ?: flowOf(false))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val approvedLeaders: StateFlow<List<Leader>> = (authRepository
        ?.observeApprovedLeaders()
        ?: flowOf(emptyList()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isDeleting = MutableStateFlow(false)
    val isDeleting: StateFlow<Boolean> = _isDeleting.asStateFlow()

    private val _isActionBusy = MutableStateFlow(false)
    val isActionBusy: StateFlow<Boolean> = _isActionBusy.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    data class LegacyOverridePrompt(
        val activityId: String,
        val legacyCount: Int,
        val legacyTotalAmount: Int
    )

    private val _legacyOverridePrompt = MutableStateFlow<LegacyOverridePrompt?>(null)
    val legacyOverridePrompt: StateFlow<LegacyOverridePrompt?> = _legacyOverridePrompt.asStateFlow()

    fun dismissActionError() {
        _actionError.value = null
    }

    init {
        termsRepository?.let { repo ->
            viewModelScope.launch {
                repo.observeTerms().collect { terms ->
                    currentTerms = terms
                }
            }
        }
        viewModelScope.launch {
            approvedLeaders.collect { leaders ->
                if (leaders.isEmpty() || hasEditedResponsibleInForm) return@collect
                val approvedNames = leaders.map { it.fullName.trim() }.filter { it.isNotBlank() }.toSet()
                _formUiState.update { state ->
                    if (state.otherResponsibleNames.isEmpty()) return@update state
                    val matched = mutableListOf<String>()
                    val remaining = mutableListOf<String>()
                    state.otherResponsibleNames.forEach { name ->
                        val trimmed = name.trim()
                        if (trimmed in approvedNames) {
                            matched.add(trimmed)
                        } else if (trimmed.isNotBlank()) {
                            remaining.add(trimmed)
                        }
                    }
                    if (matched.isEmpty()) {
                        state
                    } else {
                        val mergedSelected = (state.selectedLeaderNames + matched).distinct()
                        val mergedAll = mergeResponsibleNames(mergedSelected, remaining)
                        state.copy(
                            selectedLeaderNames = mergedSelected,
                            otherResponsibleNames = remaining,
                            responsibleNamesList = mergedAll
                        )
                    }
                }
            }
        }
    }

    private var hasEditedResponsibleInForm = false

    private fun mergeResponsibleNames(
        selectedLeaders: List<String>,
        otherNames: List<String>
    ): List<String> {
        return (selectedLeaders + otherNames)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    // تحذيرات فشل مزامنة تواريخ الحضور بعد حفظ تعديل النشاط
    val dateSyncWarning: StateFlow<String?> = repository.dateSyncWarnings

    fun dismissDateSyncWarning() {
        repository.clearDateSyncWarning()
    }

    // معرفات الأنشطة التي تم تسجيل حضور لها مسبقاً من حقل hasAttendanceRecorded في مستند النشاط
    val recordedAttendanceActivityIds: StateFlow<Set<String>> = observeActivitiesUseCase()
        .map { activities ->
            activities.filter { it.hasAttendanceRecorded }.map { it.id }.toSet()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun observeAttendanceForActivity(activityId: String): Flow<List<Attendance>> {
        return getAttendanceForActivityUseCase?.invoke(activityId) ?: flowOf(emptyList())
    }

    fun observeAttendanceRowsForActivity(activityId: String): Flow<List<AttendanceRow>> {
        return getAttendanceRowsForActivityUseCase?.invoke(activityId) ?: flowOf(emptyList())
    }

    private val _isExportingReportPdf = MutableStateFlow(false)
    val isExportingReportPdf: StateFlow<Boolean> = _isExportingReportPdf.asStateFlow()

    private val _pdfExportError = MutableStateFlow<String?>(null)
    val pdfExportError: StateFlow<String?> = _pdfExportError.asStateFlow()

    fun dismissPdfExportError() {
        _pdfExportError.value = null
    }

    fun shareActivityFullReport(context: Context, activity: Activity) {
        if (_isExportingReportPdf.value) return
        viewModelScope.launch {
            _isExportingReportPdf.value = true
            try {
                val file = withContext(Dispatchers.IO) {
                    com.example.presentation.reports.PdfExporter.exportActivityDetailsPdf(
                        activity = activity,
                        meetingTopics = activity.meetingTopics,
                        context = context,
                        terms = currentTerms
                    )
                }
                com.example.presentation.reports.PdfExporter.shareActivityPdf(file, activity.title, context, terms = currentTerms)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ActivityViewModel", "Failed to export/share activity PDF", e)
                _pdfExportError.value = "تعذر تصدير أو مشاركة ملف PDF"
            } finally {
                _isExportingReportPdf.value = false
            }
        }
    }

    fun shareActivityAsPdf(context: Context, activity: Activity) {
        shareActivityFullReport(context, activity)
    }

    private val _meetingNumbers = MutableStateFlow<Map<String, Int>>(emptyMap())
    val meetingNumbers: StateFlow<Map<String, Int>> = _meetingNumbers.asStateFlow()

    fun loadTrainingMeetingNumber(activityId: String) {
        if (_meetingNumbers.value.containsKey(activityId)) return
        viewModelScope.launch {
            val num = attendanceRepository?.getTrainingMeetingNumber(activityId) ?: 0
            if (num > 0) {
                _meetingNumbers.update { it + (activityId to num) }
            }
        }
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(ActivityFilter.ALL)
    val selectedFilter: StateFlow<ActivityFilter> = _selectedFilter.asStateFlow()

    // تدفق قائمة الأنشطة المجمعة والمفروزة ذكياً حسب الفترات الزمنية
    val listUiState: StateFlow<ActivityListUiState> = combine(
        observeActivitiesUseCase(),
        _searchQuery,
        _selectedFilter,
        termsRepository?.observeTerms() ?: flowOf(CustomTerms())
    ) { allActivities, query, filter, terms ->
        val filtered = allActivities.filter { activity ->
            val matchesFilter = when (filter) {
                ActivityFilter.UPCOMING -> activity.isUpcoming()
                ActivityFilter.PAST -> activity.isPast()
                ActivityFilter.ALL -> true
            }

            val q = query.trim().lowercase()
            val matchesQuery = if (q.isBlank()) true else {
                activity.title.lowercase().contains(q) ||
                        activity.location.lowercase().contains(q) ||
                        activity.activityType.displayLabel(terms).lowercase().contains(q) ||
                        activity.activityType.arabicLabel.lowercase().contains(q) ||
                        activity.responsibleNamesList.joinToString(" ").lowercase().contains(q)
            }

            matchesFilter && matchesQuery
        }

        val upcomingCount = allActivities.count { it.isUpcoming() }
        val pastCount = allActivities.count { it.isPast() }
        val grouped = groupActivitiesSmartly(filtered)

        ActivityListUiState.Success(
            allActivities = allActivities,
            filteredActivities = filtered,
            groupedActivities = grouped,
            upcomingCount = upcomingCount,
            pastCount = pastCount,
            totalCount = allActivities.size,
            filter = filter,
            searchQuery = query
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ActivityListUiState.Loading
    )

    // حالة تفاصيل النشاط
    private val _detailUiState = MutableStateFlow<ActivityDetailUiState>(ActivityDetailUiState.Loading)
    val detailUiState: StateFlow<ActivityDetailUiState> = _detailUiState.asStateFlow()

    // حالة استمارة إضافة / تعديل النشاط
    private val _formUiState = MutableStateFlow(ActivityFormUiState())
    val formUiState: StateFlow<ActivityFormUiState> = _formUiState.asStateFlow()

    fun onSearchQueryChanged(newQuery: String) {
        _searchQuery.value = newQuery
    }

    fun onFilterSelected(filter: ActivityFilter) {
        _selectedFilter.value = filter
    }

    /**
     * تحميل تفاصيل نشاط محدد
     */
    fun loadActivityDetail(id: String) {
        _detailUiState.value = ActivityDetailUiState.Loading
        viewModelScope.launch {
            val activity = getActivityByIdUseCase(id)
            if (activity != null) {
                _detailUiState.value = ActivityDetailUiState.Success(activity)
            } else {
                _detailUiState.value = ActivityDetailUiState.Error("تعذر العثور على بيانات النشاط")
            }
        }
    }

    /**
     * تهيئة الاستمارة للإضافة أو التعديل
     */
    fun initForm(activityId: String?) {
        hasEditedResponsibleInForm = false
        val today = com.example.domain.common.AppTimeZone.newCalendar().timeInMillis
        if (activityId.isNullOrBlank()) {
            _formUiState.value = ActivityFormUiState(
                startDate = today,
                endDate = today,
                type = ActivityType.TRAINING_MEETING.key,
                status = ActivityStatus.PLANNED.key,
                meetingTopics = listOf("") // موضوع افتراضي للاجتماع التدريبي
            )
        } else {
            _formUiState.value = ActivityFormUiState(isLoading = true)
            viewModelScope.launch {
                val activity = getActivityByIdUseCase(activityId)
                if (activity != null) {
                    val topics = if (activity.activityType.isMeetingType()) {
                        activity.meetingTopics.ifEmpty { listOf("") }
                    } else {
                        emptyList()
                    }
                    val approvedNames = approvedLeaders.value
                        .map { it.fullName.trim() }
                        .filter { it.isNotBlank() }
                        .toSet()
                    val selectedLeaders = mutableListOf<String>()
                    val otherLeaders = mutableListOf<String>()
                    activity.responsibleNamesList
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .forEach { name ->
                            if (name in approvedNames) {
                                selectedLeaders.add(name)
                            } else {
                                otherLeaders.add(name)
                            }
                        }
                    val mergedResponsible = mergeResponsibleNames(selectedLeaders, otherLeaders)
                    _formUiState.value = ActivityFormUiState(
                        id = activity.id,
                        title = activity.title,
                        type = activity.type,
                        startDate = activity.startDate,
                        endDate = activity.endDate,
                        startTime = activity.startTime,
                        endTime = activity.endTime,
                        location = activity.location,
                        objectivesList = activity.objectivesList,
                        toolsList = activity.toolsList,
                        responsibleNamesList = mergedResponsible,
                        selectedLeaderNames = selectedLeaders,
                        otherResponsibleNames = otherLeaders,
                        status = activity.status,
                        notesList = activity.notesList,
                        meetingTopics = topics,
                        finalReport = activity.finalReport,
                        collectSubscriptions = activity.collectSubscriptions,
                        customSubscriptionAmountInput = activity.customSubscriptionAmount?.toString() ?: "",
                        isLoading = false
                    )
                } else {
                    _formUiState.value = ActivityFormUiState(
                        isLoading = false,
                        generalError = "تعذر تحميل بيانات النشاط"
                    )
                }
            }
        }
    }

    fun onFormTitleChanged(title: String) {
        _formUiState.update { it.copy(title = title, titleError = null, generalError = null) }
    }

    fun onFormTypeChanged(type: String) {
        _formUiState.update { current ->
            val isMeeting = ActivityType.fromKey(type).isMeetingType()
            val updatedTopics = if (isMeeting) {
                if (current.meetingTopics.isEmpty()) listOf("") else current.meetingTopics
            } else {
                current.meetingTopics
            }
            val isTrainingMeeting = type == ActivityType.TRAINING_MEETING.key
            val newCustomAmount = if (isTrainingMeeting) "" else current.customSubscriptionAmountInput
            current.copy(
                type = type,
                typeError = null,
                generalError = null,
                meetingTopics = updatedTopics,
                customSubscriptionAmountInput = newCustomAmount
            )
        }
    }

    fun onAddTopic() {
        _formUiState.update { current ->
            current.copy(meetingTopics = current.meetingTopics + "")
        }
    }

    fun onUpdateTopic(index: Int, text: String) {
        _formUiState.update { current ->
            val updated = current.meetingTopics.toMutableList()
            if (index in updated.indices) {
                updated[index] = text
            }
            current.copy(meetingTopics = updated)
        }
    }

    fun onRemoveTopic(index: Int) {
        _formUiState.update { current ->
            val updated = current.meetingTopics.toMutableList()
            if (index in updated.indices) {
                updated.removeAt(index)
            }
            // إذا فرغت القائمة ونوع النشاط اجتماع، نضمن وجود حقل فارغ واحد على الأقل
            val finalTopics = if (updated.isEmpty() && ActivityType.fromKey(current.type).isMeetingType()) {
                listOf("")
            } else {
                updated
            }
            current.copy(meetingTopics = finalTopics)
        }
    }

    fun onFormStartDateChanged(millis: Long) {
        _formUiState.update { current ->
            val newEnd = if (current.endDate < millis) millis else current.endDate
            current.copy(startDate = millis, endDate = newEnd, startDateError = null, endDateError = null)
        }
    }

    fun onFormEndDateChanged(millis: Long) {
        _formUiState.update { it.copy(endDate = millis, endDateError = null, generalError = null) }
    }

    fun onFormStartTimeChanged(time: String) {
        _formUiState.update { it.copy(startTime = time) }
    }

    fun onFormEndTimeChanged(time: String) {
        _formUiState.update { it.copy(endTime = time) }
    }

    fun onFormLocationChanged(loc: String) {
        _formUiState.update { it.copy(location = loc) }
    }

    fun onFormObjectivesChanged(objectives: List<String>) {
        _formUiState.update { it.copy(objectivesList = objectives) }
    }

    fun onAddObjective() {
        _formUiState.update { it.copy(objectivesList = it.objectivesList + "") }
    }

    fun onUpdateObjective(index: Int, text: String) {
        _formUiState.update { current ->
            val updated = current.objectivesList.toMutableList()
            if (index in updated.indices) updated[index] = text
            current.copy(objectivesList = updated)
        }
    }

    fun onRemoveObjective(index: Int) {
        _formUiState.update { current ->
            val updated = current.objectivesList.toMutableList()
            if (index in updated.indices) updated.removeAt(index)
            current.copy(objectivesList = updated)
        }
    }

    fun onFormToolsChanged(tools: List<String>) {
        _formUiState.update { it.copy(toolsList = tools) }
    }

    fun onAddTool() {
        _formUiState.update { it.copy(toolsList = it.toolsList + "") }
    }

    fun onUpdateTool(index: Int, text: String) {
        _formUiState.update { current ->
            val updated = current.toolsList.toMutableList()
            if (index in updated.indices) updated[index] = text
            current.copy(toolsList = updated)
        }
    }

    fun onRemoveTool(index: Int) {
        _formUiState.update { current ->
            val updated = current.toolsList.toMutableList()
            if (index in updated.indices) updated.removeAt(index)
            current.copy(toolsList = updated)
        }
    }

    fun onFormResponsibleNamesChanged(names: List<String>) {
        hasEditedResponsibleInForm = true
        val approvedNames = approvedLeaders.value
            .map { it.fullName.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        val selected = mutableListOf<String>()
        val other = mutableListOf<String>()
        names.map { it.trim() }.filter { it.isNotBlank() }.distinct().forEach { name ->
            if (name in approvedNames) selected.add(name) else other.add(name)
        }
        _formUiState.update {
            it.copy(
                selectedLeaderNames = selected,
                otherResponsibleNames = other,
                responsibleNamesList = mergeResponsibleNames(selected, other)
            )
        }
    }

    fun onToggleResponsibleLeader(leaderName: String) {
        val trimmed = leaderName.trim()
        if (trimmed.isBlank()) return
        hasEditedResponsibleInForm = true
        _formUiState.update { current ->
            val updatedSelected = if (trimmed in current.selectedLeaderNames) {
                current.selectedLeaderNames - trimmed
            } else {
                current.selectedLeaderNames + trimmed
            }
            current.copy(
                selectedLeaderNames = updatedSelected,
                responsibleNamesList = mergeResponsibleNames(updatedSelected, current.otherResponsibleNames)
            )
        }
    }

    fun onRemoveSelectedLeader(leaderName: String) {
        hasEditedResponsibleInForm = true
        _formUiState.update { current ->
            val updatedSelected = current.selectedLeaderNames.filterNot { it == leaderName }
            current.copy(
                selectedLeaderNames = updatedSelected,
                responsibleNamesList = mergeResponsibleNames(updatedSelected, current.otherResponsibleNames)
            )
        }
    }

    fun onAddOtherResponsible() {
        hasEditedResponsibleInForm = true
        _formUiState.update { current ->
            current.copy(otherResponsibleNames = current.otherResponsibleNames + "")
        }
    }

    fun onUpdateOtherResponsible(index: Int, text: String) {
        hasEditedResponsibleInForm = true
        _formUiState.update { current ->
            val updated = current.otherResponsibleNames.toMutableList()
            if (index in updated.indices) updated[index] = text
            current.copy(
                otherResponsibleNames = updated,
                responsibleNamesList = mergeResponsibleNames(current.selectedLeaderNames, updated)
            )
        }
    }

    fun onRemoveOtherResponsible(index: Int) {
        hasEditedResponsibleInForm = true
        _formUiState.update { current ->
            val updated = current.otherResponsibleNames.toMutableList()
            if (index in updated.indices) updated.removeAt(index)
            current.copy(
                otherResponsibleNames = updated,
                responsibleNamesList = mergeResponsibleNames(current.selectedLeaderNames, updated)
            )
        }
    }

    fun onFormNotesChanged(notes: List<String>) {
        _formUiState.update { it.copy(notesList = notes) }
    }

    fun onAddNote() {
        _formUiState.update { it.copy(notesList = it.notesList + "") }
    }

    fun onUpdateNote(index: Int, text: String) {
        _formUiState.update { current ->
            val updated = current.notesList.toMutableList()
            if (index in updated.indices) updated[index] = text
            current.copy(notesList = updated)
        }
    }

    fun onRemoveNote(index: Int) {
        _formUiState.update { current ->
            val updated = current.notesList.toMutableList()
            if (index in updated.indices) updated.removeAt(index)
            current.copy(notesList = updated)
        }
    }

    fun onFormCollectSubscriptionsChanged(collect: Boolean) {
        _formUiState.update { current ->
            val newCustomAmount = if (!collect) "" else current.customSubscriptionAmountInput
            current.copy(
                collectSubscriptions = collect,
                customSubscriptionAmountInput = newCustomAmount
            )
        }
    }

    fun onFormCustomSubscriptionAmountChanged(amount: String) {
        val filtered = amount.filter { it.isDigit() }
        _formUiState.update { it.copy(customSubscriptionAmountInput = filtered) }
    }

    /**
     * حفظ استمارة النشاط مع تنظيف مواضيع الاجتماعات الفارغة
     */
    fun saveActivity() {
        val state = _formUiState.value
        val title = state.title.trim()

        var hasError = false
        var titleErr: Int? = null
        var dateErr: Int? = null
        var typeErr: Int? = null

        if (title.isBlank()) {
            titleErr = R.string.error_title_required
            hasError = true
        } else if (title.length < 3) {
            titleErr = R.string.error_title_short
            hasError = true
        }

        if (state.endDate < state.startDate) {
            dateErr = R.string.error_end_before_start
            hasError = true
        }

        if (state.type !in ActivityType.getAllKeys()) {
            typeErr = R.string.error_type_required
            hasError = true
        }

        if (hasError) {
            _formUiState.update {
                it.copy(
                    titleError = titleErr,
                    endDateError = dateErr,
                    typeError = typeErr
                )
            }
            return
        }

        if (inFlightGuard.isInFlight("saveActivity")) return

        _formUiState.update { it.copy(isSaving = true, generalError = null) }

        val job = viewModelScope.launchGuarded(inFlightGuard, key = "saveActivity") {
            try {
                val isMeeting = ActivityType.fromKey(state.type).isMeetingType()
                val cleanedTopics = if (isMeeting) {
                    state.meetingTopics.map { it.trim() }.filter { it.isNotBlank() }
                } else {
                    emptyList()
                }

                val isNonTraining = state.type != ActivityType.TRAINING_MEETING.key
                val customAmount = if (isNonTraining && state.collectSubscriptions) {
                    state.customSubscriptionAmountInput.toIntOrNull()
                } else {
                    null
                }

                val cleanedObjectives = state.objectivesList.map { it.trim() }.filter { it.isNotBlank() }
                val cleanedTools = state.toolsList.map { it.trim() }.filter { it.isNotBlank() }
                val cleanedNotes = state.notesList.map { it.trim() }.filter { it.isNotBlank() }
                val cleanedResponsible = mergeResponsibleNames(state.selectedLeaderNames, state.otherResponsibleNames)
                    .ifEmpty {
                        state.responsibleNamesList.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    }

                val activityToSave = Activity(
                    id = state.id,
                    title = title,
                    type = state.type,
                    startDate = state.startDate,
                    endDate = state.endDate,
                    startTime = state.startTime.trim(),
                    endTime = state.endTime.trim(),
                    location = state.location.trim(),
                    objectivesList = cleanedObjectives,
                    toolsList = cleanedTools,
                    responsibleNamesList = cleanedResponsible,
                    status = state.status,
                    notesList = cleanedNotes,
                    meetingTopics = cleanedTopics,
                    finalReport = state.finalReport.trim(),
                    collectSubscriptions = state.collectSubscriptions,
                    customSubscriptionAmount = customAmount
                )

                val result = if (state.id.isBlank()) {
                    addActivityUseCase(activityToSave).map { }
                } else {
                    updateActivityUseCase(activityToSave)
                }

                result.fold(
                    onSuccess = {
                        _formUiState.update { it.copy(isSaving = false, isSavedSuccess = true) }
                    },
                    onFailure = { error ->
                        _formUiState.update {
                            it.copy(
                                isSaving = false,
                                generalError = UserErrorMapper.toArabic(error, "حدث خطأ أثناء حفظ النشاط")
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
     * تحديد النشاط كمنجز مع التقرير الأدبي الإلزامي
     */
    fun markAsDoneWithReport(id: String, report: String, onComplete: () -> Unit = {}) {
        viewModelScope.launchGuarded(inFlightGuard, key = "activityAction:$id") {
            _isActionBusy.value = true
            try {
                val result = markActivityDoneWithReportUseCase(id, report)
                if (result.isSuccess) {
                    loadActivityDetail(id)
                    onComplete()
                } else {
                    _actionError.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر إنهاء النشاط وحفظ التقرير"
                    )
                }
            } finally {
                _isActionBusy.value = false
            }
        }
    }

    /**
     * تعديل التقرير الأدبي للنشاط المنجز
     */
    fun updateReport(id: String, report: String, onComplete: () -> Unit = {}) {
        viewModelScope.launchGuarded(inFlightGuard, key = "activityAction:$id") {
            _isActionBusy.value = true
            try {
                val result = updateActivityReportUseCase(id, report)
                if (result.isSuccess) {
                    loadActivityDetail(id)
                    onComplete()
                } else {
                    _actionError.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر تحديث التقرير"
                    )
                }
            } finally {
                _isActionBusy.value = false
            }
        }
    }

    /**
     * إلغاء النشاط
     */
    fun cancelActivity(id: String) {
        viewModelScope.launchGuarded(inFlightGuard, key = "activityAction:$id") {
            _isActionBusy.value = true
            try {
                val result = cancelActivityUseCase(id)
                if (result.isSuccess) {
                    loadActivityDetail(id)
                } else {
                    _actionError.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر إلغاء النشاط"
                    )
                }
            } finally {
                _isActionBusy.value = false
            }
        }
    }

    /**
     * حذف النشاط نهائياً
     */
    fun deleteActivity(id: String, onComplete: () -> Unit = {}) {
        viewModelScope.launchGuarded(inFlightGuard, key = "deleteActivity:$id") {
            if (authRepository != null && authRepository.getCurrentLeader()?.isMainLeader != true) {
                _actionError.value = "حذف الأنشطة متاح للقائد الرئيسي فقط"
                return@launchGuarded
            }
            _isDeleting.value = true
            try {
                val result = deleteActivityUseCase(id, DeleteActivityOptions(allowLegacyOverride = false))
                if (result.isSuccess) {
                    _legacyOverridePrompt.value = null
                    _detailUiState.value = ActivityDetailUiState.Deleted
                    onComplete()
                } else {
                    val err = result.exceptionOrNull()
                    if (err is LegacyDebtPaymentsException) {
                        _legacyOverridePrompt.value = LegacyOverridePrompt(
                            activityId = id,
                            legacyCount = err.legacyCount,
                            legacyTotalAmount = err.legacyTotalAmount
                        )
                    } else {
                        _actionError.value = UserErrorMapper.toArabic(
                            err,
                            "تعذر حذف النشاط"
                        )
                    }
                }
            } finally {
                _isDeleting.value = false
            }
        }
    }

    fun confirmLegacyOverrideDelete(onComplete: () -> Unit = {}) {
        val prompt = _legacyOverridePrompt.value ?: return
        viewModelScope.launchGuarded(inFlightGuard, key = "deleteActivity:${prompt.activityId}") {
            if (authRepository != null && authRepository.getCurrentLeader()?.isMainLeader != true) {
                _legacyOverridePrompt.value = null
                _actionError.value = "حذف الأنشطة متاح للقائد الرئيسي فقط"
                return@launchGuarded
            }
            _isDeleting.value = true
            try {
                val result = deleteActivityUseCase(
                    prompt.activityId,
                    DeleteActivityOptions(allowLegacyOverride = true)
                )
                if (result.isSuccess) {
                    _legacyOverridePrompt.value = null
                    _detailUiState.value = ActivityDetailUiState.Deleted
                    onComplete()
                } else {
                    _legacyOverridePrompt.value = null
                    _actionError.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر حذف النشاط"
                    )
                }
            } finally {
                _isDeleting.value = false
            }
        }
    }

    fun dismissLegacyOverridePrompt() {
        if (_isDeleting.value) return
        _legacyOverridePrompt.value = null
    }

    /**
     * تجميع الأنشطة ذكياً تحت العناوين: اليوم، غداً، هذا الأسبوع، قادم، سابق
     */
    private fun groupActivitiesSmartly(activities: List<Activity>): Map<String, List<Activity>> {
        val grouped = LinkedHashMap<String, MutableList<Activity>>()

        val nowCal = com.example.domain.common.AppTimeZone.newCalendar()
        val todayStart = (nowCal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val todayEnd = (nowCal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        val tomorrowEnd = todayEnd + (24 * 60 * 60 * 1000L)
        val endOfWeek = todayEnd + (7 * 24 * 60 * 60 * 1000L)

        val keyToday = "اليوم"
        val keyTomorrow = "غدًا"
        val keyThisWeek = "هذا الأسبوع"
        val keyUpcoming = "قادم"
        val keyPast = "سابق"

        for (activity in activities) {
            val header = when {
                activity.startDate in todayStart..todayEnd || (activity.startDate <= todayStart && activity.endDate >= todayStart) -> keyToday
                activity.startDate in (todayEnd + 1)..tomorrowEnd -> keyTomorrow
                activity.startDate in (tomorrowEnd + 1)..endOfWeek -> keyThisWeek
                activity.startDate > endOfWeek -> keyUpcoming
                activity.endDate < todayStart -> keyPast
                else -> keyUpcoming
            }

            grouped.getOrPut(header) { mutableListOf() }.add(activity)
        }

        return grouped
    }

    class Factory(
        private val repository: ActivityRepository,
        private val observeActivitiesUseCase: ObserveActivitiesUseCase,
        private val getActivityByIdUseCase: GetActivityByIdUseCase,
        private val addActivityUseCase: AddActivityUseCase,
        private val updateActivityUseCase: UpdateActivityUseCase,
        private val markActivityDoneUseCase: MarkActivityDoneUseCase,
        private val markActivityDoneWithReportUseCase: MarkActivityDoneWithReportUseCase,
        private val updateActivityReportUseCase: UpdateActivityReportUseCase,
        private val cancelActivityUseCase: CancelActivityUseCase,
        private val deleteActivityUseCase: DeleteActivityUseCase,
        private val attendanceRepository: AttendanceRepository? = null,
        private val getAttendanceForActivityUseCase: GetAttendanceForActivityUseCase? = null,
        private val getAttendanceRowsForActivityUseCase: GetAttendanceRowsForActivityUseCase? = null,
        private val termsRepository: TermsRepository? = null,
        private val authRepository: AuthRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ActivityViewModel(
                repository,
                observeActivitiesUseCase,
                getActivityByIdUseCase,
                addActivityUseCase,
                updateActivityUseCase,
                markActivityDoneUseCase,
                markActivityDoneWithReportUseCase,
                updateActivityReportUseCase,
                cancelActivityUseCase,
                deleteActivityUseCase,
                attendanceRepository,
                getAttendanceForActivityUseCase,
                getAttendanceRowsForActivityUseCase,
                termsRepository,
                authRepository
            ) as T
        }
    }
}
