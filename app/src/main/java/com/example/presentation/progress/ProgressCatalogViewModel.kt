package com.example.presentation.progress

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.progress.BadgeLevel
import com.example.domain.progress.ProgressRequirement
import com.example.domain.progress.usecases.AddRequirementUseCase
import com.example.domain.progress.usecases.ArchiveRequirementUseCase
import com.example.domain.progress.usecases.DeleteRequirementUseCase
import com.example.domain.progress.usecases.MoveRequirementUseCase
import com.example.domain.progress.usecases.ObserveAllRequirementsUseCase
import com.example.domain.progress.usecases.UnarchiveRequirementUseCase
import com.example.domain.progress.usecases.UpdateRequirementUseCase
import com.example.presentation.common.InFlightGuard
import com.example.presentation.common.UserErrorMapper
import com.example.presentation.common.launchGuarded
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * ViewModel لإدارة كتالوج متطلبات بطاقة التقدم (القبول، المبتدئ، الثاني، الأول)
 */
class ProgressCatalogViewModel(
    observeAllRequirementsUseCase: ObserveAllRequirementsUseCase,
    private val addRequirementUseCase: AddRequirementUseCase,
    private val updateRequirementUseCase: UpdateRequirementUseCase,
    private val archiveRequirementUseCase: ArchiveRequirementUseCase,
    private val unarchiveRequirementUseCase: UnarchiveRequirementUseCase,
    private val moveRequirementUseCase: MoveRequirementUseCase,
    private val deleteRequirementUseCase: DeleteRequirementUseCase,
    observeAllHobbyBadgesUseCase: com.example.domain.hobby.usecases.ObserveAllHobbyBadgesUseCase? = null
) : ViewModel() {

    private val _selectedLevel = MutableStateFlow(BadgeLevel.ACCEPTANCE)
    val selectedLevel: StateFlow<BadgeLevel> = _selectedLevel.asStateFlow()

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    private val _isDeleting = MutableStateFlow(false)
    private val actionGuard = InFlightGuard()

    private val hobbyBadgesFlow = observeAllHobbyBadgesUseCase?.invoke() ?: kotlinx.coroutines.flow.flowOf(emptyList())

    val uiState: StateFlow<ProgressCatalogUiState> = combine(
        observeAllRequirementsUseCase(),
        _selectedLevel,
        _userMessage,
        hobbyBadgesFlow,
        combine(_isSaving, _isDeleting, ::Pair)
    ) { allReqs, level, msg, hobbyBadges, busy ->
        val levelReqs = allReqs.filter { it.badgeLevel == level.key }.sortedBy { it.order }
        val activeCount = levelReqs.count { it.isActive() }
        ProgressCatalogUiState.Success(
            selectedLevel = level,
            allRequirements = allReqs,
            filteredRequirements = levelReqs,
            hobbyBadges = hobbyBadges,
            activeCount = activeCount,
            totalCount = levelReqs.size,
            userMessage = msg,
            isSaving = busy.first,
            isDeleting = busy.second
        ) as ProgressCatalogUiState
    }.catch { throwable ->
        Log.w("ProgressCatalogVM", "Error observing progress catalog", throwable)
        emit(
            ProgressCatalogUiState.Error(
                UserErrorMapper.toArabic(
                    throwable,
                    "حدث خطأ غير متوقع أثناء تحميل البيانات"
                )
            )
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ProgressCatalogUiState.Loading
    )

    fun selectLevel(level: BadgeLevel) {
        _selectedLevel.value = level
    }

    fun clearUserMessage() {
        _userMessage.value = null
    }

    fun addRequirement(title: String, description: String, linkedHobbyBadgesCount: Int? = null, onComplete: () -> Unit) {
        val level = _selectedLevel.value
        viewModelScope.launchGuarded(actionGuard, "save_progress_req") {
            _isSaving.value = true
            try {
                val req = ProgressRequirement(
                    badgeLevel = level.key,
                    title = title.trim(),
                    description = description.trim(),
                    linkedHobbyBadgesCount = linkedHobbyBadgesCount
                )
                val result = addRequirementUseCase(req)
                if (result.isSuccess) {
                    onComplete()
                } else {
                    _userMessage.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "حدث خطأ أثناء الإضافة"
                    )
                }
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun updateRequirement(req: ProgressRequirement, onComplete: () -> Unit) {
        viewModelScope.launchGuarded(actionGuard, "save_progress_req") {
            _isSaving.value = true
            try {
                val result = updateRequirementUseCase(req)
                if (result.isSuccess) {
                    onComplete()
                } else {
                    _userMessage.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "حدث خطأ أثناء التعديل"
                    )
                }
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun toggleArchive(req: ProgressRequirement) {
        viewModelScope.launchGuarded(actionGuard, "archive_progress_req_${req.id}") {
            val result = if (req.archived) {
                unarchiveRequirementUseCase(req.id)
            } else {
                archiveRequirementUseCase(req.id)
            }
            if (result.isFailure) {
                _userMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "تعذر تحديث حالة المتطلب"
                )
            }
        }
    }

    fun moveUp(id: String) {
        viewModelScope.launchGuarded(actionGuard, "move_progress_req_$id") {
            moveRequirementUseCase.moveUp(id)
        }
    }

    fun moveDown(id: String) {
        viewModelScope.launchGuarded(actionGuard, "move_progress_req_$id") {
            moveRequirementUseCase.moveDown(id)
        }
    }

    fun deleteRequirement(id: String, onCannotDelete: () -> Unit = {}, onFinished: () -> Unit = {}) {
        viewModelScope.launchGuarded(actionGuard, "delete_progress_req_$id") {
            _isDeleting.value = true
            try {
                val result = deleteRequirementUseCase(id)
                if (result.isFailure) {
                    val err = result.exceptionOrNull()
                    if (err is IllegalStateException && err.message == "USED_BY_SCOUTS") {
                        onCannotDelete()
                    } else {
                        _userMessage.value = UserErrorMapper.toArabic(
                            err,
                            "تعذر حذف المتطلب"
                        )
                    }
                }
            } finally {
                _isDeleting.value = false
                onFinished()
            }
        }
    }

    class Factory(
        private val observeAllRequirementsUseCase: ObserveAllRequirementsUseCase,
        private val addRequirementUseCase: AddRequirementUseCase,
        private val updateRequirementUseCase: UpdateRequirementUseCase,
        private val archiveRequirementUseCase: ArchiveRequirementUseCase,
        private val unarchiveRequirementUseCase: UnarchiveRequirementUseCase,
        private val moveRequirementUseCase: MoveRequirementUseCase,
        private val deleteRequirementUseCase: DeleteRequirementUseCase,
        private val observeAllHobbyBadgesUseCase: com.example.domain.hobby.usecases.ObserveAllHobbyBadgesUseCase? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ProgressCatalogViewModel(
                observeAllRequirementsUseCase,
                addRequirementUseCase,
                updateRequirementUseCase,
                archiveRequirementUseCase,
                unarchiveRequirementUseCase,
                moveRequirementUseCase,
                deleteRequirementUseCase,
                observeAllHobbyBadgesUseCase
            ) as T
        }
    }
}
