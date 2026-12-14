package com.example

import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.auth.AuthRepository
import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.ScoutDebt
import com.example.domain.finance.SubscriptionStatus
import com.example.domain.scout.Scout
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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchAJBugsTest {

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

    @Test
    fun `observeScoutDebts computes algorithmic netDebt across activities and creditBalance cleanly`() =
        runTest(testDispatcher) {
            val financeDataSource = mock(FinanceFirestoreDataSource::class.java)
            val scoutDataSource = mock(ScoutFirestoreDataSource::class.java)
            val activityLogDataSource = mock(ActivityLogDataSource::class.java)
            val authRepo = mock(AuthRepository::class.java)
            val firestore = mock(FirebaseFirestore::class.java)

            val activitiesCol = mock(CollectionReference::class.java)
            val act1Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("act_1") }
            val act2Doc = mock(DocumentSnapshot::class.java).apply { `when`(id).thenReturn("act_2") }
            val listenerReg = mock(ListenerRegistration::class.java)

            `when`(firestore.collection("activities")).thenReturn(activitiesCol)
            `when`(activitiesCol.addSnapshotListener(any())).thenAnswer { inv ->
                @Suppress("UNCHECKED_CAST")
                val listener = inv.getArgument<EventListener<QuerySnapshot>>(0)
                val querySnap = mock(QuerySnapshot::class.java)
                `when`(querySnap.documents).thenReturn(listOf(act1Doc, act2Doc))
                listener.onEvent(querySnap, null)
                listenerReg
            }

            val scouts = listOf(
                // 1. required=200, paid=200, creditBalance=0 -> netDebt=0 (excluded)
                Scout(id = "s_exact", name = "عمر", surname = "الأول", status = Scout.STATUS_ACTIVE, creditBalance = 0),
                // 2. required=200, paid=150, creditBalance=50 -> netDebt=0 (excluded)
                Scout(id = "s_credit_covers", name = "كريم", surname = "الثاني", status = Scout.STATUS_ACTIVE, creditBalance = 50),
                // 3. required=200, paid=150, creditBalance=20 -> netDebt=30 (included with creditBalance=20)
                Scout(id = "s_credit_partial", name = "أحمد", surname = "الثالث", status = Scout.STATUS_ACTIVE, creditBalance = 20),
                // 4a. Overpayment in act_1 (req=100, paid=150) + unpaid in act_2 (req=100, paid=50) -> netDebt=0 (excluded)
                Scout(id = "s_overpay_covered", name = "بلال", surname = "الرابع", status = Scout.STATUS_ACTIVE, creditBalance = 0),
                // 4b. Overpayment in act_1 (req=100, paid=130) + unpaid in act_2 (req=100, paid=0) -> netDebt=70 (included)
                Scout(id = "s_overpay_partial", name = "يوسف", surname = "الخامس", status = Scout.STATUS_ACTIVE, creditBalance = 0)
            )

            val subscriptions = listOf(
                // 1. s_exact: req=200, paid=200 (also tests per-activity split 100/150 + 100/50)
                FinanceSubscription(
                    id = "act_1_s_exact",
                    scoutId = "s_exact",
                    scoutFullName = "عمر الأول",
                    activityId = "act_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 150,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_2_s_exact",
                    scoutId = "s_exact",
                    scoutFullName = "عمر الأول",
                    activityId = "act_2",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 50,
                    debtAmount = 50
                ),
                // 2. s_credit_covers: req=200, paid=150, credit=50
                FinanceSubscription(
                    id = "act_1_s_credit_covers",
                    scoutId = "s_credit_covers",
                    scoutFullName = "كريم الثاني",
                    activityId = "act_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 200,
                    paidAmount = 150,
                    debtAmount = 50
                ),
                // 3. s_credit_partial: req=200, paid=150, credit=20
                FinanceSubscription(
                    id = "act_1_s_credit_partial",
                    scoutId = "s_credit_partial",
                    scoutFullName = "أحمد الثالث",
                    activityId = "act_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 200,
                    paidAmount = 150,
                    debtAmount = 50
                ),
                // 4a. s_overpay_covered: act_1 overpaid by 50, act_2 unpaid by 50
                FinanceSubscription(
                    id = "act_1_s_overpay_covered",
                    scoutId = "s_overpay_covered",
                    scoutFullName = "بلال الرابع",
                    activityId = "act_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 150,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_2_s_overpay_covered",
                    scoutId = "s_overpay_covered",
                    scoutFullName = "بلال الرابع",
                    activityId = "act_2",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 50,
                    debtAmount = 50
                ),
                // 4b. s_overpay_partial: act_1 overpaid by 30 (130 paid for 100 req), act_2 unpaid 100 -> netDebt = 70
                FinanceSubscription(
                    id = "act_1_s_overpay_partial",
                    scoutId = "s_overpay_partial",
                    scoutFullName = "يوسف الخامس",
                    activityId = "act_1",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 130,
                    debtAmount = 0
                ),
                FinanceSubscription(
                    id = "act_2_s_overpay_partial",
                    scoutId = "s_overpay_partial",
                    scoutFullName = "يوسف الخامس",
                    activityId = "act_2",
                    attendanceStatus = SubscriptionStatus.PRESENT,
                    requiredAmount = 100,
                    paidAmount = 0,
                    debtAmount = 100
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

            // Sorted by netDebt descending: s_overpay_partial (70), s_credit_partial (30)
            assertEquals(listOf("s_overpay_partial", "s_credit_partial"), debts.map { it.scoutId })

            val overpayPartial = debts[0]
            assertEquals(200, overpayPartial.totalRequired)
            assertEquals(130, overpayPartial.totalPaid)
            assertEquals(0, overpayPartial.creditBalance)
            assertEquals(70, overpayPartial.totalDebt)

            val creditPartial = debts[1]
            assertEquals(200, creditPartial.totalRequired)
            assertEquals(150, creditPartial.totalPaid)
            assertEquals(20, creditPartial.creditBalance)
            assertEquals(30, creditPartial.totalDebt)

            verify(listenerReg).remove()
        }

    @Test
    fun `ScoutDebt creditBalance defaults to zero and Detailed Debts PDF renders advance credit column, summary, and totals`() {
        val defaultDebt = ScoutDebt(
            scoutId = "s1",
            scoutFullName = "شبل تجريبي",
            totalRequired = 200,
            totalPaid = 100,
            totalDebt = 100,
            unpaidActivitiesCount = 1
        )
        assertEquals(0, defaultDebt.creditBalance)

        val mainJavaDir = resolveMainJavaDir()
        val pdfExporterText = File(mainJavaDir, "com/example/presentation/reports/PdfExporter.kt").readText()

        val exportFn = extractFunctionBlock(pdfExporterText, "fun exportDetailedDebtsPdf(")
        assertTrue(exportFn.contains("val totalCreditBalanceSum = filteredDebts.sumOf { it.creditBalance }"))
        assertTrue(exportFn.contains("totalCreditBalance = totalCreditBalanceSum"))
        assertTrue(exportFn.contains("val debtDiff = b.totalDebt.compareTo(a.totalDebt)"))
        assertTrue(exportFn.contains("ScoutSorter.compareNames(a.scoutFullName, b.scoutFullName)"))

        val drawFn = extractFunctionBlock(pdfExporterText, "private fun drawDetailedDebtsPage(")
        // Summary card shows advance credit only when > 0
        assertTrue(drawFn.contains("if (totalCreditBalance > 0)"))
        assertTrue(drawFn.contains("إجمالي الرصيد المقدم: \$totalCreditBalance دج"))

        // Column order in header: اسم الشبل | المطلوب | المدفوع | الرصيد المقدم | الدين المستحق
        val idxName = drawFn.indexOf("canvas.drawText(\"اسم \${terms.scoutSingularDefinite}\"")
        val idxReq = drawFn.indexOf("canvas.drawText(\"المطلوب\"")
        val idxPaid = drawFn.indexOf("canvas.drawText(\"المدفوع\"")
        val idxCredit = drawFn.indexOf("canvas.drawText(\"الرصيد المقدم\"")
        val idxDebt = drawFn.indexOf("canvas.drawText(\"الدين المستحق\"")
        assertTrue(idxName in 0 until idxReq)
        assertTrue(idxReq < idxPaid)
        assertTrue(idxPaid < idxCredit)
        assertTrue(idxCredit < idxDebt)

        // Row & totals row values include creditBalance and all column sums
        assertTrue(drawFn.contains("\${debt.creditBalance} دج"))
        assertTrue(drawFn.contains("\"\$totalRequired دج\""))
        assertTrue(drawFn.contains("\"\$totalPaid دج\""))
        assertTrue(drawFn.contains("\"\$totalCreditBalance دج\""))
        assertTrue(drawFn.contains("\"\$totalDebt دج\""))
    }
}
