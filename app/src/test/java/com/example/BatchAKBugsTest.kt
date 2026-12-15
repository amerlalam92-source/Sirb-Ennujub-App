package com.example

import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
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
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.finance.FinanceContribution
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
import com.example.domain.update.AppUpdateInfo
import com.example.domain.update.UpdateRepository
import com.example.presentation.attendance.AttendanceViewModel
import com.example.presentation.finance.FinanceHomeViewModel
import com.example.presentation.finance.collections.CollectionsViewModel
import com.example.presentation.home.HomeViewModel
import com.example.presentation.reports.PdfExporter
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.WriteBatch
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchAKBugsTest {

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

    private fun stubValidActivities(firestore: FirebaseFirestore, validIds: List<String>): ListenerRegistration {
        val activitiesCol = mock(CollectionReference::class.java)
        val listenerReg = mock(ListenerRegistration::class.java)
        val docs = validIds.map { actId ->
            mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn(actId) }
        }
        `when`(firestore.collection("activities")).thenReturn(activitiesCol)
        `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
            val querySnap = mock(QuerySnapshot::class.java)
            `when`(querySnap.documents).thenReturn(docs)
            listener.onEvent(querySnap, null)
            listenerReg
        }
        return listenerReg
    }

    // -------------------------------------------------------------------------
    // ITEM 1: ScoutDetailScreen fallback removal & remaining credit hint
    // -------------------------------------------------------------------------

    @Test
    fun `ScoutDetailScreen uses debt totalDebt or zero without raw debtAmount fallback and shows credit hint`() {
        val mainJavaDir = resolveMainJavaDir()
        val scoutDetailText = File(mainJavaDir, "com/example/presentation/scout/ScoutDetailScreen.kt").readText()

        assertFalse(scoutDetailText.contains("debt?.totalDebt ?: subscriptions.sumOf { it.debtAmount }"))
        assertTrue(scoutDetailText.contains("val totalDebt = debt?.totalDebt ?: 0"))
        assertTrue(scoutDetailText.contains("R.string.scout_debt_paid_full_with_credit_format"))
        assertTrue(scoutDetailText.contains("R.string.scout_debt_covered_by_credit"))
    }

    // -------------------------------------------------------------------------
    // ITEM 2: PdfExporter.exportScoutStatementPdf subtracts creditBalance
    // -------------------------------------------------------------------------

    @Test
    fun `PdfExporter computeScoutStatementTotals subtracts creditBalance and clamps at zero`() {
        val subs = listOf(
            FinanceSubscription(
                id = "a1_s1",
                scoutId = "s1",
                activityId = "a1",
                requiredAmount = 100,
                paidAmount = 130,
                debtAmount = 0
            ),
            FinanceSubscription(
                id = "a2_s1",
                scoutId = "s1",
                activityId = "a2",
                requiredAmount = 100,
                paidAmount = 0,
                debtAmount = 100
            )
        )
        val contribs = listOf(
            FinanceContribution(
                id = "c1_s1",
                scoutId = "s1",
                activityId = "c1",
                requiredAmount = 50,
                paidAmount = 10,
                debtAmount = 40
            )
        )

        // Gross = (100+100+50) - (130+0+10) = 250 - 140 = 110; minus credit 40 => 70
        val partialTotals = PdfExporter.computeScoutStatementTotals(
            subscriptions = subs,
            contributions = contribs,
            creditBalance = 40
        )
        assertEquals(250, partialTotals.totalRequired)
        assertEquals(140, partialTotals.totalPaid)
        assertEquals(40, partialTotals.creditBalance)
        assertEquals(70, partialTotals.totalDebt)

        // Credit covers full debt => 0
        val settledTotals = PdfExporter.computeScoutStatementTotals(
            subscriptions = subs,
            contributions = contribs,
            creditBalance = 200
        )
        assertEquals(0, settledTotals.totalDebt)

        // Negative credit safely clamped to 0
        val negativeCreditTotals = PdfExporter.computeScoutStatementTotals(
            subscriptions = subs,
            contributions = emptyList(),
            creditBalance = -50
        )
        assertEquals(0, negativeCreditTotals.creditBalance)
        assertEquals(70, negativeCreditTotals.totalDebt)

        // Reports ViewModel passes creditBalance explicitly to both single & batch statement exports
        val mainJavaDir = resolveMainJavaDir()
        val reportsVmText = File(mainJavaDir, "com/example/presentation/finance/reports/FinanceReportsViewModel.kt").readText()
        assertTrue(reportsVmText.contains("creditBalance = scout.creditBalance"))
    }

    // -------------------------------------------------------------------------
    // ITEM 3 & ITEM 7: FinanceRepositoryImpl unified debt & orphaned filtering
    // -------------------------------------------------------------------------

    @Test
    fun `FinanceRepositoryImpl unifies observeSummary, observeTotalOutstandingDebt, and filters orphaned subs`() =
        runTest(testDispatcher) {
            val financeDataSource = mock(FinanceFirestoreDataSource::class.java)
            val scoutDataSource = mock(ScoutFirestoreDataSource::class.java)
            val activityLogDataSource = mock(ActivityLogDataSource::class.java)
            val authRepo = mock(AuthRepository::class.java)
            val firestore = mock(FirebaseFirestore::class.java)

            stubValidActivities(firestore, listOf("act_valid_1", "act_valid_2"))

            val scouts = listOf(
                Scout(id = "s_active", name = "عمر", surname = "سالم", status = Scout.STATUS_ACTIVE, creditBalance = 20),
                Scout(id = "s_archived", name = "سمير", surname = "قديم", status = Scout.STATUS_ARCHIVED, creditBalance = 0)
            )
            val subs = listOf(
                // Valid sub 1: req=100, paid=30
                FinanceSubscription(
                    id = "act_valid_1_s_active",
                    scoutId = "s_active",
                    scoutFullName = "عمر سالم",
                    activityId = "act_valid_1",
                    requiredAmount = 100,
                    paidAmount = 30,
                    debtAmount = 70
                ),
                // Valid sub 2 (overpayment offsets debt!): req=50, paid=70
                FinanceSubscription(
                    id = "act_valid_2_s_active",
                    scoutId = "s_active",
                    scoutFullName = "عمر سالم",
                    activityId = "act_valid_2",
                    requiredAmount = 50,
                    paidAmount = 70,
                    debtAmount = 0
                ),
                // Orphaned sub from deleted activity: req=200, paid=40 (cash preserved in income, excluded from debt & filtered lists)
                FinanceSubscription(
                    id = "act_deleted_s_active",
                    scoutId = "s_active",
                    scoutFullName = "عمر سالم",
                    activityId = "act_deleted",
                    requiredAmount = 200,
                    paidAmount = 40,
                    debtAmount = 160
                ),
                // Archived scout sub: req=80, paid=10 (cash preserved in income, excluded from debt & observeAllSubscriptions)
                FinanceSubscription(
                    id = "act_valid_1_s_archived",
                    scoutId = "s_archived",
                    scoutFullName = "سمير قديم",
                    activityId = "act_valid_1",
                    requiredAmount = 80,
                    paidAmount = 10,
                    debtAmount = 70
                )
            )

            `when`(financeDataSource.observeAllTransactions()).thenReturn(flowOf(emptyList()))
            `when`(financeDataSource.observeAllSubscriptions()).thenReturn(flowOf(subs))
            `when`(financeDataSource.observeSubscriptionsForScout("s_active")).thenReturn(
                flowOf(subs.filter { it.scoutId == "s_active" })
            )
            `when`(financeDataSource.observeSettings()).thenReturn(flowOf(FinanceSettings()))
            `when`(scoutDataSource.observeScouts()).thenReturn(flowOf(scouts))

            val repo = FinanceRepositoryImpl(
                dataSource = financeDataSource,
                scoutDataSource = scoutDataSource,
                activityLogDataSource = activityLogDataSource,
                authRepository = authRepo,
                firestore = firestore
            )

            // netDebt for s_active = (100+50) - (30+70) - 20 = 30
            val scoutDebts = repo.observeScoutDebts().first()
            assertEquals(1, scoutDebts.size)
            assertEquals(30, scoutDebts.single().totalDebt)

            val totalOutstandingDebt = repo.observeTotalOutstandingDebt().first()
            val summary = repo.observeSummary().first()
            assertEquals(30, totalOutstandingDebt)
            assertEquals(30, summary.totalOutstandingDebt)
            // Historical treasury income retains paidAmount from deleted/archived records (30+70+40+10 = 150)
            assertEquals(150, summary.totalIncome)

            // Filtered subscription streams exclude deleted activity & archived scout
            val activeSubsForScout = repo.observeSubscriptionsForScout("s_active").first()
            assertEquals(listOf("act_valid_1_s_active", "act_valid_2_s_active"), activeSubsForScout.map { it.id })

            val allSubs = repo.observeAllSubscriptions().first()
            assertEquals(listOf("act_valid_1_s_active", "act_valid_2_s_active"), allSubs.map { it.id })
        }

    @Test
    fun `FinanceRepositoryImpl payScoutDebts skips orphaned subscriptions from deleted activities`() =
        runTest(testDispatcher) {
            val financeDataSource = mock(FinanceFirestoreDataSource::class.java)
            val scoutDataSource = mock(ScoutFirestoreDataSource::class.java)
            val activityLogDataSource = mock(ActivityLogDataSource::class.java)
            val authRepo = mock(AuthRepository::class.java)
            val firestore = mock(FirebaseFirestore::class.java)

            stubValidActivities(firestore, listOf("act_valid"))

            val subsCol = mock(CollectionReference::class.java)
            val txCol = mock(CollectionReference::class.java)
            val scoutsCol = mock(CollectionReference::class.java)
            val validSubRef = mock(DocumentReference::class.java)
            val orphanSubRef = mock(DocumentReference::class.java)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)).thenReturn(scoutsCol)
            `when`(subsCol.document("act_valid_s1")).thenReturn(validSubRef)
            `when`(subsCol.document("act_deleted_s1")).thenReturn(orphanSubRef)

            val batch = mock(WriteBatch::class.java)
            `when`(batch.update(any(DocumentReference::class.java), anyMap<String, Any?>())).thenReturn(batch)
            `when`(batch.commit()).thenReturn(Tasks.forResult(null))
            `when`(firestore.batch()).thenReturn(batch)

            val orphanSub = FinanceSubscription(
                id = "act_deleted_s1",
                scoutId = "s1",
                scoutFullName = "كريم",
                activityId = "act_deleted",
                activityDate = 100L, // Older date! Would have been paid first if not filtered
                requiredAmount = 50,
                paidAmount = 0,
                debtAmount = 50
            )
            val validSub = FinanceSubscription(
                id = "act_valid_s1",
                scoutId = "s1",
                scoutFullName = "كريم",
                activityId = "act_valid",
                activityDate = 200L,
                requiredAmount = 50,
                paidAmount = 0,
                debtAmount = 50
            )
            `when`(financeDataSource.observeSubscriptionsForScout("s1")).thenReturn(flowOf(listOf(orphanSub, validSub)))
            `when`(financeDataSource.observeAllTransactions()).thenReturn(flowOf(emptyList()))

            val repo = FinanceRepositoryImpl(
                dataSource = financeDataSource,
                scoutDataSource = scoutDataSource,
                activityLogDataSource = activityLogDataSource,
                authRepository = authRepo,
                firestore = firestore
            )

            val res = repo.payScoutDebts(scoutId = "s1", amountToPay = 30, awaitServer = false)
            assertTrue(res.isSuccess)
            verify(batch).update(eq(validSubRef), anyMap<String, Any?>())
            verify(batch, never()).update(eq(orphanSubRef), anyMap<String, Any?>())
        }

    // -------------------------------------------------------------------------
    // ITEM 4: AttendanceViewModel previous net debt & zero double-counting
    // -------------------------------------------------------------------------

    @Test
    fun `AttendanceViewModel computePreviousNetDebt and wizard allocation use unified rule without double counting`() =
        runTest(testDispatcher) {
            val prevSubs = listOf(
                FinanceSubscription(
                    id = "old_1_s1",
                    scoutId = "s1",
                    scoutFullName = "عمر منصور",
                    activityId = "old_1",
                    activityDate = 100L,
                    requiredAmount = 100,
                    paidAmount = 50,
                    debtAmount = 50
                ),
                FinanceSubscription(
                    id = "old_2_s1",
                    scoutId = "s1",
                    scoutFullName = "عمر منصور",
                    activityId = "old_2",
                    activityDate = 200L,
                    requiredAmount = 100,
                    paidAmount = 120,
                    debtAmount = 0
                )
            )
            // Pure helper check: (200 - 170 - 10) = 20
            assertEquals(20, AttendanceViewModel.computePreviousNetDebt(prevSubs, creditBalance = 10))
            // Re-opening after paying 20 debt + 15 advance (credit now 25, old_1 paid now 70 -> totalPaidNow=190):
            val prevSubsAfterPay = listOf(
                prevSubs[0].copy(paidAmount = 70, debtAmount = 30),
                prevSubs[1]
            )
            assertEquals(
                20,
                AttendanceViewModel.computePreviousNetDebt(
                    previousSubscriptions = prevSubsAfterPay,
                    creditBalance = 25,
                    debtPaidInCurrentActivity = 20,
                    advancePaidInCurrentActivity = 15
                )
            )

            // Full ViewModel flow check: init -> PRESENT -> pay in full -> check payScoutDebts amount
            val scout = Scout(id = "s1", name = "عمر", surname = "منصور", status = Scout.STATUS_ACTIVE, creditBalance = 10)
            val currentActivity = Activity(
                id = "act_curr",
                title = "اجتماع حالي",
                type = ActivityType.TRAINING_MEETING.key,
                collectSubscriptions = true,
                startDate = 1_760_000_000_000L
            )
            val payDebtCalls = CopyOnWriteArrayList<Pair<Int, Int>>() // amountToPay to creditDelta
            val financeRepo = object : StubFinanceRepository(prevSubs, requiredAmount = 30) {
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
                    payDebtCalls.add(amountToPay to creditDelta)
                    onServerResult?.invoke(Result.success(Unit))
                    return Result.success(Unit)
                }
            }
            val vm = createAttendanceViewModel(currentActivity, listOf(scout), financeRepo)
            vm.initAttendanceEntry("act_curr")
            advanceUntilIdle()

            assertEquals(20, vm.entryUiState.value.previousDebtRequired)

            vm.onSelectStatus(AttendanceStatus.PRESENT)
            runCurrent()
            vm.setPaidAmountToFull() // 30 (today) + 20 (net prev debt) = 50
            advanceUntilIdle()

            assertEquals(50, vm.entryUiState.value.totalPaidToday)
            assertEquals(30, vm.entryUiState.value.todaySubPaid)
            assertEquals(20, vm.entryUiState.value.previousDebtPaid)
            assertEquals(0, vm.entryUiState.value.overpaymentCredit)

            // Finish and verify payScoutDebts receives 20 (NOT 50) and 0 extra creditDelta
            var saved = false
            vm.saveAttendance(onSuccess = { saved = true }, awaitServerConfirmation = true)
            advanceUntilIdle()
            assertTrue(saved)
            assertEquals(listOf(20 to 0), payDebtCalls.toList())
        }

    // -------------------------------------------------------------------------
    // ITEM 5 & ITEM 8: CollectionsViewModel, FinanceHomeViewModel, HomeViewModel
    // -------------------------------------------------------------------------

    @Test
    fun `CollectionsViewModel, FinanceHomeViewModel, and HomeViewModel use unified netDebt totals`() =
        runTest(testDispatcher) {
            val subs = listOf(
                FinanceSubscription(
                    id = "a1_s1",
                    scoutId = "s1",
                    scoutFullName = "أحمد",
                    activityId = "a1",
                    activityTitle = "نشاط 1",
                    activityDate = 1000L,
                    requiredAmount = 100,
                    paidAmount = 40,
                    debtAmount = 60
                ),
                FinanceSubscription(
                    id = "a2_s2",
                    scoutId = "s2",
                    scoutFullName = "بلال",
                    activityId = "a2",
                    activityTitle = "نشاط 2",
                    activityDate = 2000L,
                    requiredAmount = 100,
                    paidAmount = 50,
                    debtAmount = 50
                )
            )
            // s1 covered fully by creditBalance=60 -> excluded from observeScoutDebts!
            // s2 partially covered by creditBalance=20 -> netDebt=30!
            val scoutDebts = listOf(
                ScoutDebt(
                    scoutId = "s2",
                    scoutFullName = "بلال",
                    totalRequired = 100,
                    totalPaid = 50,
                    totalDebt = 30,
                    unpaidActivitiesCount = 1,
                    creditBalance = 20
                )
            )
            val summary = FinanceSummary(
                totalIncome = 90,
                totalExpenses = 0,
                balance = 90,
                totalOutstandingDebt = 30
            )
            val fakeRepo = object : StubFinanceRepository(subs, requiredAmount = 50) {
                override fun observeScoutDebts(): Flow<List<ScoutDebt>> = flowOf(scoutDebts)
                override fun observeTotalOutstandingDebt(): Flow<Int> = flowOf(30)
                override fun observeSummary(): Flow<FinanceSummary> = flowOf(summary)
            }

            // 1. CollectionsViewModel: per-activity rows keep 60 & 50, header totalDebt is unified 30
            val collectionsVm = CollectionsViewModel(fakeRepo)
            val collectionsJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                collectionsVm.uiState.collect {}
            }
            advanceUntilIdle()
            val colState = collectionsVm.uiState.value
            assertEquals(30, colState.totalDebt)
            assertEquals(200, colState.totalRequired)
            assertEquals(90, colState.totalPaid)
            assertEquals(50, colState.items.first { it.activityId == "a2" }.totalDebt)
            assertEquals(60, colState.items.first { it.activityId == "a1" }.totalDebt)
            collectionsJob.cancel()

            // 2. FinanceHomeViewModel: pendingSubscriptionsCount == 1 (only s2 has netDebt > 0), debt == 30
            val financeHomeVm = FinanceHomeViewModel(fakeRepo)
            val financeHomeJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                financeHomeVm.uiState.collect {}
            }
            advanceUntilIdle()
            val fhState = financeHomeVm.uiState.value
            assertEquals(1, fhState.pendingSubscriptionsCount)
            assertEquals(30, fhState.totalOutstandingDebt)
            financeHomeJob.cancel()

            // 3. HomeViewModel: pendingSubscriptionsCount == 1, outstandingDebtTotal == 30
            val authRepo = FakeAuthRepository()
            val firestore = mock(FirebaseFirestore::class.java)
            val updateRepo = object : UpdateRepository {
                override fun observeUpdateInfo(): Flow<AppUpdateInfo?> = flowOf(null)
                override suspend fun getUpdateInfo(): AppUpdateInfo? = null
            }
            val homeVm = HomeViewModel(
                authRepository = authRepo,
                firestore = firestore,
                financeRepository = fakeRepo,
                updateRepository = updateRepo
            )
            advanceUntilIdle()
            assertEquals(1, homeVm.pendingSubscriptionsCount.value)
            assertEquals(30, homeVm.outstandingDebtTotal.value)
        }

    // -------------------------------------------------------------------------
    // ITEM 6: FinanceReportsViewModel generateSubscriptionsSummaryPdf contract
    // -------------------------------------------------------------------------

    @Test
    fun `FinanceReportsViewModel generateSubscriptionsSummaryPdf uses observeScoutDebts totalDebt`() {
        val mainJavaDir = resolveMainJavaDir()
        val text = File(mainJavaDir, "com/example/presentation/finance/reports/FinanceReportsViewModel.kt").readText()
        val start = text.indexOf("fun generateSubscriptionsSummaryPdf(")
        val end = text.indexOf("fun generateDetailedDebtsPdf(")
        assertTrue(start >= 0 && end > start)
        val block = text.substring(start, end)
        assertTrue(block.contains("financeRepository.observeScoutDebts().first()"))
        assertTrue(block.contains("scoutDebts.sumOf { it.totalDebt }"))
    }

    // -------------------------------------------------------------------------
    // Test helpers
    // -------------------------------------------------------------------------

    private fun createAttendanceViewModel(
        activity: Activity,
        scouts: List<Scout>,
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
            ): Result<Unit> {
                onServerResult?.invoke(Result.success(Unit))
                return Result.success(Unit)
            }
            override suspend fun deductCreditFromScout(
                scoutId: String,
                amount: Int,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> {
                onServerResult?.invoke(Result.success(Unit))
                return Result.success(Unit)
            }
            override suspend fun updateCreditManually(scoutId: String, newBalance: Int): Result<Unit> = Result.success(Unit)
        }
        val attendanceRepo = object : AttendanceRepository {
            override fun getAttendanceForActivity(activityId: String): Flow<List<Attendance>> = flowOf(emptyList())
            override fun getAttendanceForScout(scoutId: String): Flow<List<Attendance>> = flowOf(emptyList())
            override suspend fun saveAttendance(
                attendance: Attendance,
                syncSubscription: Boolean,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> {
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

    private open class StubFinanceRepository(
        subs: List<FinanceSubscription>,
        private val requiredAmount: Int
    ) : FinanceRepository {
        private val subsFlow = MutableStateFlow(subs)
        private val txFlow = MutableStateFlow<List<FinanceTransaction>>(emptyList())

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
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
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
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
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
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
        override suspend fun applyAdvancePaymentAtomically(
            scoutId: String,
            amount: Int,
            transaction: FinanceTransaction,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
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
            Result.success(
                FinanceMaintenanceReport(
                    subscriptionsChecked = 0,
                    scoutsChecked = 0,
                    negativePaidFixed = 0,
                    debtMismatchFixed = 0,
                    negativeCreditFixed = 0,
                    overpayments = emptyList()
                )
            )
        override suspend fun deleteCollectionsForActivity(activityId: String): Result<Unit> = Result.success(Unit)
    }

    private class FakeAuthRepository : AuthRepository {
        private val leader = Leader(uid = "l1", fullName = "قائد", unitId = "u1")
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
        override fun observeAllLeaders(): Flow<List<Leader>> = flowOf(listOf(leader))
        override fun observeCurrentLeader(): Flow<Leader?> = flowOf(leader)
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(emptyList())
        override suspend fun getCurrentLeader(): Leader? = leader
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)
    }
}
