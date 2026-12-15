package com.example

import com.example.data.activity.ActivityFirestoreDataSource
import com.example.data.activity.ActivityRepositoryImpl
import com.example.data.attendance.AttendanceFirestoreDataSource
import com.example.data.finance.DebtPaymentRollbackExecutor
import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.activity.Activity
import com.example.domain.activity.DeleteActivityOptions
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.FinanceTransaction
import com.example.domain.finance.FinanceTransactionType
import com.example.domain.scout.ScoutRepository
import com.example.support.InMemoryDebtRollbackStore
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
import com.google.firebase.firestore.WriteBatch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityDeletionAtomicRollbackTest {

    private val nowMillis = 1_760_000_000_000L

    private data class CapturedLog(
        val action: String,
        val targetType: String,
        val targetId: String,
        val targetName: String,
        val meta: Map<String, Any?>?
    )

    private fun captureLogs(logDs: ActivityLogDataSource): MutableList<CapturedLog> {
        val captured = mutableListOf<CapturedLog>()
        doAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            captured += CapturedLog(
                action = inv.getArgument(2),
                targetType = inv.getArgument(3),
                targetId = inv.getArgument(4),
                targetName = inv.getArgument(5),
                meta = inv.getArgument<Map<String, Any?>?>(7)
            )
            null
        }.`when`(logDs).logActivity(
            userId = anyString(),
            userName = anyString(),
            action = anyString(),
            targetType = anyString(),
            targetId = anyString(),
            targetName = anyString(),
            details = nullable(String::class.java),
            meta = nullable(Map::class.java) as Map<String, Any?>?,
            unitId = nullable(String::class.java)
        )
        return captured
    }

    @Test
    fun `deleteActivity blocks 7-day locked activity even when allowLegacyOverride is true`() = runTest {
        val oldActivity = Activity(
            id = "act_locked",
            title = "نشاط مقفل",
            startDate = nowMillis - 8L * 86_400_000L,
            createdAt = Activity.LEGACY_CUTOFF_TIMESTAMP - 10_000L // legacy activity too
        )
        val txDoc = mockDocSnapshot(
            id = "tx_legacy",
            fields = mapOf(
                "type" to FinanceTransactionType.DEBT_PAYMENT.key,
                "scoutId" to "s1",
                "amount" to 25L,
                "isRolledBack" to false
            )
        )
        val firestore = mockDeletionFirestore(activityId = "act_locked", relTxs = listOf(txDoc))
        val dataSource = mock(ActivityFirestoreDataSource::class.java)
        `when`(dataSource.getActivityById("act_locked")).thenReturn(oldActivity)
        var verifyClockCalls = 0
        val authRepo = TestAuthRepo(
            leader = Leader(uid = "m1", fullName = "رئيس", isMainLeader = true, unitId = "u1"),
            onVerifyClock = { verifyClockCalls++; Result.success(Unit) }
        )
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(InMemoryDebtRollbackStore.debtTx("tx_legacy", "s1", 25))
        )
        val repo = ActivityRepositoryImpl(
            dataSource = dataSource,
            attendanceFirestoreDataSource = mock(AttendanceFirestoreDataSource::class.java),
            activityLogDataSource = mock(ActivityLogDataSource::class.java),
            authRepository = authRepo,
            financeRepository = mock(FinanceRepository::class.java),
            scoutRepository = mock(ScoutRepository::class.java),
            firestore = firestore,
            clock = { nowMillis },
            debtRollbackExecutor = DebtPaymentRollbackExecutor(store, { nowMillis })
        )

        val result = repo.deleteActivity("act_locked", DeleteActivityOptions(allowLegacyOverride = true))

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UserFacingException)
        assertEquals(1, verifyClockCalls) // verifyDeviceClock checked, then 7-day lock rejected
        assertEquals(0, store.transactionAttempts) // executor never invoked
        verify(dataSource, never()).deleteActivity(anyString())
    }

    @Test
    fun `deleteActivity fails closed when verifyDeviceClock fails on financial activity`() = runTest {
        val oldActivity = Activity(
            id = "act_clock_fail",
            title = "نشاط",
            startDate = nowMillis - 2L * 86_400_000L,
            createdAt = Activity.LEGACY_CUTOFF_TIMESTAMP + 1_000L
        )
        val txDoc = mockDocSnapshot(
            id = "tx_1",
            fields = mapOf(
                "type" to FinanceTransactionType.DEBT_PAYMENT.key,
                "scoutId" to "s1",
                "amount" to 20L,
                "isRolledBack" to false,
                "allocationBreakdown" to mapOf("a1" to 20L)
            )
        )
        val firestore = mockDeletionFirestore(activityId = "act_clock_fail", relTxs = listOf(txDoc))
        val dataSource = mock(ActivityFirestoreDataSource::class.java)
        `when`(dataSource.getActivityById("act_clock_fail")).thenReturn(oldActivity)
        val authRepo = TestAuthRepo(
            leader = Leader(uid = "m1", fullName = "رئيس", isMainLeader = true, unitId = "u1"),
            onVerifyClock = { Result.failure(UserFacingException("توقيت الجهاز غير صحيح")) }
        )
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(InMemoryDebtRollbackStore.debtTx("tx_1", "s1", 20, mapOf("a1" to 20)))
        )
        val repo = ActivityRepositoryImpl(
            dataSource = dataSource,
            attendanceFirestoreDataSource = mock(AttendanceFirestoreDataSource::class.java),
            activityLogDataSource = mock(ActivityLogDataSource::class.java),
            authRepository = authRepo,
            financeRepository = mock(FinanceRepository::class.java),
            scoutRepository = mock(ScoutRepository::class.java),
            firestore = firestore,
            clock = { nowMillis },
            debtRollbackExecutor = DebtPaymentRollbackExecutor(store, { nowMillis })
        )

        val result = repo.deleteActivity("act_clock_fail")

        assertTrue(result.isFailure)
        assertEquals("توقيت الجهاز غير صحيح", result.exceptionOrNull()?.message)
        assertEquals(0, store.transactionAttempts)
        verify(dataSource, never()).deleteActivity(anyString())
    }

    @Test
    fun `deleteActivity logs rollback mismatches and includes rollbackMismatchTotal in delete meta`() = runTest {
        val recentActivity = Activity(
            id = "act_mismatch",
            title = "خرجة كشفية",
            startDate = nowMillis - 1L * 86_400_000L,
            createdAt = Activity.LEGACY_CUTOFF_TIMESTAMP + 10_000L
        )
        val txDoc = mockDocSnapshot(
            id = "tx_mm",
            fields = mapOf(
                "type" to FinanceTransactionType.DEBT_PAYMENT.key,
                "scoutId" to "s1",
                "amount" to 50L,
                "isRolledBack" to false,
                "allocationBreakdown" to mapOf("a_sub" to 50L)
            )
        )
        val firestore = mockDeletionFirestore(activityId = "act_mismatch", relTxs = listOf(txDoc))
        val dataSource = mock(ActivityFirestoreDataSource::class.java)
        `when`(dataSource.getActivityById("act_mismatch")).thenReturn(recentActivity)
        `when`(dataSource.deleteActivity("act_mismatch")).thenReturn(Result.success(Unit))
        val logDs = mock(ActivityLogDataSource::class.java)
        val capturedLogs = captureLogs(logDs)
        val authRepo = TestAuthRepo(
            leader = Leader(uid = "m1", fullName = "رئيس", isMainLeader = true, unitId = "u1")
        )
        // Subscription only has 20 paid out of 50 requested -> mismatchTotal = 30
        val store = InMemoryDebtRollbackStore(
            initialTransactions = listOf(
                InMemoryDebtRollbackStore.debtTx("tx_mm", "s1", 50, mapOf("a_sub" to 50))
            ),
            initialSubscriptions = listOf(
                FinanceSubscription(
                    id = "a_sub_s1",
                    scoutId = "s1",
                    scoutFullName = "سعيد",
                    activityId = "a_sub",
                    activityTitle = "نشاط سابق",
                    activityDate = nowMillis - 10_000_000L,
                    requiredAmount = 50,
                    paidAmount = 20,
                    debtAmount = 30
                )
            )
        )
        val repo = ActivityRepositoryImpl(
            dataSource = dataSource,
            attendanceFirestoreDataSource = mock(AttendanceFirestoreDataSource::class.java),
            activityLogDataSource = logDs,
            authRepository = authRepo,
            financeRepository = mock(FinanceRepository::class.java),
            scoutRepository = mock(ScoutRepository::class.java),
            firestore = firestore,
            clock = { nowMillis },
            debtRollbackExecutor = DebtPaymentRollbackExecutor(store, { nowMillis })
        )

        val result = repo.deleteActivity("act_mismatch")

        assertTrue(result.isSuccess)
        assertEquals(0, store.subscriptions["a_sub_s1"]?.paidAmount)
        assertTrue(store.transactions["tx_mm"]!!.isRolledBack)

        val mismatchLog = capturedLogs.first { it.action == "update" && it.targetType == "finance_subscription" }
        assertEquals("act_mismatch", mismatchLog.targetId)
        assertEquals(1, mismatchLog.meta?.get("mismatchCount"))
        assertEquals(30, mismatchLog.meta?.get("rollbackMismatchTotal"))

        val deleteLog = capturedLogs.first { it.action == "delete" && it.targetType == "activity" }
        assertEquals("act_mismatch", deleteLog.targetId)
        assertEquals(30, deleteLog.meta?.get("rollbackMismatchTotal"))
    }

    @Test
    fun `FinanceRepositoryImpl reversePaymentTransactionAtomically logs rollbackMismatchTotal on mismatch`() = runTest {
        val firestore = mock(FirebaseFirestore::class.java)
        val subsCol = mock(CollectionReference::class.java)
        val txCol = mock(CollectionReference::class.java)
        val scoutsCol = mock(CollectionReference::class.java)
        val logsCol = mock(CollectionReference::class.java)
        val subRef = mock(DocumentReference::class.java)
        val txRef = mock(DocumentReference::class.java)

        val subDoc = mockDocSnapshot(
            id = "a1_s1",
            fields = mapOf(
                "scoutId" to "s1",
                "scoutFullName" to "أحمد",
                "activityId" to "a1",
                "activityTitle" to "نشاط 1",
                "activityDate" to 100L,
                "attendanceStatus" to "present",
                "requiredAmount" to 50L,
                "paidAmount" to 15L // Less than 40 requested in breakdown!
            ),
            reference = subRef
        )
        `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
        `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
        `when`(firestore.collection(ScoutFirestoreDataSource.COLLECTION_SCOUTS)).thenReturn(scoutsCol)
        `when`(firestore.collection("activity_log")).thenReturn(logsCol)
        `when`(subsCol.document("a1_s1")).thenReturn(subRef)
        `when`(txCol.document("tx_rev")).thenReturn(txRef)

        `when`(subsCol.addSnapshotListener(any())).thenAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
            val qSnap = mock(QuerySnapshot::class.java)
            `when`(qSnap.documents).thenReturn(listOf(subDoc))
            listener.onEvent(qSnap, null)
            ListenerRegistration {}
        }
        val activitiesCol = mock(CollectionReference::class.java)
        val a1Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("a1") }
        `when`(firestore.collection("activities")).thenReturn(activitiesCol)
        `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
            val qSnap = mock(QuerySnapshot::class.java)
            `when`(qSnap.documents).thenReturn(listOf(a1Doc))
            listener.onEvent(qSnap, null)
            ListenerRegistration {}
        }

        val batch = mock(WriteBatch::class.java)
        `when`(batch.update(any(DocumentReference::class.java), anyMap<String, Any?>())).thenReturn(batch)
        `when`(batch.commit()).thenReturn(Tasks.forResult(null))
        `when`(firestore.batch()).thenReturn(batch)

        val logDs = mock(ActivityLogDataSource::class.java)
        val capturedLogs = captureLogs(logDs)
        val repo = FinanceRepositoryImpl(
            dataSource = FinanceFirestoreDataSource(firestore),
            scoutDataSource = ScoutFirestoreDataSource(firestore),
            activityLogDataSource = logDs,
            authRepository = TestAuthRepo(Leader(uid = "l1", fullName = "قائد", unitId = "u1")),
            firestore = firestore
        )

        val tx = FinanceTransaction(
            id = "tx_rev",
            type = FinanceTransactionType.DEBT_PAYMENT,
            amount = 40,
            scoutId = "s1",
            unitId = "u1",
            allocationBreakdown = mapOf("a1" to 40)
        )

        val result = repo.reversePaymentTransactionAtomically(tx, awaitServer = true)
        assertTrue(result.isSuccess)

        val mismatchLog = capturedLogs.first {
            it.action == "update" && it.targetType == "finance_subscription" && it.targetId == "tx_rev"
        }
        assertEquals("tx_rev", mismatchLog.meta?.get("transactionId"))
        assertEquals(1, mismatchLog.meta?.get("mismatchCount"))
        assertEquals(25, mismatchLog.meta?.get("rollbackMismatchTotal")) // 40 - 15
    }

    private fun mockDeletionFirestore(
        activityId: String,
        relTxs: List<DocumentSnapshot>
    ): FirebaseFirestore {
        val firestore = mock(FirebaseFirestore::class.java)
        val emptySnap = mock(QuerySnapshot::class.java)
        `when`(emptySnap.isEmpty).thenReturn(true)
        `when`(emptySnap.size()).thenReturn(0)
        `when`(emptySnap.documents).thenReturn(emptyList())

        val relSnap = mock(QuerySnapshot::class.java)
        `when`(relSnap.size()).thenReturn(relTxs.size)
        `when`(relSnap.documents).thenReturn(relTxs)

        val emptyQuery = mock(Query::class.java)
        `when`(emptyQuery.get()).thenReturn(Tasks.forResult(emptySnap))
        val relQuery = mock(Query::class.java)
        `when`(relQuery.get()).thenReturn(Tasks.forResult(relSnap))

        val txCol = mock(CollectionReference::class.java)
        `when`(txCol.whereEqualTo("relatedActivityId", activityId)).thenReturn(relQuery)
        `when`(txCol.whereEqualTo("activityId", activityId)).thenReturn(emptyQuery)
        `when`(txCol.whereEqualTo("targetId", activityId)).thenReturn(emptyQuery)

        val subsCol = mock(CollectionReference::class.java)
        `when`(subsCol.whereEqualTo("activityId", activityId)).thenReturn(emptyQuery)

        val actsCol = mock(CollectionReference::class.java)
        val actDocRef = mock(DocumentReference::class.java)
        val attCol = mock(CollectionReference::class.java)
        `when`(actsCol.document(activityId)).thenReturn(actDocRef)
        `when`(actDocRef.collection("attendance")).thenReturn(attCol)
        `when`(attCol.get()).thenReturn(Tasks.forResult(emptySnap))

        `when`(firestore.collection("finance_transactions")).thenReturn(txCol)
        `when`(firestore.collection("finance_subscriptions")).thenReturn(subsCol)
        `when`(firestore.collection("activities")).thenReturn(actsCol)

        val batch = mock(WriteBatch::class.java)
        `when`(batch.delete(any(DocumentReference::class.java))).thenReturn(batch)
        `when`(batch.commit()).thenReturn(Tasks.forResult(null))
        `when`(firestore.batch()).thenReturn(batch)

        return firestore
    }

    private fun mockDocSnapshot(
        id: String,
        fields: Map<String, Any?>,
        reference: DocumentReference = mock(DocumentReference::class.java)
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

    private class TestAuthRepo(
        private val leader: Leader?,
        private val onVerifyClock: suspend () -> Result<Unit> = { Result.success(Unit) }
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
        override fun observeCurrentLeader(): Flow<Leader?> = flowOf(leader)
        override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> = Result.success(emptyList())
        override suspend fun getCurrentLeader(): Leader? = leader
        override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
        override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)
        override suspend fun verifyDeviceClock(): Result<Unit> = onVerifyClock()
    }
}
