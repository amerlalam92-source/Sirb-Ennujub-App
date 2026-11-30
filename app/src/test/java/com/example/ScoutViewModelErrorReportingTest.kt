package com.example

import com.example.data.common.DataLoadErrorReporter
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.ScoutDebt
import com.example.domain.hobby.HobbyBadge
import com.example.domain.hobby.HobbyBadgeProgress
import com.example.domain.hobby.HobbyBadgeRepository
import com.example.domain.hobby.usecases.ObserveHobbyBadgeProgressForScoutUseCase
import com.example.domain.progress.BadgeLevel
import com.example.domain.progress.BadgeProgress
import com.example.domain.progress.ProgressRepository
import com.example.domain.progress.usecases.ObserveBadgeProgressForScoutUseCase
import com.example.domain.scout.ScoutRepository
import com.example.domain.scout.usecases.AddScoutUseCase
import com.example.domain.scout.usecases.ArchiveScoutUseCase
import com.example.domain.scout.usecases.DeleteScoutUseCase
import com.example.domain.scout.usecases.UpdateScoutUseCase
import com.example.presentation.scout.ScoutViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class ScoutViewModelErrorReportingTest {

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
    fun `loadScoutDetail reports errors to DataLoadErrorReporter and keeps last good values`() = runTest {
        val scoutId = "scout_1"
        val scoutRepo = mock(ScoutRepository::class.java)
        `when`(scoutRepo.observeScouts()).thenReturn(flowOf(emptyList()))
        `when`(scoutRepo.getScoutById(scoutId)).thenReturn(null)

        val goodBadge = listOf(
            BadgeProgress(
                level = BadgeLevel.BEGINNER,
                totalActiveRequirements = 2,
                completedActiveRequirements = 1,
                percentage = 50,
                isGranted = false,
                grantedAt = null,
                grantedByName = null,
                requirements = emptyList()
            )
        )
        val goodHobby = listOf(
            HobbyBadgeProgress(
                badge = HobbyBadge(id = "hb_1", name = "السباحة"),
                totalActiveRequirements = 1,
                completedActiveRequirements = 1,
                percentage = 100,
                isGranted = true,
                grantedAt = 1000L,
                grantedByName = "قائد",
                requirements = emptyList()
            )
        )
        val goodSubs = listOf(
            FinanceSubscription(id = "act_1_$scoutId", scoutId = scoutId, requiredAmount = 500, paidAmount = 500)
        )
        val goodDebt = ScoutDebt(
            scoutId = scoutId,
            scoutFullName = "أمين بن علي",
            totalRequired = 1000,
            totalPaid = 700,
            totalDebt = 300,
            unpaidActivitiesCount = 1
        )

        val progressRepo = mock(ProgressRepository::class.java)
        `when`(progressRepo.observeBadgeProgress(scoutId)).thenReturn(
            flow {
                emit(goodBadge)
                throw IllegalStateException("badge progress failed")
            }
        )

        val hobbyRepo = mock(HobbyBadgeRepository::class.java)
        `when`(hobbyRepo.observeHobbyBadgeProgressForScout(scoutId)).thenReturn(
            flow {
                emit(goodHobby)
                throw IllegalStateException("hobby progress failed")
            }
        )

        val financeRepo = mock(FinanceRepository::class.java)
        `when`(financeRepo.observeSubscriptionsForScout(scoutId)).thenReturn(
            flow {
                emit(goodSubs)
                throw IllegalStateException("subs failed")
            }
        )
        `when`(financeRepo.observeScoutDebts()).thenReturn(
            flow {
                emit(listOf(goodDebt))
                throw IllegalStateException("debts failed")
            }
        )

        val reporter = DataLoadErrorReporter()
        val viewModel = ScoutViewModel(
            repository = scoutRepo,
            addScoutUseCase = mock(AddScoutUseCase::class.java),
            updateScoutUseCase = mock(UpdateScoutUseCase::class.java),
            archiveScoutUseCase = mock(ArchiveScoutUseCase::class.java),
            deleteScoutUseCase = mock(DeleteScoutUseCase::class.java),
            observeBadgeProgressForScoutUseCase = ObserveBadgeProgressForScoutUseCase(progressRepo),
            observeHobbyBadgeProgressForScoutUseCase = ObserveHobbyBadgeProgressForScoutUseCase(hobbyRepo),
            financeRepository = financeRepo,
            dataLoadErrorReporter = reporter
        )

        viewModel.loadScoutDetail(scoutId)
        advanceUntilIdle()

        assertEquals(goodBadge, viewModel.badgeProgressList.value)
        assertEquals(goodHobby, viewModel.hobbyBadgeProgressList.value)
        assertEquals(goodSubs, viewModel.scoutSubscriptions.value)
        assertEquals(goodDebt, viewModel.scoutDebt.value)

        val reportedKeys = reporter.errors.value.keys
        assertTrue(reportedKeys.contains("scout_badge_progress:$scoutId"))
        assertTrue(reportedKeys.contains("scout_hobby_progress:$scoutId"))
        assertTrue(reportedKeys.contains("scout_subscriptions:$scoutId"))
        assertTrue(reportedKeys.contains("scout_debts:$scoutId"))
    }
}
