package com.example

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
import com.example.domain.finance.FinanceMaintenanceReport
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSettings
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceSummary
import com.example.domain.finance.FinanceTransaction
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.finance.ScoutDebt
import com.example.domain.finance.SubscriptionStatus
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.presentation.attendance.AttendanceViewModel
import com.example.presentation.attendance.shouldShowStatusChangeWarning
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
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
class BatchAOBugsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun resolveMainRoot(): File {
        val candidates = listOf(
            File("app/src/main"),
            File("src/main")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate main source directory from ${File(".").absolutePath}")
    }

    // -------------------------------------------------------------------------
    // Pure helper tests
    // -------------------------------------------------------------------------

    @Test
    fun `shouldShowStatusChangeWarning handles all status and payment combinations`() {
        // First time selecting a status (null -> absent) -> no warning
        assertFalse(shouldShowStatusChangeWarning(null, AttendanceStatus.ABSENT_UNEXCUSED, 30, 0))
        // Paid status -> paid status -> no warning
        assertFalse(shouldShowStatusChangeWarning(AttendanceStatus.PRESENT, AttendanceStatus.LATE, 30, 10))
        assertFalse(shouldShowStatusChangeWarning(AttendanceStatus.LATE, AttendanceStatus.VERY_LATE, 30, 0))
        // Absent -> absent -> no warning
        assertFalse(shouldShowStatusChangeWarning(AttendanceStatus.ABSENT_EXCUSED, AttendanceStatus.ABSENT_UNEXCUSED, 30, 0))
        // Paid -> absent with zero payments -> no warning
        assertFalse(shouldShowStatusChangeWarning(AttendanceStatus.PRESENT, AttendanceStatus.ABSENT_UNEXCUSED, 0, 0))
        // Paid -> absent with todayPaid > 0 -> warning
        assertTrue(shouldShowStatusChangeWarning(AttendanceStatus.PRESENT, AttendanceStatus.ABSENT_UNEXCUSED, 30, 0))
        assertTrue(shouldShowStatusChangeWarning(AttendanceStatus.LATE, AttendanceStatus.ABSENT_EXCUSED, 20, 0))
        // Paid -> absent with only previousDebtPaid > 0 -> warning
        assertTrue(shouldShowStatusChangeWarning(AttendanceStatus.VERY_LATE, AttendanceStatus.ABSENT_UNEXCUSED, 0, 30))
    }

    // -------------------------------------------------------------------------
    // Test 1: onSelectStatus(present) -> onSelectStatus(absent_unexcused) with todayPaid = 30
    // -------------------------------------------------------------------------

    @Test
    fun `1 onSelectStatus from paid to absent with todayPaid sets pendingStatusChange without applying change`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val attendanceRepo = FakeAttendanceRepository()
            val financeRepo = FakeFinanceRepository(requiredAmount = 30)
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            advanceUntilIdle()
            vm.onTotalPaidChanged("30")
            advanceUntilIdle()

            val upsertCountBefore = financeRepo.upsertedSubs.size
            val attCountBefore = attendanceRepo.savedAttendances.size

