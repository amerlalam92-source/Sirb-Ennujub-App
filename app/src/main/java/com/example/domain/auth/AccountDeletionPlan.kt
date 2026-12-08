package com.example.domain.auth

/**
 * خطة ومراحل حذف حساب القائد المعتمدة.
 * تُحفظ سجلات النشاط التدقيقية (PRESERVED_COLLECTIONS) لأغراض المراجعة.
 */
object AccountDeletionPlan {
    val COLLECTIONS_TO_CLEAN: List<String> = listOf("evaluations")
    val PRESERVED_COLLECTIONS: List<String> = listOf("activity_log")

    enum class Step {
        CLEAN_EVALUATIONS,
        DELETE_LEADER_DOCUMENT,
        DELETE_AUTH_USER
    }

    val ORDERED_STEPS: List<Step> = listOf(
        Step.CLEAN_EVALUATIONS,
        Step.DELETE_LEADER_DOCUMENT,
        Step.DELETE_AUTH_USER
    )
}
