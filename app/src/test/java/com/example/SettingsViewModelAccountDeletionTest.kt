package com.example

import com.example.domain.activity.ActivityRepository
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.usecases.ObservePointsSettingsUseCase
import com.example.domain.attendance.usecases.UpdatePointsSettingsUseCase
import com.example.domain.auth.AccountDeletionPolicy
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.domain.evaluation.EvaluationRepository
import com.example.domain.evaluation.usecases.AddCriteriaUseCase
import com.example.domain.evaluation.usecases.ArchiveCriteriaUseCase
import com.example.domain.evaluation.usecases.DeleteCriteriaUseCase
import com.example.domain.evaluation.usecases.ObserveCriteriaUseCase
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSettings
import com.example.domain.settings.BrandingRepository
import com.example.domain.settings.CustomTerms
import com.example.domain.settings.TermsRepository
import com.example.presentation.settings.SettingsEvent
import com.example.presentation.settings.SettingsViewModel
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelAccountDeletionTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(authRepo: AuthRepository): SettingsViewModel {
        val attendanceRepo = mock(AttendanceRepository::class.java)
        val financeRepo = mock(FinanceRepository::class.java)
        val evalRepo = mock(EvaluationRepository::class.java)
        val brandingRepo = mock(BrandingRepository::class.java)
        val termsRepo = mock(TermsRepository::class.java)
        val activityRepo = mock(ActivityRepository::class.java)

        `when`(attendanceRepo.observePointsSettings()).thenReturn(flowOf(AttendancePointsSettings()))
        `when`(financeRepo.observeSettings()).thenReturn(flowOf(FinanceSettings()))
        `when`(evalRepo.observeCriteria()).thenReturn(flowOf(emptyList()))
        `when`(termsRepo.observeTerms()).thenReturn(flowOf(CustomTerms()))

        return SettingsViewModel(
            observePointsSettingsUseCase = ObservePointsSettingsUseCase(attendanceRepo),
            updatePointsSettingsUseCase = UpdatePointsSettingsUseCase(attendanceRepo),
            financeRepository = financeRepo,
            observeCriteriaUseCase = ObserveCriteriaUseCase(evalRepo),
            addCriteriaUseCase = AddCriteriaUseCase(evalRepo),
            archiveCriteriaUseCase = ArchiveCriteriaUseCase(evalRepo),
            deleteCriteriaUseCase = DeleteCriteriaUseCase(evalRepo),
            authRepository = authRepo,
            brandingRepository = brandingRepo,
            termsRepository = termsRepo,
            activityRepository = activityRepo
        )
    }

    @Test
    fun `main leader with target runs updateMainLeader then deleteAccount in order`() = runTest {
        val fakeAuth = RecordingFakeAuthRepository(isMainLeader = true)
        val viewModel = createViewModel(fakeAuth)
        val events = mutableListOf<SettingsEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        viewModel.onConfirmDelete(newLeaderId = "leader-2")

        assertEquals(
            listOf("updateMainLeader:leader-2", "deleteAccount:leader-1"),
            fakeAuth.calls
        )
        assertEquals(listOf(SettingsEvent.AccountDeleted("تم حذف الحساب بنجاح")), events)
        assertFalse(viewModel.uiState.value.isDeletingAccount)
        collectJob.cancel()
    }

    @Test
    fun `transfer failure stops deletion and emits error message`() = runTest {
        val fakeAuth = RecordingFakeAuthRepository(
            isMainLeader = true,
            transferResult = Result.failure(UserFacingException("القائد المحدد غير موجود"))
        )
        val viewModel = createViewModel(fakeAuth)
        val events = mutableListOf<SettingsEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        viewModel.onConfirmDelete(newLeaderId = "leader-2")

        assertEquals(listOf("updateMainLeader:leader-2"), fakeAuth.calls)
        assertEquals(listOf(SettingsEvent.ShowMessage("القائد المحدد غير موجود")), events)
        assertFalse(viewModel.uiState.value.isDeletingAccount)
        collectJob.cancel()
    }

    @Test
    fun `main leader with null newLeaderId performs no mutation and emits require transfer message`() = runTest {
        val fakeAuth = RecordingFakeAuthRepository(isMainLeader = true)
        val viewModel = createViewModel(fakeAuth)
        val events = mutableListOf<SettingsEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        viewModel.onConfirmDelete(newLeaderId = null)

        assertTrue(fakeAuth.calls.isEmpty())
        assertEquals(
            listOf(SettingsEvent.ShowMessage(AccountDeletionPolicy.REQUIRE_TRANSFER_MESSAGE)),
            events
        )
        assertFalse(viewModel.uiState.value.isDeletingAccount)
        collectJob.cancel()
    }

    @Test
    fun `non-main leader calls deleteAccount without calling updateMainLeader`() = runTest {
        val fakeAuth = RecordingFakeAuthRepository(isMainLeader = false)
        val viewModel = createViewModel(fakeAuth)
        val events = mutableListOf<SettingsEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        viewModel.onConfirmDelete(newLeaderId = null)

        assertEquals(listOf("deleteAccount:leader-1"), fakeAuth.calls)
        assertEquals(listOf(SettingsEvent.AccountDeleted("تم حذف الحساب بنجاح")), events)
        assertFalse(viewModel.uiState.value.isDeletingAccount)
        collectJob.cancel()
    }

    @Test
    fun `deleteAccount failure after successful transfer emits retry guidance message`() = runTest {
        val fakeAuth = RecordingFakeAuthRepository(
            isMainLeader = true,
            transferResult = Result.success(Unit),
            deleteResult = Result.failure(IllegalStateException("network failure"))
        )
        val viewModel = createViewModel(fakeAuth)
        val events = mutableListOf<SettingsEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        viewModel.onConfirmDelete(newLeaderId = "leader-2")

        assertEquals(
            listOf("updateMainLeader:leader-2", "deleteAccount:leader-1"),
            fakeAuth.calls
        )
        assertEquals(
            listOf(SettingsEvent.ShowMessage("تم نقل الرئاسة بنجاح لكن تعذّر حذف الحساب. أعد المحاولة.")),
            events
        )
        assertFalse(viewModel.uiState.value.isDeletingAccount)
        collectJob.cancel()
    }

    private class RecordingFakeAuthRepository(
        private val isMainLeader: Boolean,
        private val transferResult: Result<Unit> = Result.success(Unit),
        private val deleteResult: Result<Unit> = Result.success(Unit)
    ) : AuthRepository {
        val calls = mutableListOf<String>()

        private val leader = Leader(
            uid = "leader-1",
            fullName = if (isMainLeader) "قائد رئيسي" else "قائد عادي",
            status = "approved",
            isMainLeader = isMainLeader
        )

        override val currentUser: FirebaseUser = mock(FirebaseUser::class.java).apply {
            `when`(uid).thenReturn("leader-1")
        }
        override val isEmailVerified: Boolean = true
        override fun observeAuthState(): Flow<FirebaseUser?> = flowOf(currentUser)
        override suspend fun login(email: String, password: String): Result<FirebaseUser> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signUp(fullName: String, email: String, password: String): Result<Unit> =
            Result.success(Unit)
        override suspend fun sendEmailVerification(): Result<Unit> = Result.success(Unit)
        override suspend fun reloadUser(): Result<Boolean> = Result.success(true)
        override fun logout() = Unit
        override fun observeAllLeaders(): Flow<List<Leader>> = flowOf(emptyList())
        override fun observeCurrentLeader(): Flow<Leader?> = flowOf(leader)
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(emptyList())
        override suspend fun getCurrentLeader(): Leader = leader
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)

        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> {
            calls.add("updateMainLeader:$newLeaderId")
            return transferResult
        }

        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> {
            calls.add("deleteAccount:${user.uid}")
            return deleteResult
        }
    }
}
