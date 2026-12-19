package com.example.domain.academic

import kotlinx.coroutines.flow.Flow

/**
 * واجهة مستودع النتائج الدراسية (مستقلة عن نظام التقييم الكشفي)
 */
interface AcademicResultsRepository {
    fun observeResults(schoolYear: String = currentSchoolYear()): Flow<List<AcademicResult>>
    suspend fun upsertResult(result: AcademicResult): Result<Unit>
    suspend fun deleteResult(scoutId: String, term: String, schoolYear: String): Result<Unit>
    fun currentSchoolYear(): String
    fun observeConfig(): Flow<AcademicResultsConfig>
    suspend fun updateTermOpen(term: String, open: Boolean, updatedBy: String): Result<Unit>
}
