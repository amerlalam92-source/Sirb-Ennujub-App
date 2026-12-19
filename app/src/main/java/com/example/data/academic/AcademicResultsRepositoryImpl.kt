package com.example.data.academic

import com.example.domain.academic.AcademicResult
import com.example.domain.academic.AcademicResultsConfig
import com.example.domain.academic.AcademicResultsRepository
import com.example.domain.academic.AcademicResultsRules
import kotlinx.coroutines.flow.Flow

/**
 * تطبيق مستودع النتائج الدراسية (Academic Results Repository Implementation)
 */
class AcademicResultsRepositoryImpl(
    private val resultsDataSource: AcademicResultsFirestoreDataSource,
    private val configDataSource: AcademicResultsConfigFirestoreDataSource
) : AcademicResultsRepository {

    override fun observeResults(schoolYear: String): Flow<List<AcademicResult>> =
        resultsDataSource.observeResults(schoolYear)

    override suspend fun upsertResult(result: AcademicResult): Result<Unit> =
        resultsDataSource.upsertResult(result)

    override suspend fun deleteResult(
        scoutId: String,
        term: String,
        schoolYear: String
    ): Result<Unit> = resultsDataSource.deleteResult(scoutId, term, schoolYear)

    override fun currentSchoolYear(): String =
        AcademicResultsRules.computeCurrentSchoolYear()

    override fun observeConfig(): Flow<AcademicResultsConfig> =
        configDataSource.observeConfig()

    override suspend fun updateTermOpen(
        term: String,
        open: Boolean,
        updatedBy: String
    ): Result<Unit> = configDataSource.updateTermOpen(term, open, updatedBy)
}
