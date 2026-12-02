package com.example.presentation.hobby

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.hobby.HobbyBadge
import com.example.domain.hobby.usecases.AddHobbyBadgeUseCase
import com.example.domain.hobby.usecases.ArchiveHobbyBadgeUseCase
import com.example.domain.hobby.usecases.DeleteHobbyBadgeUseCase
import com.example.domain.hobby.usecases.MoveHobbyBadgeUseCase
import com.example.domain.hobby.usecases.ObserveAllHobbyBadgesUseCase
import com.example.domain.hobby.usecases.ObserveAllHobbyRequirementsUseCase
import com.example.domain.hobby.usecases.UnarchiveHobbyBadgeUseCase
import com.example.domain.hobby.usecases.UpdateHobbyBadgeUseCase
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
 * ViewModel لإدارة كتالوج شارات الهواية
 */
class HobbyBadgesCatalogViewModel(
    observeAllHobbyBadgesUseCase: ObserveAllHobbyBadgesUseCase,
    observeAllHobbyRequirementsUseCase: ObserveAllHobbyRequirementsUseCase,
    private val addHobbyBadgeUseCase: AddHobbyBadgeUseCase,
    private val updateHobbyBadgeUseCase: UpdateHobbyBadgeUseCase,
    private val archiveHobbyBadgeUseCase: ArchiveHobbyBadgeUseCase,
    private val unarchiveHobbyBadgeUseCase: UnarchiveHobbyBadgeUseCase,
    private val moveHobbyBadgeUseCase: MoveHobbyBadgeUseCase,
    private val deleteHobbyBadgeUseCase: DeleteHobbyBadgeUseCase
) : ViewModel() {

    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    private val _isDeleting = MutableStateFlow(false)
    private val actionGuard = InFlightGuard()

    val uiState: StateFlow<HobbyBadgesCatalogUiState> = combine(
        observeAllHobbyBadgesUseCase(),
        observeAllHobbyRequirementsUseCase(),
        _userMessage,
        _isSaving,
        _isDeleting
    ) { badges, requirements, msg, saving, deleting ->
        val list = badges.map { badge ->
            val count = requirements.count { it.badgeId == badge.id && it.isActive() }
            HobbyBadgeWithCount(badge = badge, activeRequirementsCount = count)
        }
        HobbyBadgesCatalogUiState.Success(
            badgesWithReqCount = list,
            userMessage = msg,
            isSaving = saving,
            isDeleting = deleting
        ) as HobbyBadgesCatalogUiState
    }.catch { throwable ->
        Log.w("HobbyBadgesCatalogVM", "Error observing hobby badges", throwable)
        emit(
            HobbyBadgesCatalogUiState.Error(
                UserErrorMapper.toArabic(
                    throwable,
                    "حدث خطأ غير متوقع أثناء تحميل شارات الهواية"
                )
            )
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HobbyBadgesCatalogUiState.Loading
    )

    fun clearUserMessage() {
        _userMessage.value = null
    }

    fun addBadge(name: String, description: String, iconKey: String, onDone: () -> Unit) {
        viewModelScope.launchGuarded(actionGuard, "save_hobby_badge") {
            _isSaving.value = true
            try {
                val result = addHobbyBadgeUseCase(
                    HobbyBadge(
                        name = name,
                        description = description,
                        iconKey = iconKey
                    )
                )
                if (result.isSuccess) {
                    _userMessage.value = "تمت إضافة الشارة بنجاح"
                    onDone()
                } else {
                    _userMessage.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر حفظ الشارة، يرجى المحاولة لاحقاً"
                    )
                }
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun updateBadge(badge: HobbyBadge, onDone: () -> Unit) {
        viewModelScope.launchGuarded(actionGuard, "save_hobby_badge") {
            _isSaving.value = true
            try {
                val result = updateHobbyBadgeUseCase(badge)
                if (result.isSuccess) {
                    _userMessage.value = "تم تعديل الشارة بنجاح"
                    onDone()
                } else {
                    _userMessage.value = UserErrorMapper.toArabic(
                        result.exceptionOrNull(),
                        "تعذر تعديل الشارة، يرجى المحاولة لاحقاً"
                    )
                }
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun archiveBadge(id: String) {
        viewModelScope.launchGuarded(actionGuard, "archive_badge_$id") {
            val result = archiveHobbyBadgeUseCase(id)
            if (result.isSuccess) {
                _userMessage.value = "تمت أرشفة الشارة"
            } else {
                _userMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "تعذر أرشفة الشارة"
                )
            }
        }
    }

    fun unarchiveBadge(id: String) {
        viewModelScope.launchGuarded(actionGuard, "archive_badge_$id") {
            val result = unarchiveHobbyBadgeUseCase(id)
            if (result.isSuccess) {
                _userMessage.value = "تم إلغاء أرشفة الشارة"
            } else {
                _userMessage.value = UserErrorMapper.toArabic(
                    result.exceptionOrNull(),
                    "تعذر إلغاء الأرشفة"
                )
            }
        }
    }

    fun moveUp(id: String) {
        viewModelScope.launchGuarded(actionGuard, "move_badge_$id") {
            moveHobbyBadgeUseCase.moveUp(id)
        }
    }

    fun moveDown(id: String) {
        viewModelScope.launchGuarded(actionGuard, "move_badge_$id") {
            moveHobbyBadgeUseCase.moveDown(id)
        }
    }

    fun deleteBadge(id: String, onCannotDelete: () -> Unit = {}, onFinished: () -> Unit = {}) {
        viewModelScope.launchGuarded(actionGuard, "delete_badge_$id") {
            _isDeleting.value = true
            try {
                val result = deleteHobbyBadgeUseCase(id)
                if (result.isSuccess) {
                    _userMessage.value = "تم حذف الشارة نهائياً"
                } else {
                    val ex = result.exceptionOrNull()
                    if (ex is IllegalStateException && ex.message == "GRANTED_TO_SCOUTS") {
                        onCannotDelete()
                    } else {
                        _userMessage.value = UserErrorMapper.toArabic(
                            ex,
                            "تعذر حذف الشارة، يرجى المحاولة لاحقاً"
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
        private val observeAllHobbyBadgesUseCase: ObserveAllHobbyBadgesUseCase,
        private val observeAllHobbyRequirementsUseCase: ObserveAllHobbyRequirementsUseCase,
        private val addHobbyBadgeUseCase: AddHobbyBadgeUseCase,
        private val updateHobbyBadgeUseCase: UpdateHobbyBadgeUseCase,
        private val archiveHobbyBadgeUseCase: ArchiveHobbyBadgeUseCase,
        private val unarchiveHobbyBadgeUseCase: UnarchiveHobbyBadgeUseCase,
        private val moveHobbyBadgeUseCase: MoveHobbyBadgeUseCase,
        private val deleteHobbyBadgeUseCase: DeleteHobbyBadgeUseCase
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HobbyBadgesCatalogViewModel(
                observeAllHobbyBadgesUseCase,
                observeAllHobbyRequirementsUseCase,
                addHobbyBadgeUseCase,
                updateHobbyBadgeUseCase,
                archiveHobbyBadgeUseCase,
                unarchiveHobbyBadgeUseCase,
                moveHobbyBadgeUseCase,
                deleteHobbyBadgeUseCase
            ) as T
        }
    }
}
