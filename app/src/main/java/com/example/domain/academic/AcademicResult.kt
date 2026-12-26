package com.example.domain.academic

import com.example.domain.common.AppTimeZone
import com.example.domain.common.ScoutSorter
import com.example.domain.scout.AcademicLevels
import com.example.domain.scout.Scout
import java.time.Instant
import java.time.ZoneId

/**
 * ثوابت الفصول الدراسية للنتائج الأكاديمية (مستقلة تماماً عن نظام التقييم الكشفي)
 */
object AcademicTerms {
    const val TERM_1 = "TERM_1"
    const val TERM_2 = "TERM_2"
    const val TERM_3 = "TERM_3"
    const val CERTIFICATE = "CERTIFICATE"

    fun listOfTerms(): List<String> = listOf(TERM_1, TERM_2, TERM_3, CERTIFICATE)
    fun regularTerms(): List<String> = listOf(TERM_1, TERM_2, TERM_3)

    fun isValidTerm(term: String): Boolean = term in listOfTerms()
}

/**
 * نتيجة دراسية لشبل واحد في فصل واحد ضمن سنة دراسية محددة
 */
data class AcademicResult(
    val id: String = "",
    val scoutId: String = "",
    val scoutFullName: String = "",
    val term: String = "", // "TERM_1" | "TERM_2" | "TERM_3" | "CERTIFICATE"
    val schoolYear: String = "", // e.g. "2025/2026"
    val average: Double = 0.0,
    val maxScale: Int = 20, // 10 for PRIMARY terms, 20 for MIDDLE/HIGH terms and certificates
    val note: String = "",
    val unitId: String? = null,
    val updatedAt: Long = 0L,
    val updatedBy: String = ""
)

/**
 * إعدادات قفل إدخال النتائج الدراسية لكل فصل (مخزنة في settings/academic_results_config)
 */
data class AcademicResultsConfig(
    val term1Open: Boolean = false,
    val term2Open: Boolean = false,
    val term3Open: Boolean = false,
    val certificateOpen: Boolean = false,
    val updatedAt: Long = 0L,
    val updatedBy: String = ""
)

enum class AcademicResultsSortMode {
    ALPHABETICAL,
    BY_AVERAGE,
    BY_LEVEL_AND_AVERAGE,
    BY_LEVEL_AND_GENERAL_AVERAGE
}

/**
 * صف مجمّع لشبل واحد لتقرير PDF السنوي
 */
data class AcademicReportRow(
    val scout: Scout,
    val term1: Double? = null,
    val term2: Double? = null,
    val term3: Double? = null,
    val certificate: Double? = null,
    val maxScale: Int = AcademicLevels.maxGradeForStage(scout.academicStage),
    val levelLabel: String = AcademicLevels.arabicLabelForLevel(scout.academicLevelCode)
) {
    val annualAverage: Double?
        get() = if (term1 != null && term2 != null && term3 != null) {
            (term1 + term2 + term3) / 3.0
        } else null

    val lastEnteredTermAverage: Double?
        get() = when {
            term3 != null -> term3
            term2 != null -> term2
            term1 != null -> term1
            else -> null
        }

    val isCertificateEligible: Boolean
        get() = AcademicLevels.shouldAllowCertificate(scout)
}

/**
 * مساعدات نقية لتقرير النتائج الدراسية (قابلة للاختبار دون تصيير PDF)
 */
object AcademicReportHelpers {
    fun shouldShowCertificateColumn(rows: List<AcademicReportRow>): Boolean =
        rows.any { AcademicLevels.shouldAllowCertificate(it.scout) }
}

/**
 * دوال مساعدة نقية للنتائج الدراسية (حساب السنة الدراسية، المعرّف الحتمي، التحقق والفرز)
 */
object AcademicResultsRules {

    fun computeCurrentSchoolYear(
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = AppTimeZone.ZONE_ID
    ): String {
        val zonedNow = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val startYear = if (zonedNow.monthValue >= 9) zonedNow.year else zonedNow.year - 1
        return "$startYear/${startYear + 1}"
    }

    fun buildDocumentId(scoutId: String, term: String, schoolYear: String): String {
        val sanitizedYear = schoolYear.trim().replace("/", "-")
        return "${scoutId.trim()}_${term.trim()}_$sanitizedYear"
    }

