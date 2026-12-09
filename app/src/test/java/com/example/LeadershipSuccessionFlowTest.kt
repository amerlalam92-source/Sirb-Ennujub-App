package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.example.presentation.common.LocalAppDensity
import com.example.domain.activity.ActivityRepository
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.usecases.ObservePointsSettingsUseCase
import com.example.domain.attendance.usecases.UpdatePointsSettingsUseCase
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.auth.LeadershipSuccessionPolicy
import com.example.domain.auth.usecases.CheckAndExecuteAutoSuccessionUseCase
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
import com.example.presentation.settings.screens.MainLeaderSettingsScreen
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LeadershipSuccessionFlowTest {

    @get:Rule
    val composeRule = createComposeRule()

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
    fun `SettingsViewModel filters out current main leader and pending leaders from succession candidates`() = runTest {
        val main = Leader(uid = "main-1", fullName = "القائد الرئيسي", status = "approved", isMainLeader = true)
        val approvedOther = Leader(uid = "leader-2", fullName = "أحمد", status = "approved", isMainLeader = false)
        val pendingOther = Leader(uid = "leader-3", fullName = "معلق", status = "pending", isMainLeader = false)
        val authRepo = FakeSuccessionAuthRepository(
            currentLeader = main,
            allLeaders = listOf(main, approvedOther, pendingOther)
        )

        val viewModel = createViewModel(authRepo)

        assertEquals(listOf(approvedOther), viewModel.uiState.value.approvedLeadersForSuccession)
    }

    @Test
    fun `normal leader cannot call updateSuccessor and main leader saves successorUid`() = runTest {
        val normalAuth = FakeSuccessionAuthRepository(
            currentLeader = Leader(uid = "leader-2", fullName = "قائد عادي", status = "approved", isMainLeader = false),
            allLeaders = emptyList()
        )
        val normalVm = createViewModel(normalAuth)
        val normalEvents = mutableListOf<SettingsEvent>()
        val job1 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            normalVm.events.collect { normalEvents.add(it) }
        }
        normalVm.updateSuccessor("leader-3")
        assertTrue(normalAuth.updatedSuccessors.isEmpty())
        assertEquals(listOf(SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط")), normalEvents)
        job1.cancel()

        val mainAuth = FakeSuccessionAuthRepository(
            currentLeader = Leader(uid = "main-1", fullName = "رئيسي", status = "approved", isMainLeader = true),
            allLeaders = listOf(
                Leader(uid = "main-1", fullName = "رئيسي", status = "approved", isMainLeader = true),
                Leader(uid = "leader-2", fullName = "أحمد", status = "approved", isMainLeader = false)
            )
        )
        val mainVm = createViewModel(mainAuth)
        val mainEvents = mutableListOf<SettingsEvent>()
        val job2 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            mainVm.events.collect { mainEvents.add(it) }
        }
        mainVm.updateSuccessor("leader-2")
        assertEquals(listOf("leader-2"), mainAuth.updatedSuccessors)
        assertEquals("leader-2", mainVm.uiState.value.successorUid)
        assertEquals(listOf(SettingsEvent.ShowMessage("تم حفظ خليفة القائد الرئيسي بنجاح")), mainEvents)
        job2.cancel()
    }

    @Test
    fun `MainLeaderSettingsScreen shows successor dropdown excluding main leader and saves selected successor`() {
        val main = Leader(uid = "main-1", fullName = "القائد الرئيسي", status = "approved", isMainLeader = true)
        val candidate = Leader(uid = "leader-2", fullName = "سعد الأمين", status = "approved", isMainLeader = false)
        val authRepo = FakeSuccessionAuthRepository(
            currentLeader = main,
            allLeaders = listOf(main, candidate)
        )
        val viewModel = createViewModel(authRepo)

        composeRule.setContent {
            MainLeaderSettingsScreen(
                viewModel = viewModel,
                onNavigateBack = {},
                onNavigateToLeaderManagement = {}
            )
        }

        composeRule.onNodeWithTag("successor_selection_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("خليفة القائد الرئيسي").assertIsDisplayed()
        composeRule.onNodeWithText(
            "في حال غيابك عن التطبيق لأكثر من أسبوع، ستنتقل الرئاسة تلقائياً إلى هذا القائد."
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("successor_dropdown").performClick()
        composeRule.onNodeWithTag("successor_leader_item_leader-2").assertIsDisplayed()
        composeRule.onNodeWithTag("successor_leader_item_main-1").assertDoesNotExist()
        composeRule.onNodeWithTag("successor_leader_item_leader-2").performClick()

        composeRule.onNodeWithTag("save_successor_button").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("leader-2"), authRepo.updatedSuccessors)
    }

    @Test
    fun `AutoSuccessionNoticeDialog displays required message and requires confirm button`() {
        var confirmed = false
        composeRule.setContent {
            val density = Density(1f, 1f)
            CompositionLocalProvider(
                LocalAppDensity provides density,
                LocalDensity provides density
            ) {
                AutoSuccessionNoticeDialog(onConfirm = { confirmed = true })
            }
        }

        composeRule.onNodeWithTag("auto_succession_notice_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(LeadershipSuccessionPolicy.SUCCESSION_NOTICE_MESSAGE).assertIsDisplayed()
        assertFalse(confirmed)

        composeRule.onNodeWithTag("confirm_auto_succession_dialog_button").performClick()
        assertTrue(confirmed)
    }

    @Test
    fun `CheckAndExecuteAutoSuccessionUseCase delegates to AuthRepository`() = runTest {
        val authRepo = FakeSuccessionAuthRepository(
            currentLeader = Leader(uid = "leader-2", status = "approved", isMainLeader = false),
            allLeaders = emptyList(),
            autoSuccessionResult = Result.success(true)
        )
        val useCase = CheckAndExecuteAutoSuccessionUseCase(authRepo)

        val result = useCase()

        assertTrue(result.isSuccess)
        assertEquals(true, result.getOrNull())
        assertEquals(1, authRepo.autoSuccessionChecks)
    }

    private class FakeSuccessionAuthRepository(
        currentLeader: Leader?,
        allLeaders: List<Leader>,
        private val autoSuccessionResult: Result<Boolean> = Result.success(false)
    ) : AuthRepository {
        private val currentLeaderFlow = MutableStateFlow(currentLeader)
        private val allLeadersFlow = MutableStateFlow(allLeaders)
        val updatedSuccessors = mutableListOf<String>()
        var autoSuccessionChecks = 0

        override val currentUser: FirebaseUser? = null
        override val isEmailVerified: Boolean = true
        override fun observeAuthState(): Flow<FirebaseUser?> = flowOf(null)
        override suspend fun login(email: String, password: String): Result<FirebaseUser> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signUp(fullName: String, email: String, password: String): Result<Unit> = Result.success(Unit)
        override suspend fun sendEmailVerification(): Result<Unit> = Result.success(Unit)
        override suspend fun reloadUser(): Result<Boolean> = Result.success(true)
        override fun logout() = Unit
        override fun observeAllLeaders(): Flow<List<Leader>> = allLeadersFlow
        override fun observeCurrentLeader(): Flow<Leader?> = currentLeaderFlow
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(emptyList())
        override suspend fun getCurrentLeader(): Leader? = currentLeaderFlow.value
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)

        override suspend fun updateSuccessor(successorUid: String): Result<Unit> {
            updatedSuccessors.add(successorUid)
            currentLeaderFlow.value = currentLeaderFlow.value?.copy(successorUid = successorUid)
            return Result.success(Unit)
        }

        override suspend fun checkAndExecuteAutoSuccession(): Result<Boolean> {
            autoSuccessionChecks++
            return autoSuccessionResult
        }
    }
}
