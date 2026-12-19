package com.example

import com.example.data.firestore.safeDouble
import com.example.data.firestore.safeNullableDouble
import com.example.domain.academic.AcademicReportRow
import com.example.domain.academic.AcademicResultsRules
import com.example.domain.academic.AcademicResultsSortMode
import com.example.domain.academic.AcademicTerms
import com.example.domain.common.AppTimeZone
import com.example.domain.scout.AcademicLevels
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutDeletionPolicy
import com.google.firebase.firestore.DocumentSnapshot
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class BatchAPBugsTest {

    @Test
    fun `maxGradeForStage returns 10 for PRIMARY and 20 for MIDDLE and HIGH`() {
        assertEquals(10, AcademicLevels.maxGradeForStage(AcademicLevels.STAGE_PRIMARY))
        assertEquals(20, AcademicLevels.maxGradeForStage(AcademicLevels.STAGE_MIDDLE))
        assertEquals(20, AcademicLevels.maxGradeForStage(AcademicLevels.STAGE_HIGH))
        assertEquals(10, Scout.maxGradeForStage(Scout.STAGE_PRIMARY))
        assertEquals(20, Scout.maxGradeForStage(Scout.STAGE_MIDDLE))
        assertEquals(20, Scout.maxGradeForStage(Scout.STAGE_HIGH))
    }

    @Test
    fun `levelsForStage returns expected Algerian school levels`() {
        assertEquals(
            listOf("P2", "P3", "P4", "P5"),
            AcademicLevels.levelsForStage(AcademicLevels.STAGE_PRIMARY)
        )
        assertEquals(
            listOf("M1", "M2", "M3", "M4"),
            AcademicLevels.levelsForStage(AcademicLevels.STAGE_MIDDLE)
        )
        assertEquals(
            listOf("S1", "S2", "S3"),
            AcademicLevels.levelsForStage(AcademicLevels.STAGE_HIGH)
        )
        assertTrue(AcademicLevels.levelsForStage("").isEmpty())
    }

    @Test
    fun `arabicLabelForLevel returns expected Arabic labels`() {
        assertEquals("الثانية ابتدائي", AcademicLevels.arabicLabelForLevel("P2"))
        assertEquals("الأولى متوسط", AcademicLevels.arabicLabelForLevel("M1"))
        assertEquals("الثالثة ثانوي", AcademicLevels.arabicLabelForLevel("S3"))
        assertEquals("", AcademicLevels.arabicLabelForLevel(""))
    }

    @Test
    fun `computeCurrentSchoolYear follows Sept 1 boundary in Algiers timezone`() {
        val nov2025 = LocalDateTime.of(2025, 11, 15, 10, 0)
            .atZone(AppTimeZone.ZONE_ID).toInstant().toEpochMilli()
        assertEquals("2025/2026", AcademicResultsRules.computeCurrentSchoolYear(nov2025))

        val mar2026 = LocalDateTime.of(2026, 3, 10, 12, 0)
            .atZone(AppTimeZone.ZONE_ID).toInstant().toEpochMilli()
        assertEquals("2025/2026", AcademicResultsRules.computeCurrentSchoolYear(mar2026))

        val aug31_2026 = LocalDateTime.of(2026, 8, 31, 23, 59)
            .atZone(AppTimeZone.ZONE_ID).toInstant().toEpochMilli()
        assertEquals("2025/2026", AcademicResultsRules.computeCurrentSchoolYear(aug31_2026))

        val sept1_2026 = LocalDateTime.of(2026, 9, 1, 0, 0)
            .atZone(AppTimeZone.ZONE_ID).toInstant().toEpochMilli()
        assertEquals("2026/2027", AcademicResultsRules.computeCurrentSchoolYear(sept1_2026))
    }

    @Test
    fun `validation accepts averages within scale rejects above and restricts certificate to M4 and S3`() {
        val primaryScout = Scout(id = "s1", academicStage = "PRIMARY", academicLevelCode = "P4")
        val m4Scout = Scout(id = "s2", academicStage = "MIDDLE", academicLevelCode = "M4")
        val s3Scout = Scout(id = "s3", academicStage = "HIGH", academicLevelCode = "S3")
        val m2Scout = Scout(id = "s4", academicStage = "MIDDLE", academicLevelCode = "M2")

        assertTrue(AcademicResultsRules.validateEntry(primaryScout, AcademicTerms.TERM_1, 8.75) is AcademicResultsRules.ValidationOutcome.Valid)
        assertTrue(AcademicResultsRules.validateEntry(primaryScout, AcademicTerms.TERM_1, 10.0) is AcademicResultsRules.ValidationOutcome.Valid)
        assertEquals(
            AcademicResultsRules.ValidationOutcome.InvalidAverage(10),
            AcademicResultsRules.validateEntry(primaryScout, AcademicTerms.TERM_1, 10.01)
        )
        assertEquals(
            AcademicResultsRules.ValidationOutcome.InvalidAverage(20),
            AcademicResultsRules.validateEntry(m4Scout, AcademicTerms.TERM_2, 20.5)
        )
        assertFalse(AcademicLevels.shouldAllowCertificate(primaryScout))
        assertFalse(AcademicLevels.shouldAllowCertificate(m2Scout))
        assertTrue(AcademicLevels.shouldAllowCertificate(m4Scout))
        assertTrue(AcademicLevels.shouldAllowCertificate(s3Scout))

        assertEquals(
            AcademicResultsRules.ValidationOutcome.CertificateNotAllowed,
            AcademicResultsRules.validateEntry(m2Scout, AcademicTerms.CERTIFICATE, 14.0)
        )
        assertEquals(
            AcademicResultsRules.ValidationOutcome.Valid(20),
            AcademicResultsRules.validateEntry(m4Scout, AcademicTerms.CERTIFICATE, 16.25)
        )
        assertEquals(
            AcademicResultsRules.ValidationOutcome.Valid(20),
            AcademicResultsRules.validateEntry(s3Scout, AcademicTerms.CERTIFICATE, 15.5)
        )
    }

    @Test
    fun `resolveLevelOnStageChange clears level code when stage changes`() {
        assertEquals(
            "",
            AcademicLevels.resolveLevelOnStageChange(
                previousStage = AcademicLevels.STAGE_PRIMARY,
                newStage = AcademicLevels.STAGE_MIDDLE,
                currentLevelCode = AcademicLevels.LEVEL_P5
            )
        )
        assertEquals(
            AcademicLevels.LEVEL_P5,
            AcademicLevels.resolveLevelOnStageChange(
                previousStage = AcademicLevels.STAGE_PRIMARY,
                newStage = AcademicLevels.STAGE_PRIMARY,
                currentLevelCode = AcademicLevels.LEVEL_P5
            )
        )
        assertEquals(
            "",
            AcademicLevels.resolveLevelOnStageChange(
                previousStage = AcademicLevels.STAGE_MIDDLE,
                newStage = "",
                currentLevelCode = AcademicLevels.LEVEL_M2
            )
        )
    }

    @Test
    fun `buildDocumentId produces deterministic Firestore-safe ID`() {
        assertEquals(
            "x_TERM_1_2025-2026",
            AcademicResultsRules.buildDocumentId("x", "TERM_1", "2025/2026")
        )
    }

    @Test
    fun `annualAverage is computed only when all 3 terms are present and sorting works`() {
        val scoutA = Scout(id = "1", name = "أحمد", surname = "بن علي", academicStage = "PRIMARY", academicLevelCode = "P4")
        val scoutB = Scout(id = "2", name = "يوسف", surname = "قاسمي", academicStage = "MIDDLE", academicLevelCode = "M1")
        val scoutC = Scout(id = "3", name = "بلال", surname = "مراد", academicStage = "MIDDLE", academicLevelCode = "M1")

        val rowA = AcademicReportRow(scout = scoutA, term1 = 8.0, term2 = 9.0, term3 = 7.0)
        val rowB = AcademicReportRow(scout = scoutB, term1 = 15.0, term2 = 16.0, term3 = 17.0)
        val rowC = AcademicReportRow(scout = scoutC, term1 = 14.0, term2 = 15.0, term3 = null)

        assertEquals(8.0, rowA.annualAverage ?: -1.0, 0.001)
        assertEquals(16.0, rowB.annualAverage ?: -1.0, 0.001)
        assertNull(rowC.annualAverage)

        val byAvg = AcademicResultsRules.sortReportRows(listOf(rowA, rowC, rowB), AcademicResultsSortMode.BY_AVERAGE)
        assertEquals(listOf("2", "1", "3"), byAvg.map { it.scout.id })

        val byLevelAvg = AcademicResultsRules.sortReportRows(listOf(rowC, rowB, rowA), AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE)
        assertEquals(listOf("1", "2", "3"), byLevelAvg.map { it.scout.id })
    }

    @Test
    fun `safeDouble and safeNullableDouble handle missing numbers strings and invalid types`() {
        val doc = mock(DocumentSnapshot::class.java)
        `when`(doc.get("missing")).thenReturn(null)
        `when`(doc.get("doubleVal")).thenReturn(8.75)
        `when`(doc.get("longVal")).thenReturn(15L)
        `when`(doc.get("intVal")).thenReturn(12)
        `when`(doc.get("commaStr")).thenReturn("9,5")
        `when`(doc.get("dotStr")).thenReturn("14.25")
        `when`(doc.get("badStr")).thenReturn("not_a_number")
        `when`(doc.get("boolVal")).thenReturn(true)
        `when`(doc.get("nanVal")).thenReturn(Double.NaN)
        `when`(doc.get("infVal")).thenReturn(Double.POSITIVE_INFINITY)

        assertNull(doc.safeNullableDouble("missing"))
        assertEquals(0.0, doc.safeDouble("missing"), 0.0001)
        assertEquals(7.5, doc.safeDouble("missing", 7.5), 0.0001)

        assertEquals(8.75, doc.safeDouble("doubleVal"), 0.0001)
        assertEquals(15.0, doc.safeDouble("longVal"), 0.0001)
        assertEquals(12.0, doc.safeDouble("intVal"), 0.0001)
        assertEquals(9.5, doc.safeDouble("commaStr"), 0.0001)
        assertEquals(14.25, doc.safeDouble("dotStr"), 0.0001)

        assertNull(doc.safeNullableDouble("badStr"))
        assertEquals(0.0, doc.safeDouble("badStr"), 0.0001)
        assertNull(doc.safeNullableDouble("boolVal"))
        assertEquals(0.0, doc.safeDouble("boolVal"), 0.0001)
        assertNull(doc.safeNullableDouble("nanVal"))
        assertNull(doc.safeNullableDouble("infVal"))
    }

    @Test
    fun `ScoutDeletionPolicy blocks deletion when scout has academic results`() {
        val summary = ScoutDeletionPolicy.LinkedRecordsSummary(hasAcademicResults = true)
        assertTrue(summary.hasAnyLinkedRecord)
        assertTrue(ScoutDeletionPolicy.validateCanDelete(summary).isFailure)
        assertTrue(ScoutDeletionPolicy.MESSAGE_BLOCKED_BY_LINKED_RECORDS.contains("نتائج دراسية"))
    }
}
