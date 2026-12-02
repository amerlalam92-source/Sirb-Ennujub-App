package com.example

import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.ActivityStatus
import com.example.domain.activity.ActivityType
import com.example.domain.attendance.Attendance
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.AttendanceStatus
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.evaluation.EvaluationRepository
import com.example.domain.evaluation.ScoutEvaluation
import com.example.domain.hobby.HobbyBadgeRepository
import com.example.domain.progress.ProgressRepository
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.presentation.reports.GeneralReportsUiState
import com.example.presentation.reports.GeneralReportsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class GeneralAttendanceReportScopeTest {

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
    fun `uiState attendance totals and percentages use only pastTrainingMeetings`() {
        val scout = Scout(id = "s1", name = "أحمد", surname = "بن علي")
        val meeting1 = Activity(
            id = "m1",
            title = "اجتماع 1",
            type = ActivityType.TRAINING_MEETING.key,
            startDate = 1_000L,
            endDate = 1_000L,
            status = ActivityStatus.DONE.key
        )
        val meeting2 = Activity(
            id = "m2",
            title = "اجتماع 2",
            type = ActivityType.TRAINING_MEETING.key,
            startDate = 2_000L,
            endDate = 2_000L,
            status = ActivityStatus.DONE.key
        )
        val camp = Activity(
            id = "c1",
            title = "مخيم صيفي",
            type = ActivityType.SUMMER_CAMP.key,
            startDate = 3_000L,
            endDate = 3_000L,
            status = ActivityStatus.DONE.key
        )
        val trip = Activity(
            id = "t1",
            title = "رحلة سياحية",
            type = ActivityType.TOURIST_TRIP.key,
            startDate = 4_000L,
            endDate = 4_000L,
            status = ActivityStatus.DONE.key
        )

        val attendanceMap = mapOf(
            "m1" to mapOf("s1" to Attendance(scoutId = "s1", activityId = "m1", status = AttendanceStatus.PRESENT.key)),
            "m2" to mapOf("s1" to Attendance(scoutId = "s1", activityId = "m2", status = AttendanceStatus.ABSENT_UNEXCUSED.key)),
            "c1" to mapOf("s1" to Attendance(scoutId = "s1", activityId = "c1", status = AttendanceStatus.PRESENT.key)),
            "t1" to mapOf("s1" to Attendance(scoutId = "s1", activityId = "t1", status = AttendanceStatus.PRESENT.key))
        )

        val state = GeneralReportsUiState(
            isLoading = false,
            scouts = listOf(scout),
            pastActivities = listOf(meeting1, meeting2, camp, trip),
            pastActivitiesDescending = listOf(trip, camp, meeting2, meeting1),
            pastTrainingMeetings = listOf(meeting1, meeting2),
            attendanceMap = attendanceMap
        )

        // Scout attended 1 of 2 training meetings (50%), ignoring camp & trip attendance
        assertEquals(1, state.getScoutTotalAttendance("s1"))
        assertEquals(50.0, state.getScoutAttendancePercentage("s1"), 0.01)

        // General Activities Report totals still span all 4 pastActivities
        assertEquals(3, state.totalAttendancesCount)
    }

    @Test
    fun `viewModel isolates training meetings in pastTrainingMeetings while keeping pastActivities unfiltered`() = runTest {
        val baseTime = AttendanceRepository.defaultScoutingYearStart() + 10_000L
        val scout = Scout(id = "s1", name = "يوسف", surname = "قاسمي")
        val training1 = Activity(
            id = "tm1",
            title = "اجتماع تدريبي أول",
            type = ActivityType.TRAINING_MEETING.key,
            startDate = baseTime,
            endDate = baseTime,
            createdAt = 100L,
            status = ActivityStatus.DONE.key
        )
        val trip = Activity(
            id = "tr1",
            title = "خرجة خلوية",
            type = ActivityType.NATURE_TRIP.key,
            startDate = baseTime + 1_000L,
            endDate = baseTime + 1_000L,
            createdAt = 200L,
            status = ActivityStatus.DONE.key
        )
        val training2 = Activity(
            id = "tm2",
            title = "اجتماع تدريبي ثانٍ",
            type = ActivityType.TRAINING_MEETING.key,
            startDate = baseTime + 2_000L,
            endDate = baseTime + 2_000L,
            createdAt = 300L,
            status = ActivityStatus.DONE.key
        )
        val ceremony = Activity(
            id = "ce1",
            title = "حفل نهاية السنة",
            type = ActivityType.CEREMONY.key,
            startDate = baseTime + 3_000L,
            endDate = baseTime + 3_000L,
            createdAt = 400L,
            status = ActivityStatus.DONE.key
        )

        val scoutRepo = mock(ScoutRepository::class.java)
        val activityRepo = mock(ActivityRepository::class.java)
        val attendanceRepo = mock(AttendanceRepository::class.java)
        val progressRepo = mock(ProgressRepository::class.java)
        val hobbyRepo = mock(HobbyBadgeRepository::class.java)
        val evaluationRepo = mock(EvaluationRepository::class.java)
        val authRepo = mock(AuthRepository::class.java)

        `when`(scoutRepo.observeScouts()).thenReturn(flowOf(listOf(scout)))
        `when`(activityRepo.observeActivities()).thenReturn(flowOf(listOf(ceremony, training2, trip, training1)))
        `when`(attendanceRepo.observeAllAttendance(anyLong())).thenReturn(
            flowOf(
                listOf(
                    Attendance(scoutId = "s1", activityId = "tm1", status = AttendanceStatus.PRESENT.key),
                    Attendance(scoutId = "s1", activityId = "tr1", status = AttendanceStatus.PRESENT.key),
                    Attendance(scoutId = "s1", activityId = "tm2", status = AttendanceStatus.LATE.key),
                    Attendance(scoutId = "s1", activityId = "ce1", status = AttendanceStatus.PRESENT.key)
                )
            )
        )
        `when`(progressRepo.observeAllScoutBadges()).thenReturn(flowOf(emptyList()))
        `when`(hobbyRepo.observeAllHobbyBadgesGranted()).thenReturn(flowOf(emptyList()))
        `when`(evaluationRepo.observeAllEvaluations()).thenReturn(flowOf(emptyList()))
        `when`(authRepo.observeAllLeaders()).thenReturn(flowOf(emptyList()))

        val viewModel = GeneralReportsViewModel(
            scoutRepository = scoutRepo,
            activityRepository = activityRepo,
            attendanceRepository = attendanceRepo,
            progressRepository = progressRepo,
            hobbyBadgeRepository = hobbyRepo,
            evaluationRepository = evaluationRepo,
            authRepository = authRepo
        )

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf("tm1", "tm2"), state.pastTrainingMeetings.map { it.id })
        assertEquals(listOf("tm1", "tr1", "tm2", "ce1"), state.pastActivities.map { it.id })
        assertEquals(listOf("ce1", "tm2", "tr1", "tm1"), state.pastActivitiesDescending.map { it.id })
        assertEquals(2, state.getScoutTotalAttendance("s1"))
        assertEquals(100.0, state.getScoutAttendancePercentage("s1"), 0.01)
    }

    @Test
    fun `leadersEvaluationReportData keeps approved columns and aggregates former leader evals under former column`() = runTest {
        val scout = Scout(id = "s1", name = "أمين", surname = "سالم")
        val approvedLeader = Leader(uid = "l_approved", fullName = "القائد المعتمد", status = "approved")
        val pendingLeader = Leader(uid = "l_pending", fullName = "القائد المعلق", status = "pending")
        val rejectedLeader = Leader(uid = "l_rejected", fullName = "القائد المرفوض", status = "rejected")
        val blankUidLeader = Leader(uid = "", fullName = "بدون معرف", status = "approved")

        val evaluations = listOf(
            ScoutEvaluation(
                id = "s1_act1_l_approved",
                scoutId = "s1",
                activityId = "act1",
                leaderId = "l_approved",
                leaderName = "القائد المعتمد",
                criteriaScores = mapOf("c1" to 18)
            ),
            ScoutEvaluation(
                id = "s1_act1_l_pending",
                scoutId = "s1",
                activityId = "act1",
                leaderId = "l_pending",
                leaderName = "القائد المعلق",
                criteriaScores = mapOf("c1" to 15)
            ),
            ScoutEvaluation(
                id = "s1_act1_l_rejected",
                scoutId = "s1",
                activityId = "act1",
                leaderId = "l_rejected",
                leaderName = "القائد المرفوض",
                criteriaScores = mapOf("c1" to 14)
            ),
            ScoutEvaluation(
                id = "s1_act1_l_deleted",
                scoutId = "s1",
                activityId = "act1",
                leaderId = "l_deleted",
                leaderName = "القائد المحذوف",
                criteriaScores = mapOf("c1" to 16)
            )
        )

        val scoutRepo = mock(ScoutRepository::class.java)
        val activityRepo = mock(ActivityRepository::class.java)
        val attendanceRepo = mock(AttendanceRepository::class.java)
        val progressRepo = mock(ProgressRepository::class.java)
        val hobbyRepo = mock(HobbyBadgeRepository::class.java)
        val evaluationRepo = mock(EvaluationRepository::class.java)
        val authRepo = mock(AuthRepository::class.java)

        `when`(scoutRepo.observeScouts()).thenReturn(flowOf(listOf(scout)))
        `when`(activityRepo.observeActivities()).thenReturn(flowOf(emptyList()))
        `when`(attendanceRepo.observeAllAttendance(anyLong())).thenReturn(flowOf(emptyList()))
        `when`(progressRepo.observeAllScoutBadges()).thenReturn(flowOf(emptyList()))
        `when`(hobbyRepo.observeAllHobbyBadgesGranted()).thenReturn(flowOf(emptyList()))
        `when`(evaluationRepo.observeAllEvaluations()).thenReturn(flowOf(evaluations))
        `when`(authRepo.observeAllLeaders()).thenReturn(
            flowOf(listOf(approvedLeader, pendingLeader, rejectedLeader, blankUidLeader))
        )

        val viewModel = GeneralReportsViewModel(
            scoutRepository = scoutRepo,
            activityRepository = activityRepo,
            attendanceRepository = attendanceRepo,
            progressRepository = progressRepo,
            hobbyBadgeRepository = hobbyRepo,
            evaluationRepository = evaluationRepo,
            authRepository = authRepo
        )

        advanceUntilIdle()

        val reportState = viewModel.leadersEvaluationReportData.value
        assertEquals(
            listOf("l_approved", GeneralReportsViewModel.FORMER_LEADERS_COLUMN_ID),
            reportState.leaders.map { it.id }
        )
        assertEquals(
            listOf("القائد المعتمد", GeneralReportsViewModel.FORMER_LEADERS_COLUMN_NAME),
            reportState.leaders.map { it.name }
        )
        val row = reportState.rows.single()
        assertEquals(18.0, row.leaderScores["l_approved"]!!, 0.001)
        // Average of pending (15), rejected (14), deleted (16) = 15.0
        assertEquals(15.0, row.leaderScores[GeneralReportsViewModel.FORMER_LEADERS_COLUMN_ID]!!, 0.001)
        // Overall average still includes all 4 evaluations: (18 + 15 + 14 + 16) / 4 = 15.75
        assertEquals(15.75, row.overallAverage!!, 0.001)
        assertEquals(15.75, reportState.groupOverallAverage!!, 0.001)
    }

    @Test
    fun `leadersEvaluationReportData omits former leaders column when all evaluations belong to approved leaders`() = runTest {
        val scout = Scout(id = "s1", name = "أمين", surname = "سالم")
        val approvedLeader = Leader(uid = "l_approved", fullName = "القائد المعتمد", status = "approved")
        val evaluations = listOf(
            ScoutEvaluation(
                id = "s1_act1_l_approved",
                scoutId = "s1",
                activityId = "act1",
                leaderId = "l_approved",
                leaderName = "القائد المعتمد",
                criteriaScores = mapOf("c1" to 20)
            )
        )

        val scoutRepo = mock(ScoutRepository::class.java)
        val activityRepo = mock(ActivityRepository::class.java)
        val attendanceRepo = mock(AttendanceRepository::class.java)
        val progressRepo = mock(ProgressRepository::class.java)
        val hobbyRepo = mock(HobbyBadgeRepository::class.java)
        val evaluationRepo = mock(EvaluationRepository::class.java)
        val authRepo = mock(AuthRepository::class.java)

        `when`(scoutRepo.observeScouts()).thenReturn(flowOf(listOf(scout)))
        `when`(activityRepo.observeActivities()).thenReturn(flowOf(emptyList()))
        `when`(attendanceRepo.observeAllAttendance(anyLong())).thenReturn(flowOf(emptyList()))
        `when`(progressRepo.observeAllScoutBadges()).thenReturn(flowOf(emptyList()))
        `when`(hobbyRepo.observeAllHobbyBadgesGranted()).thenReturn(flowOf(emptyList()))
        `when`(evaluationRepo.observeAllEvaluations()).thenReturn(flowOf(evaluations))
        `when`(authRepo.observeAllLeaders()).thenReturn(flowOf(listOf(approvedLeader)))

        val viewModel = GeneralReportsViewModel(
            scoutRepository = scoutRepo,
            activityRepository = activityRepo,
            attendanceRepository = attendanceRepo,
            progressRepository = progressRepo,
            hobbyBadgeRepository = hobbyRepo,
            evaluationRepository = evaluationRepo,
            authRepository = authRepo
        )

        advanceUntilIdle()

        val reportState = viewModel.leadersEvaluationReportData.value
        assertEquals(listOf("l_approved"), reportState.leaders.map { it.id })
    }
}
