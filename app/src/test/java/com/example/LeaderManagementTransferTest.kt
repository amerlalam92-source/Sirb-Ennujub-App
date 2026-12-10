package com.example

import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.presentation.leaders.LeaderManagementEvent
import com.example.presentation.leaders.LeaderManagementViewModel
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LeaderManagementTransferTest {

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
    fun `transferLeadership calls updateMainLeader and emits LeadershipTransferred event on success`() =
        runTest(testDispatcher) {
            val mainLeader = Leader(
                uid = "main_1",
                fullName = "القائد الرئيسي",
                status = "approved",
                isMainLeader = true
            )
            val regularLeader = Leader(
                uid = "leader_2",
                fullName = "أحمد منصور",
                status = "approved",
                isMainLeader = false
            )
            val authRepo = FakeTransferAuthRepository(
                leaders = listOf(mainLeader, regularLeader),
                currentLeader = mainLeader
            )

            val vm = LeaderManagementViewModel(authRepo)
            val events = mutableListOf<LeaderManagementEvent>()
            val eventJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.events.collect { events.add(it) }
            }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isCurrentUserMainLeader)
            assertEquals(2, vm.uiState.value.approvedLeaders.size)

            vm.requestTransferLeadership(regularLeader)
            assertEquals(regularLeader, vm.uiState.value.leaderPendingTransfer)

            vm.dismissTransferDialog()
            assertNull(vm.uiState.value.leaderPendingTransfer)

            vm.requestTransferLeadership(regularLeader)
            vm.transferLeadership(regularLeader.uid)
            advanceUntilIdle()

            assertEquals(listOf("leader_2"), authRepo.updateMainLeaderCalls)
            assertNull(vm.uiState.value.leaderPendingTransfer)
            assertFalse(vm.uiState.value.isActionInProgress)
            assertEquals(
                listOf(
                    LeaderManagementEvent.LeadershipTransferred(
                        "تم نقل الرئاسة بنجاح. لقد أصبحت الآن قائداً عادياً."
                    )
                ),
                events
            )
            eventJob.cancel()
        }

    @Test
    fun `transferLeadership emits Arabic ShowMessage event on failure and respects non-main current leader`() =
        runTest(testDispatcher) {
            val regularCurrent = Leader(
                uid = "leader_2",
                fullName = "أحمد منصور",
                status = "approved",
                isMainLeader = false
            )
            val authRepo = FakeTransferAuthRepository(
                leaders = listOf(regularCurrent),
                currentLeader = regularCurrent,
                updateMainLeaderResult = Result.failure(UserFacingException("القائد المختار غير مؤهل"))
            )

            val vm = LeaderManagementViewModel(authRepo)
            val events = mutableListOf<LeaderManagementEvent>()
            val eventJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.events.collect { events.add(it) }
            }
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isCurrentUserMainLeader)

            vm.transferLeadership("other_uid")
            advanceUntilIdle()

            assertEquals(listOf("other_uid"), authRepo.updateMainLeaderCalls)
            assertFalse(vm.uiState.value.isActionInProgress)
            assertEquals(1, events.size)
            val msgEvent = events.single() as LeaderManagementEvent.ShowMessage
            assertEquals("القائد المختار غير مؤهل", msgEvent.message)
            eventJob.cancel()
        }

    private class FakeTransferAuthRepository(
        leaders: List<Leader>,
        currentLeader: Leader?,
        var updateMainLeaderResult: Result<Unit> = Result.success(Unit)
    ) : AuthRepository {
        private val allLeadersFlow = MutableStateFlow(leaders)
        private val currentLeaderFlow = MutableStateFlow(currentLeader)
        val updateMainLeaderCalls = mutableListOf<String>()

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
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(allLeadersFlow.value)
        override suspend fun getCurrentLeader(): Leader? = currentLeaderFlow.value
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> {
            updateMainLeaderCalls.add(newLeaderId)
            return updateMainLeaderResult
        }
        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)
    }
}
