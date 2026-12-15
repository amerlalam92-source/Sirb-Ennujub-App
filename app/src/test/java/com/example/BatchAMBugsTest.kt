package com.example

import com.example.data.common.DataLoadErrorKind
import com.example.data.common.DataLoadErrorReporter
import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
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
import com.example.domain.auth.AuthRepository
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceTransaction
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.presentation.attendance.AttendanceViewModel
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchAMBugsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // H1: Pre-activity debt excludes later activities & post-activity payments
    // -------------------------------------------------------------------------

    @Test
    fun `H1 computePreActivityDebtByScout excludes later activities and post-cutoff payments`() {
        val scout = Scout(
            id = "s1",
            name = "أمين",
            surname = "صالح",
            status = Scout.STATUS_ACTIVE,
            creditBalance = 30 // added by an advance payment at createdAt = 1600
        )
        val subs = listOf(
            // Earlier activity at 1000: required 100, now fully paid (60 was paid AFTER 1500)
            FinanceSubscription(
                id = "act_old_s1",
                scoutId = "s1",
                scoutFullName = "أمين صالح",
                activityId = "act_old",
                activityDate = 1000L,
                requiredAmount = 100,
                paidAmount = 100,
                debtAmount = 0
            ),
            // Current activity at 1500: required 50, paid 50
            FinanceSubscription(
                id = "act_curr_s1",
                scoutId = "s1",
                scoutFullName = "أمين صالح",
                activityId = "act_curr",
                activityDate = 1500L,
                requiredAmount = 50,
                paidAmount = 50,
                debtAmount = 0
            ),
            // Future/later activity at 2000: required 100, paid 0 -> MUST BE EXCLUDED
            FinanceSubscription(
                id = "act_future_s1",
                scoutId = "s1",
                scoutFullName = "أمين صالح",
                activityId = "act_future",
                activityDate = 2000L,
                requiredAmount = 100,
                paidAmount = 0,
                debtAmount = 100
            )
        )
        val txs = listOf(
            // Post-activity debt payment at createdAt = 1600 (> 1500) with allocationBreakdown
            FinanceTransaction(
                id = "tx_post_debt",
                scoutId = "s1",
                relatedActivityId = "act_future",
                type = FinanceTransactionType.DEBT_PAYMENT,
                amount = 60,
                createdAt = 1600L,
                isRolledBack = false,
                allocationBreakdown = mapOf("act_old" to 60)
            ),
            // Post-activity advance payment at createdAt = 1600 (> 1500) creating current creditBalance = 30
            FinanceTransaction(
                id = "tx_post_adv",
                scoutId = "s1",
                relatedActivityId = null,
                type = FinanceTransactionType.ADVANCE_PAYMENT,
                amount = 30,
                createdAt = 1600L,
                isRolledBack = false
            )
        )

        val result = AttendanceViewModel.computePreActivityDebtByScout(
            activityId = "act_curr",
            activityStartDate = 1500L,
            scouts = listOf(scout),
            subscriptions = subs,
            transactions = txs
        )

        // At activityStartDate = 1500:
        // earlier required = 100, earlier paid before 1500 = (100 - 60) = 40, credit before 1500 = (30 - 30) = 0
        // pre-activity debt = 100 - 40 - 0 = 60 (act_future at 2000 excluded, post-1500 payments reversed)
        assertEquals(mapOf("s1" to 60), result)
    }

    @Test
    fun `H1 computePreActivityDebtByScout falls back safely when legacy tx has no allocationBreakdown`() {
        val scout = Scout(id = "s1", name = "بلال", surname = "سالم", status = Scout.STATUS_ACTIVE)
        val subs = listOf(
            FinanceSubscription(
                id = "act_old_s1",
                scoutId = "s1",
                activityId = "act_old",
                activityDate = 1000L,
                requiredAmount = 80,
                paidAmount = 80,
                debtAmount = 0
            ),
            FinanceSubscription(
                id = "act_future_s1",
                scoutId = "s1",
                activityId = "act_future",
                activityDate = 2000L,
                requiredAmount = 90,
                paidAmount = 0,
                debtAmount = 90
            )
        )
        val legacyPostTx = FinanceTransaction(
            id = "tx_legacy_post",
            scoutId = "s1",
            relatedActivityId = null,
            type = FinanceTransactionType.DEBT_PAYMENT,
            amount = 50,
            createdAt = 1600L,
            isRolledBack = false,
            allocationBreakdown = emptyMap()
        )

        val result = AttendanceViewModel.computePreActivityDebtByScout(
            activityId = "act_curr",
            activityStartDate = 1500L,
            scouts = listOf(scout),
            subscriptions = subs,
            transactions = listOf(legacyPostTx)
        )

        // earlier req = 80, earlier paid before 1500 = 80 - 50 = 30 -> pre-activity debt = 50
        assertEquals(mapOf("s1" to 50), result)
    }

    @Test
    fun `H1 AttendanceViewModel prepareAttendanceFormExportData prints historical pre-activity debt without future leak`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "عمر", surname = "كريم", status = Scout.STATUS_ACTIVE)
            val currActivity = Activity(
                id = "act_curr",
                title = "اجتماع قديم",
                type = ActivityType.TRAINING_MEETING.key,
                status = ActivityStatus.DONE.key,
                hasAttendanceRecorded = true,
                startDate = 1500L
            )
            val subs = listOf(
                FinanceSubscription(
                    id = "act_1_s1",
                    scoutId = "s1",
                    activityId = "act_1",
                    activityDate = 1000L,
                    requiredAmount = 100,
                    paidAmount = 100,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_curr_s1",
                    scoutId = "s1",
                    activityId = "act_curr",
                    activityDate = 1500L,
                    requiredAmount = 30,
                    paidAmount = 30,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_3_s1",
                    scoutId = "s1",
                    activityId = "act_3",
                    activityDate = 2000L,
                    requiredAmount = 120,
                    paidAmount = 0,
                    debtAmount = 120
                )
            )
            val txs = listOf(
                FinanceTransaction(
                    id = "tx_later",
                    scoutId = "s1",
                    relatedActivityId = "act_3",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 60,
                    createdAt = 1600L,
                    allocationBreakdown = mapOf("act_1" to 60)
                )
            )

            val financeRepo = mock(FinanceRepository::class.java)
            `when`(financeRepo.observeAllSubscriptions()).thenReturn(flowOf(subs))
            `when`(financeRepo.observeAllTransactions()).thenReturn(flowOf(txs))

            val vm = createAttendanceViewModel(
                activities = listOf(currActivity),
                scouts = listOf(scout),
                attendanceForActivity = listOf(
                    Attendance(activityId = "act_curr", scoutId = "s1", status = AttendanceStatus.PRESENT.key)
                ),
                financeRepo = financeRepo
            )

            val exportData = vm.prepareAttendanceFormExportData(currActivity, listOf(scout))
            assertEquals(mapOf("s1" to 30), exportData.paidByScout)
            assertEquals(mapOf("s1" to 60), exportData.preActivityDebtByScout)
        }

    // -------------------------------------------------------------------------
    // M1: ValidActivityIdsState & FinanceRepositoryImpl listener error handling
    // -------------------------------------------------------------------------

    @Test
    fun `M1 ValidActivityIdsState distinguishes error before snapshot, error after snapshot, and genuine empty`() {
        val initial = FinanceRepositoryImpl.ValidActivityIdsState()
        assertFalse(initial.isLoaded)
        assertFalse(initial.hasError)
        assertTrue(FinanceRepositoryImpl.validateValidActivityIdsForWrite(initial).isFailure)

        // Error before any good emission
        val errBeforeLoad = initial.onError()
        assertFalse(errBeforeLoad.isLoaded)
        assertTrue(errBeforeLoad.hasError)
        assertTrue(errBeforeLoad.ids.isEmpty())
        val fail1 = FinanceRepositoryImpl.validateValidActivityIdsForWrite(errBeforeLoad)
        assertTrue(fail1.isFailure)
        assertEquals(FinanceRepositoryImpl.MESSAGE_VALID_ACTIVITIES_CHECK_FAILED, fail1.exceptionOrNull()?.message)

        // Good emission with activities
        val loaded = errBeforeLoad.onSnapshot(setOf("a1", "a2"))
        assertTrue(loaded.isLoaded)
        assertFalse(loaded.hasError)
        assertEquals(setOf("a1", "a2"), loaded.ids)
        assertEquals(Result.success(setOf("a1", "a2")), FinanceRepositoryImpl.validateValidActivityIdsForWrite(loaded))

        // Error after good emission preserves lastGood IDs for read-only display, but blocks writes
        val errAfterLoad = loaded.onError()
        assertTrue(errAfterLoad.isLoaded)
        assertTrue(errAfterLoad.hasError)
        assertEquals(setOf("a1", "a2"), errAfterLoad.ids)
        assertTrue(FinanceRepositoryImpl.validateValidActivityIdsForWrite(errAfterLoad).isFailure)

        // Genuine empty collection
        val genuineEmpty = initial.onSnapshot(emptySet())
        assertTrue(genuineEmpty.isLoaded)
        assertFalse(genuineEmpty.hasError)
        assertTrue(genuineEmpty.ids.isEmpty())
        assertEquals(Result.success(emptySet<String>()), FinanceRepositoryImpl.validateValidActivityIdsForWrite(genuineEmpty))
    }

    @Test
    fun `M1 observeScoutDebts preserves lastGood on error and does not emit empty on initial error`() =
        runTest(testDispatcher) {
            val financeDataSource = mock(FinanceFirestoreDataSource::class.java)
            val scoutDataSource = mock(ScoutFirestoreDataSource::class.java)
            val activityLogDataSource = mock(ActivityLogDataSource::class.java)
            val authRepo = mock(AuthRepository::class.java)
            val firestore = mock(FirebaseFirestore::class.java)
            val errorReporter = DataLoadErrorReporter()

            val activitiesCol = mock(CollectionReference::class.java)
            val listenerReg = mock(ListenerRegistration::class.java)
            var capturedListener: EventListener<QuerySnapshot>? = null
            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                capturedListener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                listenerReg
            }

            val scout = Scout(id = "s1", name = "عمر", surname = "سالم", status = Scout.STATUS_ACTIVE)
            val sub = FinanceSubscription(
                id = "a1_s1",
                scoutId = "s1",
                scoutFullName = "عمر سالم",
                activityId = "a1",
                requiredAmount = 100,
                paidAmount = 30,
                debtAmount = 70
            )
            `when`(financeDataSource.observeAllSubscriptions()).thenReturn(flowOf(listOf(sub)))
            `when`(scoutDataSource.observeScouts()).thenReturn(flowOf(listOf(scout)))

            val repo = FinanceRepositoryImpl(
                dataSource = financeDataSource,
                scoutDataSource = scoutDataSource,
                activityLogDataSource = activityLogDataSource,
                authRepository = authRepo,
                firestore = firestore,
                errorReporter = errorReporter
            )

            val emissions = mutableListOf<List<com.example.domain.finance.ScoutDebt>>()
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repo.observeScoutDebts().toList(emissions)
            }

            // 1. Initial error BEFORE any snapshot: must NOT emit empty list / wipe debts
            val fsErr = FirebaseFirestoreException("Offline", FirebaseFirestoreException.Code.UNAVAILABLE)
            capturedListener!!.onEvent(null, fsErr)
            advanceUntilIdle()
            assertEquals(0, emissions.size)
            assertEquals(DataLoadErrorKind.OTHER, errorReporter.errors.value["activities"]?.kind)

            // 2. Good snapshot with "a1": emits real debt = 70 and clears error
            val docA1 = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("a1") }
            val snapA1 = mock(QuerySnapshot::class.java).apply { `when`(documents).thenReturn(listOf(docA1)) }
            capturedListener!!.onEvent(snapA1, null)
            advanceUntilIdle()
            assertEquals(1, emissions.size)
            assertEquals(70, emissions.last().single().totalDebt)
            assertFalse(errorReporter.errors.value.containsKey("activities"))

            // 3. Subsequent error AFTER good snapshot: preserves lastGood ("a1"), debt remains 70 (NOT 0!)
            capturedListener!!.onEvent(null, FirebaseFirestoreException("Denied", FirebaseFirestoreException.Code.PERMISSION_DENIED))
            advanceUntilIdle()
            assertEquals(70, emissions.last().single().totalDebt)
            assertEquals(DataLoadErrorKind.NO_PERMISSION, errorReporter.errors.value["activities"]?.kind)

            // 4. Genuine empty snapshot (no error): emits emptyList() and clears error
            val emptySnap = mock(QuerySnapshot::class.java).apply { `when`(documents).thenReturn(emptyList()) }
            capturedListener!!.onEvent(emptySnap, null)
            advanceUntilIdle()
            assertTrue(emissions.last().isEmpty())
            assertFalse(errorReporter.errors.value.containsKey("activities"))

            job.cancel()
        }

    @Test
    fun `M1 write operations fail safely when activities listener fails`() =
        runTest(testDispatcher) {
            val financeDataSource = mock(FinanceFirestoreDataSource::class.java)
            val scoutDataSource = mock(ScoutFirestoreDataSource::class.java)
            val activityLogDataSource = mock(ActivityLogDataSource::class.java)
            val authRepo = mock(AuthRepository::class.java)
            val firestore = mock(FirebaseFirestore::class.java)
            val errorReporter = DataLoadErrorReporter()

            val activitiesCol = mock(CollectionReference::class.java)
            val listenerReg = mock(ListenerRegistration::class.java)
            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                listener.onEvent(
                    null,
                    FirebaseFirestoreException("Network error", FirebaseFirestoreException.Code.UNAVAILABLE)
                )
                listenerReg
            }

            val repo = FinanceRepositoryImpl(
                dataSource = financeDataSource,
                scoutDataSource = scoutDataSource,
                activityLogDataSource = activityLogDataSource,
                authRepository = authRepo,
                firestore = firestore,
                errorReporter = errorReporter
            )

            // 1. payScoutDebts (offline & online)
            var payOfflineCb: Result<Unit>? = null
            val payOfflineRes = repo.payScoutDebts(
                scoutId = "s1",
                amountToPay = 50,
                awaitServer = false,
                onServerResult = { payOfflineCb = it }
            )
            assertTrue(payOfflineRes.isFailure)
            assertTrue(payOfflineCb?.isFailure == true)
            assertEquals(
                FinanceRepositoryImpl.MESSAGE_VALID_ACTIVITIES_CHECK_FAILED,
                payOfflineRes.exceptionOrNull()?.message
            )

            var payOnlineCb: Result<Unit>? = null
            val payOnlineRes = repo.payScoutDebts(
                scoutId = "s1",
                amountToPay = 50,
                awaitServer = true,
                onServerResult = { payOnlineCb = it }
            )
            assertTrue(payOnlineRes.isFailure)
            assertTrue(payOnlineCb?.isFailure == true)

            // 2. rollbackScoutDebts (offline & online)
            var rbOfflineCb: Result<Unit>? = null
            val rbOfflineRes = repo.rollbackScoutDebts(
                scoutId = "s1",
                amountToRollback = 50,
                awaitServer = false,
                onServerResult = { rbOfflineCb = it }
            )
            assertTrue(rbOfflineRes.isFailure)
            assertTrue(rbOfflineCb?.isFailure == true)

            var rbOnlineCb: Result<Unit>? = null
            val rbOnlineRes = repo.rollbackScoutDebts(
                scoutId = "s1",
                amountToRollback = 50,
                awaitServer = true,
                onServerResult = { rbOnlineCb = it }
            )
            assertTrue(rbOnlineRes.isFailure)
            assertTrue(rbOnlineCb?.isFailure == true)

            // 3. reversePaymentTransactionAtomically (DEBT_PAYMENT)
            var revCb: Result<Unit>? = null
            val revRes = repo.reversePaymentTransactionAtomically(
                transaction = FinanceTransaction(
                    id = "tx1",
                    scoutId = "s1",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 50
                ),
                awaitServer = false,
                onServerResult = { revCb = it }
            )
            assertTrue(revRes.isFailure)
            assertTrue(revCb?.isFailure == true)

            verify(firestore, never()).batch()
            verify(financeDataSource, never()).getSubscriptionReferencesForScout("s1")
            assertEquals(DataLoadErrorKind.OTHER, errorReporter.errors.value["activities"]?.kind)
        }

    // -------------------------------------------------------------------------
    // Helpers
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
