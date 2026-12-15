package com.example

import com.example.data.activity.ActivityFirestoreDataSource
import com.example.data.activity.ActivityRepositoryImpl
import com.example.data.attendance.AttendanceFirestoreDataSource
import com.example.data.attendance.AttendanceRepositoryImpl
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
import com.example.domain.attendance.AttendanceStatus
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.domain.finance.DebtAllocationCalculator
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
import com.example.presentation.finance.subscriptions.SubscriptionDetailViewModel
import com.example.presentation.leaders.LeaderManagementViewModel
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.WriteBatch
import java.io.File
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchAFBugsTest {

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
    // BUG 1: Attendance count in training meetings register includes late & very_late
    // -------------------------------------------------------------------------

    @Test
    fun `getTrainingMeetingsRegister presentCount includes present, late, and very_late while excluding absent and unrecorded`() =
        runTest(testDispatcher) {
            val attendanceDs = mock(AttendanceFirestoreDataSource::class.java)
            val activityDs = mock(ActivityFirestoreDataSource::class.java)
            val scoutDs = mock(ScoutFirestoreDataSource::class.java)
            val logDs = mock(ActivityLogDataSource::class.java)
            val authRepo = FakeAuthRepository()
            val financeRepo = mock(FinanceRepository::class.java)

            val meeting = Activity(
                id = "tm_1",
                title = "اجتماع تدريبي",
                type = ActivityType.TRAINING_MEETING.key,
                startDate = 10_000L
            )
            val scouts = listOf(
                Scout(id = "s1", name = "أحمد", surname = "أول", status = Scout.STATUS_ACTIVE),
                Scout(id = "s2", name = "بدر", surname = "ثاني", status = Scout.STATUS_ACTIVE),
                Scout(id = "s3", name = "جابر", surname = "ثالث", status = Scout.STATUS_ACTIVE),
                Scout(id = "s4", name = "داني", surname = "رابع", status = Scout.STATUS_ACTIVE),
                Scout(id = "s5", name = "هادي", surname = "خامس", status = Scout.STATUS_ACTIVE),
                Scout(id = "s6", name = "وليد", surname = "سادس", status = Scout.STATUS_ACTIVE)
            )
            val attendance = listOf(
                Attendance(activityId = "tm_1", scoutId = "s1", status = AttendanceStatus.PRESENT.key),
                Attendance(activityId = "tm_1", scoutId = "s2", status = AttendanceStatus.LATE.key),
                Attendance(activityId = "tm_1", scoutId = "s3", status = AttendanceStatus.VERY_LATE.key),
                Attendance(activityId = "tm_1", scoutId = "s4", status = AttendanceStatus.ABSENT_EXCUSED.key),
                Attendance(activityId = "tm_1", scoutId = "s5", status = AttendanceStatus.ABSENT_UNEXCUSED.key)
                // s6 has null attendance
            )

            `when`(activityDs.observeActivities()).thenReturn(flowOf(listOf(meeting)))
            `when`(scoutDs.observeScouts()).thenReturn(flowOf(scouts))
            `when`(attendanceDs.observeAllAttendance(0L)).thenReturn(flowOf(attendance))
            `when`(attendanceDs.observePointsSettings()).thenReturn(flowOf(AttendancePointsSettings()))

            val repo = AttendanceRepositoryImpl(
                dataSource = attendanceDs,
                activityDataSource = activityDs,
                scoutDataSource = scoutDs,
                activityLogDataSource = logDs,
                authRepository = authRepo,
                financeRepository = financeRepo
            )

            val register = repo.getTrainingMeetingsRegister(sinceTimestamp = 0L).first()
            assertEquals(1, register.size)
            assertEquals(3, register.single().presentCount)
            assertEquals(6, register.single().totalScouts)
        }

    // -------------------------------------------------------------------------
    // BUG 2: Legacy "Set as Main Leader" button & toggle methods removed
    // -------------------------------------------------------------------------

    @Test
    fun `LeaderManagementViewModel and LeaderManagementScreen no longer expose legacy main leader toggle`() {
        val vmMethodNames = LeaderManagementViewModel::class.java.declaredMethods.map { it.name }.toSet()
        assertFalse(vmMethodNames.any { it.contains("ToggleMainLeader", ignoreCase = true) })

        val screenCandidates = listOf(
            File("app/src/main/java/com/example/presentation/leaders/LeaderManagementScreen.kt"),
            File("src/main/java/com/example/presentation/leaders/LeaderManagementScreen.kt")
        )
        val screenFile = screenCandidates.firstOrNull { it.exists() }
        if (screenFile != null) {
            val content = screenFile.readText()
            assertFalse(content.contains("onToggleMainLeader"))
            assertFalse(content.contains("toggle_main_leader_"))
        }
    }

    // -------------------------------------------------------------------------
    // BUG 3: Exact financial rollback via allocationBreakdown & legacy activity deletion guard
    // -------------------------------------------------------------------------

    @Test
    fun `DebtAllocationCalculator and FinanceFirestoreDataSource handle allocationBreakdown accurately`() {
        val sub1 = FinanceSubscription(
            id = "a1_s1",
            scoutId = "s1",
            activityId = "a1",
            activityDate = 100L,
            requiredAmount = 30,
            paidAmount = 0,
            debtAmount = 30
        )
        val sub2 = FinanceSubscription(
            id = "a2_s1",
            scoutId = "s1",
            activityId = "a2",
            activityDate = 200L,
            requiredAmount = 50,
            paidAmount = 10,
            debtAmount = 40
        )
        val subUnrelated = FinanceSubscription(
            id = "a3_s1",
            scoutId = "s1",
            activityId = "a3",
            activityDate = 50L,
            requiredAmount = 40,
            paidAmount = 40,
            debtAmount = 0
        )
        val allocation = DebtAllocationCalculator.allocatePayment(
            subscriptions = listOf(sub1, sub2),
            amountToPay = 45,
            now = 500L
        )
        val breakdown = DebtAllocationCalculator.computeActivityBreakdown(listOf(sub1, sub2), allocation)
        assertEquals(mapOf("a1" to 30, "a2" to 15), breakdown)

        // Exact rollback deducts ONLY from breakdown keys (a1 and a2), never touching a3 even though a3 has older date
        val postPaySubs = listOf(
            subUnrelated,
            sub1.copy(paidAmount = 30, debtAmount = 0),
            sub2.copy(paidAmount = 25, debtAmount = 25)
        )
        val exactRollback = DebtAllocationCalculator.allocateExactRollback(
            subscriptions = postPaySubs,
            allocationBreakdown = breakdown,
            excludeActivityId = null,
            now = 900L
        )
        assertEquals(45, exactRollback.totalApplied)
        assertEquals(2, exactRollback.updatedSubscriptions.size)
        val rolledA1 = exactRollback.updatedSubscriptions.first { it.activityId == "a1" }
        val rolledA2 = exactRollback.updatedSubscriptions.first { it.activityId == "a2" }
        assertEquals(0, rolledA1.paidAmount)
        assertEquals(10, rolledA2.paidAmount)
        assertTrue(exactRollback.updatedSubscriptions.none { it.activityId == "a3" })

        // FinanceFirestoreDataSource map serialization & backward-compatible parsing
        val firestore = mock(FirebaseFirestore::class.java)
        val ds = FinanceFirestoreDataSource(firestore)
        val tx = FinanceTransaction(
            id = "tx1",
            type = FinanceTransactionType.DEBT_PAYMENT,
            amount = 45,
            createdBy = "l1",
            allocationBreakdown = mapOf("a1" to 30, "a2" to 15, "" to 10, "a_zero" to 0)
        )
        val mapped = ds.mapTransactionToMap(tx)
        assertEquals(mapOf("a1" to 30, "a2" to 15), mapped["allocationBreakdown"])

        val txWithoutBreakdown = tx.copy(allocationBreakdown = emptyMap())
        assertFalse(ds.mapTransactionToMap(txWithoutBreakdown).containsKey("allocationBreakdown"))

        assertEquals(
            mapOf("a1" to 30L.toInt(), "a2" to 15),
            ds.parseAllocationBreakdown(mapOf("a1" to 30L, "a2" to "15", "bad" to -5))
        )
        assertTrue(ds.parseAllocationBreakdown(null).isEmpty())
    }

    @Test
    fun `FinanceRepositoryImpl payScoutDebts records allocationBreakdown on DEBT_PAYMENT transaction`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val subsCol = mock(CollectionReference::class.java)
            val txCol = mock(CollectionReference::class.java)
            val scoutsCol = mock(CollectionReference::class.java)
            val logsCol = mock(CollectionReference::class.java)
            val sub1Ref = mock(DocumentReference::class.java)
            val sub2Ref = mock(DocumentReference::class.java)
            val debtTxRef = mock(DocumentReference::class.java)

            val sub1Doc = mockDocSnapshot(
                id = "a1_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "a1",
                    "activityTitle" to "نشاط 1",
                    "activityDate" to 100L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 20L,
                    "paidAmount" to 0L
                ),
                reference = sub1Ref
            )
            val sub2Doc = mockDocSnapshot(
                id = "a2_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "a2",
                    "activityTitle" to "نشاط 2",
                    "activityDate" to 200L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 30L,
                    "paidAmount" to 0L
                ),
                reference = sub2Ref
            )
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)).thenReturn(scoutsCol)
            `when`(firestore.collection("activity_log")).thenReturn(logsCol)
            `when`(subsCol.document("a1_s1")).thenReturn(sub1Ref)
            `when`(subsCol.document("a2_s1")).thenReturn(sub2Ref)
            `when`(txCol.document("a3_s1_debt")).thenReturn(debtTxRef)

            `when`(subsCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(sub1Doc, sub2Doc))
                listener.onEvent(qSnap, null)
                ListenerRegistration {}
            }
            `when`(txCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(emptyList())
                listener.onEvent(qSnap, null)
                ListenerRegistration {}
            }
            val activitiesCol = mock(CollectionReference::class.java)
            val a1Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("a1") }
            val a2Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("a2") }
            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(a1Doc, a2Doc))
                listener.onEvent(qSnap, null)
                ListenerRegistration {}
            }

            val batch = mock(WriteBatch::class.java)
            `when`(batch.set(any(DocumentReference::class.java), any())).thenReturn(batch)
            `when`(batch.update(any(DocumentReference::class.java), anyMap<String, Any?>())).thenReturn(batch)
            `when`(batch.commit()).thenReturn(Tasks.forResult(null))
            `when`(firestore.batch()).thenReturn(batch)

            val repo = FinanceRepositoryImpl(
                dataSource = FinanceFirestoreDataSource(firestore),
                scoutDataSource = ScoutFirestoreDataSource(firestore),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = FakeAuthRepository(),
                firestore = firestore
            )

            val debtTx = FinanceTransaction(
                id = "a3_s1_debt",
                type = FinanceTransactionType.DEBT_PAYMENT,
                amount = 35,
                scoutId = "s1",
                relatedActivityId = "a3"
            )
            val result = repo.payScoutDebts(
                scoutId = "s1",
                amountToPay = 35,
                awaitServer = false,
                auditTransaction = debtTx
            )
            assertTrue(result.isSuccess)

            @Suppress("UNCHECKED_CAST")
            val txCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
            verify(batch).set(eq(debtTxRef), txCaptor.capture())
            assertEquals(mapOf("a1" to 20, "a2" to 15), txCaptor.value["allocationBreakdown"])
        }

    @Test
    fun `ActivityRepositoryImpl deleteActivity blocks legacy DEBT_PAYMENT without breakdown and rolls back exact breakdown when present`() =
        runTest(testDispatcher) {
            // Part A: Legacy DEBT_PAYMENT without allocationBreakdown blocks deletion cleanly
            val legacyDataSource = mock(ActivityFirestoreDataSource::class.java)
            val legacyFirestore = mock(FirebaseFirestore::class.java)
            val legacyFinanceRepo = mock(FinanceRepository::class.java)
            val authRepo = FakeAuthRepository(Leader(uid = "m1", fullName = "رئيس", isMainLeader = true))

            val activity = Activity(
                id = "act_del",
                title = "نشاط",
                createdAt = Activity.LEGACY_CUTOFF_TIMESTAMP + 100_000L
            )
            `when`(legacyDataSource.getActivityById("act_del")).thenReturn(activity)

            val legacyTxDoc = mockDocSnapshot(
                id = "tx_legacy",
                fields = mapOf(
                    "type" to FinanceTransactionType.DEBT_PAYMENT.key,
                    "scoutId" to "s1",
                    "amount" to 40L,
                    "isRolledBack" to false
                ),
                reference = mock(DocumentReference::class.java)
            )
            val legacyEmptySnap = mock(QuerySnapshot::class.java)
            `when`(legacyEmptySnap.documents).thenReturn(emptyList())
            val legacyEmptyQuery = mock(Query::class.java)
            `when`(legacyEmptyQuery.get()).thenReturn(Tasks.forResult(legacyEmptySnap))

            val legacyTxSnap = mock(QuerySnapshot::class.java)
            `when`(legacyTxSnap.documents).thenReturn(listOf(legacyTxDoc))
            val legacyTxQuery = mock(Query::class.java)
            `when`(legacyTxQuery.get()).thenReturn(Tasks.forResult(legacyTxSnap))
            val legacyTxCol = mock(CollectionReference::class.java)
            `when`(legacyTxCol.whereEqualTo("relatedActivityId", "act_del")).thenReturn(legacyTxQuery)
            `when`(legacyTxCol.whereEqualTo("activityId", "act_del")).thenReturn(legacyEmptyQuery)
            `when`(legacyTxCol.whereEqualTo("targetId", "act_del")).thenReturn(legacyEmptyQuery)
            val legacySubsCol = mock(CollectionReference::class.java)
            `when`(legacySubsCol.whereEqualTo("activityId", "act_del")).thenReturn(legacyEmptyQuery)
            `when`(legacyFirestore.collection("finance_transactions")).thenReturn(legacyTxCol)
            `when`(legacyFirestore.collection("finance_subscriptions")).thenReturn(legacySubsCol)

            val legacyRepo = ActivityRepositoryImpl(
                dataSource = legacyDataSource,
                attendanceFirestoreDataSource = mock(AttendanceFirestoreDataSource::class.java),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = authRepo,
                financeRepository = legacyFinanceRepo,
                scoutRepository = mock(ScoutRepository::class.java),
                firestore = legacyFirestore
            )

            val legacyRes = legacyRepo.deleteActivity("act_del")
            assertTrue(legacyRes.isFailure)
            assertTrue(legacyRes.exceptionOrNull() is com.example.domain.activity.LegacyDebtPaymentsException)
            assertTrue(legacyRes.exceptionOrNull() is UserFacingException)
            assertEquals(
                "لا يمكن حذف هذا النشاط لاحتوائه على دفعات قديمة. يرجى تصحيح الأرصدة يدوياً أولاً لحماية البيانات.",
                legacyRes.exceptionOrNull()?.message
            )
            @Suppress("DEPRECATION")
            verify(legacyFinanceRepo, never()).rollbackExactScoutDebts(anyString(), anyMap(), any())
            verify(legacyDataSource, never()).deleteActivity(anyString())

            // Part B: Modern DEBT_PAYMENT with allocationBreakdown rolls back subs & sets isRolledBack in ONE transaction
            val modernDataSource = mock(ActivityFirestoreDataSource::class.java)
            val modernFirestore = mock(FirebaseFirestore::class.java)
            val modernFinanceRepo = mock(FinanceRepository::class.java)
            `when`(modernDataSource.getActivityById("act_del")).thenReturn(activity)
            `when`(modernDataSource.deleteActivity("act_del")).thenReturn(Result.success(Unit))

            val txRef = mock(DocumentReference::class.java)
            val sub1Ref = mock(DocumentReference::class.java)
            val sub2Ref = mock(DocumentReference::class.java)
            val modernTxDoc = mockDocSnapshot(
                id = "tx_modern",
                fields = mapOf(
                    "type" to FinanceTransactionType.DEBT_PAYMENT.key,
                    "scoutId" to "s1",
                    "amount" to 35L,
                    "isRolledBack" to false,
                    "allocationBreakdown" to mapOf("a1" to 20L, "a2" to 15L)
                ),
                reference = txRef
            )
            val sub1Doc = mockDocSnapshot(
                id = "a1_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "a1",
                    "activityTitle" to "نشاط 1",
                    "activityDate" to 100L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 20L,
                    "paidAmount" to 20L
                ),
                reference = sub1Ref
            )
            val sub2Doc = mockDocSnapshot(
                id = "a2_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "a2",
                    "activityTitle" to "نشاط 2",
                    "activityDate" to 200L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 30L,
                    "paidAmount" to 15L
                ),
                reference = sub2Ref
            )
            val modernTxSnap = mock(QuerySnapshot::class.java)
            `when`(modernTxSnap.documents).thenReturn(listOf(modernTxDoc))

            val emptySnap = mock(QuerySnapshot::class.java)
            `when`(emptySnap.isEmpty).thenReturn(true)
            `when`(emptySnap.size()).thenReturn(0)
            `when`(emptySnap.documents).thenReturn(emptyList())

            val relQuery = mock(Query::class.java)
            `when`(relQuery.get()).thenReturn(Tasks.forResult(modernTxSnap))
            val emptyQuery = mock(Query::class.java)
            `when`(emptyQuery.get()).thenReturn(Tasks.forResult(emptySnap))

            val modernTxCol = mock(CollectionReference::class.java)
            `when`(modernTxCol.document("tx_modern")).thenReturn(txRef)
            `when`(modernTxCol.whereEqualTo("relatedActivityId", "act_del")).thenReturn(relQuery)
            `when`(modernTxCol.whereEqualTo("activityId", "act_del")).thenReturn(emptyQuery)
            `when`(modernTxCol.whereEqualTo("targetId", "act_del")).thenReturn(emptyQuery)

            val subsCol = mock(CollectionReference::class.java)
            `when`(subsCol.document("a1_s1")).thenReturn(sub1Ref)
            `when`(subsCol.document("a2_s1")).thenReturn(sub2Ref)
            `when`(subsCol.whereEqualTo(anyString(), anyString())).thenReturn(emptyQuery)
            val actsCol = mock(CollectionReference::class.java)
            val actDocRef = mock(DocumentReference::class.java)
            val attCol = mock(CollectionReference::class.java)
            `when`(actsCol.document("act_del")).thenReturn(actDocRef)
            `when`(actDocRef.collection("attendance")).thenReturn(attCol)
            `when`(attCol.get()).thenReturn(Tasks.forResult(emptySnap))

            `when`(modernFirestore.collection("finance_transactions")).thenReturn(modernTxCol)
            `when`(modernFirestore.collection("finance_subscriptions")).thenReturn(subsCol)
            `when`(modernFirestore.collection("activities")).thenReturn(actsCol)
            val deleteBatch = mock(WriteBatch::class.java)
            `when`(deleteBatch.delete(any(DocumentReference::class.java))).thenReturn(deleteBatch)
            `when`(deleteBatch.commit()).thenReturn(Tasks.forResult(null))
            `when`(modernFirestore.batch()).thenReturn(deleteBatch)

            val mockTx = mock(Transaction::class.java)
            `when`(mockTx.get(txRef)).thenReturn(modernTxDoc)
            `when`(mockTx.get(sub1Ref)).thenReturn(sub1Doc)
            `when`(mockTx.get(sub2Ref)).thenReturn(sub2Doc)
            `when`(modernFirestore.runTransaction<Any>(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val fn = inv.getArgument<Transaction.Function<Any>>(0)
                Tasks.forResult(fn.apply(mockTx))
            }

            val modernRepo = ActivityRepositoryImpl(
                dataSource = modernDataSource,
                attendanceFirestoreDataSource = mock(AttendanceFirestoreDataSource::class.java),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = authRepo,
                financeRepository = modernFinanceRepo,
                scoutRepository = mock(ScoutRepository::class.java),
                firestore = modernFirestore
            )

            val modernRes = modernRepo.deleteActivity("act_del")
            assertTrue(modernRes.isSuccess)
            @Suppress("DEPRECATION")
            verify(modernFinanceRepo, never()).rollbackExactScoutDebts(anyString(), anyMap(), any())
            verify(mockTx).update(eq(sub1Ref), anyMap())
            verify(mockTx).update(eq(sub2Ref), anyMap())
            verify(mockTx).update(eq(txRef), anyMap())
            verify(modernDataSource).deleteActivity("act_del")
        }

    // -------------------------------------------------------------------------
    // BUG 4: 7-day financial edit lock in FinanceRepositoryImpl & SubscriptionDetailViewModel
    // -------------------------------------------------------------------------

    @Test
    fun `isFinancialEditLocked enforces 7 day cutoff accurately`() {
        val now = 1_760_000_000_000L
        assertFalse(FinanceRepositoryImpl.isFinancialEditLocked(0L, now))
        assertFalse(FinanceRepositoryImpl.isFinancialEditLocked(now - 2 * 86_400_000L, now))
        assertFalse(FinanceRepositoryImpl.isFinancialEditLocked(now - FinanceRepositoryImpl.SEVEN_DAYS_MILLIS, now))
        assertTrue(FinanceRepositoryImpl.isFinancialEditLocked(now - FinanceRepositoryImpl.SEVEN_DAYS_MILLIS - 1L, now))
    }

    @Test
    fun `FinanceRepositoryImpl applyManualPayment, updateSubscriptionRequiredAmount, and deleteCollectionsForActivity enforce 7-day lock`() =
        runTest(testDispatcher) {
            val now = System.currentTimeMillis()
            val oldDate = now - 8L * 86_400_000L
            val recentDate = now - 2L * 86_400_000L

            val firestore = mock(FirebaseFirestore::class.java)
            val subsCol = mock(CollectionReference::class.java)
            val actsCol = mock(CollectionReference::class.java)
            val txCol = mock(CollectionReference::class.java)
            val subRefOld = mock(DocumentReference::class.java)
            val subRefFallbackOld = mock(DocumentReference::class.java)
            val subRefRecent = mock(DocumentReference::class.java)
            val actRefFallbackOld = mock(DocumentReference::class.java)
            val actRefOld = mock(DocumentReference::class.java)
            val actRefRecent = mock(DocumentReference::class.java)

            val oldSubSnap = mockDocSnapshot(
                id = "act_old_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "act_old",
                    "activityDate" to oldDate,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 50L,
                    "paidAmount" to 0L
                ),
                reference = subRefOld
            )
            val fallbackSubSnap = mockDocSnapshot(
                id = "act_fallback_old_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "act_fallback_old",
                    "activityDate" to 0L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 50L,
                    "paidAmount" to 0L
                ),
                reference = subRefFallbackOld
            )
            val recentSubSnap = mockDocSnapshot(
                id = "act_recent_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "act_recent",
                    "activityDate" to recentDate,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 50L,
                    "paidAmount" to 0L
                ),
                reference = subRefRecent
            )
            val fallbackActSnap = mockDocSnapshot(
                id = "act_fallback_old",
                fields = mapOf("startDate" to oldDate),
                reference = actRefFallbackOld
            )
            val oldActSnap = mockDocSnapshot(
                id = "act_old",
                fields = mapOf("startDate" to oldDate),
                reference = actRefOld
            )
            val recentActSnap = mockDocSnapshot(
                id = "act_recent",
                fields = mapOf("startDate" to recentDate),
                reference = actRefRecent
            )

            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(firestore.collection("activities")).thenReturn(actsCol)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(subsCol.document("act_old_s1")).thenReturn(subRefOld)
            `when`(subsCol.document("act_fallback_old_s1")).thenReturn(subRefFallbackOld)
            `when`(subsCol.document("act_recent_s1")).thenReturn(subRefRecent)
            `when`(actsCol.document("act_fallback_old")).thenReturn(actRefFallbackOld)
            `when`(actsCol.document("act_old")).thenReturn(actRefOld)
            `when`(actsCol.document("act_recent")).thenReturn(actRefRecent)

            val mockTx = mock(Transaction::class.java)
            `when`(mockTx.get(subRefOld)).thenReturn(oldSubSnap)
            `when`(mockTx.get(subRefFallbackOld)).thenReturn(fallbackSubSnap)
            `when`(mockTx.get(subRefRecent)).thenReturn(recentSubSnap)
            `when`(mockTx.get(actRefFallbackOld)).thenReturn(fallbackActSnap)
            `when`(firestore.runTransaction<Any>(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val fn = inv.getArgument<Transaction.Function<Any>>(0)
                try {
                    Tasks.forResult(fn.apply(mockTx))
                } catch (e: Exception) {
                    Tasks.forException(e)
                }
            }

            // Queries for deleteCollectionsForActivity
            val emptySnap = mock(QuerySnapshot::class.java)
            `when`(emptySnap.documents).thenReturn(emptyList())
            val emptyQuery = mock(Query::class.java)
            `when`(emptyQuery.get()).thenReturn(Tasks.forResult(emptySnap))
            `when`(subsCol.whereEqualTo(anyString(), anyString())).thenReturn(emptyQuery)
            `when`(txCol.whereEqualTo(anyString(), anyString())).thenReturn(emptyQuery)
            `when`(actRefOld.get()).thenReturn(Tasks.forResult(oldActSnap))
            `when`(actRefRecent.get()).thenReturn(Tasks.forResult(recentActSnap))

            val repo = FinanceRepositoryImpl(
                dataSource = FinanceFirestoreDataSource(firestore),
                scoutDataSource = ScoutFirestoreDataSource(firestore),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = FakeAuthRepository(Leader(uid = "m1", fullName = "رئيس", isMainLeader = true)),
                firestore = firestore
            )

            // 1. applyManualPayment locked when activityDate > 7 days old
            val payOld = repo.applyManualPayment("act_old_s1", newPaidAmount = 50, expectedPaidAmount = 0)
            assertTrue(payOld.isFailure)
            assertTrue(payOld.exceptionOrNull() is UserFacingException)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, payOld.exceptionOrNull()?.message)

            // 2. applyManualPayment locked via fallback activity startDate when subscription activityDate == 0
            val payFallbackOld = repo.applyManualPayment("act_fallback_old_s1", newPaidAmount = 50, expectedPaidAmount = 0)
            assertTrue(payFallbackOld.isFailure)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, payFallbackOld.exceptionOrNull()?.message)

            // 3. applyManualPayment allowed when activityDate < 7 days old
            val payRecent = repo.applyManualPayment("act_recent_s1", newPaidAmount = 50, expectedPaidAmount = 0)
            assertTrue(payRecent.isSuccess)
            verify(mockTx).update(eq(subRefRecent), anyMap())

            // 4. updateSubscriptionRequiredAmount locked when > 7 days old
            val overrideOld = repo.updateSubscriptionRequiredAmount("act_old_s1", newRequiredAmount = 100)
            assertTrue(overrideOld.isFailure)
            assertTrue(overrideOld.exceptionOrNull() is UserFacingException)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, overrideOld.exceptionOrNull()?.message)

            // 5. deleteCollectionsForActivity locked when > 7 days old, allowed when recent
            val deleteOld = repo.deleteCollectionsForActivity("act_old")
            assertTrue(deleteOld.isFailure)
            assertTrue(deleteOld.exceptionOrNull() is UserFacingException)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, deleteOld.exceptionOrNull()?.message)

            val deleteRecent = repo.deleteCollectionsForActivity("act_recent")
            assertTrue(deleteRecent.isSuccess)
        }

    @Test
    fun `SubscriptionDetailViewModel sets isEditLocked and blocks all financial writes for activity older than 7 days`() =
        runTest(testDispatcher) {
            val now = System.currentTimeMillis()
            val oldDate = now - 8L * 86_400_000L
            val sub = FinanceSubscription(
                id = "act_old_s1",
                scoutId = "s1",
                scoutFullName = "أحمد علي",
                activityId = "act_old",
                activityTitle = "اجتماع قديم",
                activityDate = oldDate,
                attendanceStatus = SubscriptionStatus.PRESENT,
                requiredAmount = 50,
                paidAmount = 0,
                debtAmount = 50
            )
            val oldActivity = Activity(
                id = "act_old",
                title = "اجتماع قديم",
                startDate = oldDate
            )

            val financeRepo = mock(FinanceRepository::class.java)
            `when`(financeRepo.observeSubscriptionsForActivity("act_old")).thenReturn(flowOf(listOf(sub)))
            `when`(financeRepo.observeSettings()).thenReturn(flowOf(FinanceSettings()))

            val activityRepo = object : ActivityRepository {
                var overrideUpdateCalls = 0
                override fun observeActivities(): Flow<List<Activity>> = flowOf(listOf(oldActivity))
                override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flowOf(listOf(oldActivity))
                override suspend fun getActivityById(id: String): Activity? = oldActivity
                override suspend fun addActivity(activity: Activity): Result<String> = Result.success(activity.id)
                override suspend fun updateActivity(activity: Activity): Result<Unit> = Result.success(Unit)
                override suspend fun markAsDone(id: String): Result<Unit> = Result.success(Unit)
                override suspend fun markAsDoneWithReport(id: String, report: String): Result<Unit> = Result.success(Unit)
                override suspend fun updateReport(id: String, report: String): Result<Unit> = Result.success(Unit)
                override suspend fun cancelActivity(id: String): Result<Unit> = Result.success(Unit)
                override suspend fun deleteActivity(id: String): Result<Unit> = Result.success(Unit)
                override suspend fun updateSubscriptionOverride(activityId: String, override: Map<String, Int>?): Result<Unit> {
                    overrideUpdateCalls++
                    return Result.success(Unit)
                }
                override suspend fun recalculateAllAttendanceFlags(): Result<MaintenanceReport> =
                    Result.success(MaintenanceReport(0, 0, 0))
            }

            val authRepo = FakeAuthRepository(Leader(uid = "m1", fullName = "رئيس", isMainLeader = true))
            val vm = SubscriptionDetailViewModel(
                activityId = "act_old",
                repository = financeRepo,
                activityRepository = activityRepo,
                authRepository = authRepo
            )

            val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isEditLocked)

            vm.savePayment(sub, 50)
            advanceUntilIdle()
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, vm.uiState.value.errorMessage)
            verify(financeRepo, never()).applyManualPayment(anyString(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())

            vm.clearMessages()
            vm.onOpenOverrideDialog()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.showOverrideDialog)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, vm.uiState.value.errorMessage)

            vm.clearMessages()
            vm.onSaveOverride()
            advanceUntilIdle()
            assertEquals(0, activityRepo.overrideUpdateCalls)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, vm.uiState.value.errorMessage)

            vm.clearMessages()
            var deletedCallbackCalled = false
            vm.deleteAllCollectionsForActivity { deletedCallbackCalled = true }
            advanceUntilIdle()
            assertFalse(deletedCallbackCalled)
            assertEquals(FinanceRepositoryImpl.MESSAGE_FINANCIAL_EDIT_LOCKED, vm.uiState.value.errorMessage)
            verify(financeRepo, never()).deleteCollectionsForActivity(anyString())

            collectJob.cancel()
        }

    // -------------------------------------------------------------------------
    // Helpers & Fakes
    // -------------------------------------------------------------------------

    private fun mockDocSnapshot(
        id: String,
        fields: Map<String, Any?>,
        reference: DocumentReference
    ): DocumentSnapshot {
        val doc = mock(DocumentSnapshot::class.java)
        `when`(doc.id).thenReturn(id)
        `when`(doc.exists()).thenReturn(true)
        `when`(doc.reference).thenReturn(reference)
        `when`(doc.get(anyString())).thenAnswer { inv -> fields[inv.getArgument<String>(0)] }
        `when`(doc.getString(anyString())).thenAnswer { inv -> fields[inv.getArgument<String>(0)] as? String }
        `when`(doc.getBoolean(anyString())).thenAnswer { inv -> fields[inv.getArgument<String>(0)] as? Boolean }
        `when`(doc.getLong(anyString())).thenAnswer { inv -> (fields[inv.getArgument<String>(0)] as? Number)?.toLong() }
        return doc
    }

    private class FakeAuthRepository(
        private val currentLeader: Leader? = Leader(uid = "l1", fullName = "قائد", unitId = "u1")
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
