package com.example.presentation.academic

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.academic.AcademicReportRow
import com.example.domain.academic.AcademicResult
import com.example.domain.academic.AcademicResultsConfig
import com.example.domain.academic.AcademicResultsRepository
import com.example.domain.academic.AcademicResultsRules
import com.example.domain.academic.AcademicResultsSortMode
import com.example.domain.academic.AcademicTerms
import com.example.domain.auth.AuthRepository
import com.example.domain.common.ScoutSorter
import com.example.domain.scout.AcademicLevels
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.domain.settings.CustomTerms
import com.example.domain.settings.TermsRepository
import com.example.presentation.common.UserErrorMapper
import com.example.presentation.reports.PdfExporter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * حالة واجهة قسم النتائج الدراسية (المعدلات الفصلية ومعدل الشهادة)
 */
data class AcademicResultsUiState(
    val schoolYear: String = "",
    val selectedTerm: String = AcademicTerms.TERM_1,
    val scouts: List<Scout> = emptyList(),
    val resultsByScoutAndTerm: Map<String, Map<String, AcademicResult>> = emptyMap(),
    val config: AcademicResultsConfig = AcademicResultsConfig(),
    val isMainLeader: Boolean = false,
    val currentLeaderUid: String = "",
    val currentUnitId: String? = null,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val isTogglingLock: Boolean = false,
    val isExportingPdf: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
    val sortMode: AcademicResultsSortMode = AcademicResultsSortMode.ALPHABETICAL,
    val showCertificateTab: Boolean = false,
    val editingScout: Scout? = null,
    val editValidationError: EditValidationError? = null
) {
    val isSelectedTermOpen: Boolean
        get() = AcademicResultsRules.isTermOpen(config, selectedTerm)

    val canEditSelectedTerm: Boolean
        get() = isMainLeader && isSelectedTermOpen

    val visibleScouts: List<Scout>
        get() = if (selectedTerm == AcademicTerms.CERTIFICATE) {
            scouts.filter { AcademicLevels.shouldAllowCertificate(it) }
        } else {
            scouts
        }

    fun resultFor(scoutId: String, term: String = selectedTerm): AcademicResult? =
        resultsByScoutAndTerm[scoutId]?.get(term)
}

sealed interface EditValidationError {
    data class InvalidAverage(val maxScale: Int) : EditValidationError
    data object CertificateOnlyM4S3 : EditValidationError
    data object TermLocked : EditValidationError
}

/**
 * نموذج العرض لقسم النتائج الدراسية (مستقل تماماً عن نظام التقييم الكشفي).
 */
