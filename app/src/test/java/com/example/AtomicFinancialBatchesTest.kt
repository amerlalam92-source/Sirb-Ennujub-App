package com.example

import com.example.data.attendance.AttendanceRepositoryImpl
import com.example.data.common.WriteFailureReporter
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
import com.example.domain.finance.FinanceMaintenanceReport
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSettings
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceSummary
import com.example.domain.finance.FinanceTransaction
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.finance.OfflineDebtBatchOp
import com.example.domain.finance.OfflineDebtPaymentBatchPlanner
import com.example.domain.finance.OfflineReversalBatchOp
import com.example.domain.finance.OfflineReversalBatchPlanner
import com.example.domain.finance.ScoutDebt
import com.example.domain.finance.SubscriptionPaidDelta
import com.example.domain.finance.SubscriptionStatus
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.presentation.attendance.AttendanceViewModel
import com.example.presentation.attendance.FinishOutcome
import com.example.presentation.reports.PdfExporter
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class AtomicFinancialBatchesTest {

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
    // ITEM 1: Merge-safe new subscription writes (no debtAmount, increment paidAmount)
    // -------------------------------------------------------------------------

    @Test
    fun `buildNewSubscriptionMergeMap uses increment for paidAmount even at zero and omits debtAmount`() {
        val subPaid = FinanceSubscription(
            id = "act1_s1",
            scoutId = "s1",
            scoutFullName = "أحمد",
            activityId = "act1",
            activityTitle = "اجتماع",
            activityDate = 1000L,
            attendanceStatus = SubscriptionStatus.PRESENT,
            requiredAmount = 20,
            paidAmount = 20,
            debtAmount = 0,
            notes = "ملاحظة",
            unitId = "u1",
            recordedAt = 1000L,
            recordedBy = "l1",
            recordedByName = "قائد",
            updatedAt = 2000L
        )
        val paidMap = FinanceFirestoreDataSource.buildNewSubscriptionMergeMap(
            prepared = subPaid,
            incrementFactory = { delta -> "INC:$delta" }
        )
        assertFalse(paidMap.containsKey("debtAmount"))
        assertEquals("INC:20", paidMap["paidAmount"])
        assertEquals(20, paidMap["requiredAmount"])
        assertEquals("act1_s1", paidMap["id"])

        val subZero = subPaid.copy(paidAmount = 0, debtAmount = 20)
        val zeroMap = FinanceFirestoreDataSource.buildNewSubscriptionMergeMap(
            prepared = subZero,
            incrementFactory = { delta -> "INC:$delta" }
        )
        assertFalse(zeroMap.containsKey("debtAmount"))
        assertEquals("INC:0", zeroMap["paidAmount"])
    }

    @Test
    fun `upsertSubscription offline cache miss uses SetOptions merge with FieldValue increment and no debtAmount`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val subsCol = mock(CollectionReference::class.java)
            val scoutsCol = mock(CollectionReference::class.java)
            val logsCol = mock(CollectionReference::class.java)
            val docRef = mock(DocumentReference::class.java)

            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)).thenReturn(scoutsCol)
            `when`(firestore.collection("activity_log")).thenReturn(logsCol)
            `when`(subsCol.document("act1_s1")).thenReturn(docRef)
            `when`(subsCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val emptySnap = mock(QuerySnapshot::class.java)
                `when`(emptySnap.documents).thenReturn(emptyList())
                listener.onEvent(emptySnap, null)
                ListenerRegistration {}
            }
            `when`(docRef.set(anyMap<String, Any?>(), any(SetOptions::class.java)))
                .thenReturn(Tasks.forResult(null))

            val repo = FinanceRepositoryImpl(
                dataSource = FinanceFirestoreDataSource(firestore),
                scoutDataSource = ScoutFirestoreDataSource(firestore),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = FakeAuthRepository(),
                firestore = firestore
            )

            val sub = FinanceSubscription(
                id = "act1_s1",
                scoutId = "s1",
                scoutFullName = "أحمد",
                activityId = "act1",
                activityTitle = "اجتماع 1",
                activityDate = 1000L,
                attendanceStatus = SubscriptionStatus.PRESENT,
                requiredAmount = 20,
                paidAmount = 20,
                debtAmount = 0
            )
            val res = repo.upsertSubscription(sub = sub, awaitServer = false)
            assertTrue(res.isSuccess)

            @Suppress("UNCHECKED_CAST")
            val mapCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
            verify(docRef).set(mapCaptor.capture(), org.mockito.ArgumentMatchers.eq(SetOptions.merge()))
            val written = mapCaptor.value
            assertFalse(written.containsKey("debtAmount"))
            assertTrue(written["paidAmount"] is FieldValue)
            assertEquals("present", written["attendanceStatus"])
        }

    // -------------------------------------------------------------------------
    // ITEM 2 & 3: Atomic Reversal & Advance Planners + Repository Batches
    // -------------------------------------------------------------------------

    @Test
    fun `OfflineReversalBatchPlanner keeps isRolledBack and credit op in batch 1 and chunks over 500 writes`() {
        val deltas = (1..600).map { i ->
            SubscriptionPaidDelta(
                docId = "sub_$i",
                paidDelta = -20,
                updatedAt = 5000L,
                recordedAt = null,
                unitId = null,
                recordedBy = null,
                recordedByName = null
            )
        }
        val batches = OfflineReversalBatchPlanner.planBatches(
            transactionId = "tx_debt_1",
            updatedAt = 5000L,
            subscriptionDeltas = deltas,
            scoutId = "s1",
            creditDelta = 0
        )
        assertEquals(2, batches.size)
        assertEquals(500, batches[0].size)
        assertEquals(101, batches[1].size)
        assertTrue(
            batches[0].any {
                it is OfflineReversalBatchOp.TransactionMarkRolledBackUpdate && it.transactionId == "tx_debt_1"
            }
        )
        assertTrue(batches[1].all { it is OfflineReversalBatchOp.SubscriptionIncrement })

        // Empty deltas still produces 1 batch marking isRolledBack = true
        val emptyDebtBatches = OfflineReversalBatchPlanner.planBatches(
            transactionId = "tx_debt_empty",
            updatedAt = 5000L
        )
        assertEquals(1, emptyDebtBatches.size)
        assertEquals(
            listOf(OfflineReversalBatchOp.TransactionMarkRolledBackUpdate("tx_debt_empty", 5000L)),
            emptyDebtBatches.single()
        )

        // Advance reversal caps credit deduction at cached balance
        assertEquals(-30, OfflineReversalBatchPlanner.computeAdvanceReversalCreditDelta(50, 30))
        assertEquals(-20, OfflineReversalBatchPlanner.computeAdvanceReversalCreditDelta(20, 40))
        assertEquals(0, OfflineReversalBatchPlanner.computeAdvanceReversalCreditDelta(50, 0))

        val advZeroBatches = OfflineReversalBatchPlanner.planBatches(
            transactionId = "tx_adv_0",
            updatedAt = 5000L,
            scoutId = "s1",
            creditDelta = OfflineReversalBatchPlanner.computeAdvanceReversalCreditDelta(50, 0)
        )
        assertEquals(1, advZeroBatches.size)
        assertEquals(
            listOf(OfflineReversalBatchOp.TransactionMarkRolledBackUpdate("tx_adv_0", 5000L)),
            advZeroBatches.single()
        )

        val advBatches = OfflineReversalBatchPlanner.planBatches(
            transactionId = "tx_adv_30",
            updatedAt = 5000L,
            scoutId = "s1",
            creditDelta = -30
        )
        assertEquals(1, advBatches.size)
        assertEquals(2, advBatches.single().size)
        assertTrue(advBatches.single().any { it is OfflineReversalBatchOp.ScoutCreditIncrement && it.delta == -30 })
        assertTrue(advBatches.single().any { it is OfflineReversalBatchOp.TransactionMarkRolledBackUpdate })
    }

    @Test
    fun `OfflineDebtPaymentBatchPlanner keeps both audit txs and creditDelta in batch 1 within 500-write limit`() {
        val deltas = (1..520).map { i ->
            SubscriptionPaidDelta("sub_$i", 20, 1000L, null, null, null, null)
        }
        val debtTx = FinanceTransaction(id = "act2_s1_debt_payment", type = FinanceTransactionType.DEBT_PAYMENT, amount = 40)
        val advTx = FinanceTransaction(id = "act2_s1_advance_payment", type = FinanceTransactionType.ADVANCE_PAYMENT, amount = 10)

        val batches = OfflineDebtPaymentBatchPlanner.planBatches(
            subscriptionDeltas = deltas,
            auditTransactions = listOf(debtTx, advTx),
            scoutId = "s1",
            creditDelta = 10
        )
        assertEquals(2, batches.size)
        assertEquals(500, batches[0].size)
        assertEquals(23, batches[1].size)
        assertEquals(2, batches[0].count { it is OfflineDebtBatchOp.AuditTransactionSet })
        assertEquals(1, batches[0].count { it is OfflineDebtBatchOp.ScoutCreditIncrement && it.delta == 10 })
    }

    @Test
    fun `FinanceRepositoryImpl reversePaymentTransactionAtomically and applyAdvancePaymentAtomically commit single WriteBatch`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val subsCol = mock(CollectionReference::class.java)
            val txCol = mock(CollectionReference::class.java)
            val scoutsCol = mock(CollectionReference::class.java)
            val logsCol = mock(CollectionReference::class.java)
            val subDocRef = mock(DocumentReference::class.java)
            val txDocRef = mock(DocumentReference::class.java)
            val advTxDocRef = mock(DocumentReference::class.java)
            val scoutDocRef = mock(DocumentReference::class.java)

            val subSnap = mockDocSnapshot(
                id = "act0_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "act0",
                    "activityTitle" to "اجتماع قديم",
                    "activityDate" to 500L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 50L,
                    "paidAmount" to 40L,
                    "debtAmount" to 10L
                ),
                reference = subDocRef
            )
            val scoutSnap = mockDocSnapshot(
                id = "s1",
                fields = mapOf("name" to "أحمد", "surname" to "علي", "creditBalance" to 25L, "isActive" to true),
                reference = scoutDocRef
            )

            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)).thenReturn(scoutsCol)
            `when`(firestore.collection("activity_log")).thenReturn(logsCol)
            `when`(subsCol.document("act0_s1")).thenReturn(subDocRef)
            `when`(txCol.document("tx_debt")).thenReturn(txDocRef)
            `when`(txCol.document("tx_adv")).thenReturn(advTxDocRef)
            `when`(scoutsCol.document("s1")).thenReturn(scoutDocRef)

            `when`(subsCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(subSnap))
                listener.onEvent(qSnap, null)
                ListenerRegistration {}
            }
            `when`(scoutsCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(scoutSnap))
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
            val act0Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("act0") }
            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(act0Doc))
                listener.onEvent(qSnap, null)
                ListenerRegistration {}
            }

            val debtBatch = mock(WriteBatch::class.java)
            val advBatch = mock(WriteBatch::class.java)
            val applyAdvBatch = mock(WriteBatch::class.java)
            listOf(debtBatch, advBatch, applyAdvBatch).forEach { b ->
                `when`(b.set(any(DocumentReference::class.java), any())).thenReturn(b)
                `when`(b.update(any(DocumentReference::class.java), anyMap<String, Any?>())).thenReturn(b)
            }
            `when`(firestore.batch()).thenReturn(debtBatch, advBatch, applyAdvBatch)
            `when`(debtBatch.commit()).thenReturn(Tasks.forResult(null))
            `when`(advBatch.commit()).thenReturn(Tasks.forResult(null))
            `when`(applyAdvBatch.commit()).thenReturn(Tasks.forResult(null))

            val repo = FinanceRepositoryImpl(
                dataSource = FinanceFirestoreDataSource(firestore),
                scoutDataSource = ScoutFirestoreDataSource(firestore),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = FakeAuthRepository(),
                firestore = firestore
            )

            // 1. Atomic DEBT_PAYMENT reversal updates subscription increment + isRolledBack in one WriteBatch
            val debtTx = FinanceTransaction(
                id = "tx_debt",
                type = FinanceTransactionType.DEBT_PAYMENT,
                amount = 40,
                scoutId = "s1",
                relatedActivityId = "act1",
                isRolledBack = false
            )
            assertTrue(repo.reversePaymentTransactionAtomically(debtTx, excludeActivityId = "act1").isSuccess)
            verify(debtBatch).update(org.mockito.ArgumentMatchers.eq(subDocRef), anyMap<String, Any?>())
            verify(debtBatch).update(
                org.mockito.ArgumentMatchers.eq(txDocRef),
                org.mockito.ArgumentMatchers.argThat<Map<String, Any?>> { it["isRolledBack"] == true }
            )
            verify(debtBatch).commit()

            // 2. Atomic ADVANCE_PAYMENT reversal caps credit deduction at cached 25 and marks isRolledBack in one WriteBatch
            val advTx = FinanceTransaction(
                id = "tx_adv",
                type = FinanceTransactionType.ADVANCE_PAYMENT,
                amount = 60,
                scoutId = "s1",
                relatedActivityId = "act1",
                isRolledBack = false
            )
            assertTrue(repo.reversePaymentTransactionAtomically(advTx, excludeActivityId = "act1").isSuccess)
            verify(advBatch).update(
                org.mockito.ArgumentMatchers.eq(scoutDocRef),
                org.mockito.ArgumentMatchers.argThat<Map<String, Any?>> { it["creditBalance"] is FieldValue }
            )
            verify(advBatch).update(
                org.mockito.ArgumentMatchers.eq(advTxDocRef),
                org.mockito.ArgumentMatchers.argThat<Map<String, Any?>> { it["isRolledBack"] == true }
            )
            verify(advBatch).commit()

            // 3. Already rolled-back transaction is a no-op
            assertTrue(repo.reversePaymentTransactionAtomically(advTx.copy(isRolledBack = true)).isSuccess)
            verify(firestore, times(2)).batch()

            // 4. applyAdvancePaymentAtomically writes tx set + credit increment in one WriteBatch
            val applyAdvRes = repo.applyAdvancePaymentAtomically(
                scoutId = "s1",
                amount = 30,
                transaction = advTx.copy(amount = 30)
            )
            assertTrue(
                applyAdvRes.exceptionOrNull()?.stackTraceToString() ?: "failed",
                applyAdvRes.isSuccess
            )
            verify(applyAdvBatch).set(org.mockito.ArgumentMatchers.eq(advTxDocRef), anyMap<String, Any?>())
            verify(applyAdvBatch).update(org.mockito.ArgumentMatchers.eq(scoutDocRef), anyMap<String, Any?>())
            verify(applyAdvBatch).commit()
        }

    @Test
    fun `FinanceRepositoryImpl payScoutDebts offline writes subscription increment both audit txs and creditDelta in one WriteBatch`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val subsCol = mock(CollectionReference::class.java)
            val txCol = mock(CollectionReference::class.java)
            val scoutsCol = mock(CollectionReference::class.java)
            val logsCol = mock(CollectionReference::class.java)
            val subDocRef = mock(DocumentReference::class.java)
            val debtTxDocRef = mock(DocumentReference::class.java)
            val advTxDocRef = mock(DocumentReference::class.java)
            val scoutDocRef = mock(DocumentReference::class.java)

            val unpaidSubSnap = mockDocSnapshot(
                id = "act0_s1",
                fields = mapOf(
                    "scoutId" to "s1",
                    "scoutFullName" to "أحمد",
                    "activityId" to "act0",
                    "activityTitle" to "اجتماع قديم",
                    "activityDate" to 500L,
                    "attendanceStatus" to "present",
                    "requiredAmount" to 50L,
                    "paidAmount" to 10L,
                    "debtAmount" to 40L
                ),
                reference = subDocRef
            )
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)).thenReturn(scoutsCol)
            `when`(firestore.collection("activity_log")).thenReturn(logsCol)
            `when`(subsCol.document("act0_s1")).thenReturn(subDocRef)
            `when`(txCol.document("act1_s1_debt_payment")).thenReturn(debtTxDocRef)
            `when`(txCol.document("act1_s1_advance_payment")).thenReturn(advTxDocRef)
            `when`(scoutsCol.document("s1")).thenReturn(scoutDocRef)

            `when`(subsCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(unpaidSubSnap))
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
            val act0Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("act0") }
            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val qSnap = mock(QuerySnapshot::class.java)
                `when`(qSnap.documents).thenReturn(listOf(act0Doc))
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
                id = "act1_s1_debt_payment",
                type = FinanceTransactionType.DEBT_PAYMENT,
                amount = 40,
                scoutId = "s1",
                relatedActivityId = "act1"
            )
            val advTx = FinanceTransaction(
                id = "act1_s1_advance_payment",
                type = FinanceTransactionType.ADVANCE_PAYMENT,
                amount = 10,
                scoutId = "s1",
                relatedActivityId = "act1"
            )

            val res = repo.payScoutDebts(
                scoutId = "s1",
                amountToPay = 40,
                awaitServer = false,
                auditTransaction = debtTx,
                creditDelta = 10,
                auditTransactions = listOf(debtTx, advTx)
            )
            assertTrue(res.exceptionOrNull()?.stackTraceToString() ?: "failed", res.isSuccess)
            verify(firestore, times(1)).batch()
            verify(batch).update(org.mockito.ArgumentMatchers.eq(subDocRef), anyMap<String, Any?>())
            verify(batch).set(org.mockito.ArgumentMatchers.eq(debtTxDocRef), anyMap<String, Any?>())
            verify(batch).set(org.mockito.ArgumentMatchers.eq(advTxDocRef), anyMap<String, Any?>())
            verify(batch).update(org.mockito.ArgumentMatchers.eq(scoutDocRef), anyMap<String, Any?>())
            verify(batch).commit()
        }

    @Test
    fun `AttendanceViewModel reversal and advance payment markers respect transient UNAVAILABLE vs non-transient PERMISSION_DENIED`() =
        runTest(testDispatcher) {
            val activity = Activity(
                id = "act1",
                title = "اجتماع تدريبي 1",
                startDate = 2000L,
                type = ActivityType.TRAINING_MEETING.key,
                collectSubscriptions = true
            )
            val scout = Scout(id = "s1", name = "أحمد", surname = "علي", status = Scout.STATUS_ACTIVE)
            val existingTodaySub = FinanceSubscription(
                id = "act1_s1",
                scoutId = "s1",
                scoutFullName = "أحمد علي",
                activityId = "act1",
                activityTitle = "اجتماع تدريبي 1",
                activityDate = 2000L,
                attendanceStatus = SubscriptionStatus.PRESENT,
                requiredAmount = 20,
                paidAmount = 20,
                debtAmount = 0
            )
            val oldDebtTx = FinanceTransaction(
                id = "act1_s1_debt_payment",
                type = FinanceTransactionType.DEBT_PAYMENT,
                amount = 30,
                scoutId = "s1",
                relatedActivityId = "act1",
                isRolledBack = false
            )

            // Part A: Editing existing paid scout triggers reversePaymentTransactionAtomically (NOT rollbackScoutDebts/updateTransaction)
            // and PERMISSION_DENIED clears rollback marker while UNAVAILABLE keeps it.
            val revRepoDenied = BatchQTrackingFinanceRepository(
                subs = listOf(existingTodaySub),
                txs = listOf(oldDebtTx),
                requiredAmount = 20
            ).apply { deferServerCallbacks = true }
            val existingAtt = listOf(
                Attendance(
                    activityId = "act1",
                    scoutId = scout.id,
                    scoutFullName = scout.fullName,
                    status = AttendanceStatus.PRESENT.key
                )
            )
            val vmDenied = createAttendanceVmWithHandles(
                activities = listOf(activity),
                scouts = listOf(scout),
                financeRepo = revRepoDenied,
                existingAttendance = existingAtt
            ).vm
            vmDenied.initAttendanceEntry("act1")
            advanceUntilIdle()
            vmDenied.onTotalPaidChanged("10")
            runCurrent()

            assertEquals(1, revRepoDenied.reverseAtomicallyCalls.get())
            assertEquals(0, revRepoDenied.rollbackCalls.get())
            assertEquals(0, revRepoDenied.updateTxCalls.get())

            // Reject reversal with PERMISSION_DENIED -> marker cleared -> retry re-dispatches reversal
            revRepoDenied.pendingReverseCallbacks.forEach {
                it(Result.failure(FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)))
            }
            advanceUntilIdle()
            assertTrue(vmDenied.entryUiState.value.failedSaveCount > 0)

            revRepoDenied.deferServerCallbacks = false
            vmDenied.retryFailedSaves()
            advanceUntilIdle()
            assertEquals(2, revRepoDenied.reverseAtomicallyCalls.get())
            assertEquals(0, vmDenied.entryUiState.value.failedSaveCount)

            // Part B: UNAVAILABLE on applyAdvancePaymentAtomically preserves marker -> finish returns PENDING_SYNC, never re-dispatched
            val advUnavailableRepo = BatchQTrackingFinanceRepository(
                subs = emptyList(),
                txs = emptyList(),
                requiredAmount = 20
            ).apply { deferServerCallbacks = true }
            val vmAdvHandle = createAttendanceVmWithHandles(
                activities = listOf(activity),
                scouts = listOf(scout),
                financeRepo = advUnavailableRepo
            )
            val vmAdv = vmAdvHandle.vm
            vmAdv.initAttendanceEntry("act1")
            advanceUntilIdle()
            vmAdv.onSelectStatus(AttendanceStatus.PRESENT)
            runCurrent()
            vmAdv.onTotalPaidChanged("50")
            runCurrent()

            assertEquals(1, advUnavailableRepo.applyAdvanceCalls.get())
            assertEquals(0, advUnavailableRepo.upsertTxCalls.get())
            assertEquals(0, vmAdvHandle.addCreditCalls.get())

            advUnavailableRepo.pendingSubCallbacks.forEach { it(Result.success(Unit)) }
            advUnavailableRepo.pendingApplyAdvanceCallbacks.forEach {
                it(Result.failure(FirebaseFirestoreException("unavailable", Code.UNAVAILABLE)))
            }
            advanceUntilIdle()

            var outcome: FinishOutcome? = null
            vmAdv.onFinishClicked(definitelyOffline = false) { outcome = it }
            advanceUntilIdle()
            assertEquals(FinishOutcome.PENDING_SYNC, outcome)
            assertEquals(1, advUnavailableRepo.applyAdvanceCalls.get())
        }

    // -------------------------------------------------------------------------
    // ITEM 4: AttendanceStatus strict parsing & PdfExporter counting
    // -------------------------------------------------------------------------

    @Test
    fun `AttendanceStatus fromKeyOrNull and fromKeyOrLabelOrNull avoid substring bugs while preserving fromKey`() {
        // Legacy fromKey behavior unchanged
        assertEquals(AttendanceStatus.PRESENT, AttendanceStatus.fromKey("unknown"))
        assertEquals(AttendanceStatus.PRESENT, AttendanceStatus.fromKey(""))

        // Strict key-only parser
        assertEquals(AttendanceStatus.PRESENT, AttendanceStatus.fromKeyOrNull("present"))
        assertEquals(AttendanceStatus.VERY_LATE, AttendanceStatus.fromKeyOrNull("  VERY_LATE "))
        assertEquals(AttendanceStatus.ABSENT_UNEXCUSED, AttendanceStatus.fromKeyOrNull("absent_unexcused"))
        assertNull(AttendanceStatus.fromKeyOrNull(null))
        assertNull(AttendanceStatus.fromKeyOrNull(""))
        assertNull(AttendanceStatus.fromKeyOrNull("   "))
        assertNull(AttendanceStatus.fromKeyOrNull("unknown"))
        assertNull(AttendanceStatus.fromKeyOrNull("غائب بدون عذر"))

        // Key-or-Arabic-label exact parser
        for (status in AttendanceStatus.entries) {
            assertEquals(status, AttendanceStatus.fromKeyOrLabelOrNull(status.key))
            assertEquals(status, AttendanceStatus.fromKeyOrLabelOrNull(" ${status.arabicLabel} "))
        }
        assertNull(AttendanceStatus.fromKeyOrLabelOrNull(null))
        assertNull(AttendanceStatus.fromKeyOrLabelOrNull(""))
        assertNull(AttendanceStatus.fromKeyOrLabelOrNull("غير حاضر"))
        assertNull(AttendanceStatus.fromKeyOrLabelOrNull("excused_only"))

        // PdfExporter helpers handle all 5 statuses cleanly without substring matching
        assertEquals("حاضر", PdfExporter.generalAttendanceCellLabel("present"))
        assertEquals("متأخر", PdfExporter.generalAttendanceCellLabel("late"))
        assertEquals("متأخر جداً", PdfExporter.generalAttendanceCellLabel("very_late"))
        assertEquals("غائب بعذر", PdfExporter.generalAttendanceCellLabel("absent_excused"))
        assertEquals("غائب بدون عذر", PdfExporter.generalAttendanceCellLabel("absent_unexcused"))
        assertEquals("—", PdfExporter.generalAttendanceCellLabel("unrecognized"))
        assertEquals("—", PdfExporter.generalAttendanceCellLabel(null))

        val attendedCount = PdfExporter.countAttendedActivitiesForReport(
            activityIds = listOf("a1", "a2", "a3", "a4", "a5", "a6", "a7"),
            scoutAttendanceByActivity = mapOf(
                "a1" to "present",
                "a2" to "متأخر",
                "a3" to "very_late",
                "a4" to "absent_excused",
                "a5" to "absent_unexcused",
                "a6" to "غير حاضر"
                // a7 missing
            )
        )
        assertEquals(3, attendedCount)
    }

    // -------------------------------------------------------------------------
    // ITEM 5: Scout statistics all-time training-meeting aggregation verification
    // -------------------------------------------------------------------------

    @Test
    fun `aggregateScoutStatistics aggregates all-time training meetings across seasons and excludes non-training activities`() {
        val activities = listOf(
            Activity(id = "tm1", title = "اجتماع موسم سابق", startDate = 100L, type = ActivityType.TRAINING_MEETING.key),
            Activity(id = "tm2", title = "اجتماع 2", startDate = 200L, type = ActivityType.TRAINING_MEETING.key),
            Activity(id = "tm3", title = "اجتماع 3", startDate = 300L, type = ActivityType.TRAINING_MEETING.key),
            Activity(id = "tm4", title = "اجتماع 4", startDate = 400L, type = ActivityType.TRAINING_MEETING.key),
            Activity(id = "tm5", title = "اجتماع 5", startDate = 500L, type = ActivityType.TRAINING_MEETING.key),
            Activity(id = "trip1", title = "رحلة", startDate = 600L, type = ActivityType.TOURIST_TRIP.key)
        )
        val records = listOf(
            Attendance(activityId = "tm1", scoutId = "s1", status = "present", activityDate = 100L),
            Attendance(activityId = "tm2", scoutId = "s1", status = "late", activityDate = 200L),
            Attendance(activityId = "tm3", scoutId = "s1", status = "very_late", activityDate = 300L),
            Attendance(activityId = "tm4", scoutId = "s1", status = "absent_excused", activityDate = 400L),
            Attendance(activityId = "tm5", scoutId = "s1", status = "absent_unexcused", activityDate = 500L),
            Attendance(activityId = "trip1", scoutId = "s1", status = "present", activityDate = 600L),
            Attendance(activityId = "tm1", scoutId = "s1", status = "weird_unknown", activityDate = 100L)
        )
        val settings = AttendancePointsSettings(
            basePoints = 10,
            earlyBonus = 2,
            lateDeduction = 3,
            veryLateDeduction = 8,
            excusedDeduction = 6,
            unexcusedDeduction = 10
        )

        val stats = AttendanceRepositoryImpl.aggregateScoutStatistics(records, activities, settings)
        assertEquals(5, stats.totalActivities)
        assertEquals(1, stats.presentCount)
        assertEquals(1, stats.lateCount)
        assertEquals(1, stats.veryLateCount)
        assertEquals(1, stats.absentExcusedCount)
        assertEquals(1, stats.absentUnexcusedCount)
        assertEquals(60.0, stats.attendancePercentage, 0.001)
        assertEquals(25, stats.totalPoints)
        assertEquals(listOf("tm5", "tm4"), stats.missedActivities.map { it.activityId })
    }

    // -------------------------------------------------------------------------
    // Helpers & Fakes
    // -------------------------------------------------------------------------

    private class CreatedVmHandle(
        val vm: AttendanceViewModel,
        val addCreditCalls: AtomicInteger
    )

    private fun createAttendanceVmWithHandles(
        activities: List<Activity>,
        scouts: List<Scout>,
        financeRepo: BatchQTrackingFinanceRepository,
        existingAttendance: List<Attendance> = emptyList()
    ): CreatedVmHandle {
        val addCreditCounter = AtomicInteger(0)
        val attendanceRepo = object : AttendanceRepository {
            override fun getAttendanceForActivity(activityId: String): Flow<List<Attendance>> =
                flowOf(existingAttendance)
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
        val activityRepo = object : ActivityRepository {
            private val flow = MutableStateFlow(activities)
            override fun observeActivities(): Flow<List<Activity>> = flow
            override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flow
            override suspend fun getActivityById(id: String): Activity? = flow.value.find { it.id == id }
            override suspend fun addActivity(activity: Activity): Result<String> = Result.success(activity.id)
            override suspend fun updateActivity(activity: Activity): Result<Unit> = Result.success(Unit)
            override suspend fun markAsDone(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun markAsDoneWithReport(id: String, report: String): Result<Unit> = Result.success(Unit)
            override suspend fun updateReport(id: String, report: String): Result<Unit> = Result.success(Unit)
            override suspend fun cancelActivity(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun deleteActivity(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun updateSubscriptionOverride(activityId: String, override: Map<String, Int>?): Result<Unit> = Result.success(Unit)
            override suspend fun recalculateAllAttendanceFlags(): Result<MaintenanceReport> = Result.success(MaintenanceReport(0, 0, 0))
        }
        val scoutRepo = object : ScoutRepository {
            private val flow = MutableStateFlow(scouts)
            override fun observeScouts(): Flow<List<Scout>> = flow
            override suspend fun getScoutById(id: String): Scout? = flow.value.find { it.id == id }
            override suspend fun addScout(scout: Scout): Result<String> = Result.success(scout.id)
            override suspend fun updateScout(scout: Scout): Result<Unit> = Result.success(Unit)
            override suspend fun archiveScout(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun deleteScout(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun findDuplicateScout(name: String, surname: String, guardianName: String, excludeScoutId: String?): Scout? = null
            override suspend fun addCreditToScout(
                scoutId: String,
                amount: Int,
                awaitServer: Boolean,
                onAsyncFailure: ((Throwable) -> Unit)?,
                onServerResult: ((Result<Unit>) -> Unit)?
            ): Result<Unit> {
                addCreditCounter.incrementAndGet()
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
        val vm = AttendanceViewModel(
            activityRepository = activityRepo,
            scoutRepository = scoutRepo,
            attendanceRepository = attendanceRepo,
            getAttendanceForActivityUseCase = GetAttendanceForActivityUseCase(attendanceRepo),
            saveAttendanceBatchUseCase = SaveAttendanceBatchUseCase(attendanceRepo),
            observePointsSettingsUseCase = ObservePointsSettingsUseCase(attendanceRepo),
            financeRepository = financeRepo,
            settingsRepository = null,
            writeFailureReporter = WriteFailureReporter()
        )
        return CreatedVmHandle(vm, addCreditCounter)
    }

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
        return doc
    }

    private class FakeAuthRepository(
        private val currentLeader: Leader? = Leader(uid = "l1", fullName = "قائد", unitId = "u1")
    ) : AuthRepository {
        override val currentUser: FirebaseUser? = null
        override val isEmailVerified: Boolean = false
        override fun observeAuthState(): Flow<FirebaseUser?> = flowOf(null)
        override suspend fun login(email: String, password: String): Result<FirebaseUser> = Result.failure(UnsupportedOperationException())
        override suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> = Result.failure(UnsupportedOperationException())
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

    private class BatchQTrackingFinanceRepository(
        subs: List<FinanceSubscription>,
        txs: List<FinanceTransaction>,
        private val requiredAmount: Int
    ) : FinanceRepository {
        private val subsFlow = MutableStateFlow(subs)
        private val txFlow = MutableStateFlow(txs)
        var deferServerCallbacks = false
        val reverseAtomicallyCalls = AtomicInteger(0)
        val applyAdvanceCalls = AtomicInteger(0)
        val rollbackCalls = AtomicInteger(0)
        val updateTxCalls = AtomicInteger(0)
        val upsertTxCalls = AtomicInteger(0)
        val pendingReverseCallbacks = CopyOnWriteArrayList<(Result<Unit>) -> Unit>()
        val pendingApplyAdvanceCallbacks = CopyOnWriteArrayList<(Result<Unit>) -> Unit>()
        val pendingSubCallbacks = CopyOnWriteArrayList<(Result<Unit>) -> Unit>()

        override fun observeAllTransactions(): Flow<List<FinanceTransaction>> = txFlow
        override fun observeTransactionsBetween(from: Long, to: Long): Flow<List<FinanceTransaction>> = txFlow
        override fun observeTransactionsByType(type: FinanceTransactionType): Flow<List<FinanceTransaction>> = txFlow
        override suspend fun addTransaction(tx: FinanceTransaction): Result<String> = Result.success(tx.id)
        override suspend fun updateTransaction(
            tx: FinanceTransaction,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            updateTxCalls.incrementAndGet()
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun upsertTransaction(
            transaction: FinanceTransaction,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            upsertTxCalls.incrementAndGet()
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun deleteTransaction(id: String): Result<Unit> = Result.success(Unit)
        override fun observeSubscriptionsForActivity(activityId: String): Flow<List<FinanceSubscription>> =
            MutableStateFlow(subsFlow.value.filter { it.activityId == activityId })
        override fun observeSubscriptionsForScout(scoutId: String): Flow<List<FinanceSubscription>> =
            MutableStateFlow(subsFlow.value.filter { it.scoutId == scoutId })
        override fun observeAllSubscriptions(): Flow<List<FinanceSubscription>> = subsFlow
        override suspend fun upsertSubscription(
            sub: FinanceSubscription,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            if (deferServerCallbacks) {
                onServerResult?.let { pendingSubCallbacks.add(it) }
            } else {
                onServerResult?.invoke(Result.success(Unit))
            }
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
        ): Result<Unit> {
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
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
        ): Result<Unit> {
            rollbackCalls.incrementAndGet()
            onServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        override suspend fun reversePaymentTransactionAtomically(
            transaction: FinanceTransaction,
            excludeActivityId: String?,
            awaitServer: Boolean,
            onAsyncFailure: ((Throwable) -> Unit)?,
            onServerResult: ((Result<Unit>) -> Unit)?
        ): Result<Unit> {
            reverseAtomicallyCalls.incrementAndGet()
            if (deferServerCallbacks) {
                onServerResult?.let { pendingReverseCallbacks.add(it) }
            } else {
                onServerResult?.invoke(Result.success(Unit))
            }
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
            applyAdvanceCalls.incrementAndGet()
            if (deferServerCallbacks) {
                onServerResult?.let { pendingApplyAdvanceCallbacks.add(it) }
            } else {
                onServerResult?.invoke(Result.success(Unit))
            }
            return Result.success(Unit)
        }
        override suspend fun updateSubscriptionDebtManually(subscriptionId: String, newDebtAmount: Int): Result<Unit> = Result.success(Unit)
        override suspend fun applyManualPayment(subscriptionId: String, newPaidAmount: Int, expectedPaidAmount: Int): Result<Unit> = Result.success(Unit)
        override suspend fun updateSubscriptionRequiredAmount(subscriptionId: String, newRequiredAmount: Int, requiredByStatus: Map<String, Int>?): Result<Unit> = Result.success(Unit)
        override fun observeSettings(): Flow<FinanceSettings> = flowOf(
            FinanceSettings(
                presentAmount = requiredAmount,
                lateAmount = requiredAmount,
                veryLateAmount = requiredAmount,
                absentExcusedAmount = requiredAmount,
                absentUnexcusedAmount = requiredAmount
            )
        )
        override suspend fun updateSettings(settings: FinanceSettings): Result<Unit> = Result.success(Unit)
        override fun observeSummary(): Flow<FinanceSummary> = flowOf(FinanceSummary())
        override fun observeScoutDebts(): Flow<List<ScoutDebt>> = flowOf(emptyList())
        override fun observeTotalOutstandingDebt(): Flow<Int> = flowOf(0)
        override suspend fun cleanupOrphanedRecords(): Result<Int> = Result.success(0)
        override suspend fun deleteCollectionsForActivity(activityId: String): Result<Unit> = Result.success(Unit)
        override suspend fun reconcileFinancialBalances(): Result<FinanceMaintenanceReport> =
            Result.success(FinanceMaintenanceReport(0, 0, 0, 0, 0, emptyList()))
    }
}
