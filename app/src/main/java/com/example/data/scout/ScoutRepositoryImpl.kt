package com.example.data.scout

import android.util.Log
import com.example.data.common.singleShotResultCallback
import com.example.data.log.ActivityLogDataSource
import com.example.domain.auth.AuthRepository
import com.example.domain.common.ScoutSorter
import com.example.domain.scout.AcademicLevels
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutDeletionPolicy
import com.example.domain.scout.ScoutRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * تنفيذ مستودع الأشبال (Data Layer Implementation)
 * ينسق بين مصدر بيانات Firestore وسجل الأنشطة وإدارة هوية القائد الحالي.
 */
class ScoutRepositoryImpl(
    private val dataSource: ScoutFirestoreDataSource,
    private val activityLogDataSource: ActivityLogDataSource,
    private val authRepository: AuthRepository,
    private val firestore: FirebaseFirestore? = null
) : ScoutRepository {

    private val currentUserId: String
        get() = authRepository.currentUser?.uid ?: ""

    private val currentUserName: String
        get() = authRepository.currentUser?.displayName ?: "قائد كشفي"

    override fun observeScouts(): Flow<List<Scout>> {
        return dataSource.observeScouts().map { scouts ->
            ScoutSorter.sortScouts(scouts)
        }
    }

    override suspend fun getScoutById(id: String): Scout? {
        return dataSource.getScoutById(id)
    }

    override suspend fun addScout(scout: Scout): Result<String> {
        val currentUnitId = scout.unitId ?: authRepository.getCurrentLeader()?.unitId
        val preparedScout = scout.copy(
            unitId = currentUnitId,
            createdBy = if (scout.createdBy.isNotBlank()) scout.createdBy else currentUserId,
            updatedBy = if (scout.updatedBy.isNotBlank()) scout.updatedBy else currentUserId
        )
        val result = dataSource.addScout(preparedScout)
        result.onSuccess { docId ->
            activityLogDataSource.logActivity(
                userId = currentUserId,
                userName = currentUserName,
                action = "add",
                targetType = "scout",
                targetId = docId,
                targetName = preparedScout.fullName,
                details = "تم إضافة الشبل: ${preparedScout.fullName} - العمر: ${preparedScout.age}",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun updateScout(scout: Scout): Result<Unit> {
        val old = dataSource.getScoutById(scout.id) ?: return Result.failure(Exception("الشبل غير موجود"))

        val changes = mutableListOf<String>()
        val updates = mutableMapOf<String, Any?>()

        fun isChanged(oldVal: String?, newVal: String?): Boolean {
            return oldVal?.trim().orEmpty() != newVal?.trim().orEmpty()
        }

        if (isChanged(old.name, scout.name)) {
            changes.add("الاسم: من '${old.name}' إلى '${scout.name}'")
            updates["name"] = scout.name.trim()
            updates["fullName"] = scout.fullName
        }
        if (isChanged(old.surname, scout.surname)) {
            changes.add("اللقب: من '${old.surname}' إلى '${scout.surname}'")
            updates["surname"] = scout.surname.trim()
            updates["fullName"] = scout.fullName
        }
        if (isChanged(old.guardianName, scout.guardianName)) {
            changes.add("اسم الولي: من '${old.guardianName}' إلى '${scout.guardianName}'")
            updates["guardianName"] = scout.guardianName.trim()
        }
        if (isChanged(old.guardianPhone, scout.guardianPhone)) {
            changes.add("هاتف الولي: من '${old.guardianPhone}' إلى '${scout.guardianPhone}'")
            updates["guardianPhone"] = scout.guardianPhone.trim()
        }
        if (isChanged(old.guardianRelation, scout.guardianRelation)) {
            changes.add("صلة القرابة: من '${old.guardianRelation}' إلى '${scout.guardianRelation}'")
            updates["guardianRelation"] = scout.guardianRelation
        }
        if (isChanged(old.address, scout.address)) {
            changes.add("العنوان: من '${old.address}' إلى '${scout.address}'")
            updates["address"] = scout.address.trim()
        }
        if (isChanged(old.notes, scout.notes)) {
            changes.add("ملاحظات: من '${old.notes}' إلى '${scout.notes}'")
            updates["notes"] = scout.notes.trim()
        }
        if (isChanged(old.status, scout.status)) {
            changes.add("الحالة: من '${old.status}' إلى '${scout.status}'")
            updates["status"] = scout.status
        }
        if (isChanged(old.academicStage, scout.academicStage)) {
            val oldLabel = AcademicLevels.arabicLabelForStage(old.academicStage)
            val newLabel = AcademicLevels.arabicLabelForStage(scout.academicStage)
            changes.add("المرحلة الدراسية: من '$oldLabel' إلى '$newLabel'")
            updates["academicStage"] = scout.academicStage.trim()
        }
        if (isChanged(old.academicLevelCode, scout.academicLevelCode)) {
            val oldLabel = AcademicLevels.arabicLabelForLevel(old.academicLevelCode)
            val newLabel = AcademicLevels.arabicLabelForLevel(scout.academicLevelCode)
            changes.add("المستوى الدراسي: من '$oldLabel' إلى '$newLabel'")
            updates["academicLevelCode"] = scout.academicLevelCode.trim()
        }

        // Dates, Ints, and Lists
        if (old.birthDate != scout.birthDate) {
            changes.add("تاريخ الميلاد تم تعديله")
            updates["birthDate"] = scout.birthDate
        }
        if (old.joinYear != scout.joinYear) {
            changes.add("سنة الالتحاق: من ${old.joinYear} إلى ${scout.joinYear}")
            updates["joinYear"] = scout.joinYear
        }
        val oldPhones = old.additionalPhones.map { it.trim() }.filter { it.isNotEmpty() }
        val newPhones = scout.additionalPhones.map { it.trim() }.filter { it.isNotEmpty() }
        if (oldPhones != newPhones) {
            changes.add("أرقام الهواتف الإضافية تم تعديلها")
            updates["additionalPhones"] = newPhones
        }

        // إذا لم يتم تغيير أي حقل، لا يتم حفظ أي شيء في Firestore ولا يسجل أي عملية في سجل الأنشطة
        if (changes.isEmpty()) {
            return Result.success(Unit)
        }

        val currentUnitId = scout.unitId ?: old.unitId ?: authRepository.getCurrentLeader()?.unitId
        updates["updatedAt"] = System.currentTimeMillis()
        updates["updatedBy"] = currentUserId
        if (currentUnitId != old.unitId) {
            updates["unitId"] = currentUnitId
        }
        val preparedScout = scout.copy(
            unitId = currentUnitId,
            creditBalance = old.creditBalance,
            createdAt = old.createdAt,
            createdBy = old.createdBy,
            updatedBy = currentUserId
        )
        val result = dataSource.updateScoutFields(scout.id, updates, preparedScout)
        result.onSuccess {
            val detailsText = changes.joinToString(" | ")
            activityLogDataSource.logActivity(
                userId = currentUserId,
                userName = currentUserName,
                action = "update",
                targetType = "scout",
                targetId = scout.id,
                targetName = scout.fullName,
                details = detailsText,
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun archiveScout(id: String): Result<Unit> {
        val scout = dataSource.getScoutById(id)
        val currentUnitId = scout?.unitId ?: authRepository.getCurrentLeader()?.unitId
        val result = dataSource.archiveScout(id, updatedBy = currentUserId)
        result.onSuccess {
            val scoutName = scout?.fullName ?: id
            activityLogDataSource.logActivity(
                userId = currentUserId,
                userName = currentUserName,
                action = "archive",
                targetType = "scout",
                targetId = id,
                targetName = scoutName,
                details = "تم أرشفة الشبل: $scoutName",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun deleteScout(id: String): Result<Unit> {
        if (firestore != null) {
            val summary = try {
                val hasSubscriptions = !firestore.collection("finance_subscriptions")
                    .whereEqualTo("scoutId", id)
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                    .isEmpty
                val hasTransactions = !firestore.collection("finance_transactions")
                    .whereEqualTo("scoutId", id)
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                    .isEmpty
                val hasEvaluations = !firestore.collection("evaluations")
                    .whereEqualTo("scoutId", id)
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                    .isEmpty
                val hasQuranEnrollment = !firestore.collection("scout_quran_enrollment")
                    .whereEqualTo("scoutId", id)
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                    .isEmpty
                val hasAttendance = !firestore.collectionGroup("attendance")
                    .whereEqualTo("scoutId", id)
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                    .isEmpty
                val hasAcademicResults = !firestore.collection("academic_results")
                    .whereEqualTo("scoutId", id)
                    .limit(1)
                    .get(Source.SERVER)
                    .await()
                    .isEmpty

                ScoutDeletionPolicy.LinkedRecordsSummary(
                    hasSubscriptions = hasSubscriptions,
                    hasTransactions = hasTransactions,
                    hasEvaluations = hasEvaluations,
                    hasQuranEnrollment = hasQuranEnrollment,
                    hasAttendance = hasAttendance,
                    hasAcademicResults = hasAcademicResults
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.failure(ScoutDeletionPolicy.serverCheckFailure(e))
            }

            val validation = ScoutDeletionPolicy.validateCanDelete(summary)
            if (validation.isFailure) {
                return validation
            }
        }

        val scout = dataSource.getScoutById(id)
        val currentUnitId = scout?.unitId ?: authRepository.getCurrentLeader()?.unitId
        val result = dataSource.deleteScout(id)
        result.onSuccess {
            val scoutName = scout?.fullName ?: id
            activityLogDataSource.logActivity(
                userId = currentUserId,
                userName = currentUserName,
                action = "delete",
                targetType = "scout",
                targetId = id,
                targetName = scoutName,
                details = "تم حذف الشبل: $scoutName",
                unitId = currentUnitId
            )
        }
        return result
    }

    override suspend fun findDuplicateScout(
        name: String,
        surname: String,
        guardianName: String,
        excludeScoutId: String?
    ): Scout? {
        return dataSource.findDuplicateScout(name, surname, guardianName, excludeScoutId)
    }

    override suspend fun addCreditToScout(
        scoutId: String,
        amount: Int,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        if (scoutId.isBlank() || amount == 0) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        val scout = if (awaitServer) {
            dataSource.getScoutById(scoutId)
        } else {
            dataSource.observeScouts().first().find { it.id == scoutId }
        } ?: run {
            val err = Exception("الشبل غير موجود")
            safeOnServerResult?.invoke(Result.failure(err))
            return Result.failure(err)
        }
        val approxNewBalance = (scout.creditBalance + amount).coerceAtLeast(0)
        val result = dataSource.adjustCreditBalance(
            id = scoutId,
            delta = amount,
            updatedBy = currentUserId,
            awaitServer = awaitServer,
            onAsyncFailure = onAsyncFailure,
            onServerResult = safeOnServerResult
        )
        if (result.isSuccess) {
            try {
                activityLogDataSource.logActivity(
                    userId = currentUserId,
                    userName = currentUserName,
                    action = "update",
                    targetType = "scout",
                    targetId = scoutId,
                    targetName = scout.fullName,
                    details = "تحديث الرصيد المقدم: من ${scout.creditBalance} دج إلى $approxNewBalance دج",
                    unitId = scout.unitId ?: authRepository.getCurrentLeader()?.unitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ScoutRepositoryImpl", "Failed to log addCreditToScout activity", e)
            }
        } else {
            val err = result.exceptionOrNull() ?: Exception("فشل تحديث الرصيد المقدم")
            safeOnServerResult?.invoke(Result.failure(err))
        }
        return result
    }

    override suspend fun deductCreditFromScout(
        scoutId: String,
        amount: Int,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        if (scoutId.isBlank() || amount <= 0) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        val scout = if (awaitServer) {
            dataSource.getScoutById(scoutId)
        } else {
            dataSource.observeScouts().first().find { it.id == scoutId }
        } ?: run {
            val err = Exception("الشبل غير موجود")
            safeOnServerResult?.invoke(Result.failure(err))
            return Result.failure(err)
        }
        if (scout.creditBalance <= 0) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        val cappedDeduction = minOf(amount, scout.creditBalance)
        if (cappedDeduction <= 0) {
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }
        val delta = -cappedDeduction
        val approxNewBalance = scout.creditBalance - cappedDeduction
        val result = dataSource.adjustCreditBalance(
            id = scoutId,
            delta = delta,
            updatedBy = currentUserId,
            awaitServer = awaitServer,
            onAsyncFailure = onAsyncFailure,
            onServerResult = safeOnServerResult
        )
        if (result.isSuccess) {
            try {
                activityLogDataSource.logActivity(
                    userId = currentUserId,
                    userName = currentUserName,
                    action = "update",
                    targetType = "scout",
                    targetId = scoutId,
                    targetName = scout.fullName,
                    details = "خصم من الرصيد المقدم: من ${scout.creditBalance} دج إلى $approxNewBalance دج",
                    unitId = scout.unitId ?: authRepository.getCurrentLeader()?.unitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ScoutRepositoryImpl", "Failed to log deductCreditFromScout activity", e)
            }
        } else {
            val err = result.exceptionOrNull() ?: Exception("فشل خصم الرصيد المقدم")
            safeOnServerResult?.invoke(Result.failure(err))
        }
        return result
    }

    override suspend fun updateCreditManually(scoutId: String, newBalance: Int): Result<Unit> {
        if (scoutId.isBlank()) {
            return Result.failure(IllegalArgumentException("معرف الشبل مفقود"))
        }
        val sanitizedBalance = newBalance.coerceAtLeast(0)
        val scout = dataSource.getScoutById(scoutId)
            ?: return Result.failure(Exception("الشبل غير موجود"))
        val oldBalance = scout.creditBalance
        val result = dataSource.updateCreditBalance(scoutId, sanitizedBalance, updatedBy = currentUserId)
        result.onSuccess {
            activityLogDataSource.logActivity(
                userId = currentUserId,
                userName = currentUserName,
                action = "manual_finance_adjustment",
                targetType = "scout",
                targetId = scoutId,
                targetName = scout.fullName,
                details = "تعديل يدوي: من $oldBalance إلى $sanitizedBalance",
                unitId = scout.unitId ?: authRepository.getCurrentLeader()?.unitId
            )
        }
        return result
    }

    override suspend fun removeSchoolFieldFromAllScouts(): Result<Int> {
        val result = dataSource.removeSchoolFieldFromAllScouts()
        result.onSuccess { count ->
            try {
                activityLogDataSource.logActivity(
                    userId = currentUserId,
                    userName = currentUserName,
                    action = "update",
                    targetType = "scout_maintenance",
                    targetId = "all_scouts",
                    targetName = "جميع الأشبال",
                    details = "حذف حقل المدرسة من جميع الأشبال ($count شبل)",
                    unitId = authRepository.getCurrentLeader()?.unitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ScoutRepositoryImpl", "Failed to log removeSchoolFieldFromAllScouts activity", e)
            }
        }
        return result
    }
}
