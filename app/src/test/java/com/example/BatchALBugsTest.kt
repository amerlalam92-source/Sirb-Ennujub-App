package com.example

import android.content.Context
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.ActivityStatus
import com.example.domain.activity.ActivityType
import com.example.domain.activity.MaintenanceReport
import com.example.domain.attendance.Attendance
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.AttendanceRow
import com.example.domain.attendance.AttendanceStatus
import com.example.domain.attendance.MeetingWithAttendance
import com.example.domain.attendance.ScoutStatistics
import com.example.domain.attendance.usecases.GetAttendanceForActivityUseCase
import com.example.domain.attendance.usecases.ObservePointsSettingsUseCase
import com.example.domain.attendance.usecases.SaveAttendanceBatchUseCase
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceTransaction
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.finance.ScoutDebt
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.presentation.attendance.AttendancePickerUiState
import com.example.presentation.attendance.AttendanceViewModel
import com.example.presentation.reports.AttendanceFormFillPlanner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchALBugsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun resolveMainJavaDir(): File {
        val candidates = listOf(
            File("app/src/main/java"),
            File("src/main/java")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate main java directory from ${File(".").absolutePath}")
    }

    // -------------------------------------------------------------------------
    // TEST 1: Blank form behavior when all maps are empty
    // -------------------------------------------------------------------------

    @Test
    fun `blank form keeps boxes empty, no checkmarks, empty amount column, and empty total cell`() {
        val scouts = listOf(
            Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE),
            Scout(id = "s2", name = "بلال", surname = "قاسمي", status = Scout.STATUS_ACTIVE)
        )
        val remainingDebts = mapOf("s1" to 40, "s2" to 0)

        val summary = AttendanceFormFillPlanner.computeSummary(
            scouts = scouts,
            attendanceByScout = emptyMap(),
            paidByScout = emptyMap()
        )
        assertFalse(summary.isFilled)
        assertEquals(0, summary.totalAttendees)
        assertEquals(0, summary.totalCollected)
        assertEquals("", summary.totalCellText)
        assertEquals("", summary.attendanceSummaryText)

        val row1 = AttendanceFormFillPlanner.buildRowDisplay(
            scoutId = "s1",
            isFilled = summary.isFilled,
            attendanceByScout = emptyMap(),
            paidByScout = emptyMap(),
            preActivityDebtByScout = emptyMap(),
            remainingDebtsMap = remainingDebts
        )
        val row2 = AttendanceFormFillPlanner.buildRowDisplay(
            scoutId = "s2",
            isFilled = summary.isFilled,
            attendanceByScout = emptyMap(),
            paidByScout = emptyMap(),
            preActivityDebtByScout = emptyMap(),
            remainingDebtsMap = remainingDebts
        )

        assertNull(row1.checkedStatusIdx)
        assertEquals("", row1.amountText)
        assertEquals("40", row1.prevDebtText)

        assertNull(row2.checkedStatusIdx)
        assertEquals("", row2.amountText)
        assertEquals("-", row2.prevDebtText)
    }

    // -------------------------------------------------------------------------
    // TEST 2 & TEST 4: Filled form calculations, statusIdx, and total cells
    // -------------------------------------------------------------------------

    @Test
    fun `filled form maps statusIdx, attendees, collected total, amount and pre-activity debt correctly`() {
        val scouts = listOf(
            Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE),
            Scout(id = "s2", name = "بلال", surname = "قاسمي", status = Scout.STATUS_ACTIVE),
            Scout(id = "s3", name = "يوسف", surname = "علي", status = Scout.STATUS_ACTIVE)
        )
        val attendanceByScout = mapOf(
            "s1" to AttendanceStatus.PRESENT,
            "s2" to AttendanceStatus.LATE,
            "s3" to AttendanceStatus.ABSENT_EXCUSED
        )
        val paidByScout = mapOf("s1" to 50, "s2" to 0, "s3" to 100)
        val preActivityDebtByScout = mapOf("s1" to 20, "s2" to 30, "s3" to 0)
        val remainingDebtsAfter = mapOf("s1" to 0, "s2" to 50, "s3" to 0)

        // All 5 status box indices right-to-left
        assertEquals(0, AttendanceFormFillPlanner.statusBoxIndex(AttendanceStatus.PRESENT))
        assertEquals(1, AttendanceFormFillPlanner.statusBoxIndex(AttendanceStatus.LATE))
        assertEquals(2, AttendanceFormFillPlanner.statusBoxIndex(AttendanceStatus.VERY_LATE))
        assertEquals(3, AttendanceFormFillPlanner.statusBoxIndex(AttendanceStatus.ABSENT_EXCUSED))
        assertEquals(4, AttendanceFormFillPlanner.statusBoxIndex(AttendanceStatus.ABSENT_UNEXCUSED))

        // Vector checkmark colors: green for attended, red for absent
        assertEquals(0xFF2E7D32.toInt(), AttendanceFormFillPlanner.checkColorArgb(AttendanceStatus.PRESENT))
        assertEquals(0xFF2E7D32.toInt(), AttendanceFormFillPlanner.checkColorArgb(AttendanceStatus.LATE))
        assertEquals(0xFF2E7D32.toInt(), AttendanceFormFillPlanner.checkColorArgb(AttendanceStatus.VERY_LATE))
        assertEquals(0xFFD32F2F.toInt(), AttendanceFormFillPlanner.checkColorArgb(AttendanceStatus.ABSENT_EXCUSED))
        assertEquals(0xFFD32F2F.toInt(), AttendanceFormFillPlanner.checkColorArgb(AttendanceStatus.ABSENT_UNEXCUSED))

        val summary = AttendanceFormFillPlanner.computeSummary(
            scouts = scouts,
            attendanceByScout = attendanceByScout,
            paidByScout = paidByScout
        )
        assertTrue(summary.isFilled)
        assertEquals(2, summary.totalAttendees)
        assertEquals(3, summary.totalScouts)
        assertEquals(150, summary.totalCollected)
        assertEquals("150 دج", summary.totalCellText)
        assertEquals("الحضور: 2 / 3", summary.attendanceSummaryText)

        val row1 = AttendanceFormFillPlanner.buildRowDisplay(
            scoutId = "s1",
            isFilled = true,
            attendanceByScout = attendanceByScout,
            paidByScout = paidByScout,
            preActivityDebtByScout = preActivityDebtByScout,
            remainingDebtsMap = remainingDebtsAfter
        )
        val row2 = AttendanceFormFillPlanner.buildRowDisplay(
            scoutId = "s2",
            isFilled = true,
            attendanceByScout = attendanceByScout,
            paidByScout = paidByScout,
            preActivityDebtByScout = preActivityDebtByScout,
            remainingDebtsMap = remainingDebtsAfter
        )
        val row3 = AttendanceFormFillPlanner.buildRowDisplay(
            scoutId = "s3",
            isFilled = true,
            attendanceByScout = attendanceByScout,
            paidByScout = paidByScout,
            preActivityDebtByScout = preActivityDebtByScout,
            remainingDebtsMap = remainingDebtsAfter
        )

        assertEquals(0, row1.checkedStatusIdx)
        assertEquals("50 دج", row1.amountText)
        assertEquals("20", row1.prevDebtText) // Pre-activity debt, NOT post-activity remaining 0

        assertEquals(1, row2.checkedStatusIdx)
        assertEquals("-", row2.amountText)
        assertEquals("30", row2.prevDebtText)

        assertEquals(3, row3.checkedStatusIdx)
        assertEquals("100 دج", row3.amountText)
        assertEquals("-", row3.prevDebtText)

        // Date formatting uses Africa/Algiers yyyy/MM/dd consistently
        // 2026-12-15T23:30:00Z is 2026-12-16 00:30 in Africa/Algiers (UTC+1)
        val utcNightMillis = 1797377400000L
        assertEquals("2026/12/16", AttendanceFormFillPlanner.formatActivityDate(utcNightMillis))
        assertEquals("", AttendanceFormFillPlanner.formatActivityDate(null))
        assertEquals("", AttendanceFormFillPlanner.formatActivityDate(0L))
    }

    // -------------------------------------------------------------------------
    // TEST 3: Blank form skips observeAllSubscriptions / observeAllTransactions
    // -------------------------------------------------------------------------

    @Test
    fun `AttendanceViewModel exportAttendanceFormPdf skips subscriptions and transactions when attendance is empty`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = Activity(
                id = "act_blank",
                title = "اجتماع بدون حضور",
                type = ActivityType.TRAINING_MEETING.key,
                status = ActivityStatus.PLANNED.key,
                hasAttendanceRecorded = false,
                startDate = 1_760_000_000_000L
            )
            val financeRepo = mock(FinanceRepository::class.java)
            `when`(financeRepo.observeScoutDebts()).thenReturn(
                flowOf(
                    listOf(
                        ScoutDebt(
                            scoutId = "s1",
                            scoutFullName = "أمين صالح",
                            totalRequired = 45,
                            totalPaid = 0,
                            totalDebt = 45,
                            unpaidActivitiesCount = 1
                        )
                    )
                )
            )

            val vm = createAttendanceViewModel(
                activities = listOf(activity),
                scouts = listOf(scout),
                attendanceForActivity = emptyList(),
                financeRepo = financeRepo
            )

            val mockContext = mock(Context::class.java)
            `when`(mockContext.getString(com.example.R.string.attendance_print_form_error))
                .thenReturn("تعذر إنشاء استمارة الحضور")

            val exportData = vm.prepareAttendanceFormExportData(activity, listOf(scout))
            assertTrue(exportData.attendanceByScout.isEmpty())
            assertTrue(exportData.paidByScout.isEmpty())
            assertTrue(exportData.preActivityDebtByScout.isEmpty())
            assertEquals(mapOf("s1" to 45), exportData.debtsMap)

            val exportJob = vm.exportAttendanceFormPdf(activity, mockContext)
            advanceUntilIdle()
            exportJob.join()

            verify(financeRepo, never()).observeAllSubscriptions()
            verify(financeRepo, never()).observeAllTransactions()
        }

    @Test
    fun `AttendanceViewModel prepares filled export data and populates pickerUiState recordedActivityIds`() =
        runTest(testDispatcher) {
            val scout1 = Scout(
                id = "s1",
                name = "أمين",
                surname = "صالح",
                status = Scout.STATUS_ACTIVE,
                creditBalance = 25 // includes +15 advance paid during act_done
            )
            val activityDone = Activity(
                id = "act_done",
                title = "اجتماع منجز",
                type = ActivityType.TRAINING_MEETING.key,
                status = ActivityStatus.DONE.key,
                hasAttendanceRecorded = true,
                startDate = 1_760_000_000_000L
            )
            val activityBlank = Activity(
                id = "act_blank",
                title = "اجتماع مبرمج",
                type = ActivityType.TRAINING_MEETING.key,
                status = ActivityStatus.PLANNED.key,
                hasAttendanceRecorded = false,
                startDate = 1_760_100_000_000L
            )

            val subs = listOf(
                // Previous activity: req=100, currently paid=70 (20 of which was DEBT_PAYMENT in act_done)
                FinanceSubscription(
                    id = "old_1_s1",
                    scoutId = "s1",
                    activityId = "old_1",
                    requiredAmount = 100,
                    paidAmount = 70,
                    debtAmount = 30
                ),
                // Current activity: paid 30
                FinanceSubscription(
                    id = "act_done_s1",
                    scoutId = "s1",
                    activityId = "act_done",
                    requiredAmount = 30,
                    paidAmount = 30,
                    debtAmount = 0
                )
            )
            val txs = listOf(
                FinanceTransaction(
                    id = "tx_debt",
                    scoutId = "s1",
                    relatedActivityId = "act_done",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 20,
                    isRolledBack = false
                ),
                FinanceTransaction(
                    id = "tx_adv",
                    scoutId = "s1",
                    relatedActivityId = "act_done",
                    type = FinanceTransactionType.ADVANCE_PAYMENT,
                    amount = 15,
                    isRolledBack = false
                ),
                FinanceTransaction(
                    id = "tx_rolled_back",
                    scoutId = "s1",
                    relatedActivityId = "act_done",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 999,
                    isRolledBack = true
                )
            )

            val financeRepo = mock(FinanceRepository::class.java)
            `when`(financeRepo.observeAllSubscriptions()).thenReturn(flowOf(subs))
            `when`(financeRepo.observeAllTransactions()).thenReturn(flowOf(txs))

            val vm = createAttendanceViewModel(
                activities = listOf(activityDone, activityBlank),
                scouts = listOf(scout1),
                attendanceForActivity = listOf(
                    Attendance(activityId = "act_done", scoutId = "s1", status = AttendanceStatus.LATE.key)
                ),
                financeRepo = financeRepo
            )

            // Verify pickerUiState recordedActivityIds includes only recorded activities
            val pickerJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.pickerUiState.collect {}
            }
            advanceUntilIdle()
            val pickerState = vm.pickerUiState.value as AttendancePickerUiState.Success
            assertEquals(setOf("act_done"), pickerState.recordedActivityIds)
            pickerJob.cancel()

            // Verify filled export data:
            // paid = 30 (sub) + 20 (debt) + 15 (advance) = 65 (rolled back 999 ignored)
            // pre-activity debt = 100 - (70 - 20) - (25 - 15) = 100 - 50 - 10 = 40
            val exportData = vm.prepareAttendanceFormExportData(activityDone, listOf(scout1))
            assertEquals(mapOf("s1" to AttendanceStatus.LATE), exportData.attendanceByScout)
            assertEquals(mapOf("s1" to 65), exportData.paidByScout)
            assertEquals(mapOf("s1" to 40), exportData.preActivityDebtByScout)
        }

    // -------------------------------------------------------------------------
    // CONTRACT TEST: PdfExporter draws vector Path checkmark (no emoji) & date
    // -------------------------------------------------------------------------

    @Test
    fun `PdfExporter uses vector Path for checkmark and draws formatted activity date without emoji`() {
        val mainJavaDir = resolveMainJavaDir()
        val pdfExporterText = File(mainJavaDir, "com/example/presentation/reports/PdfExporter.kt").readText()
        val fnStart = pdfExporterText.indexOf("fun exportAttendanceFormPdf(")
        assertTrue(fnStart >= 0)
        val fnEnd = pdfExporterText.indexOf("internal fun isAttendedStatusForReport(", fnStart)
        assertTrue(fnEnd > fnStart)
        val fnBody = pdfExporterText.substring(fnStart, fnEnd)

        assertTrue(fnBody.contains("attendanceByScout: Map<String, AttendanceStatus> = emptyMap()"))
        assertTrue(fnBody.contains("paidByScout: Map<String, Int> = emptyMap()"))
        assertTrue(fnBody.contains("preActivityDebtByScout: Map<String, Int> = emptyMap()"))
        assertTrue(fnBody.contains("canvas.drawPath(checkPath, checkPaint)"))
        assertTrue(fnBody.contains("Paint.Cap.ROUND"))
        assertTrue(fnBody.contains("Paint.Join.ROUND"))
        assertTrue(fnBody.contains("AttendanceFormFillPlanner.formatActivityDate(activityDateMillis)"))
        assertFalse(fnBody.contains("✅"))
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    private fun createAttendanceViewModel(
        activities: List<Activity>,
        scouts: List<Scout>,
        attendanceForActivity: List<Attendance>,
        financeRepo: FinanceRepository
    ): AttendanceViewModel {
        val activityRepo = object : ActivityRepository {
            override fun observeActivities(): Flow<List<Activity>> = flowOf(activities)
            override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flowOf(activities)
            override suspend fun getActivityById(id: String): Activity? = activities.find { it.id == id }
            override suspend fun addActivity(activity: Activity): Result<String> = Result.success(activity.id)
            override suspend fun updateActivity(activity: Activity): Result<Unit> = Result.success(Unit)
            override suspend fun markAsDone(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun markAsDoneWithReport(id: String, report: String): Result<Unit> = Result.success(Unit)
            override suspend fun updateReport(id: String, report: String): Result<Unit> = Result.success(Unit)
            override suspend fun cancelActivity(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun deleteActivity(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun updateSubscriptionOverride(activityId: String, override: Map<String, Int>?): Result<Unit> =
                Result.success(Unit)
            override suspend fun recalculateAllAttendanceFlags(): Result<MaintenanceReport> =
                Result.success(MaintenanceReport(0, 0, 0))
        }
        val scoutRepo = object : ScoutRepository {
            override fun observeScouts(): Flow<List<Scout>> = flowOf(scouts)
            override suspend fun getScoutById(id: String): Scout? = scouts.find { it.id == id }
            override suspend fun addScout(scout: Scout): Result<String> = Result.success(scout.id)
            override suspend fun updateScout(scout: Scout): Result<Unit> = Result.success(Unit)
            override suspend fun archiveScout(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun deleteScout(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun findDuplicateScout(
                name: String,
                surname: String,
                guardianName: String,
                excludeScoutId: String?
            ): Scout? = null
            override suspend fun addCreditToScout(
                scoutId: String,
                amount: Int,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> = Result.success(Unit)
            override suspend fun deductCreditFromScout(
                scoutId: String,
                amount: Int,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> = Result.success(Unit)
            override suspend fun updateCreditManually(scoutId: String, newBalance: Int): Result<Unit> = Result.success(Unit)
        }
        val attendanceRepo = object : AttendanceRepository {
            override fun getAttendanceForActivity(activityId: String): Flow<List<Attendance>> =
                flowOf(attendanceForActivity.filter { it.activityId == activityId })
            override fun getAttendanceForScout(scoutId: String): Flow<List<Attendance>> = flowOf(emptyList())
            override suspend fun saveAttendance(
                attendance: Attendance,
                syncSubscription: Boolean,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> = Result.success(Unit)
            override suspend fun saveAttendanceBatch(list: List<Attendance>): Result<Unit> = Result.success(Unit)
            override suspend fun deleteAttendance(activityId: String, scoutId: String): Result<Unit> = Result.success(Unit)
            override fun observePointsSettings(): Flow<AttendancePointsSettings> = flowOf(AttendancePointsSettings())
            override suspend fun updatePointsSettings(settings: AttendancePointsSettings): Result<Unit> = Result.success(Unit)
            override fun computeScoutStatistics(scoutId: String): Flow<ScoutStatistics> = flowOf(ScoutStatistics())
            override fun getAttendanceRowsForActivity(activityId: String): Flow<List<AttendanceRow>> = flowOf(emptyList())
            override fun getTrainingMeetingsRegister(sinceTimestamp: Long): Flow<List<MeetingWithAttendance>> = flowOf(emptyList())
            override suspend fun getTrainingMeetingNumber(activityId: String): Int = 0
            override fun observeAllAttendance(sinceTimestamp: Long): Flow<List<Attendance>> = flowOf(emptyList())
        }
        return AttendanceViewModel(
            activityRepository = activityRepo,
            scoutRepository = scoutRepo,
            attendanceRepository = attendanceRepo,
            getAttendanceForActivityUseCase = GetAttendanceForActivityUseCase(attendanceRepo),
            saveAttendanceBatchUseCase = SaveAttendanceBatchUseCase(attendanceRepo),
            observePointsSettingsUseCase = ObservePointsSettingsUseCase(attendanceRepo),
            financeRepository = financeRepo
        )
    }
}
