package com.example

import com.example.domain.academic.AcademicReportHelpers
import com.example.domain.academic.AcademicReportRow
import com.example.domain.academic.AcademicResultsRules
import com.example.domain.academic.AcademicResultsSortMode
import com.example.domain.scout.Scout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchAP2BugsTest {

    private fun scout(
        id: String,
        name: String,
        surname: String = "بن علي",
        stage: String = "PRIMARY",
        levelCode: String = "P3"
    ) = Scout(
        id = id,
        name = name,
        surname = surname,
        academicStage = stage,
        academicLevelCode = levelCode
    )

    @Test
    fun `lastEnteredTermAverage returns highest-numbered non-null term and excludes certificate`() {
        val s = scout("s1", "أحمد")

        assertEquals(7.0, AcademicReportRow(s, term1 = 7.0, term2 = null, term3 = null).lastEnteredTermAverage!!, 0.0001)
        assertEquals(8.5, AcademicReportRow(s, term1 = 7.0, term2 = 8.5, term3 = null).lastEnteredTermAverage!!, 0.0001)
        assertEquals(9.0, AcademicReportRow(s, term1 = 7.0, term2 = 8.5, term3 = 9.0).lastEnteredTermAverage!!, 0.0001)
        assertNull(AcademicReportRow(s, term1 = null, term2 = null, term3 = null, certificate = 15.0).lastEnteredTermAverage)
        assertEquals(9.0, AcademicReportRow(s, term1 = null, term2 = null, term3 = 9.0).lastEnteredTermAverage!!, 0.0001)
    }

    @Test
    fun `BY_AVERAGE sorts by lastEnteredTermAverage descending with nulls last and alphabetical tie-break`() {
        // Case 1: term1 7 vs 9 -> B (9) before A (7)
        val a1 = AcademicReportRow(scout("A", "أحمد"), term1 = 7.0)
        val b1 = AcademicReportRow(scout("B", "بلال"), term1 = 9.0)
        assertEquals(
            listOf("B", "A"),
            AcademicResultsRules.sortReportRows(listOf(a1, b1), AcademicResultsSortMode.BY_AVERAGE).map { it.scout.id }
        )

        // Case 2: A term1=7, term2=8.5 (last=8.5); B term1=9 (last=9) -> B before A
        val a2 = AcademicReportRow(scout("A", "أحمد"), term1 = 7.0, term2 = 8.5)
        val b2 = AcademicReportRow(scout("B", "بلال"), term1 = 9.0)
        assertEquals(
            listOf("B", "A"),
            AcademicResultsRules.sortReportRows(listOf(a2, b2), AcademicResultsSortMode.BY_AVERAGE).map { it.scout.id }
        )

        // Case 3: Tie in last entered term (9 vs 9) -> alphabetical (أحمد before بلال)
        val a3 = AcademicReportRow(scout("A", "أحمد"), term1 = 7.0, term3 = 9.0)
        val b3 = AcademicReportRow(scout("B", "بلال"), term1 = 8.0, term2 = 9.0, term3 = null)
        assertEquals(
            listOf("A", "B"),
            AcademicResultsRules.sortReportRows(listOf(b3, a3), AcademicResultsSortMode.BY_AVERAGE).map { it.scout.id }
        )

        // Case 4: No terms vs term1=5 -> B before A (null last)
        val a4 = AcademicReportRow(scout("A", "أحمد"))
        val b4 = AcademicReportRow(scout("B", "بلال"), term1 = 5.0)
        assertEquals(
            listOf("B", "A"),
            AcademicResultsRules.sortReportRows(listOf(a4, b4), AcademicResultsSortMode.BY_AVERAGE).map { it.scout.id }
        )
    }

    @Test
    fun `BY_LEVEL_AND_AVERAGE sorts by level order then lastEnteredTermAverage descending with nulls last`() {
        // Same level: term1 7 vs 9 -> B before A
        val a1 = AcademicReportRow(scout("A", "أحمد", levelCode = "P3"), term1 = 7.0)
        val b1 = AcademicReportRow(scout("B", "بلال", levelCode = "P3"), term1 = 9.0)
        assertEquals(
            listOf("B", "A"),
            AcademicResultsRules.sortReportRows(listOf(a1, b1), AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE).map { it.scout.id }
        )

        // Same level: A term1=7 (last=7), B term1=7, term2=8 (last=8) -> B before A
        val a2 = AcademicReportRow(scout("A", "أحمد", levelCode = "P3"), term1 = 7.0)
        val b2 = AcademicReportRow(scout("B", "بلال", levelCode = "P3"), term1 = 7.0, term2 = 8.0)
        assertEquals(
            listOf("B", "A"),
            AcademicResultsRules.sortReportRows(listOf(a2, b2), AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE).map { it.scout.id }
        )

        // Different levels: P2 before P3 regardless of average
        val p2 = AcademicReportRow(scout("P2", "يوسف", levelCode = "P2"), term1 = 6.0)
        val p3 = AcademicReportRow(scout("P3", "أحمد", levelCode = "P3"), term1 = 9.5)
        assertEquals(
            listOf("P2", "P3"),
            AcademicResultsRules.sortReportRows(listOf(p3, p2), AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE).map { it.scout.id }
        )

        // Same level: non-null before null
        val withTerm = AcademicReportRow(scout("W", "يوسف", levelCode = "M1"), term1 = 10.0)
        val noTerm = AcademicReportRow(scout("N", "أحمد", levelCode = "M1"))
        assertEquals(
            listOf("W", "N"),
            AcademicResultsRules.sortReportRows(listOf(noTerm, withTerm), AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE).map { it.scout.id }
        )

        // Same level: both null -> alphabetical
        val n1 = AcademicReportRow(scout("1", "يوسف", levelCode = "M1"))
        val n2 = AcademicReportRow(scout("2", "أحمد", levelCode = "M1"))
        assertEquals(
            listOf("2", "1"),
            AcademicResultsRules.sortReportRows(listOf(n1, n2), AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE).map { it.scout.id }
        )
    }

    @Test
    fun `BY_LEVEL_AND_GENERAL_AVERAGE uses strict annualAverage with nulls last within level`() {
        // Same level: all 3 terms (annualAverage 8.0) before partial terms (annualAverage null)
        val full = AcademicReportRow(scout("F", "يوسف", levelCode = "P4"), term1 = 7.0, term2 = 8.0, term3 = 9.0)
        val partial = AcademicReportRow(scout("P", "أحمد", levelCode = "P4"), term1 = 9.5)
        assertEquals(
            listOf("F", "P"),
            AcademicResultsRules.sortReportRows(listOf(partial, full), AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE).map { it.scout.id }
        )

        // Same level: annualAverage 9.0 before 8.0
        val avg8 = AcademicReportRow(scout("A8", "أحمد", levelCode = "P4"), term1 = 8.0, term2 = 8.0, term3 = 8.0)
        val avg9 = AcademicReportRow(scout("A9", "بلال", levelCode = "P4"), term1 = 9.0, term2 = 9.0, term3 = 9.0)
        assertEquals(
            listOf("A9", "A8"),
            AcademicResultsRules.sortReportRows(listOf(avg8, avg9), AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE).map { it.scout.id }
        )

        // Same level: both null annualAverage -> alphabetical
        val pn1 = AcademicReportRow(scout("1", "يوسف", levelCode = "P4"), term1 = 9.0)
        val pn2 = AcademicReportRow(scout("2", "أحمد", levelCode = "P4"), term1 = 5.0)
        assertEquals(
            listOf("2", "1"),
            AcademicResultsRules.sortReportRows(listOf(pn1, pn2), AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE).map { it.scout.id }
        )

        // Different levels: P2 (even null annualAverage) before P3
        val p2Null = AcademicReportRow(scout("P2", "يوسف", levelCode = "P2"), term1 = 7.0)
        val p3Full = AcademicReportRow(scout("P3", "أحمد", levelCode = "P3"), term1 = 9.0, term2 = 9.0, term3 = 9.0)
        assertEquals(
            listOf("P2", "P3"),
            AcademicResultsRules.sortReportRows(listOf(p3Full, p2Null), AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE).map { it.scout.id }
        )
    }

    @Test
    fun `annualAverage remains strict and returns null when fewer than 3 terms are present`() {
        val row = AcademicReportRow(scout("s1", "أحمد"), term1 = 7.0, term2 = null, term3 = null)
        assertNull(row.annualAverage)
    }

    @Test
    fun `shouldShowCertificateColumn returns true only when at least one M4 or S3 scout exists`() {
        val m4Rows = listOf(
            AcademicReportRow(scout("1", "أحمد", stage = "PRIMARY", levelCode = "P5")),
            AcademicReportRow(scout("2", "بلال", stage = "MIDDLE", levelCode = "M4"))
        )
        assertTrue(AcademicReportHelpers.shouldShowCertificateColumn(m4Rows))

        val s3Rows = listOf(
            AcademicReportRow(scout("1", "أحمد", stage = "HIGH", levelCode = "S1")),
            AcademicReportRow(scout("2", "بلال", stage = "HIGH", levelCode = "S3"))
        )
        assertTrue(AcademicReportHelpers.shouldShowCertificateColumn(s3Rows))

        val noEligibleRows = listOf(
            AcademicReportRow(scout("1", "أحمد", stage = "PRIMARY", levelCode = "P2")),
            AcademicReportRow(scout("2", "بلال", stage = "MIDDLE", levelCode = "M2"))
        )
        assertFalse(AcademicReportHelpers.shouldShowCertificateColumn(noEligibleRows))

        val m3Rows = listOf(
            AcademicReportRow(scout("1", "أحمد", stage = "MIDDLE", levelCode = "M3"))
        )
        assertFalse(AcademicReportHelpers.shouldShowCertificateColumn(m3Rows))
    }
}
