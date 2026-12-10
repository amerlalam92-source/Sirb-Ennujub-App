package com.example

import com.example.data.attendance.AttendanceFirestoreDataSource
import com.example.data.common.WriteFailureReporter
import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.log.ActivityLogEntryBuilder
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
import com.example.domain.finance.ExpenseCategory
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
import com.example.presentation.attendance.FinishOutcome
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class FirestoreSchemaComplianceTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun readFirestoreRules(): String {
        val candidates = listOf(
            File("firestore.rules"),
            File("../firestore.rules"),
            File("/app/applet/firestore.rules")
        )
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate firestore.rules from ${File(".").absolutePath}")
    }

    private fun extractRuleList(rules: String, fnName: String, matcher: String): Set<String> {
        val fnBlock = Regex("""function\s+$fnName\s*\([^)]*\)\s*\{([^}]*)\}""")
            .find(rules)?.groupValues?.get(1)
            ?: error("Could not find function $fnName in firestore.rules")
        val rawList = Regex("""$matcher\(\[([^\]]+)\]\)""")
            .find(fnBlock)?.groupValues?.get(1)
            ?: error("Could not find $matcher([...]) in $fnName")
        return rawList.split(",")
            .map { it.trim().removeSurrounding("'").removeSurrounding("\"") }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    // -------------------------------------------------------------------------
    // ITEM 1: finance_transactions validNewTx exact schema & types
    // -------------------------------------------------------------------------

    @Test
    fun `mapTransactionToMap matches validNewTx allowed and required keys and numeric types from firestore rules`() {
        val rules = readFirestoreRules()
        val allowedTxKeys = extractRuleList(rules, "validNewTx", "hasOnly")
        val requiredTxKeys = extractRuleList(rules, "validNewTx", "hasAll")

        assertEquals(allowedTxKeys, FinanceFirestoreDataSource.VALID_NEW_TX_KEYS)
        assertEquals(requiredTxKeys, FinanceFirestoreDataSource.REQUIRED_NEW_TX_KEYS)

        val firestore = mock(FirebaseFirestore::class.java)
        val dataSource = FinanceFirestoreDataSource(firestore)

        for (txType in FinanceTransactionType.entries) {
            val tx = FinanceTransaction(
                id = "tx_${txType.key}",
                type = txType,
                amount = 1500,
                date = 1_760_000_000_000L,
                description = "  بيان المعاملة  ",
                category = ExpenseCategory.entries.first(),
                source = "  أحمد  ",
                scoutId = "s1",
                relatedActivityId = "act1",
                unitId = "u1",
                createdAt = 1_760_000_000_123L,
                createdBy = "leader_1",
                createdByName = "القائد",
                isRolledBack = false
            )
            val mapped = dataSource.mapTransactionToMap(tx)

            assertTrue("Extra key in ${txType.key}: ${mapped.keys - allowedTxKeys}", allowedTxKeys.containsAll(mapped.keys))
            assertTrue("Missing required key in ${txType.key}: ${requiredTxKeys - mapped.keys}", mapped.keys.containsAll(requiredTxKeys))
            assertEquals(txType.key, mapped["type"])
            assertTrue("amount must be Int (Firestore int)", mapped["amount"] is Int)
            assertFalse("amount must not be floating point", mapped["amount"] is Double || mapped["amount"] is Float)
            assertTrue("date must be Long (Firestore 64-bit int)", mapped["date"] is Long)
            assertTrue("createdAt must be Long", mapped["createdAt"] is Long)
            assertTrue("isRolledBack must be Boolean", mapped["isRolledBack"] is Boolean)
            assertEquals("بيان المعاملة", mapped["description"])
            assertEquals("أحمد", mapped["source"])
            if (txType == FinanceTransactionType.EXPENSE) {
                assertNotNull(mapped["category"])
            } else {
                assertNull(mapped["category"])
            }
        }

        // Clamping out-of-range amounts to [0, 100_000_000]
        val negativeTx = FinanceTransaction(id = "neg", type = FinanceTransactionType.DONATION, amount = -500, createdBy = "u1")
        assertEquals(0, dataSource.mapTransactionToMap(negativeTx)["amount"])

        val hugeTx = FinanceTransaction(id = "huge", type = FinanceTransactionType.DONATION, amount = 250_000_000, createdBy = "u1")
        assertEquals(FinanceFirestoreDataSource.MAX_TRANSACTION_AMOUNT, dataSource.mapTransactionToMap(hugeTx)["amount"])
    }

    @Test
    fun `updateTransaction blocks full set on audit tx and only updates isRolledBack and updatedAt when rolling back`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val txCol = mock(CollectionReference::class.java)
            val txRef = mock(DocumentReference::class.java)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(txCol.document("tx_audit_1")).thenReturn(txRef)
            `when`(txRef.update(anyMap<String, Any?>())).thenReturn(Tasks.forResult(null))

            val dataSource = FinanceFirestoreDataSource(firestore)

            val blocked = dataSource.updateTransaction(
                tx = FinanceTransaction(
                    id = "tx_audit_1",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 100,
                    isRolledBack = false
                ),
                awaitServer = false
            )
            assertTrue(blocked.isFailure)
            verify(txRef, never()).set(anyMap<String, Any?>())
            verify(txRef, never()).update(anyMap<String, Any?>())

            val rollbackRes = dataSource.updateTransaction(
                tx = FinanceTransaction(
                    id = "tx_audit_1",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 100,
                    isRolledBack = true
                ),
                awaitServer = false
            )
            assertTrue(rollbackRes.isSuccess)
            verify(txRef, never()).set(anyMap<String, Any?>())
            @Suppress("UNCHECKED_CAST")
            val updateCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
            verify(txRef).update(updateCaptor.capture())
            assertEquals(setOf("isRolledBack", "updatedAt"), updateCaptor.value.keys)
            assertEquals(true, updateCaptor.value["isRolledBack"])
            assertTrue(updateCaptor.value["updatedAt"] is Long)
        }

    // -------------------------------------------------------------------------
    // ITEM 2: activity_log validLog exact schema & ActivityLogDataSource
    // -------------------------------------------------------------------------

    @Test
    fun `ActivityLogEntryBuilder and ActivityLogDataSource strictly match validLog keys and types`() =
        runTest(testDispatcher) {
            val rules = readFirestoreRules()
            val allowedLogKeys = extractRuleList(rules, "validLog", "hasOnly")
            val requiredLogKeys = extractRuleList(rules, "validLog", "hasAll")

            assertEquals(allowedLogKeys, ActivityLogEntryBuilder.ALLOWED_KEYS)
            assertEquals(requiredLogKeys, ActivityLogEntryBuilder.REQUIRED_KEYS)

            val built = ActivityLogEntryBuilder.build(
                userId = "leader_1",
                userName = "  القائد أمين  ",
                action = "update",
                targetType = "attendance",
                targetId = "act1_s1",
                targetName = "تسجيل حضور",
                details = "تفاصيل الحضور",
                meta = mapOf("status" to "present"),
                unitId = "unit_1",
                timestamp = 1_760_000_000_000L
            )!!
            assertTrue("Unexpected keys: ${built.keys - allowedLogKeys}", allowedLogKeys.containsAll(built.keys))
            assertTrue("Missing required keys: ${requiredLogKeys - built.keys}", built.keys.containsAll(requiredLogKeys))
            assertTrue(built["timestamp"] is Long)
            assertTrue((built["timestamp"] as Long) > 0L)
            assertTrue(built["userId"] is String)
            assertTrue(built["userName"] is String)
            assertTrue(built["meta"] is Map<*, *>)

            val firestore = mock(FirebaseFirestore::class.java)
            val logsCol = mock(CollectionReference::class.java)
            `when`(firestore.collection("activity_log")).thenReturn(logsCol)
            `when`(logsCol.add(anyMap<String, Any?>())).thenReturn(Tasks.forResult(mock(DocumentReference::class.java)))

            val logDataSource = ActivityLogDataSource(firestore)
            // Blank userId must skip write completely
            logDataSource.logActivity(
                userId = " ",
                userName = "قائد",
                action = "add",
                targetType = "attendance",
                targetName = "شبل"
            )
            // Valid write passes through builder and lands in activity_log with strict allowed keys
            logDataSource.logActivity(
                userId = "leader_1",
                userName = "قائد",
                action = "add",
                targetType = "attendance",
                targetId = "act1_s1",
                targetName = "شبل"
            )

            @Suppress("UNCHECKED_CAST")
            val logCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
            verify(logsCol, org.mockito.Mockito.timeout(5000).times(1)).add(logCaptor.capture())
            assertTrue(allowedLogKeys.containsAll(logCaptor.value.keys))
            assertTrue(logCaptor.value.keys.containsAll(requiredLogKeys))
            assertTrue(logCaptor.value["timestamp"] is Long)
        }

    // -------------------------------------------------------------------------
    // ITEM 3: finance_subscriptions mapSubscriptionToMap uses increment & omits debtAmount
    // -------------------------------------------------------------------------

    @Test
    fun `mapSubscriptionToMap and upsertSubscription use FieldValue increment for paidAmount and omit debtAmount`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val subsCol = mock(CollectionReference::class.java)
            val subRef = mock(DocumentReference::class.java)
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SUBSCRIPTIONS)).thenReturn(subsCol)
            `when`(subsCol.document("act1_s1")).thenReturn(subRef)
            `when`(subRef.set(anyMap<String, Any?>(), eq(SetOptions.merge()))).thenReturn(Tasks.forResult(null))

            val dataSource = FinanceFirestoreDataSource(firestore)
            val sub = FinanceSubscription(
                id = "act1_s1",
                scoutId = "s1",
                scoutFullName = "أحمد علي",
                activityId = "act1",
                activityTitle = "اجتماع",
                activityDate = 1_760_000_000_000L,
                attendanceStatus = SubscriptionStatus.PRESENT,
                requiredAmount = 200,
                paidAmount = 150,
                debtAmount = 50,
                unitId = "u1",
                recordedAt = 1_760_000_000_100L,
                recordedBy = "leader_1",
                recordedByName = "قائد",
                updatedAt = 1_760_000_000_200L
            )

            val mappedWithFakeInc = dataSource.mapSubscriptionToMap(sub) { delta -> "INC($delta)" }
            assertEquals("INC(150)", mappedWithFakeInc["paidAmount"])
            assertFalse("mapSubscriptionToMap must not write debtAmount", mappedWithFakeInc.containsKey("debtAmount"))

            val res = dataSource.upsertSubscription(sub)
            assertTrue(res.isSuccess)
            @Suppress("UNCHECKED_CAST")
            val setCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
            verify(subRef).set(setCaptor.capture(), eq(SetOptions.merge()))
            assertTrue("paidAmount must be FieldValue.increment", setCaptor.value["paidAmount"] is FieldValue)
            assertFalse("debtAmount must not be written", setCaptor.value.containsKey("debtAmount"))
        }

    // -------------------------------------------------------------------------
    // ITEM 4: activities/{id}/attendance/{scoutId} strict schema
    // -------------------------------------------------------------------------

    @Test
    fun `mapAttendanceToMap strictly adheres to ALLOWED_ATTENDANCE_KEYS and normalizes values`() {
        val firestore = mock(FirebaseFirestore::class.java)
        val dataSource = AttendanceFirestoreDataSource(firestore)

        val attendance = Attendance(
            activityId = "act1",
            scoutId = "s1",
            scoutFullName = "  أحمد بن علي  ",
            status = "UNKNOWN_OR_LEGACY",
            points = 10,
            activityDate = 1_760_000_000_000L,
            unitId = "u1",
            recordedBy = "leader_1",
            recordedByName = "القائد",
            recordedAt = 1_760_000_000_010L,
            updatedAt = 1_760_000_000_020L
        )
        val mapped = dataSource.mapAttendanceToMap(attendance)

        assertEquals(AttendanceFirestoreDataSource.ALLOWED_ATTENDANCE_KEYS, mapped.keys)
        assertEquals("أحمد بن علي", mapped["scoutFullName"])
        assertEquals(AttendanceStatus.PRESENT.key, mapped["status"])
        assertTrue(mapped["points"] is Int)
        assertTrue(mapped["activityDate"] is Long)
        assertTrue(mapped["recordedAt"] is Long)
        assertTrue(mapped["updatedAt"] is Long)
    }

    // -------------------------------------------------------------------------
    // ITEM 5: Offline queue / audit tx ID collision avoidance & repository rules compliance
    // -------------------------------------------------------------------------

    @Test
    fun `nextAvailableAuditTxId and resolveAuditTransactionId preserve base ID when free and allocate suffixed ID after rollback`() {
        val baseId = "act1_s1_debt_payment"
        assertEquals(baseId, AttendanceViewModel.nextAvailableAuditTxId(baseId, emptySet()))
        assertEquals("${baseId}_2", AttendanceViewModel.nextAvailableAuditTxId(baseId, setOf(baseId)))
        assertEquals(
            "${baseId}_3",
            AttendanceViewModel.nextAvailableAuditTxId(baseId, setOf(baseId, "${baseId}_2"))
        )

        var counter = 0
        assertEquals(
            baseId,
            FinanceRepositoryImpl.resolveAuditTransactionId(baseId, emptySet()) { "auto_${++counter}" }
        )
        assertEquals(
            "${baseId}_2",
            FinanceRepositoryImpl.resolveAuditTransactionId(baseId, setOf(baseId)) { "auto_${++counter}" }
        )
        assertEquals(
            "auto_1",
            FinanceRepositoryImpl.resolveAuditTransactionId("", emptySet()) { "auto_${++counter}" }
        )
    }

    @Test
    fun `AttendanceViewModel saveFinancePayment allocates new audit tx IDs when prior rolled-back docs exist`() =
        runTest(testDispatcher) {
            val scout = Scout(id = "s1", name = "عمر", surname = "منصور", status = Scout.STATUS_ACTIVE)
            val activity = Activity(
                id = "act1",
                title = "اجتماع مالي",
                type = ActivityType.TRAINING_MEETING.key,
                collectSubscriptions = true,
                startDate = 1_760_000_000_000L
            )
            val oldDebt = FinanceSubscription(
                id = "old_act_s1",
                scoutId = "s1",
                scoutFullName = scout.fullName,
                activityId = "old_act",
                activityTitle = "اجتماع سابق",
                activityDate = 1_750_000_000_000L,
                attendanceStatus = SubscriptionStatus.PRESENT,
                requiredAmount = 30,
                paidAmount = 0,
                debtAmount = 30
            )
            val existingRolledBackDebtTx = FinanceTransaction(
                id = "act1_s1_${FinanceTransactionType.DEBT_PAYMENT.key}",
                type = FinanceTransactionType.DEBT_PAYMENT,
                amount = 30,
                scoutId = "s1",
                relatedActivityId = "act1",
                isRolledBack = true
            )
            val existingRolledBackAdvanceTx = FinanceTransaction(
                id = "act1_s1_${FinanceTransactionType.ADVANCE_PAYMENT.key}",
                type = FinanceTransactionType.ADVANCE_PAYMENT,
                amount = 10,
                scoutId = "s1",
                relatedActivityId = "act1",
                isRolledBack = true
            )

            val recordedAuditTxs = CopyOnWriteArrayList<FinanceTransaction>()
            val financeRepo = object : FinanceRepository {
                private val subsFlow = MutableStateFlow(listOf(oldDebt))
                private val txFlow = MutableStateFlow(listOf(existingRolledBackDebtTx, existingRolledBackAdvanceTx))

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
                    MutableStateFlow(subsFlow.value.filter { it.activityId == activityId })
                override fun observeSubscriptionsForScout(scoutId: String): Flow<List<FinanceSubscription>> =
                    MutableStateFlow(subsFlow.value.filter { it.scoutId == scoutId })
                override fun observeAllSubscriptions(): Flow<List<FinanceSubscription>> = subsFlow
                override suspend fun upsertSubscription(
                    sub: FinanceSubscription,
                    awaitServer: Boolean,
                    onAsyncFailure: ((Throwable) -> Unit)?,
                    onServerResult: ((Result<Unit>) -> Unit)?
                ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
                override suspend fun deleteSubscription(activityId: String, scoutId: String): Result<Unit> = Result.success(Unit)
                override suspend fun getRequiredAmountFor(activityId: String, status: SubscriptionStatus): Int = 20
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
                    recordedAuditTxs.addAll((listOfNotNull(auditTransaction) + auditTransactions).distinctBy { it.id })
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
                ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
                override suspend fun applyAdvancePaymentAtomically(
                    scoutId: String,
                    amount: Int,
                    transaction: FinanceTransaction,
                    awaitServer: Boolean,
                    onAsyncFailure: ((Throwable) -> Unit)?,
                    onServerResult: ((Result<Unit>) -> Unit)?
                ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
                override suspend fun updateSubscriptionDebtManually(subscriptionId: String, newDebtAmount: Int): Result<Unit> =
                    Result.success(Unit)
                override suspend fun applyManualPayment(subscriptionId: String, newPaidAmount: Int, expectedPaidAmount: Int): Result<Unit> =
                    Result.success(Unit)
                override suspend fun updateSubscriptionRequiredAmount(
                    subscriptionId: String,
                    newRequiredAmount: Int,
                    requiredByStatus: Map<String, Int>?
                ): Result<Unit> = Result.success(Unit)
                override fun observeSettings(): Flow<FinanceSettings> = flowOf(
                    FinanceSettings(
                        presentAmount = 20,
                        lateAmount = 20,
                        veryLateAmount = 20,
                        absentExcusedAmount = 20,
                        absentUnexcusedAmount = 20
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

            val attendanceRepo = object : AttendanceRepository {
                override fun getAttendanceForActivity(activityId: String): Flow<List<Attendance>> = flowOf(emptyList())
                override fun getAttendanceForScout(scoutId: String): Flow<List<Attendance>> = flowOf(emptyList())
                override suspend fun saveAttendance(
                    attendance: Attendance,
                    syncSubscription: Boolean,
                    awaitServer: Boolean,
                    onAsyncFailure: ((Throwable) -> Unit)?,
                    onServerResult: ((Result<Unit>) -> Unit)?
                ): Result<Unit> = Result.success(Unit).also { onServerResult?.invoke(it) }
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
                private val flow = MutableStateFlow(listOf(activity))
                override fun observeActivities(): Flow<List<Activity>> = flow
                override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flow
                override suspend fun getActivityById(id: String): Activity? = activity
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
                private val flow = MutableStateFlow(listOf(scout))
                override fun observeScouts(): Flow<List<Scout>> = flow
                override suspend fun getScoutById(id: String): Scout? = scout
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

            vm.initAttendanceEntry("act1")
            advanceUntilIdle()
            vm.onSelectStatus(AttendanceStatus.PRESENT)
            runCurrent()
            // 70 = 20 (today) + 30 (prevDebt) + 20 (advanceCredit)
            vm.onTotalPaidChanged("70")
            advanceUntilIdle()

            var outcome: FinishOutcome? = null
            vm.onFinishClicked(definitelyOffline = false) { outcome = it }
            advanceUntilIdle()

            assertEquals(FinishOutcome.CONFIRMED, outcome)
            assertEquals(
                setOf(
                    "act1_s1_${FinanceTransactionType.DEBT_PAYMENT.key}_2",
                    "act1_s1_${FinanceTransactionType.ADVANCE_PAYMENT.key}_2"
                ),
                recordedAuditTxs.map { it.id }.toSet()
            )
            assertTrue(recordedAuditTxs.all { !it.isRolledBack })
        }

    @Test
    fun `FinanceRepositoryImpl upsertTransaction offline uses audit update on rollback and avoids overwriting existing audit doc on create`() =
        runTest(testDispatcher) {
            val firestore = mock(FirebaseFirestore::class.java)
            val txCol = mock(CollectionReference::class.java)
            val existingDocRef = mock(DocumentReference::class.java)
            val newDocRef = mock(DocumentReference::class.java)
            val snapshot = mock(QuerySnapshot::class.java)
            val reg = mock(ListenerRegistration::class.java)

            val existingDoc = mock(DocumentSnapshot::class.java)
            `when`(existingDoc.id).thenReturn("act1_s1_debt_payment")
            `when`(existingDoc.exists()).thenReturn(true)
            `when`(existingDoc.get(anyString())).thenAnswer { inv ->
                when (inv.getArgument<String>(0)) {
                    "type" -> FinanceTransactionType.DEBT_PAYMENT.key
                    "amount" -> 30L
                    "date" -> 1_760_000_000_000L
                    "description" -> "سداد"
                    "scoutId" -> "s1"
                    "relatedActivityId" -> "act1"
                    "createdAt" -> 1_760_000_000_000L
                    "createdBy" -> "leader_1"
                    "createdByName" -> "القائد"
                    "isRolledBack" -> false
                    else -> null
                }
            }

            `when`(snapshot.documents).thenReturn(listOf(existingDoc))
            `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_TRANSACTIONS)).thenReturn(txCol)
            `when`(txCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                listener.onEvent(snapshot, null)
                reg
            }
            `when`(txCol.document("act1_s1_debt_payment")).thenReturn(existingDocRef)
            `when`(txCol.document("act1_s1_debt_payment_2")).thenReturn(newDocRef)
            `when`(existingDocRef.id).thenReturn("act1_s1_debt_payment")
            `when`(newDocRef.id).thenReturn("act1_s1_debt_payment_2")
            `when`(existingDocRef.update(anyMap<String, Any?>())).thenReturn(Tasks.forResult(null))
            `when`(newDocRef.set(anyMap<String, Any?>())).thenReturn(Tasks.forResult(null))

            val authRepo = object : AuthRepository {
                private val leader = Leader(uid = "leader_1", fullName = "القائد", unitId = "u1")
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

            val repo = FinanceRepositoryImpl(
                dataSource = FinanceFirestoreDataSource(firestore),
                scoutDataSource = ScoutFirestoreDataSource(firestore),
                activityLogDataSource = mock(ActivityLogDataSource::class.java),
                authRepository = authRepo,
                firestore = firestore
            )

            // 1. Marking existing audit tx rolled back -> uses update(isRolledBack, updatedAt), never set()
            val rollbackRes = repo.upsertTransaction(
                transaction = FinanceTransaction(
                    id = "act1_s1_debt_payment",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 30,
                    isRolledBack = true
                ),
                awaitServer = false
            )
            assertTrue(rollbackRes.isSuccess)
            verify(existingDocRef).update(anyMap<String, Any?>())
            verify(existingDocRef, never()).set(anyMap<String, Any?>())

            // 2. Submitting a new non-rolled-back audit tx with colliding ID -> writes to *_2, never overwrites existingDocRef
            val resubmitRes = repo.upsertTransaction(
                transaction = FinanceTransaction(
                    id = "act1_s1_debt_payment",
                    type = FinanceTransactionType.DEBT_PAYMENT,
                    amount = 40,
                    createdBy = "leader_1",
                    isRolledBack = false
                ),
                awaitServer = false
            )
            assertTrue(resubmitRes.isSuccess)
            verify(existingDocRef, never()).set(anyMap<String, Any?>())
            @Suppress("UNCHECKED_CAST")
            val setCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
            verify(newDocRef).set(setCaptor.capture())
            assertEquals("act1_s1_debt_payment_2", setCaptor.value["id"])
            assertEquals(40, setCaptor.value["amount"])
            assertEquals(false, setCaptor.value["isRolledBack"])
        }
}