    fun isTermOpen(config: AcademicResultsConfig, term: String): Boolean = when (term) {
        AcademicTerms.TERM_1 -> config.term1Open
        AcademicTerms.TERM_2 -> config.term2Open
        AcademicTerms.TERM_3 -> config.term3Open
        AcademicTerms.CERTIFICATE -> config.certificateOpen
        else -> false
    }

    fun maxScaleFor(scout: Scout, term: String): Int {
        return if (term == AcademicTerms.CERTIFICATE) {
            20
        } else {
            AcademicLevels.maxGradeForStage(scout.academicStage)
        }
    }

    fun validateAverage(average: Double, maxScale: Int): Boolean {
        return average.isFinite() && average >= 0.0 && average <= maxScale.toDouble()
    }

    fun validateEntry(scout: Scout, term: String, average: Double): ValidationOutcome {
        if (!AcademicTerms.isValidTerm(term)) {
            return ValidationOutcome.InvalidTerm
        }
        if (term == AcademicTerms.CERTIFICATE && !AcademicLevels.shouldAllowCertificate(scout)) {
            return ValidationOutcome.CertificateNotAllowed
        }
        val maxScale = maxScaleFor(scout, term)
        if (!validateAverage(average, maxScale)) {
            return ValidationOutcome.InvalidAverage(maxScale)
        }
        return ValidationOutcome.Valid(maxScale)
    }

    fun normalizedAverage(value: Double?, maxScale: Int): Double? {
        if (value == null) return null
        if (!value.isFinite()) return null
        if (maxScale <= 0) return null
        return value / maxScale.toDouble()
    }

    private fun nullLastDesc(a: Double?, b: Double?): Int {
        return when {
            a == null && b == null -> 0
            a == null -> 1
            b == null -> -1
            else -> b.compareTo(a)
        }
    }

    fun sortReportRows(
        rows: List<AcademicReportRow>,
        sortMode: AcademicResultsSortMode
    ): List<AcademicReportRow> {
        return when (sortMode) {
            AcademicResultsSortMode.ALPHABETICAL -> {
                val sortedScouts = ScoutSorter.sortScouts(rows.map { it.scout })
                val rowByScoutId = rows.associateBy { it.scout.id }
                sortedScouts.mapNotNull { rowByScoutId[it.id] }
            }
            AcademicResultsSortMode.BY_AVERAGE -> {
                rows.sortedWith { a, b ->
                    val avgCmp = nullLastDesc(
                        normalizedAverage(a.lastEnteredTermAverage, a.maxScale),
                        normalizedAverage(b.lastEnteredTermAverage, b.maxScale)
                    )
                    if (avgCmp != 0) avgCmp else ScoutSorter.compareNames(a.scout.fullName, b.scout.fullName)
                }
            }
            AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE -> {
                rows.sortedWith { a, b ->
                    val orderCmp = AcademicLevels.levelSortOrder(a.scout.academicLevelCode)
                        .compareTo(AcademicLevels.levelSortOrder(b.scout.academicLevelCode))
                    if (orderCmp != 0) return@sortedWith orderCmp
                    val avgCmp = nullLastDesc(
                        normalizedAverage(a.lastEnteredTermAverage, a.maxScale),
                        normalizedAverage(b.lastEnteredTermAverage, b.maxScale)
                    )
                    if (avgCmp != 0) avgCmp else ScoutSorter.compareNames(a.scout.fullName, b.scout.fullName)
                }
            }
            AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE -> {
                rows.sortedWith { a, b ->
                    val orderCmp = AcademicLevels.levelSortOrder(a.scout.academicLevelCode)
                        .compareTo(AcademicLevels.levelSortOrder(b.scout.academicLevelCode))
                    if (orderCmp != 0) return@sortedWith orderCmp
                    val avgCmp = nullLastDesc(a.annualAverage, b.annualAverage)
                    if (avgCmp != 0) avgCmp else ScoutSorter.compareNames(a.scout.fullName, b.scout.fullName)
                }
            }
        }
    }

    sealed interface ValidationOutcome {
        data class Valid(val maxScale: Int) : ValidationOutcome
        data object InvalidTerm : ValidationOutcome
        data object CertificateNotAllowed : ValidationOutcome
        data class InvalidAverage(val maxScale: Int) : ValidationOutcome
    }
}
