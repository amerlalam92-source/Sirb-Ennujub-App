package com.example.data.academic

import android.util.Log
import com.example.data.firestore.safeBoolean
import com.example.data.firestore.safeLong
import com.example.data.firestore.safeString
import com.example.domain.academic.AcademicResultsConfig
import com.example.domain.academic.AcademicResultsRules
import com.example.domain.academic.AcademicTerms
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * مصدر بيانات أقفال الفصول الدراسية للنتائج الأكاديمية (settings/academic_results_config)
 * لا ينشئ وثيقة افتراضية عند القراءة؛ غياب الوثيقة يعني إغلاق جميع الفصول.
 */
class AcademicResultsConfigFirestoreDataSource(
    private val firestore: FirebaseFirestore
) {
    companion object {
        const val COLLECTION_SETTINGS = "settings"
        const val DOC_ACADEMIC_RESULTS_CONFIG = "academic_results_config"

        fun isTermOpen(config: AcademicResultsConfig, term: String): Boolean =
            AcademicResultsRules.isTermOpen(config, term)
    }

    private val configDoc
        get() = firestore.collection(COLLECTION_SETTINGS).document(DOC_ACADEMIC_RESULTS_CONFIG)

    fun observeConfig(): Flow<AcademicResultsConfig> = callbackFlow {
        val listenerRegistration = configDoc.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w("AcademicConfigDS", "Error observing academic results config", error)
                trySend(AcademicResultsConfig())
                return@addSnapshotListener
            }
            if (snapshot != null && snapshot.exists()) {
                trySend(
                    AcademicResultsConfig(
                        term1Open = snapshot.safeBoolean("term1Open", false),
                        term2Open = snapshot.safeBoolean("term2Open", false),
                        term3Open = snapshot.safeBoolean("term3Open", false),
                        certificateOpen = snapshot.safeBoolean("certificateOpen", false),
                        updatedAt = snapshot.safeLong("updatedAt", 0L),
                        updatedBy = snapshot.safeString("updatedBy")
                    )
                )
            } else {
                // عدم إنشاء وثيقة افتراضية عند القراءة: غياب الوثيقة = جميع الفصول مقفلة
                trySend(AcademicResultsConfig())
            }
        }
        awaitClose { listenerRegistration.remove() }
    }

    suspend fun updateTermOpen(
        term: String,
        open: Boolean,
        updatedBy: String
    ): Result<Unit> {
        val fieldName = when (term) {
            AcademicTerms.TERM_1 -> "term1Open"
            AcademicTerms.TERM_2 -> "term2Open"
            AcademicTerms.TERM_3 -> "term3Open"
            AcademicTerms.CERTIFICATE -> "certificateOpen"
            else -> return Result.failure(IllegalArgumentException("Invalid academic term: $term"))
        }
        return try {
            val updates = mapOf(
                fieldName to open,
                "updatedAt" to System.currentTimeMillis(),
                "updatedBy" to updatedBy
            )
            configDoc.set(updates, SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("AcademicConfigDS", "Failed to update term lock $term -> $open: ${e.message}", e)
            Result.failure(e)
        }
    }
}
