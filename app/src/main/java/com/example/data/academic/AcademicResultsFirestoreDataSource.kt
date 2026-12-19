package com.example.data.academic

import android.util.Log
import com.example.data.firestore.safeDouble
import com.example.data.firestore.safeInt
import com.example.data.firestore.safeLong
import com.example.data.firestore.safeNullableString
import com.example.data.firestore.safeString
import com.example.domain.academic.AcademicResult
import com.example.domain.academic.AcademicResultsRules
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * مصدر بيانات النتائج الدراسية عبر Cloud Firestore (academic_results)
 */
class AcademicResultsFirestoreDataSource(
    private val firestore: FirebaseFirestore
) {
    companion object {
        const val COLLECTION_ACADEMIC_RESULTS = "academic_results"

        fun buildDocId(scoutId: String, term: String, schoolYear: String): String =
            AcademicResultsRules.buildDocumentId(scoutId, term, schoolYear)

        fun currentSchoolYear(nowMillis: Long = System.currentTimeMillis()): String =
            AcademicResultsRules.computeCurrentSchoolYear(nowMillis)
    }

    private val collection
        get() = firestore.collection(COLLECTION_ACADEMIC_RESULTS)

    fun observeResults(schoolYear: String): Flow<List<AcademicResult>> = callbackFlow {
        val listenerRegistration = collection
            .whereEqualTo("schoolYear", schoolYear)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w("AcademicResultsDS", "Error observing academic results for $schoolYear", error)
                    close(error)
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.mapNotNull { doc ->
                    mapDocumentToResult(doc)
                } ?: emptyList()
                trySend(list)
            }
        awaitClose { listenerRegistration.remove() }
    }

    suspend fun upsertResult(result: AcademicResult): Result<Unit> {
        return try {
            val docId = buildDocId(result.scoutId, result.term, result.schoolYear)
            val finalResult = result.copy(
                id = docId,
                updatedAt = if (result.updatedAt > 0L) result.updatedAt else System.currentTimeMillis()
            )
            collection.document(docId)
                .set(mapResultToMap(finalResult), SetOptions.merge())
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AcademicResultsDS", "Failed to upsert academic result: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun deleteResult(scoutId: String, term: String, schoolYear: String): Result<Unit> {
        return try {
            val docId = buildDocId(scoutId, term, schoolYear)
            collection.document(docId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AcademicResultsDS", "Failed to delete academic result: ${e.message}", e)
            Result.failure(e)
        }
    }

    private fun mapDocumentToResult(doc: DocumentSnapshot): AcademicResult? {
        return try {
            val scoutId = doc.safeString("scoutId")
            val term = doc.safeString("term")
            if (scoutId.isBlank() || term.isBlank()) return null
            AcademicResult(
                id = doc.id,
                scoutId = scoutId,
                scoutFullName = doc.safeString("scoutFullName"),
                term = term,
                schoolYear = doc.safeString("schoolYear"),
                average = doc.safeDouble("average", 0.0),
                maxScale = doc.safeInt("maxScale", 20),
                note = doc.safeString("note"),
                unitId = doc.safeNullableString("unitId"),
                updatedAt = doc.safeLong("updatedAt", 0L),
                updatedBy = doc.safeString("updatedBy")
            )
        } catch (e: Exception) {
            Log.w("AcademicResultsDS", "Failed to map academic result ${doc.id}", e)
            null
        }
    }

    private fun mapResultToMap(result: AcademicResult): Map<String, Any?> {
        return hashMapOf(
            "id" to result.id,
            "scoutId" to result.scoutId.trim(),
            "scoutFullName" to result.scoutFullName.trim(),
            "term" to result.term.trim(),
            "schoolYear" to result.schoolYear.trim(),
            "average" to result.average,
            "maxScale" to result.maxScale,
            "note" to result.note.trim(),
            "unitId" to result.unitId,
            "updatedAt" to result.updatedAt,
            "updatedBy" to result.updatedBy
        )
    }
}
