package com.example.domain.scout

/**
 * ثوابت ومساعدات المراحل والمستويات الدراسية للأشبال (النظام التعليمي الجزائري)
 */
object AcademicLevels {
    const val STAGE_PRIMARY = "PRIMARY"
    const val STAGE_MIDDLE = "MIDDLE"
    const val STAGE_HIGH = "HIGH"

    const val LEVEL_P2 = "P2"
    const val LEVEL_P3 = "P3"
    const val LEVEL_P4 = "P4"
    const val LEVEL_P5 = "P5"

    const val LEVEL_M1 = "M1"
    const val LEVEL_M2 = "M2"
    const val LEVEL_M3 = "M3"
    const val LEVEL_M4 = "M4"

    const val LEVEL_S1 = "S1"
    const val LEVEL_S2 = "S2"
    const val LEVEL_S3 = "S3"

    val ALL_STAGES: List<String> = listOf(STAGE_PRIMARY, STAGE_MIDDLE, STAGE_HIGH)
    val PRIMARY_LEVELS: List<String> = listOf(LEVEL_P2, LEVEL_P3, LEVEL_P4, LEVEL_P5)
    val MIDDLE_LEVELS: List<String> = listOf(LEVEL_M1, LEVEL_M2, LEVEL_M3, LEVEL_M4)
    val HIGH_LEVELS: List<String> = listOf(LEVEL_S1, LEVEL_S2, LEVEL_S3)
    val ALL_LEVELS: List<String> = PRIMARY_LEVELS + MIDDLE_LEVELS + HIGH_LEVELS
    val CERTIFICATE_ELIGIBLE_LEVELS: Set<String> = setOf(LEVEL_M4, LEVEL_S3)

    fun levelsForStage(stage: String): List<String> = when (stage.trim().uppercase()) {
        STAGE_PRIMARY -> PRIMARY_LEVELS
        STAGE_MIDDLE -> MIDDLE_LEVELS
        STAGE_HIGH -> HIGH_LEVELS
        else -> emptyList()
    }

    fun maxGradeForStage(stage: String): Int = when (stage.trim().uppercase()) {
        STAGE_PRIMARY -> 10
        STAGE_MIDDLE, STAGE_HIGH -> 20
        else -> 20
    }

    fun stageForLevel(code: String): String = when (code.trim().uppercase()) {
        in PRIMARY_LEVELS -> STAGE_PRIMARY
        in MIDDLE_LEVELS -> STAGE_MIDDLE
        in HIGH_LEVELS -> STAGE_HIGH
        else -> ""
    }

    fun levelSortOrder(code: String): Int {
        val index = ALL_LEVELS.indexOf(code.trim().uppercase())
        return if (index >= 0) index else Int.MAX_VALUE
    }

    fun isCertificateEligible(stage: String, levelCode: String): Boolean {
        val normalizedLevel = levelCode.trim().uppercase()
        val normalizedStage = stage.trim().uppercase()
        return when (normalizedLevel) {
            LEVEL_M4 -> normalizedStage.isEmpty() || normalizedStage == STAGE_MIDDLE
            LEVEL_S3 -> normalizedStage.isEmpty() || normalizedStage == STAGE_HIGH
            else -> false
        }
    }

    fun shouldAllowCertificate(scout: Scout): Boolean =
        isCertificateEligible(scout.academicStage, scout.academicLevelCode)

    fun resolveLevelOnStageChange(
        previousStage: String,
        newStage: String,
        currentLevelCode: String
    ): String {
        val prev = previousStage.trim().uppercase()
        val next = newStage.trim().uppercase()
        if (next.isEmpty() || prev != next) return ""
        return currentLevelCode.takeIf { it in levelsForStage(next) } ?: ""
    }

    fun arabicLabelForStage(stage: String): String = when (stage.trim().uppercase()) {
        STAGE_PRIMARY -> "ابتدائي"
        STAGE_MIDDLE -> "متوسط"
        STAGE_HIGH -> "ثانوي"
        else -> ""
    }

    fun arabicLabelForLevel(code: String): String = when (code.trim().uppercase()) {
        LEVEL_P2 -> "الثانية ابتدائي"
        LEVEL_P3 -> "الثالثة ابتدائي"
        LEVEL_P4 -> "الرابعة ابتدائي"
        LEVEL_P5 -> "الخامسة ابتدائي"
        LEVEL_M1 -> "الأولى متوسط"
        LEVEL_M2 -> "الثانية متوسط"
        LEVEL_M3 -> "الثالثة متوسط"
        LEVEL_M4 -> "الرابعة متوسط"
        LEVEL_S1 -> "الأولى ثانوي"
        LEVEL_S2 -> "الثانية ثانوي"
        LEVEL_S3 -> "الثالثة ثانوي"
        else -> ""
    }
}
