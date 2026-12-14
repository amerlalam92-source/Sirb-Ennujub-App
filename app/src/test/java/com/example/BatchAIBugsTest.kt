package com.example

import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityType
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.auth.AuthRepository
import com.example.domain.common.ScoutSorter
import com.example.domain.evaluation.CriteriaType
import com.example.domain.evaluation.EvaluationCriteria
import com.example.domain.evaluation.EvaluationRepository
import com.example.domain.evaluation.ScoutEvaluation
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.SubscriptionStatus
import com.example.domain.hobby.HobbyBadgeRepository
import com.example.domain.progress.ProgressRepository
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutRepository
import com.example.domain.settings.SettingsRepository
import com.example.presentation.evaluation.matrix.EvaluationMatrixViewModel
import com.example.presentation.reports.PdfExporter
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchAIBugsTest {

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

    private fun extractFunctionBlock(fileText: String, signaturePrefix: String): String {
        val start = fileText.indexOf(signaturePrefix)
        require(start >= 0) { "Function '$signaturePrefix' not found" }
        val bodyStart = fileText.indexOf('{', start)
        require(bodyStart >= 0) { "Body opening brace for '$signaturePrefix' not found" }
        var depth = 0
        for (i in bodyStart until fileText.length) {
            when (fileText[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return fileText.substring(start, i + 1)
                    }
                }
            }
        }
        error("Unclosed function block for '$signaturePrefix'")
    }

    // -------------------------------------------------------------------------
    // BUG 1: Enforce ScoutSorter internally in PDF export functions & matrix tie-breaker
    // -------------------------------------------------------------------------

    @Test
    fun `PdfExporter functions call ScoutSorter internally before mapping or chunking`() {
        val mainJavaDir = resolveMainJavaDir()
        val pdfExporterText = File(mainJavaDir, "com/example/presentation/reports/PdfExporter.kt").readText()

        val rawPointsFn = extractFunctionBlock(pdfExporterText, "fun exportRawPointsPdf(")
        val rawSortIdx = rawPointsFn.indexOf("ScoutSorter.compareNames(a.scoutName, b.scoutName)")
        val rawMapIdx = rawPointsFn.indexOf("val preparedRows = sortedList.mapIndexed")
        assertTrue("exportRawPointsPdf must call ScoutSorter.compareNames", rawSortIdx >= 0)
        assertTrue("exportRawPointsPdf must sort before preparedRows mapping", rawSortIdx < rawMapIdx)

        val leadersEvalFn = extractFunctionBlock(pdfExporterText, "fun exportLeadersEvaluationPdf(")
        val leadersSortIdx = leadersEvalFn.indexOf("ScoutSorter.compareNames(a, b)")
        val leadersChunkIdx = leadersEvalFn.indexOf("sortedScoutNames.chunked(rowsPerPage)")
        assertTrue("exportLeadersEvaluationPdf must call ScoutSorter.compareNames", leadersSortIdx >= 0)
        assertTrue("exportLeadersEvaluationPdf must sort before chunking scoutNames", leadersSortIdx < leadersChunkIdx)

        val activityFinanceFn = extractFunctionBlock(pdfExporterText, "fun exportActivityFinancePdf(")
        assertTrue(
            "exportActivityFinancePdf must sort tie-breakers internally with ScoutSorter.compareNames",
            activityFinanceFn.contains("ScoutSorter.compareNames(a.scoutName, b.scoutName)")
        )

        val detailedDebtsFn = extractFunctionBlock(pdfExporterText, "fun exportDetailedDebtsPdf(")
        assertTrue(
            "exportDetailedDebtsPdf must sort tie-breakers internally with ScoutSorter.compareNames",
            detailedDebtsFn.contains("ScoutSorter.compareNames(a.scoutFullName, b.scoutFullName)")
        )
    }

    @Test
    fun `ScoutSorter sorts Arabic scout names and EvaluationMatrixViewModel uses it as rank tie-breaker`() =
        runTest(testDispatcher) {
            val rawUnsorted = listOf(
                PdfExporter.ScoutRawPoints("يوسف علي", 18.0, 17.0, 19, 16),
                PdfExporter.ScoutRawPoints("أمين بن صالح", 18.0, 17.0, 19, 16),
                PdfExporter.ScoutRawPoints("بلال قاسمي", 18.0, 17.0, 19, 16)
            )
            val sortedRaw = rawUnsorted.sortedWith { a, b ->
                ScoutSorter.compareNames(a.scoutName, b.scoutName)
            }
            assertEquals(listOf("أمين بن صالح", "بلال قاسمي", "يوسف علي"), sortedRaw.map { it.scoutName })

            val unsortedNames = listOf("يوسف علي", "أمين بن صالح", "بلال قاسمي")
            val sortedNames = unsortedNames.sortedWith { a, b -> ScoutSorter.compareNames(a, b) }
            assertEquals(listOf("أمين بن صالح", "بلال قاسمي", "يوسف علي"), sortedNames)

            // EvaluationMatrixViewModel intentionally sorts by overallScore descending with ScoutSorter tie-breaker
            val scouts = listOf(
                Scout(id = "s_y", name = "يوسف", surname = "علي", status = Scout.STATUS_ACTIVE),
                Scout(id = "s_a", name = "أمين", surname = "بن صالح", status = Scout.STATUS_ACTIVE),
                Scout(id = "s_b", name = "بلال", surname = "قاسمي", status = Scout.STATUS_ACTIVE)
            )
            val leaderCriterion = EvaluationCriteria(
                id = "c_leader",
                name = "الانضباط",
                type = CriteriaType.LEADER_CRITERIA.value,
                maxScore = 20
            )
            val evaluations = listOf(
                // s_y and s_a tie on score (overall = 4.0) -> s_a ("أمين") must precede s_y ("يوسف")
                ScoutEvaluation(
                    id = "e1",
                    scoutId = "s_y",
                    activityId = "TERM_1",
                    leaderId = "l1",
                    criteriaScores = mapOf("c_leader" to 16)
                ),
                ScoutEvaluation(
                    id = "e2",
                    scoutId = "s_a",
                    activityId = "TERM_1",
                    leaderId = "l1",
                    criteriaScores = mapOf("c_leader" to 16)
                ),
                // s_b has highest score (20 -> overall = 5.0) -> must be rank 1
                ScoutEvaluation(
                    id = "e3",
                    scoutId = "s_b",
                    activityId = "TERM_1",
                    leaderId = "l1",
                    criteriaScores = mapOf("c_leader" to 20)
                )
            )

            val scoutRepo = mock(ScoutRepository::class.java)
            val attendanceRepo = mock(AttendanceRepository::class.java)
            val evaluationRepo = mock(EvaluationRepository::class.java)
            val settingsRepo = mock(SettingsRepository::class.java)
            val progressRepo = mock(ProgressRepository::class.java)
            val hobbyRepo = mock(HobbyBadgeRepository::class.java)

            `when`(scoutRepo.observeScouts()).thenReturn(flowOf(scouts))
            `when`(attendanceRepo.getTrainingMeetingsRegister(anyLong())).thenReturn(flowOf(emptyList()))
            `when`(settingsRepo.observePointsSettings()).thenReturn(flowOf(AttendancePointsSettings()))
            `when`(evaluationRepo.observeAllEvaluations()).thenReturn(flowOf(evaluations))
            `when`(evaluationRepo.observeCriteria()).thenReturn(flowOf(listOf(leaderCriterion)))
            `when`(progressRepo.observeAllScoutBadges()).thenReturn(flowOf(emptyList()))
            `when`(progressRepo.observeAllRequirements()).thenReturn(flowOf(emptyList()))
            `when`(hobbyRepo.observeAllHobbyBadgesGranted()).thenReturn(flowOf(emptyList()))

            val vm = EvaluationMatrixViewModel(
                scoutRepository = scoutRepo,
                attendanceRepository = attendanceRepo,
                evaluationRepository = evaluationRepo,
                settingsRepository = settingsRepo,
                progressRepository = progressRepo,
                hobbyBadgeRepository = hobbyRepo
            )

            val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.uiState.collect {}
            }
            advanceUntilIdle()

            val rows = vm.uiState.value.rows
            assertEquals(listOf("s_b", "s_a", "s_y"), rows.map { it.scoutId })
            assertEquals(listOf(1, 2, 3), rows.map { it.rank })
            collectJob.cancel()
        }

    // -------------------------------------------------------------------------
    // BUG 2: observeScoutDebts excludes orphaned subs, offsets creditBalance, filters settled scouts
    // -------------------------------------------------------------------------

    @Test
    fun `observeScoutDebts excludes orphaned subscriptions, reconciles creditBalance, and filters settled scouts`() =
        runTest(testDispatcher) {
            val financeDataSource = mock(FinanceFirestoreDataSource::class.java)
            val scoutDataSource = mock(ScoutFirestoreDataSource::class.java)
            val activityLogDataSource = mock(ActivityLogDataSource::class.java)
            val authRepo = mock(AuthRepository::class.java)
            val firestore = mock(FirebaseFirestore::class.java)

            val activitiesCol = mock(CollectionReference::class.java)
            val validActDoc1 = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("act_valid_1") }
            val validActDoc2 = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("act_valid_2") }
            val listenerReg = mock(ListenerRegistration::class.java)

            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val querySnap = mock(QuerySnapshot::class.java)
                `when`(querySnap.documents).thenReturn(listOf(validActDoc1, validActDoc2))
                listener.onEvent(querySnap, null)
                listenerReg
            }

            val scouts = listOf(
                // 1. Only orphaned debt -> must not appear
                Scout(id = "s_orphan", name = "عمر", surname = "مختار", status = Scout.STATUS_ACTIVE, creditBalance = 0),
                // 2. Settled across all valid subs -> must not appear
                Scout(id = "s_settled", name = "بلال", surname = "سالم", status = Scout.STATUS_ACTIVE, creditBalance = 0),
                // 3. Debt fully offset by creditBalance -> netDebt = 0, must not appear
                Scout(id = "s_credit_zero", name = "كريم", surname = "هادي", status = Scout.STATUS_ACTIVE, creditBalance = 50),
                // 4. Debt partially offset by creditBalance -> appears with netDebt and original unpaidActivitiesCount
                Scout(id = "s_partial_credit", name = "أحمد", surname = "نور", status = Scout.STATUS_ACTIVE, creditBalance = 25),
                // 5. Valid debt + orphaned debt -> only valid debt counted
                Scout(id = "s_real_debt", name = "يوسف", surname = "زياد", status = Scout.STATUS_ACTIVE, creditBalance = 0),
                // 6. Archived scout -> excluded
                Scout(id = "s_archived", name = "سمير", surname = "قديم", status = Scout.STATUS_ARCHIVED, creditBalance = 0)
            )

            val subscriptions = listOf(
                FinanceSubscription(
                    id = "act_deleted_s_orphan",
                    scoutId = "s_orphan",
                    scoutFullName = "عمر مختار",
                    activityId = "act_deleted",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 0,
                    debtAmount = 100
                ),
                FinanceSubscription(
                    id = "act_valid_1_s_settled",
                    scoutId = "s_settled",
                    scoutFullName = "بلال سالم",
                    activityId = "act_valid_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 50,
                    paidAmount = 50,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_valid_2_s_settled",
                    scoutId = "s_settled",
                    scoutFullName = "بلال سالم",
                    activityId = "act_valid_2",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 30,
                    paidAmount = 30,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_valid_1_s_credit_zero",
                    scoutId = "s_credit_zero",
                    scoutFullName = "كريم هادي",
                    activityId = "act_valid_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 60,
                    paidAmount = 10,
                    debtAmount = 50
                ),
                FinanceSubscription(
                    id = "act_valid_1_s_partial_credit",
                    scoutId = "s_partial_credit",
                    scoutFullName = "أحمد نور",
                    activityId = "act_valid_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 60,
                    paidAmount = 10,
                    debtAmount = 50
                ),
                FinanceSubscription(
                    id = "act_valid_2_s_partial_credit",
                    scoutId = "s_partial_credit",
                    scoutFullName = "أحمد نور",
                    activityId = "act_valid_2",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 40,
                    paidAmount = 0,
                    debtAmount = 40
                ),
                FinanceSubscription(
                    id = "act_valid_1_s_real_debt",
                    scoutId = "s_real_debt",
                    scoutFullName = "يوسف زياد",
                    activityId = "act_valid_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 80,
                    paidAmount = 0,
                    debtAmount = 80
                ),
                FinanceSubscription(
                    id = "act_deleted_s_real_debt",
                    scoutId = "s_real_debt",
                    scoutFullName = "يوسف زياد",
                    activityId = "act_deleted",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 200,
                    paidAmount = 0,
                    debtAmount = 200
                ),
                FinanceSubscription(
                    id = "act_valid_1_s_archived",
                    scoutId = "s_archived",
                    scoutFullName = "سمير قديم",
                    activityId = "act_valid_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 70,
                    paidAmount = 0,
                    debtAmount = 70
                )
            )

            `when`(financeDataSource.observeAllSubscriptions()).thenReturn(flowOf(subscriptions))
            `when`(scoutDataSource.observeScouts()).thenReturn(flowOf(scouts))

            val repo = FinanceRepositoryImpl(
                dataSource = financeDataSource,
                scoutDataSource = scoutDataSource,
                activityLogDataSource = activityLogDataSource,
                authRepository = authRepo,
                firestore = firestore
            )

            val debts = repo.observeScoutDebts().first()

            assertEquals(listOf("s_real_debt", "s_partial_credit"), debts.map { it.scoutId })

            val realDebt = debts[0]
            assertEquals(80, realDebt.totalRequired)
            assertEquals(0, realDebt.totalPaid)
            assertEquals(80, realDebt.totalDebt)
            assertEquals(1, realDebt.unpaidActivitiesCount)

            val partialCredit = debts[1]
            assertEquals(100, partialCredit.totalRequired)
            assertEquals(10, partialCredit.totalPaid)
            assertEquals(65, partialCredit.totalDebt) // (50 + 40) - 25 creditBalance
            assertEquals(2, partialCredit.unpaidActivitiesCount) // Unchanged count of unpaid subs

            verify(listenerReg).remove()
        }
}