class AcademicResultsViewModel(
    private val scoutRepository: ScoutRepository,
    private val academicResultsRepository: AcademicResultsRepository,
    private val authRepository: AuthRepository,
    private val termsRepository: TermsRepository? = null
) : ViewModel() {

    private companion object {
        const val TAG = "AcademicResultsVM"
    }

    private val currentYear: String = academicResultsRepository.currentSchoolYear()

    private val _uiState = MutableStateFlow(
        AcademicResultsUiState(
            schoolYear = currentYear,
            isLoading = true
        )
    )
    val uiState: StateFlow<AcademicResultsUiState> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        startObserving()
    }

    fun retry() {
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        startObserving()
    }

    private fun startObserving() {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            combine(
                scoutRepository.observeScouts(),
                academicResultsRepository.observeResults(currentYear),
                academicResultsRepository.observeConfig(),
                authRepository.observeCurrentLeader()
            ) { allScouts, results, config, leader ->
                val activeSorted = ScoutSorter.sortScouts(allScouts.filter { it.isActive })
                val grouped = results.groupBy { it.scoutId }
                    .mapValues { (_, list) -> list.associateBy { it.term } }
                val hasCertificateEligible = activeSorted.any { AcademicLevels.shouldAllowCertificate(it) }
                Tuple4(
                    activeSorted,
                    grouped,
                    config,
                    leader,
                    hasCertificateEligible
                )
            }
                .catch { e ->
                    Log.w(TAG, "Failed observing academic results", e)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = UserErrorMapper.toArabic(e, "تعذر تحميل النتائج الدراسية")
                        )
                    }
                }
                .collect { (activeScouts, grouped, config, leader, hasCert) ->
                    _uiState.update { state ->
                        val nextTerm = if (!hasCert && state.selectedTerm == AcademicTerms.CERTIFICATE) {
                            AcademicTerms.TERM_1
                        } else {
                            state.selectedTerm
                        }
                        state.copy(
                            schoolYear = currentYear,
                            selectedTerm = nextTerm,
                            scouts = activeScouts,
                            resultsByScoutAndTerm = grouped,
                            config = config,
                            isMainLeader = leader?.isMainLeader == true,
                            currentLeaderUid = leader?.uid.orEmpty().ifBlank { authRepository.currentUser?.uid.orEmpty() },
                            currentUnitId = leader?.unitId,
                            isLoading = false,
                            errorMessage = null,
                            showCertificateTab = hasCert
                        )
                    }
                }
        }
    }

    fun selectTerm(term: String) {
        if (!AcademicTerms.isValidTerm(term)) return
        if (term == AcademicTerms.CERTIFICATE && !_uiState.value.showCertificateTab) return
        _uiState.update { it.copy(selectedTerm = term, editingScout = null, editValidationError = null) }
    }

    fun selectSortMode(mode: AcademicResultsSortMode) {
        _uiState.update { it.copy(sortMode = mode) }
    }

    fun openEditDialog(scout: Scout) {
        val state = _uiState.value
        if (!state.canEditSelectedTerm) return
        if (state.selectedTerm == AcademicTerms.CERTIFICATE && !AcademicLevels.shouldAllowCertificate(scout)) {
            _uiState.update { it.copy(snackbarMessage = "معدل الشهادة متاح فقط لأشبال الرابعة متوسط والثالثة ثانوي.") }
            return
        }
        _uiState.update { it.copy(editingScout = scout, editValidationError = null) }
    }

    fun dismissEditDialog() {
        _uiState.update { it.copy(editingScout = null, editValidationError = null) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun clearEditValidationError() {
        _uiState.update { it.copy(editValidationError = null) }
    }

    fun saveResult(
        scoutId: String,
        term: String,
        rawAverage: String,
        note: String
    ) {
        val state = _uiState.value
        if (!state.isMainLeader) {
            _uiState.update { it.copy(snackbarMessage = "عرض فقط — التعديل متاح للقائد الرئيسي فقط.") }
            return
        }
        if (!AcademicResultsRules.isTermOpen(state.config, term)) {
            _uiState.update { it.copy(editValidationError = EditValidationError.TermLocked) }
            return
        }
        val scout = state.scouts.firstOrNull { it.id == scoutId } ?: return
        val maxScale = AcademicResultsRules.maxScaleFor(scout, term)

        val normalized = rawAverage.trim().replace(',', '.')
        val parsed = normalized.toDoubleOrNull()
        if (parsed == null || !parsed.isFinite()) {
            _uiState.update { it.copy(editValidationError = EditValidationError.InvalidAverage(maxScale)) }
            return
        }

        when (val outcome = AcademicResultsRules.validateEntry(scout, term, parsed)) {
            is AcademicResultsRules.ValidationOutcome.InvalidAverage -> {
                _uiState.update { it.copy(editValidationError = EditValidationError.InvalidAverage(outcome.maxScale)) }
                return
            }
            AcademicResultsRules.ValidationOutcome.CertificateNotAllowed -> {
                _uiState.update { it.copy(editValidationError = EditValidationError.CertificateOnlyM4S3) }
                return
            }
            AcademicResultsRules.ValidationOutcome.InvalidTerm -> return
            is AcademicResultsRules.ValidationOutcome.Valid -> {
                if (state.isSaving) return
                _uiState.update { it.copy(isSaving = true, editValidationError = null) }

                val roundedAverage = String.format(Locale.US, "%.2f", parsed).toDouble()
                val resultItem = AcademicResult(
                    id = AcademicResultsRules.buildDocumentId(scout.id, term, state.schoolYear),
                    scoutId = scout.id,
                    scoutFullName = scout.fullName,
                    term = term,
                    schoolYear = state.schoolYear,
                    average = roundedAverage,
                    maxScale = outcome.maxScale,
                    note = note.trim(),
                    unitId = scout.unitId ?: state.currentUnitId,
                    updatedAt = System.currentTimeMillis(),
                    updatedBy = state.currentLeaderUid
                )

                viewModelScope.launch {
                    try {
                        academicResultsRepository.upsertResult(resultItem).fold(
                            onSuccess = {
                                _uiState.update {
                                    it.copy(
                                        isSaving = false,
                                        editingScout = null,
                                        editValidationError = null,
                                        snackbarMessage = "تم حفظ النتيجة الدراسية"
                                    )
                                }
                            },
                            onFailure = { err ->
                                _uiState.update {
                                    it.copy(
                                        isSaving = false,
                                        snackbarMessage = UserErrorMapper.toArabic(err, "تعذر حفظ النتيجة الدراسية")
                                    )
                                }
                            }
                        )
                    } catch (e: CancellationException) {
                        _uiState.update { it.copy(isSaving = false) }
                        throw e
                    }
                }
            }
        }
    }

    fun deleteResult(scoutId: String, term: String) {
        val state = _uiState.value
        if (!state.isMainLeader || !AcademicResultsRules.isTermOpen(state.config, term)) {
            _uiState.update { it.copy(editValidationError = EditValidationError.TermLocked) }
            return
        }
        if (state.isSaving) return
        _uiState.update { it.copy(isSaving = true) }

        viewModelScope.launch {
            try {
                academicResultsRepository.deleteResult(scoutId, term, state.schoolYear).fold(
                    onSuccess = {
                        _uiState.update {
                            it.copy(
                                isSaving = false,
                                editingScout = null,
                                editValidationError = null,
                                snackbarMessage = "تم حذف النتيجة الدراسية"
                            )
                        }
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(
                                isSaving = false,
                                snackbarMessage = UserErrorMapper.toArabic(err, "تعذر حذف النتيجة الدراسية")
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isSaving = false) }
                throw e
            }
        }
    }

    fun toggleTermOpen(term: String, open: Boolean) {
        val state = _uiState.value
        if (!state.isMainLeader || state.isTogglingLock) return
        if (!AcademicTerms.isValidTerm(term)) return

        _uiState.update { it.copy(isTogglingLock = true) }
        viewModelScope.launch {
            try {
                academicResultsRepository.updateTermOpen(
                    term = term,
                    open = open,
                    updatedBy = state.currentLeaderUid
                ).fold(
                    onSuccess = {
                        val msg = if (open) "تم فتح الفصل للإدخال والتعديل." else "تم إغلاق الفصل."
                        _uiState.update { it.copy(isTogglingLock = false, snackbarMessage = msg) }
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(
                                isTogglingLock = false,
                                snackbarMessage = UserErrorMapper.toArabic(err, "تعذر تحديث حالة قفل الفصل")
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isTogglingLock = false) }
                throw e
            }
        }
    }

    fun buildReportRows(sortMode: AcademicResultsSortMode = _uiState.value.sortMode): List<AcademicReportRow> {
        val state = _uiState.value
        val rows = state.scouts.map { scout ->
            val byTerm = state.resultsByScoutAndTerm[scout.id].orEmpty()
            AcademicReportRow(
                scout = scout,
                term1 = byTerm[AcademicTerms.TERM_1]?.average,
                term2 = byTerm[AcademicTerms.TERM_2]?.average,
                term3 = byTerm[AcademicTerms.TERM_3]?.average,
                certificate = if (AcademicLevels.shouldAllowCertificate(scout)) {
                    byTerm[AcademicTerms.CERTIFICATE]?.average
                } else null,
                maxScale = AcademicLevels.maxGradeForStage(scout.academicStage),
                levelLabel = AcademicLevels.arabicLabelForLevel(scout.academicLevelCode)
            )
        }
        return AcademicResultsRules.sortReportRows(rows, sortMode)
    }

    fun exportAndSharePdf(
        context: Context,
        sortMode: AcademicResultsSortMode,
        terms: CustomTerms = PdfExporter.currentTerms ?: CustomTerms()
    ) {
        val state = _uiState.value
        if (state.isExportingPdf) return
        _uiState.update { it.copy(isExportingPdf = true, sortMode = sortMode) }

        val rows = buildReportRows(sortMode)
        val schoolYear = state.schoolYear

        viewModelScope.launch {
            try {
                val effectiveTerms = try {
                    termsRepository?.observeTerms()?.firstOrNull() ?: terms
                } catch (e: Exception) {
                    terms
                }
                val file = withContext(Dispatchers.IO) {
                    PdfExporter.exportAcademicResultsPdf(
                        academicRows = rows,
                        schoolYear = schoolYear,
                        context = context,
                        terms = effectiveTerms,
                        sortMode = sortMode
                    )
                }
                PdfExporter.shareAcademicResultsPdf(
                    file = file,
                    schoolYear = schoolYear,
                    context = context,
                    terms = effectiveTerms
                )
                _uiState.update { it.copy(isExportingPdf = false) }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isExportingPdf = false) }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed exporting academic results PDF", e)
                _uiState.update {
                    it.copy(
                        isExportingPdf = false,
                        snackbarMessage = UserErrorMapper.toArabic(e, "تعذر إنشاء تقرير النتائج الدراسية")
                    )
                }
            }
        }
    }

    private data class Tuple4<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )

    class Factory(
        private val scoutRepository: ScoutRepository,
        private val academicResultsRepository: AcademicResultsRepository,
        private val authRepository: AuthRepository,
        private val termsRepository: TermsRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(AcademicResultsViewModel::class.java)) {
                return AcademicResultsViewModel(
                    scoutRepository = scoutRepository,
                    academicResultsRepository = academicResultsRepository,
                    authRepository = authRepository,
                    termsRepository = termsRepository
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
