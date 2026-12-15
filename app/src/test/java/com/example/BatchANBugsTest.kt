package com.example

import com.example.domain.finance.FinanceSubscription
import com.example.domain.finance.ScoutDebt
import com.example.presentation.reports.PdfExporter
import com.example.presentation.scout.shouldShowCoveredByCreditBadge
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchANBugsTest {

    private fun resolveMainJavaDir(): File {
        val candidates = listOf(
            File("app/src/main/java"),
            File("src/main/java")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate main java directory from ${File(".").absolutePath}")
    }

    // -------------------------------------------------------------------------
    // M4: Covered-by-credit badge condition in ScoutDebtSummaryCard
    // -------------------------------------------------------------------------

    @Test
    fun `M4 covered-by-credit badge shows only when netDebt is zero, creditBalance gt 0, and unpaid subs gt 0`() {
        val unpaidSubs = listOf(
            FinanceSubscription(
                id = "a1_s1",
                scoutId = "s1",
                activityId = "a1",
                requiredAmount = 100,
                paidAmount = 40,
                debtAmount = 60
            )
        )
        val unpaidCount = unpaidSubs.count { it.debtAmount > 0 }
        assertEquals(1, unpaidCount)

        // 1. netDebt == 0 (debt == null) && creditBalance > 0 && unpaidSubscriptionsCount > 0 -> badge shown
        assertTrue(
            shouldShowCoveredByCreditBadge(
                debt = null,
                creditBalance = 60,
                unpaidSubscriptionsCount = unpaidCount
            )
        )

        // 2. netDebt == 0 (debt == null) && creditBalance > 0 && unpaidSubscriptionsCount == 0 -> settled in full, NO badge
        assertFalse(
            shouldShowCoveredByCreditBadge(
                debt = null,
                creditBalance = 60,
                unpaidSubscriptionsCount = 0
            )
        )

        // 3. netDebt > 0 (debt != null) -> normal debt display, NO badge
        val remainingDebt = ScoutDebt(
            scoutId = "s1",
            scoutFullName = "أمين صالح",
            totalRequired = 100,
            totalPaid = 40,
            totalDebt = 20,
            unpaidActivitiesCount = 1,
            creditBalance = 40
        )
        assertFalse(
            shouldShowCoveredByCreditBadge(
                debt = remainingDebt,
                creditBalance = 40,
                unpaidSubscriptionsCount = unpaidCount
            )
        )

        // 4. creditBalance == 0 -> NO badge even with unpaid subs
        assertFalse(
            shouldShowCoveredByCreditBadge(
                debt = null,
                creditBalance = 0,
                unpaidSubscriptionsCount = unpaidCount
            )
        )
    }

    // -------------------------------------------------------------------------
    // M3: PdfExporter attendance form archived-scouts footer & AttendanceViewModel KDoc
    // -------------------------------------------------------------------------

    @Test
    fun `M3 PdfExporter attendanceFormFooterText returns expected Arabic archived scouts notice`() {
        assertEquals(
            "ملاحظة: الأشبال المؤرشفون غير مشمولين في هذه الاستمارة.",
            PdfExporter.attendanceFormFooterText()
        )

        val mainJavaDir = resolveMainJavaDir()
        val pdfText = File(mainJavaDir, "com/example/presentation/reports/PdfExporter.kt").readText()
        val fnStart = pdfText.indexOf("fun exportAttendanceFormPdf(")
        assertTrue(fnStart >= 0)
        val fnEnd = pdfText.indexOf("internal fun isAttendedStatusForReport(", fnStart)
        assertTrue(fnEnd > fnStart)
        val fnBody = pdfText.substring(fnStart, fnEnd)
        assertTrue(fnBody.contains("attendanceFormFooterText()"))
        assertTrue(fnBody.contains("color = Color.GRAY"))

        val vmText = File(mainJavaDir, "com/example/presentation/attendance/AttendanceViewModel.kt").readText()
        assertTrue(
            vmText.contains(
                "Archived scouts are not included in the attendance form; they are filtered out upstream"
            )
        )
    }

    // -------------------------------------------------------------------------
    // M2: ActivityRepositoryImpl rollback ordering documentation check
    // -------------------------------------------------------------------------

    @Test
    fun `M2 ActivityRepositoryImpl documents ADVANCE_PAYMENT and DEBT_PAYMENT separate transactions`() {
        val mainJavaDir = resolveMainJavaDir()
        val repoText = File(mainJavaDir, "com/example/data/activity/ActivityRepositoryImpl.kt").readText()
        assertTrue(repoText.contains("ADVANCE_PAYMENT rollback and DEBT_PAYMENT rollback are performed in separate transactions"))
        assertTrue(repoText.contains("AlreadyRolledBackOrMissing"))
    }
}
