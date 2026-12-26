package com.example

import com.example.domain.academic.AcademicReportRow
import com.example.domain.academic.AcademicResultsRules
import com.example.domain.academic.AcademicResultsSortMode
import com.example.domain.scout.Scout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatchAQSortNormalizationTest {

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
    fun `normalizedAverage handles valid values nulls non-finite values and non-positive maxScale`() {
        assertEquals(0.9, AcademicResultsRules.normalizedAverage(9.0, 10)!!, 0.0001)
        assertEquals(0.6, AcademicResultsRules.normalizedAverage(12.0, 20)!!, 0.0001)
        assertNull(AcademicResultsRules.normalizedAverage(null, 10))
        assertNull(AcademicResultsRules.normalizedAverage(9.0, 0))
        assertNull(AcademicResultsRules.normalizedAverage(9.0, -5))
        assertNull(AcademicResultsRules.normalizedAverage(Double.NaN, 10))
        assertNull(AcademicResultsRules.normalizedAverage(Double.POSITIVE_INFINITY, 10))
        assertNull(AcademicResultsRules.normalizedAverage(Double.NEGATIVE_INFINITY, 20))
    }

    @Test
    fun `BY_AVERAGE sorts cross-scale rows by normalized percentage so 9 of 10 precedes 12 of 20`() {
        val primary = AcademicReportRow(
            scout = scout("A", "أحمد", stage = "PRIMARY", levelCode = "P4"),
            term1 = 9.0,
            maxScale = 10
        )
        val middle = AcademicReportRow(
            scout = scout("B", "بلال", stage = "MIDDLE", levelCode = "M1"),
            term1 = 12.0,
            maxScale = 20
        )

        val sorted = AcademicResultsRules.sortReportRows(
            listOf(middle, primary),
            AcademicResultsSortMode.BY_AVERAGE
        )
        assertEquals(listOf("A", "B"), sorted.map { it.scout.id })
    }

    @Test
    fun `BY_AVERAGE tie-breaks equal normalized ratios alphabetically`() {
        val primary = AcademicReportRow(
            scout = scout("A", "أحمد", stage = "PRIMARY", levelCode = "P4"),
            term1 = 8.0,
            maxScale = 10
        )
        val middle = AcademicReportRow(
            scout = scout("B", "بلال", stage = "MIDDLE", levelCode = "M1"),
            term1 = 16.0,
            maxScale = 20
        )

        val sorted = AcademicResultsRules.sortReportRows(
            listOf(middle, primary),
            AcademicResultsSortMode.BY_AVERAGE
        )
        assertEquals(listOf("A", "B"), sorted.map { it.scout.id })
    }

    @Test
    fun `BY_AVERAGE places rows with maxScale less than or equal to 0 at the end safely`() {
        val invalidScale = AcademicReportRow(
            scout = scout("A", "أحمد", stage = "PRIMARY", levelCode = "P4"),
            term1 = 9.0,
            maxScale = 0
        )
        val valid = AcademicReportRow(
            scout = scout("B", "بلال", stage = "PRIMARY", levelCode = "P4"),
            term1 = 5.0,
            maxScale = 10
        )

        val sorted = AcademicResultsRules.sortReportRows(
            listOf(invalidScale, valid),
            AcademicResultsSortMode.BY_AVERAGE
        )
        assertEquals(listOf("B", "A"), sorted.map { it.scout.id })
    }

    @Test
    fun `BY_AVERAGE places rows with null lastEnteredTermAverage at the end`() {
        val noTerms = AcademicReportRow(
            scout = scout("A", "أحمد", stage = "PRIMARY", levelCode = "P4"),
            term1 = null,
            maxScale = 10
        )
        val withTerm = AcademicReportRow(
            scout = scout("B", "بلال", stage = "PRIMARY", levelCode = "P4"),
            term1 = 7.0,
            maxScale = 10
        )

        val sorted = AcademicResultsRules.sortReportRows(
            listOf(noTerms, withTerm),
            AcademicResultsSortMode.BY_AVERAGE
        )
        assertEquals(listOf("B", "A"), sorted.map { it.scout.id })
    }

    @Test
    fun `BY_LEVEL_AND_AVERAGE preserves level order and normalizes within level`() {
        val p2High = AcademicReportRow(
            scout = scout("P2H", "يوسف", stage = "PRIMARY", levelCode = "P2"),
            term1 = 9.0,
            maxScale = 10
        )
        val p2Low = AcademicReportRow(
            scout = scout("P2L", "أحمد", stage = "PRIMARY", levelCode = "P2"),
            term1 = 5.0,
            maxScale = 10
        )
        val p3 = AcademicReportRow(
            scout = scout("P3", "بلال", stage = "PRIMARY", levelCode = "P3"),
            term1 = 9.5,
            maxScale = 10
        )

        val sorted = AcademicResultsRules.sortReportRows(
            listOf(p3, p2Low, p2High),
            AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE
        )
        assertEquals(listOf("P2H", "P2L", "P3"), sorted.map { it.scout.id })
    }

    @Test
    fun `BY_LEVEL_AND_AVERAGE normalizes defensively when rows in same level have different maxScale`() {
        val primaryScale = AcademicReportRow(
            scout = scout("P2_10", "يوسف", stage = "PRIMARY", levelCode = "P2"),
            term1 = 9.0,
            maxScale = 10 // 0.90
        )
        val mismatchedEmptyStage = AcademicReportRow(
            scout = scout("P2_20", "أحمد", stage = "", levelCode = "P2"),
            term1 = 12.0,
            maxScale = 20 // 0.60
        )

        val sorted = AcademicResultsRules.sortReportRows(
            listOf(mismatchedEmptyStage, primaryScale),
            AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE
        )
        assertEquals(listOf("P2_10", "P2_20"), sorted.map { it.scout.id })
    }

    @Test
    fun `BY_LEVEL_AND_GENERAL_AVERAGE remains unchanged using raw annualAverage and alphabetical tie-break`() {
        val primaryScale = AcademicReportRow(
            scout = scout("A", "بلال", stage = "PRIMARY", levelCode = "P2"),
            term1 = 9.0,
            term2 = 9.0,
            term3 = 9.0,
            maxScale = 10 // raw 9.0, ratio 0.90
        )
        val emptyStageScale20 = AcademicReportRow(
            scout = scout("B", "أحمد", stage = "", levelCode = "P2"),
            term1 = 12.0,
            term2 = 12.0,
            term3 = 12.0,
            maxScale = 20 // raw 12.0, ratio 0.60
        )

        // Because BY_LEVEL_AND_GENERAL_AVERAGE is NOT normalized, raw 12.0 precedes raw 9.0
        val sortedCross = AcademicResultsRules.sortReportRows(
            listOf(primaryScale, emptyStageScale20),
            AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE
        )
        assertEquals(listOf("B", "A"), sortedCross.map { it.scout.id })

        // Tie-break remains alphabetical
        val tieB = AcademicReportRow(
            scout = scout("T2", "بلال", stage = "PRIMARY", levelCode = "P2"),
            term1 = 8.0,
            term2 = 8.0,
            term3 = 8.0,
            maxScale = 10
        )
        val tieA = AcademicReportRow(
            scout = scout("T1", "أحمد", stage = "PRIMARY", levelCode = "P2"),
            term1 = 8.0,
            term2 = 8.0,
            term3 = 8.0,
            maxScale = 10
        )
        val sortedTie = AcademicResultsRules.sortReportRows(
            listOf(tieB, tieA),
            AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE
        )
        assertEquals(listOf("T1", "T2"), sortedTie.map { it.scout.id })
    }
}
