package com.example

import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.DeleteActivityOptions
import com.example.domain.activity.LegacyDebtPaymentsException
import com.example.domain.activity.MaintenanceReport
import com.example.domain.activity.usecases.AddActivityUseCase
import com.example.domain.activity.usecases.CancelActivityUseCase
import com.example.domain.activity.usecases.DeleteActivityUseCase
import com.example.domain.activity.usecases.GetActivityByIdUseCase
import com.example.domain.activity.usecases.MarkActivityDoneUseCase
import com.example.domain.activity.usecases.MarkActivityDoneWithReportUseCase
import com.example.domain.activity.usecases.ObserveActivitiesUseCase
import com.example.domain.activity.usecases.UpdateActivityReportUseCase
import com.example.domain.activity.usecases.UpdateActivityUseCase
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.presentation.activity.ActivityDetailUiState
import com.example.presentation.activity.ActivityViewModel
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeleteActivityOverrideViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `LegacyDebtPaymentsException populates legacyOverridePrompt and confirmLegacyOverrideDelete passes allowLegacyOverride`() =
        runTest(testDispatcher) {
            val repo = RecordingDeleteActivityRepository(
                onDelete = { _, options ->
                    if (options.allowLegacyOverride) {
                        Result.success(Unit)
                    } else {
                        Result.failure(LegacyDebtPaymentsException(legacyCount = 2, legacyTotalAmount = 350))
                    }
                }
            )
            val vm = createViewModel(repo)
            advanceUntilIdle()

            var completed = false
            vm.deleteActivity("act_1") { completed = true }
            advanceUntilIdle()

            assertFalse(completed)
            val prompt = vm.legacyOverridePrompt.value
            assertNotNull(prompt)
            assertEquals("act_1", prompt!!.activityId)
            assertEquals(2, prompt.legacyCount)
            assertEquals(350, prompt.legacyTotalAmount)
            assertNull(vm.actionError.value)
            assertEquals(listOf("act_1" to false), repo.recordedCalls)

            vm.confirmLegacyOverrideDelete { completed = true }
            advanceUntilIdle()

            assertTrue(completed)
            assertNull(vm.legacyOverridePrompt.value)
            assertTrue(vm.detailUiState.value is ActivityDetailUiState.Deleted)
            assertEquals(
                listOf("act_1" to false, "act_1" to true),
                repo.recordedCalls
            )
        }

    @Test
    fun `dismissLegacyOverridePrompt clears prompt without retrying and non-legacy errors surface in actionError`() =
        runTest(testDispatcher) {
            val repo = RecordingDeleteActivityRepository(
                onDelete = { _, _ ->
                    Result.failure(LegacyDebtPaymentsException(legacyCount = 1, legacyTotalAmount = 100))
                }
            )
            val vm = createViewModel(repo)
            advanceUntilIdle()

            vm.deleteActivity("act_2")
            advanceUntilIdle()
            assertNotNull(vm.legacyOverridePrompt.value)

            vm.dismissLegacyOverridePrompt()
            assertNull(vm.legacyOverridePrompt.value)
            assertEquals(1, repo.recordedCalls.size)

            repo.onDelete = { _, _ ->
                Result.failure(UserFacingException("لا يمكن حذف نشاط مضى عليه أكثر من أسبوع بعد تسجيل معاملات مالية."))
            }
            vm.deleteActivity("act_old")
            advanceUntilIdle()
            assertNull(vm.legacyOverridePrompt.value)
            assertEquals(
                "لا يمكن حذف نشاط مضى عليه أكثر من أسبوع بعد تسجيل معاملات مالية.",
                vm.actionError.value
            )
        }

    private fun createViewModel(repo: ActivityRepository): ActivityViewModel {
        return ActivityViewModel(
            repository = repo,
            observeActivitiesUseCase = ObserveActivitiesUseCase(repo),
            getActivityByIdUseCase = GetActivityByIdUseCase(repo),
            addActivityUseCase = AddActivityUseCase(repo),
            updateActivityUseCase = UpdateActivityUseCase(repo),
            markActivityDoneUseCase = MarkActivityDoneUseCase(repo),
            markActivityDoneWithReportUseCase = MarkActivityDoneWithReportUseCase(repo),
            updateActivityReportUseCase = UpdateActivityReportUseCase(repo),
            cancelActivityUseCase = CancelActivityUseCase(repo),
            deleteActivityUseCase = DeleteActivityUseCase(repo),
            authRepository = FakeMainLeaderAuthRepository()
        )
    }

    private class RecordingDeleteActivityRepository(
        var onDelete: (String, DeleteActivityOptions) -> Result<Unit>
    ) : ActivityRepository {
        val recordedCalls = mutableListOf<Pair<String, Boolean>>()

        override fun observeActivities(): Flow<List<Activity>> = flowOf(emptyList())
        override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flowOf(emptyList())
        override suspend fun getActivityById(id: String): Activity? = Activity(id = id, title = "نشاط")
        override suspend fun addActivity(activity: Activity): Result<String> = Result.success(activity.id)
        override suspend fun updateActivity(activity: Activity): Result<Unit> = Result.success(Unit)
        override suspend fun markAsDone(id: String): Result<Unit> = Result.success(Unit)
        override suspend fun markAsDoneWithReport(id: String, report: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateReport(id: String, report: String): Result<Unit> = Result.success(Unit)
        override suspend fun cancelActivity(id: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteActivity(id: String): Result<Unit> {
            recordedCalls.add(id to false)
            return onDelete(id, DeleteActivityOptions(allowLegacyOverride = false))
        }

        override suspend fun deleteActivity(id: String, options: DeleteActivityOptions): Result<Unit> {
            recordedCalls.add(id to options.allowLegacyOverride)
            return onDelete(id, options)
        }

        override suspend fun updateSubscriptionOverride(activityId: String, override: Map<String, Int>?): Result<Unit> =
            Result.success(Unit)

        override suspend fun recalculateAllAttendanceFlags(): Result<MaintenanceReport> =
            Result.success(MaintenanceReport(0, 0, 0))
    }

    private class FakeMainLeaderAuthRepository : AuthRepository {
        private val leader = Leader(uid = "main_1", fullName = "قائد رئيسي", status = "approved", isMainLeader = true)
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
        override fun observeAllLeaders(): Flow<List<Leader>> = flowOf(listOf(leader))
        override fun observeCurrentLeader(): Flow<Leader?> = flowOf(leader)
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(listOf(leader))
        override suspend fun getCurrentLeader(): Leader? = leader
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)
    }

    private fun assertFalse(condition: Boolean) {
        org.junit.Assert.assertFalse(condition)
    }
}