            vm.onSelectStatus(AttendanceStatus.ABSENT_UNEXCUSED)
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, state.pendingStatusChange)
            assertEquals(30, state.statusChangeWarningAmount)
            assertEquals(AttendanceStatus.PRESENT, state.currentStatus)
            assertEquals(30, state.todaySubPaid)
            assertEquals(upsertCountBefore, financeRepo.upsertedSubs.size)
            assertEquals(attCountBefore, attendanceRepo.savedAttendances.size)
        }

    // -------------------------------------------------------------------------
    // Test 2: confirmPendingStatusChange() -> status changed, payment rolled back
    // -------------------------------------------------------------------------

    @Test
    fun `2 confirmPendingStatusChange applies absent status and rolls back todayPaid and previousDebtPaid`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val oldSub = FinanceSubscription(
                id = "old_1_s1",
                scoutId = "s1",
                scoutFullName = "أمين صالح",
                activityId = "old_1",
                activityDate = 100L,
                requiredAmount = 50,
                paidAmount = 20,
                debtAmount = 30
            )
            val attendanceRepo = FakeAttendanceRepository()
            val financeRepo = FakeFinanceRepository(requiredAmount = 30, initialSubs = listOf(oldSub))
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            advanceUntilIdle()
            // Pay 30 (today) + 30 (previous debt) = 60
            vm.onTotalPaidChanged("60")
            advanceUntilIdle()
            assertEquals(30, vm.entryUiState.value.todaySubPaid)
            assertEquals(30, vm.entryUiState.value.previousDebtPaid)

            vm.onSelectStatus(AttendanceStatus.ABSENT_UNEXCUSED)
            advanceUntilIdle()
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, vm.entryUiState.value.pendingStatusChange)
            assertEquals(60, vm.entryUiState.value.statusChangeWarningAmount)

            vm.confirmPendingStatusChange()
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertNull(state.pendingStatusChange)
            assertEquals(0, state.statusChangeWarningAmount)
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, state.currentStatus)
            assertEquals(0, state.todaySubPaid)
            assertEquals(0, state.previousDebtPaid)
            assertEquals(0, state.totalPaidToday)

            // Verify attendance saved as absent and payment rolled back in repository
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED.key, attendanceRepo.savedAttendances.last().status)
            assertEquals(0, financeRepo.upsertedSubs.last().paidAmount)
            assertTrue(financeRepo.reversedTransactions.any { it.type == FinanceTransactionType.DEBT_PAYMENT && it.amount == 30 })
        }

    // -------------------------------------------------------------------------
    // Test 3: dismissPendingStatusChange() -> status unchanged, no rollback
    // -------------------------------------------------------------------------

    @Test
    fun `3 dismissPendingStatusChange clears pending state and keeps status and payment intact`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val attendanceRepo = FakeAttendanceRepository()
            val financeRepo = FakeFinanceRepository(requiredAmount = 30)
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            advanceUntilIdle()
            vm.onTotalPaidChanged("30")
            advanceUntilIdle()

            val upsertCountBefore = financeRepo.upsertedSubs.size
            val attCountBefore = attendanceRepo.savedAttendances.size

            vm.onSelectStatus(AttendanceStatus.ABSENT_UNEXCUSED)
            advanceUntilIdle()
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, vm.entryUiState.value.pendingStatusChange)

            vm.dismissPendingStatusChange()
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertNull(state.pendingStatusChange)
            assertEquals(0, state.statusChangeWarningAmount)
            assertEquals(AttendanceStatus.PRESENT, state.currentStatus)
            assertEquals(30, state.todaySubPaid)
            assertEquals(30, state.totalPaidToday)
            assertEquals(upsertCountBefore, financeRepo.upsertedSubs.size)
            assertEquals(attCountBefore, attendanceRepo.savedAttendances.size)
        }

    // -------------------------------------------------------------------------
    // Test 4: onSelectStatus(present) -> onSelectStatus(late) -> no warning
    // -------------------------------------------------------------------------

    @Test
    fun `4 onSelectStatus from present to late shows no warning and updates status directly`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val attendanceRepo = FakeAttendanceRepository()
            val financeRepo = FakeFinanceRepository(requiredAmount = 30)
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            advanceUntilIdle()
            vm.onTotalPaidChanged("30")
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.LATE)
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertNull(state.pendingStatusChange)
            assertEquals(0, state.statusChangeWarningAmount)
            assertEquals(AttendanceStatus.LATE, state.currentStatus)
        }

    // -------------------------------------------------------------------------
    // Test 5: onSelectStatus(present) -> onSelectStatus(absent_unexcused) with todayPaid = 0
    // -------------------------------------------------------------------------

    @Test
    fun `5 onSelectStatus from present to absent with zero payment changes status directly without warning`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val attendanceRepo = FakeAttendanceRepository()
            val financeRepo = FakeFinanceRepository(requiredAmount = 30)
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            advanceUntilIdle()
            assertEquals(0, vm.entryUiState.value.todaySubPaid)
            assertEquals(0, vm.entryUiState.value.previousDebtPaid)

            vm.onSelectStatus(AttendanceStatus.ABSENT_UNEXCUSED)
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertNull(state.pendingStatusChange)
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, state.currentStatus)
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED.key, attendanceRepo.savedAttendances.last().status)
        }

    // -------------------------------------------------------------------------
    // Test 6: onSelectStatus(absent_excused) -> onSelectStatus(absent_unexcused) -> no warning
    // -------------------------------------------------------------------------

    @Test
    fun `6 onSelectStatus from absent_excused to absent_unexcused shows no warning and updates directly`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val attendanceRepo = FakeAttendanceRepository()
            val financeRepo = FakeFinanceRepository(requiredAmount = 30)
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.ABSENT_EXCUSED)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.ABSENT_UNEXCUSED)
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertNull(state.pendingStatusChange)
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, state.currentStatus)
            assertEquals(AttendanceStatus.ABSENT_UNEXCUSED.key, attendanceRepo.savedAttendances.last().status)
        }

    // -------------------------------------------------------------------------
    // Test 7: Only previousDebtPaid > 0 (todayPaid == 0) still shows warning with exact amount
    // -------------------------------------------------------------------------

    @Test
    fun `edge case only previousDebtPaid gt 0 triggers warning with previousDebtPaid amount`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "أمين", surname = "صالح", status = Scout.STATUS_ACTIVE)
            val activity = createTrainingActivity()
            val oldSub = FinanceSubscription(
                id = "old_1_s1",
                scoutId = "s1",
                scoutFullName = "أمين صالح",
                activityId = "old_1",
                activityDate = 100L,
                requiredAmount = 50,
                paidAmount = 20,
                debtAmount = 30
            )
            val attendanceRepo = FakeAttendanceRepository()
            // Current activity free (0), previous debt 30
            val financeRepo = FakeFinanceRepository(requiredAmount = 0, initialSubs = listOf(oldSub))
            val vm = createAttendanceViewModel(activity, listOf(scout), attendanceRepo, financeRepo)

            vm.initAttendanceEntry(activity.id)
            advanceUntilIdle()

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            advanceUntilIdle()
            vm.onTotalPaidChanged("30")
            advanceUntilIdle()
            assertEquals(0, vm.entryUiState.value.todaySubPaid)
            assertEquals(30, vm.entryUiState.value.previousDebtPaid)

            vm.onSelectStatus(AttendanceStatus.ABSENT_EXCUSED)
            advanceUntilIdle()

            val state = vm.entryUiState.value
            assertEquals(AttendanceStatus.ABSENT_EXCUSED, state.pendingStatusChange)
            assertEquals(30, state.statusChangeWarningAmount)
            assertEquals(AttendanceStatus.PRESENT, state.currentStatus)
        }

    // -------------------------------------------------------------------------
    // Contract test: AttendanceEntryScreen dialog testTags & Arabic strings
    // -------------------------------------------------------------------------

    @Test
    fun `AttendanceEntryScreen and strings contain required dialog testTags and Arabic warning copy`() {
        val mainRoot = resolveMainRoot()
        val screenText = File(mainRoot, "java/com/example/presentation/attendance/AttendanceEntryScreen.kt").readText()
        assertTrue(screenText.contains("status_change_warning_dialog"))
        assertTrue(screenText.contains("status_change_warning_confirm"))
        assertTrue(screenText.contains("status_change_warning_cancel"))
        assertTrue(screenText.contains("viewModel.confirmPendingStatusChange()"))
        assertTrue(screenText.contains("viewModel.dismissPendingStatusChange()"))

        val stringsText = File(mainRoot, "res/values/strings.xml").readText()
        assertTrue(stringsText.contains("تحذير: حذف الدفعة"))
        assertTrue(stringsText.contains("تغيير حالة الحضور إلى \\'غائب\\' سيؤدي إلى حذف المبلغ المدفوع (%1\$d دج) نهائياً. هل تريد المتابعة؟"))
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun createTrainingActivity() = Activity(
        id = "act_curr",
        title = "اجتماع تدريبي",
        type = ActivityType.TRAINING_MEETING.key,
        status = ActivityStatus.PLANNED.key,
        collectSubscriptions = true,
        startDate = 1_760_000_000_000L
    )

    private fun createAttendanceViewModel(
        activity: Activity,
        scouts: List<Scout>,
        attendanceRepo: AttendanceRepository,
        financeRepo: FinanceRepository
    ): AttendanceViewModel {
        val activityRepo = object : ActivityRepository {
            override fun observeActivities(): Flow<List<Activity>> = flowOf(listOf(activity))
            override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flowOf(listOf(activity))
            override suspend fun getActivityById(id: String): Activity? = activity.takeIf { it.id == id }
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
            ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
            override suspend fun deductCreditFromScout(
                scoutId: String,
                amount: Int,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
            override suspend fun updateCreditManually(scoutId: String, newBalance: Int): Result<Unit> = Result.success(Unit)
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

    private class FakeAttendanceRepository : AttendanceRepository {
        val savedAttendances = CopyOnWriteArrayList<Attendance>()
        override fun getAttendanceForActivity(activityId: String): Flow<List<Attendance>> = flowOf(emptyList())
        override fun getAttendanceForScout(scoutId: String): Flow<List<Attendance>> = flowOf(emptyList())
        override suspend fun saveAttendance(
            attendance: Attendance,
            syncSubscription: Boolean,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            savedAttendances.add(attendance)
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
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

    private class FakeFinanceRepository(
        private val requiredAmount: Int,
        initialSubs: List<FinanceSubscription> = emptyList()
    ) : FinanceRepository {
        private val subsFlow = MutableStateFlow(initialSubs)
        private val txFlow = MutableStateFlow<List<FinanceTransaction>>(emptyList())
        val upsertedSubs = CopyOnWriteArrayList<FinanceSubscription>()
        val reversedTransactions = CopyOnWriteArrayList<FinanceTransaction>()

        override fun observeAllTransactions(): Flow<List<FinanceTransaction>> = txFlow
        override fun observeTransactionsBetween(from: Long, to: Long): Flow<List<FinanceTransaction>> = txFlow
        override fun observeTransactionsByType(type: FinanceTransactionType): Flow<List<FinanceTransaction>> = txFlow
        override suspend fun addTransaction(tx: FinanceTransaction): Result<String> = Result.success(tx.id)
        override suspend fun updateTransaction(
            tx: FinanceTransaction,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
        override suspend fun upsertTransaction(
            transaction: FinanceTransaction,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
        override suspend fun deleteTransaction(id: String): Result<Unit> = Result.success(Unit)
        override fun observeSubscriptionsForActivity(activityId: String): Flow<List<FinanceSubscription>> =
            flowOf(subsFlow.value.filter { it.activityId == activityId })
        override fun observeSubscriptionsForScout(scoutId: String): Flow<List<FinanceSubscription>> =
            flowOf(subsFlow.value.filter { it.scoutId == scoutId })
        override fun observeAllSubscriptions(): Flow<List<FinanceSubscription>> = subsFlow
        override suspend fun upsertSubscription(
            sub: FinanceSubscription,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            upsertedSubs.add(sub)
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun deleteSubscription(activityId: String, scoutId: String): Result<Unit> = Result.success(Unit)
        override suspend fun getRequiredAmountFor(activityId: String, status: SubscriptionStatus): Int = requiredAmount
        override suspend fun ensureSubscriptionForAttendance(
            activityId: String,
            scoutId: String,
            scoutFullName: String,
            activityTitle: String,
            activityDate: Long,
            attendanceStatus: SubscriptionStatus,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
        override suspend fun payScoutDebts(
            scoutId: String,
            amountToPay: Int,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?,
            auditTransaction: FinanceTransaction?,
            creditDelta: Int,
            auditTransactions: List<FinanceTransaction>
        ): Result<Unit> {
            val txsToAdd = auditTransactions.ifEmpty { listOfNotNull(auditTransaction) }
            txFlow.value = txFlow.value + txsToAdd
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun rollbackScoutDebts(
            scoutId: String,
            amountToRollback: Int,
            excludeActivityId: String?,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
        override suspend fun reversePaymentTransactionAtomically(
            transaction: FinanceTransaction,
            excludeActivityId: String?,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            reversedTransactions.add(transaction)
            txFlow.value = txFlow.value.map { if (it.id == transaction.id) it.copy(isRolledBack = true) else it }
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun applyAdvancePaymentAtomically(
            scoutId: String,
            amount: Int,
            transaction: FinanceTransaction,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            txFlow.value = txFlow.value + transaction
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun updateSubscriptionDebtManually(subscriptionId: String, newDebtAmount: Int): Result<Unit> = Result.success(Unit)
        override suspend fun applyManualPayment(subscriptionId: String, newPaidAmount: Int, expectedPaidAmount: Int): Result<Unit> = Result.success(Unit)
        override suspend fun updateSubscriptionRequiredAmount(
            subscriptionId: String,
            newRequiredAmount: Int,
            requiredByStatus: Map<String, Int>?
        ): Result<Unit> = Result.success(Unit)
        override fun observeSettings(): Flow<FinanceSettings> = flowOf(FinanceSettings(presentAmount = requiredAmount))
        override suspend fun updateSettings(settings: FinanceSettings): Result<Unit> = Result.success(Unit)
        override fun observeSummary(): Flow<FinanceSummary> = flowOf(FinanceSummary())
        override fun observeScoutDebts(): Flow<List<ScoutDebt>> = flowOf(emptyList())
        override fun observeTotalOutstandingDebt(): Flow<Int> = flowOf(0)
        override suspend fun cleanupOrphanedRecords(): Result<Int> = Result.success(0)
        override suspend fun reconcileFinancialBalances(): Result<FinanceMaintenanceReport> =
            Result.success(FinanceMaintenanceReport(0, 0, 0, 0, 0, emptyList()))
        override suspend fun deleteCollectionsForActivity(activityId: String): Result<Unit> = Result.success(Unit)
    }
}
