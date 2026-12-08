package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.domain.activity.ActivityRepository
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.usecases.ObservePointsSettingsUseCase
import com.example.domain.attendance.usecases.UpdatePointsSettingsUseCase
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.evaluation.CriteriaType
import com.example.domain.evaluation.EvaluationCriteria
import com.example.domain.evaluation.EvaluationRepository
import com.example.domain.evaluation.ScoutEvaluation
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
import com.example.presentation.settings.SettingsHubScreen
import com.example.presentation.settings.SettingsViewModel
import com.example.presentation.settings.screens.EvaluationPointsSettingsScreen
import com.example.presentation.settings.screens.GeneralSettingsScreen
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsVisibilityAndRelocationTest {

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

    private fun createViewModel(
        isMainLeader: Boolean,
        attendanceRepo: AttendanceRepository = mock(AttendanceRepository::class.java),
        financeRepo: FinanceRepository = mock(FinanceRepository::class.java),
        termsRepo: TermsRepository = FakeTermsRepository(),
        evalRepo: EvaluationRepository = FakeEvaluationRepository()
    ): SettingsViewModel {
        val leader = Leader(
            uid = "leader-1",
            fullName = if (isMainLeader) "قائد رئيسي" else "قائد عادي",
            status = "approved",
            isMainLeader = isMainLeader
        )
        val authRepo = FakeAuthRepository(leader)
        `when`(attendanceRepo.observePointsSettings()).thenReturn(flowOf(AttendancePointsSettings()))
        `when`(financeRepo.observeSettings()).thenReturn(flowOf(FinanceSettings()))
        val brandingRepo = mock(BrandingRepository::class.java)
        val activityRepo = mock(ActivityRepository::class.java)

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
    fun `normal leader only sees General Settings and Account Settings in SettingsHubScreen`() {
        val viewModel = createViewModel(isMainLeader = false)
        assertFalse(viewModel.isMainLeader.value)
        assertFalse(viewModel.uiState.value.isMainLeader)

        composeRule.setContent {
            SettingsHubScreen(
                viewModel = viewModel,
                onNavigateBack = {},
                onNavigateToGeneralSettings = {},
                onNavigateToEvaluationPointsSettings = {},
                onNavigateToFinanceSettings = {},
                onNavigateToMainLeaderSettings = {},
                onNavigateToAccountSettings = {}
            )
        }

        composeRule.onNodeWithTag("settings_card_general").assertIsDisplayed()
        composeRule.onNodeWithText("الإعدادات العامة").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_card_account").assertIsDisplayed()
        composeRule.onNodeWithText("إعدادات الحساب").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_card_evaluation_points").assertDoesNotExist()
        composeRule.onNodeWithText("إعدادات التقييم والنقاط").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_card_finance").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_card_main_leader").assertDoesNotExist()
    }

    @Test
    fun `main leader sees General, Evaluation and Points, Finance, Main Leader, and Account Settings`() {
        val viewModel = createViewModel(isMainLeader = true)
        assertTrue(viewModel.isMainLeader.value)
        assertTrue(viewModel.uiState.value.isMainLeader)

        composeRule.setContent {
            SettingsHubScreen(
                viewModel = viewModel,
                onNavigateBack = {},
                onNavigateToGeneralSettings = {},
                onNavigateToEvaluationPointsSettings = {},
                onNavigateToFinanceSettings = {},
                onNavigateToMainLeaderSettings = {},
                onNavigateToAccountSettings = {}
            )
        }

        composeRule.onNodeWithTag("settings_card_general").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_card_evaluation_points").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_card_finance").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("settings_card_main_leader"))
        composeRule.onNodeWithTag("settings_card_main_leader").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("settings_card_account"))
        composeRule.onNodeWithTag("settings_card_account").assertIsDisplayed()
    }

    @Test
    fun `GeneralSettingsScreen shows ActivityRemindersSection for normal leaders and excludes evaluation points`() {
        val viewModel = createViewModel(isMainLeader = false)

        composeRule.setContent {
            GeneralSettingsScreen(
                viewModel = viewModel,
                onNavigateBack = {}
            )
        }

        composeRule.onNodeWithText("تذكيرات الأنشطة").assertIsDisplayed()
        composeRule.onNodeWithTag("reminders_enabled_switch").assertIsDisplayed()
        composeRule.onNodeWithTag("value_base_points").assertDoesNotExist()
        composeRule.onNodeWithTag("add_criteria_button").assertDoesNotExist()
    }

    @Test
    fun `EvaluationPointsSettingsScreen shows points and criteria without ActivityRemindersSection`() {
        val viewModel = createViewModel(isMainLeader = true)

        composeRule.setContent {
            EvaluationPointsSettingsScreen(
                viewModel = viewModel,
                onNavigateBack = {}
            )
        }

        composeRule.onNodeWithTag("value_base_points").assertIsDisplayed()
        composeRule.onNodeWithTag("add_criteria_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("reminders_enabled_switch").assertDoesNotExist()
    }

    @Test
    fun `normal leader permission checks in SettingsViewModel remain enforced`() = runTest {
        val attendanceRepo = mock(AttendanceRepository::class.java)
        val financeRepo = mock(FinanceRepository::class.java)
        val termsRepo = FakeTermsRepository()
        val viewModel = createViewModel(
            isMainLeader = false,
            attendanceRepo = attendanceRepo,
            financeRepo = financeRepo,
            termsRepo = termsRepo
        )

        viewModel.saveSettings()
        viewModel.saveFinanceSettings()
        viewModel.updateCustomTerms(CustomTerms(scoutSingular = "تعديل"))

        verify(attendanceRepo, never()).updatePointsSettings(AttendancePointsSettings())
        verify(financeRepo, never()).updateSettings(FinanceSettings())
        assertFalse(termsRepo.updateCalled)
    }

    @Test
    fun `normal leader calling criteria mutations never invokes criteria use cases or toggles saving flags`() = runTest {
        val evalRepo = FakeEvaluationRepository()
        val viewModel = createViewModel(
            isMainLeader = false,
            evalRepo = evalRepo
        )
        val emittedEvents = mutableListOf<SettingsEvent>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.events.collect { emittedEvents.add(it) }
        }

        val criterion = EvaluationCriteria(id = "c-1", name = "انضباط", maxScore = 10)
        viewModel.addCriteria("معيار جديد", 10, CriteriaType.LEADER_CRITERIA)
        assertFalse(viewModel.uiState.value.isSavingCriteria)

        viewModel.onDeleteCriteriaClicked(criterion)
        viewModel.onDeleteCriteriaConfirmed()
        assertFalse(viewModel.uiState.value.isDeletingCriteria)

        viewModel.archiveOrDeleteCriteria("c-2")
        assertFalse(viewModel.uiState.value.isDeletingCriteria)

        assertTrue(evalRepo.addedCriteria.isEmpty())
        assertTrue(evalRepo.archivedIds.isEmpty())
        assertTrue(evalRepo.deletedIds.isEmpty())
        assertEquals(
            listOf(
                SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط"),
                SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط"),
                SettingsEvent.ShowMessage("هذا الإجراء متاح للقائد الرئيسي فقط")
            ),
            emittedEvents
        )

        collectJob.cancel()
    }

    @Test
    fun `main leader calling criteria mutations invokes add, archive, and delete use cases`() = runTest {
        val evalRepo = FakeEvaluationRepository()
        val viewModel = createViewModel(
            isMainLeader = true,
            evalRepo = evalRepo
        )

        viewModel.addCriteria("معيار جديد", 15, CriteriaType.LEADER_CRITERIA)
        assertEquals(1, evalRepo.addedCriteria.size)
        assertEquals("معيار جديد", evalRepo.addedCriteria.first().name)
        assertEquals(15, evalRepo.addedCriteria.first().maxScore)

        val criterion = EvaluationCriteria(id = "c-1", name = "انضباط", maxScore = 10)
        viewModel.onDeleteCriteriaClicked(criterion)
        viewModel.onDeleteCriteriaConfirmed()
        assertEquals(listOf("c-1"), evalRepo.archivedIds)
        assertTrue(evalRepo.deletedIds.isEmpty())

        evalRepo.archiveResult = Result.failure(IllegalStateException("archive failed"))
        viewModel.archiveOrDeleteCriteria("c-2")
        assertEquals(listOf("c-1", "c-2"), evalRepo.archivedIds)
        assertEquals(listOf("c-2"), evalRepo.deletedIds)
    }

    private class FakeEvaluationRepository : EvaluationRepository {
        val addedCriteria = mutableListOf<EvaluationCriteria>()
        val archivedIds = mutableListOf<String>()
        val deletedIds = mutableListOf<String>()
        var archiveResult: Result<Unit> = Result.success(Unit)
        var deleteResult: Result<Unit> = Result.success(Unit)

        override fun observeCriteria(): Flow<List<EvaluationCriteria>> = flowOf(emptyList())

        override suspend fun addCriteria(criteria: EvaluationCriteria): Result<Unit> {
            addedCriteria.add(criteria)
            return Result.success(Unit)
        }

        override suspend fun updateCriteria(criteria: EvaluationCriteria): Result<Unit> = Result.success(Unit)

        override suspend fun archiveCriteria(id: String): Result<Unit> {
            archivedIds.add(id)
            return archiveResult
        }

        override suspend fun deleteCriteria(id: String): Result<Unit> {
            deletedIds.add(id)
            return deleteResult
        }

        override suspend fun saveEvaluation(evaluation: ScoutEvaluation): Result<Unit> = Result.success(Unit)

        override suspend fun deleteEvaluation(id: String): Result<Unit> = Result.success(Unit)

        override fun getEvaluationsForActivity(activityId: String): Flow<List<ScoutEvaluation>> = flowOf(emptyList())

        override fun getEvaluationsForActivityByLeader(
            activityId: String,
            leaderId: String
        ): Flow<List<ScoutEvaluation>> = flowOf(emptyList())

        override fun getEvaluationsForScout(scoutId: String): Flow<List<ScoutEvaluation>> = flowOf(emptyList())

        override fun observeAllEvaluations(): Flow<List<ScoutEvaluation>> = flowOf(emptyList())

        override suspend fun deleteAllActivityEvaluations(): Result<Unit> = Result.success(Unit)
    }

    private class FakeTermsRepository : TermsRepository {
        var updateCalled = false
        override fun observeTerms(): Flow<CustomTerms> = flowOf(CustomTerms())
        override suspend fun updateTerms(terms: CustomTerms): Result<Unit> {
            updateCalled = true
            return Result.success(Unit)
        }
        override fun replaceCustomWords(text: String, terms: CustomTerms): String = text
    }

    private class FakeAuthRepository(
        private val currentLeader: Leader?
    ) : AuthRepository {
        override val currentUser: FirebaseUser? = null
        override val isEmailVerified: Boolean = false
        override fun observeAuthState(): Flow<FirebaseUser?> = flowOf(null)
        override suspend fun login(email: String, password: String): Result<FirebaseUser> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signUp(fullName: String, email: String, password: String): Result<Unit> = Result.success(Unit)
        override suspend fun sendEmailVerification(): Result<Unit> = Result.success(Unit)
        override suspend fun reloadUser(): Result<Boolean> = Result.success(true)
        override fun logout() = Unit
        override fun observeAllLeaders(): Flow<List<Leader>> = flowOf(emptyList())
        override fun observeCurrentLeader(): Flow<Leader?> = flowOf(currentLeader)
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(emptyList())
        override suspend fun getCurrentLeader(): Leader? = currentLeader
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)
    }
}
