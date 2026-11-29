package com.example.data.attendance

import android.util.Log
import com.example.data.activity.ActivityFirestoreDataSource
import com.example.data.common.CompositeServerResultNotifier
import com.example.data.common.WriteFailureReporter
import com.example.data.common.singleShotResultCallback
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityType
import com.example.domain.attendance.ActivitySummary
import com.example.domain.attendance.Attendance
import com.example.domain.attendance.AttendancePointsSettings
import com.example.domain.attendance.AttendanceRepository
import com.example.domain.attendance.AttendanceRow
import com.example.domain.attendance.AttendanceStatus
import com.example.domain.attendance.MeetingWithAttendance
import com.example.domain.attendance.ScoutStatistics
import com.example.domain.auth.AuthRepository
import com.example.domain.finance.FinanceRepository
import com.example.domain.finance.SubscriptionStatus
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/**
 * تنفيذ مستودع تسجيل الحضور (Attendance Repository Implementation)
 * يدير عمليات الحضور، التدقيق، وحساب إحصائيات الأشبال التراكمية وسجل الاجتماعات التدريبية.
 */
class AttendanceRepositoryImpl(
    private val dataSource: AttendanceFirestoreDataSource,
    private val activityDataSource: ActivityFirestoreDataSource,
    private val scoutDataSource: ScoutFirestoreDataSource,
    private val activityLogDataSource: ActivityLogDataSource,
    private val authRepository: AuthRepository,
    private val financeRepository: FinanceRepository,
    private val writeFailureReporter: WriteFailureReporter? = null
) : AttendanceRepository {

    override fun getAttendanceForActivity(activityId: String): Flow<List<Attendance>> {
        return combine(
            dataSource.getAttendanceForActivity(activityId),
            dataSource.observePointsSettings()
        ) { attendanceList, settings ->
            attendanceList.map { it.withDynamicPoints(settings) }
        }
    }

    override fun getAttendanceForScout(scoutId: String): Flow<List<Attendance>> {
        return combine(
            dataSource.getAttendanceForScout(scoutId),
            dataSource.observePointsSettings()
        ) { records, settings ->
            records.map { it.withDynamicPoints(settings) }
        }
    }

    override suspend fun saveAttendance(
        attendance: Attendance,
        syncSubscription: Boolean,
        awaitServer: Boolean,
        onAsyncFailure: ((Throwable) -> Unit)?,
        onServerResult: ((Result<Unit>) -> Unit)?
    ): Result<Unit> {
        val safeOnServerResult = singleShotResultCallback(onServerResult)
        val currentUser = authRepository.currentUser
        val existingRecords = if (attendance.activityId.isNotBlank()) {
            try {
                dataSource.getAttendanceForActivity(attendance.activityId).first()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val old = existingRecords.find { it.scoutId == attendance.scoutId }
        if (old != null && old.status == attendance.status) {
            // لا يوجد أي تغيير، لا نحفظ في Firestore ولا نسجل في سجل العمليات
            safeOnServerResult?.invoke(Result.success(Unit))
            return Result.success(Unit)
        }

        val activity = if (attendance.activityId.isNotBlank()) {
            try {
                if (awaitServer) {
                    activityDataSource.getActivityById(attendance.activityId)
                } else {
                    activityDataSource.observeActivities().first().find { it.id == attendance.activityId }
                }
            } catch (_: Exception) {
                null
            }
        } else null

        val currentUnitId = attendance.unitId ?: authRepository.getCurrentLeader()?.unitId
        val resolvedActivityDate = activity?.startDate?.takeIf { it > 0L }
            ?: attendance.activityDate.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val prepared = attendance.copy(
            activityDate = resolvedActivityDate,
            unitId = currentUnitId,
            recordedBy = currentUser?.uid ?: "",
            recordedByName = currentUser?.displayName ?: "قائد كشفي",
            updatedAt = System.currentTimeMillis()
        )
        val needsActivityFlagUpdate = prepared.activityId.isNotBlank() && activity?.hasAttendanceRecorded != true
        val isMeeting = activity == null ||
            activity.type == ActivityType.TRAINING_MEETING.key ||
            activity.type.equals("training_meeting", ignoreCase = true) ||
            activity.type == "اجتماع تدريبي" ||
            activity.activityType == ActivityType.TRAINING_MEETING ||
            activity.activityType.isMeetingType()
        val shouldCollect = activity?.collectSubscriptions ?: true
        val needsSubscriptionSync = syncSubscription && isMeeting && shouldCollect

        val expectedWrites = 1 + (if (needsActivityFlagUpdate) 1 else 0) + (if (needsSubscriptionSync) 1 else 0)
        val notifier = safeOnServerResult?.let { CompositeServerResultNotifier(expectedWrites, it) }

        val attendanceCallback = notifier?.childCallback()
        val attendanceDescription = "تعذر حفظ حضور الشبل ${prepared.scoutFullName}"
        val attendanceAsyncFailure: ((Throwable) -> Unit)? = if (writeFailureReporter != null || onAsyncFailure != null) {
            { err ->
                writeFailureReporter?.report(attendanceDescription, err)
                onAsyncFailure?.invoke(err)
            }
        } else null

        val result = dataSource.saveAttendance(
            attendance = prepared,
            awaitServer = awaitServer,
            onAsyncFailure = attendanceAsyncFailure,
            onServerResult = attendanceCallback
        )
        if (result.isSuccess) {
            if (needsActivityFlagUpdate) {
                val flagCallback = notifier?.childCallback()
                val flagDescription = "تعذر تحديث حالة حضور النشاط"
                val flagAsyncFailure: ((Throwable) -> Unit)? = if (writeFailureReporter != null || onAsyncFailure != null) {
                    { err ->
                        writeFailureReporter?.report(flagDescription, err)
                        onAsyncFailure?.invoke(err)
                    }
                } else null
                try {
                    val flagRes = activityDataSource.updateHasAttendanceRecorded(
                        activityId = prepared.activityId,
                        hasRecorded = true,
                        awaitServer = awaitServer,
                        onAsyncFailure = flagAsyncFailure,
                        onServerResult = flagCallback
                    )
                    if (flagRes.isFailure) {
                        val err = flagRes.exceptionOrNull() ?: Exception(flagDescription)
                        writeFailureReporter?.report(flagDescription, err)
                        flagCallback?.invoke(Result.failure(err))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    writeFailureReporter?.report(flagDescription, e)
                    flagCallback?.invoke(Result.failure(e))
                }
            }

            val activityTitle = activity?.title
            val details = if (!activityTitle.isNullOrBlank()) {
                "تم تحديث حضور 1 شبل في النشاط: $activityTitle"
            } else {
                "تم تحديث حضور 1 شبل"
            }

            try {
                activityLogDataSource.logActivity(
                    userId = currentUser?.uid ?: "",
                    userName = currentUser?.displayName ?: "قائد كشفي",
                    action = "save_batch",
                    targetType = "attendance",
                    targetId = prepared.id,
                    targetName = "سجل حضور",
                    details = details,
                    unitId = currentUnitId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AttendanceRepo", "Error logging attendance save: ${e.message}", e)
            }

            // مزامنة اشتراك الشبل في المالية إذا كان النشاط اجتماعاً تدريبياً ومفعلاً فيه تحصيل الاشتراكات
            if (needsSubscriptionSync) {
                val subCallback = notifier?.childCallback()
                val subDescription = "تعذر مزامنة اشتراك الشبل ${prepared.scoutFullName}"
                val subAsyncFailure: ((Throwable) -> Unit)? = if (writeFailureReporter != null || onAsyncFailure != null) {
                    { err ->
                        writeFailureReporter?.report(subDescription, err)
                        onAsyncFailure?.invoke(err)
                    }
                } else null
                try {
                    val subStatus = SubscriptionStatus.fromKey(prepared.status)
                    val actDate = if (prepared.activityDate > 0) prepared.activityDate else (activity?.startDate ?: System.currentTimeMillis())
                    val actTitle = activity?.title?.ifBlank { "اجتماع تدريبي" } ?: "اجتماع تدريبي"
                    val subRes = financeRepository.ensureSubscriptionForAttendance(
                        activityId = prepared.activityId,
                        scoutId = prepared.scoutId,
                        scoutFullName = prepared.scoutFullName,
                        activityTitle = actTitle,
                        activityDate = actDate,
                        attendanceStatus = subStatus,
                        awaitServer = awaitServer,
                        onAsyncFailure = subAsyncFailure,
                        onServerResult = subCallback
                    )
                    if (subRes.isFailure) {
                        val err = subRes.exceptionOrNull() ?: Exception(subDescription)
                        writeFailureReporter?.report(subDescription, err)
                        subCallback?.invoke(Result.failure(err))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("AttendanceRepo", "Error syncing subscription: ${e.message}", e)
                    writeFailureReporter?.report(subDescription, e)
                    subCallback?.invoke(Result.failure(e))
                }
            }
        } else {
            val err = result.exceptionOrNull() ?: Exception("فشل حفظ سجل الحضور")
            attendanceCallback?.invoke(Result.failure(err))
        }
        return result
    }

    override suspend fun saveAttendanceBatch(list: List<Attendance>): Result<Unit> {
        if (list.isEmpty()) return Result.success(Unit)

        val activityId = list.firstOrNull()?.activityId ?: ""

        // 1) جلب سجلات الحضور الحالية للنشاط من Firestore
        val existingRecords = if (activityId.isNotBlank()) {
            try {
                dataSource.getAttendanceForActivity(activityId).first()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val oldMap = existingRecords.associateBy { it.scoutId }

        // 2) و 3) حساب عدد السجلات التي تغيرت فعلياً
        var changedCount = 0
        for (newRecord in list) {
            val oldRecord = oldMap[newRecord.scoutId]
            if (oldRecord == null) {
                changedCount++
            } else if (oldRecord.status != newRecord.status) {
                changedCount++
            }
        }

        // 4) إذا لم يتغير أي شبل (changedCount == 0):
        // عدم الحفظ وعدم التسجيل في Audit Log والخروج بنجاح فوراً
        if (changedCount == 0) {
            return Result.success(Unit)
        }

        // 5) في حال وجود تغييرات فعلية: الحفظ والتسجيل
        val currentUser = authRepository.currentUser
        val currentUnitId = list.firstOrNull()?.unitId ?: authRepository.getCurrentLeader()?.unitId
        val now = System.currentTimeMillis()
        val activity = if (activityId.isNotBlank()) {
            try {
                activityDataSource.getActivityById(activityId)
            } catch (_: Exception) {
                null
            }
        } else null
        val syncedActivityDate = activity?.startDate?.takeIf { it > 0L }
        val preparedList = list.map {
            it.copy(
                activityDate = syncedActivityDate ?: it.activityDate.takeIf { date -> date > 0L } ?: now,
                unitId = currentUnitId,
                recordedBy = currentUser?.uid ?: "",
                recordedByName = currentUser?.displayName ?: "قائد كشفي",
                recordedAt = if (it.recordedAt > 0) it.recordedAt else now,
                updatedAt = now
            )
        }
        val result = dataSource.saveAttendanceBatch(preparedList)
        if (result.isSuccess) {
            if (activityId.isNotBlank() && activity?.hasAttendanceRecorded != true) {
                activityDataSource.updateHasAttendanceRecorded(
                    activityId = activityId,
                    hasRecorded = true,
                    awaitServer = true
                )
            }

            val activityTitle = activity?.title
            val details = if (!activityTitle.isNullOrBlank()) {
                "تم تحديث حضور ${changedCount} شبل في النشاط: $activityTitle"
            } else {
                "تم تحديث حضور ${changedCount} شبل"
            }

            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "save_batch",
                targetType = "attendance",
                targetId = activityId,
                targetName = "سجل حضور",
                details = details,
                unitId = currentUnitId
            )

            // مزامنة اشتراكات الأشبال تلقائياً للاجتماعات التدريبية فقط والمفعل فيها تحصيل الاشتراكات
            val isMeeting = activity == null ||
                activity.type == ActivityType.TRAINING_MEETING.key ||
                activity.type.equals("training_meeting", ignoreCase = true) ||
                activity.type == "اجتماع تدريبي" ||
                activity.activityType == ActivityType.TRAINING_MEETING ||
                activity.activityType.isMeetingType()
            val shouldCollect = activity?.collectSubscriptions ?: true
            if (isMeeting && shouldCollect) {
                try {
                    val actDate = if (activity != null && activity.startDate > 0) activity.startDate else System.currentTimeMillis()
                    val actTitle = activity?.title?.ifBlank { "اجتماع تدريبي" } ?: "اجتماع تدريبي"
                    for (item in preparedList) {
                        val subStatus = SubscriptionStatus.fromKey(item.status)
                        financeRepository.ensureSubscriptionForAttendance(
                            activityId = item.activityId,
                            scoutId = item.scoutId,
                            scoutFullName = item.scoutFullName,
                            activityTitle = actTitle,
                            activityDate = if (item.activityDate > 0) item.activityDate else actDate,
                            attendanceStatus = subStatus
                        )
                    }
                } catch (e: Exception) {
                    android.util.Log.e("AttendanceRepo", "Error syncing batch subscriptions: ${e.message}", e)
                }
            }
        }
        return result
    }

    override suspend fun deleteAttendance(activityId: String, scoutId: String): Result<Unit> {
        val currentUser = authRepository.currentUser
        val result = dataSource.deleteAttendance(activityId, scoutId)
        if (result.isSuccess) {
            if (activityId.isNotBlank()) {
                try {
                    val hasRemaining = dataSource.hasAnyAttendanceForActivity(activityId)
                    activityDataSource.updateHasAttendanceRecorded(
                        activityId = activityId,
                        hasRecorded = hasRemaining,
                        awaitServer = true
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(
                        "AttendanceRepo",
                        "تعذر التحقق من بقاء سجلات الحضور للنشاط $activityId من الخادم؛ تم الإبقاء على علم الحضور دون تعديل",
                        e
                    )
                }
            }
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "delete",
                targetType = "attendance",
                targetId = "${activityId}_${scoutId}",
                targetName = "سجل حضور"
            )
        }
        return result
    }

    override fun observePointsSettings(): Flow<AttendancePointsSettings> {
        return dataSource.observePointsSettings()
    }

    override suspend fun updatePointsSettings(settings: AttendancePointsSettings): Result<Unit> {
        val currentUser = authRepository.currentUser
        val prepared = settings.copy(
            updatedAt = System.currentTimeMillis(),
            updatedBy = currentUser?.uid ?: ""
        )
        val result = dataSource.updatePointsSettings(prepared)
        if (result.isSuccess) {
            activityLogDataSource.logActivity(
                userId = currentUser?.uid ?: "",
                userName = currentUser?.displayName ?: "قائد كشفي",
                action = "update",
                targetType = "settings",
                targetId = "attendance_points",
                targetName = "سلم التنقيط"
            )
        }
        return result
    }

    override fun computeScoutStatistics(scoutId: String): Flow<ScoutStatistics> {
        return combine(
            dataSource.getAttendanceForScout(scoutId),
            activityDataSource.observeActivities(),
            dataSource.observePointsSettings()
        ) { records, activitiesList, settings ->
            try {
                aggregateScoutStatistics(
                    records = records,
                    activitiesList = activitiesList,
                    settings = settings,
                    onUnknownStatus = { record ->
                        Log.w("StatsError", "Unknown status '${record.status}' for scout $scoutId in activity ${record.activityId}")
                    }
                )
            } catch (e: Exception) {
                Log.e("StatsError", "Failed to compute scout statistics for scout: $scoutId", e)
                ScoutStatistics(
                    totalActivities = 0,
                    presentCount = 0,
                    lateCount = 0,
                    veryLateCount = 0,
                    absentExcusedCount = 0,
                    absentUnexcusedCount = 0,
                    attendancePercentage = 0.0,
                    totalPoints = 0,
                    missedActivities = emptyList()
                )
            }
        }
    }

    companion object {
        /**
         * تجميع إحصائيات الشبل التراكمية عبر جميع الاجتماعات التدريبية التاريخية (كل المواسم دون حد زمني).
         * ملاحظة: يختلف هذا عن "تقرير الحضور الشامل" في GeneralReportsViewModel الذي يقيد الحساب
         * بالسنة الكشفية الحالية فقط (من 1 سبتمبر بتوقيت Africa/Algiers عبر AttendanceRepository.defaultScoutingYearStart()).
         */
        internal fun aggregateScoutStatistics(
            records: List<Attendance>,
            activitiesList: List<Activity>,
            settings: AttendancePointsSettings,
            onUnknownStatus: ((Attendance) -> Unit)? = null
        ): ScoutStatistics {
            val trainingActivitiesMap = activitiesList
                .filter { it.type == ActivityType.TRAINING_MEETING.key || it.activityType == ActivityType.TRAINING_MEETING }
                .associateBy { it.id }

            var present = 0
            var late = 0
            var veryLate = 0
            var excused = 0
            var unexcused = 0
            var totalPoints = 0
            val missed = mutableListOf<ActivitySummary>()

            for (record in records) {
                val act = trainingActivitiesMap[record.activityId] ?: continue
                when (record.status) {
                    "present" -> {
                        present++
                        totalPoints += settings.presentPoints
                    }
                    "late" -> {
                        late++
                        totalPoints += settings.latePoints
                    }
                    "very_late" -> {
                        veryLate++
                        totalPoints += settings.veryLatePoints
                    }
                    "absent_excused" -> {
                        excused++
                        totalPoints += settings.absentExcusedPoints
                        missed.add(
                            ActivitySummary(
                                activityId = record.activityId,
                                title = act.title.ifBlank { "اجتماع تدريبي" },
                                date = if (record.activityDate > 0) record.activityDate else act.startDate,
                                status = AttendanceStatus.ABSENT_EXCUSED
                            )
                        )
                    }
                    "absent_unexcused" -> {
                        unexcused++
                        totalPoints += settings.absentUnexcusedPoints
                        missed.add(
                            ActivitySummary(
                                activityId = record.activityId,
                                title = act.title.ifBlank { "اجتماع تدريبي" },
                                date = if (record.activityDate > 0) record.activityDate else act.startDate,
                                status = AttendanceStatus.ABSENT_UNEXCUSED
                            )
                        )
                    }
                    else -> {
                        onUnknownStatus?.invoke(record)
                    }
                }
            }

            val total = present + late + veryLate + excused + unexcused
            val attended = present + late + veryLate
            val percentage = if (total > 0) {
                (attended.toDouble() / total.toDouble()) * 100.0
            } else {
                0.0
            }

            // ترتيب الأنشطة الفائتة من الأحدث إلى الأقدم
            missed.sortByDescending { it.date }

            return ScoutStatistics(
                totalActivities = total,
                presentCount = present,
                lateCount = late,
                veryLateCount = veryLate,
                absentExcusedCount = excused,
                absentUnexcusedCount = unexcused,
                attendancePercentage = percentage,
                totalPoints = totalPoints,
                missedActivities = missed
            )
        }
    }

    override fun getAttendanceRowsForActivity(activityId: String): Flow<List<AttendanceRow>> {
        val collator = Collator.getInstance(Locale("ar", "DZ")).apply {
            strength = Collator.PRIMARY
        }
        return combine(
            scoutDataSource.observeScouts(),
            dataSource.getAttendanceForActivity(activityId),
            dataSource.observePointsSettings()
        ) { scouts, rawAttendanceList, settings ->
            val attendanceList = rawAttendanceList.map { it.withDynamicPoints(settings) }
            val attendanceMap = attendanceList.associateBy { it.scoutId }
            val activeScouts = scouts.filter { it.isActive }.sortedWith { a, b ->
                val compName = collator.compare(a.name, b.name)
                if (compName != 0) compName else collator.compare(a.surname, b.surname)
            }
            activeScouts.map { scout ->
                AttendanceRow(
                    scout = scout,
                    attendance = attendanceMap[scout.id]
                )
            }
        }
    }

    override fun getTrainingMeetingsRegister(sinceTimestamp: Long): Flow<List<MeetingWithAttendance>> {
        val collator = Collator.getInstance(Locale("ar", "DZ")).apply {
            strength = Collator.PRIMARY
        }
        return combine(
            activityDataSource.observeActivities(),
            scoutDataSource.observeScouts(),
            dataSource.observeAllAttendance(sinceTimestamp),
            dataSource.observePointsSettings()
        ) { activities, scouts, rawAttendance, settings ->
            val allAttendance = rawAttendance.map { it.withDynamicPoints(settings) }
            val activeScouts = scouts.filter { it.isActive }.sortedWith { a, b ->
                val compName = collator.compare(a.name, b.name)
                if (compName != 0) compName else collator.compare(a.surname, b.surname)
            }

            // تصفية الاجتماعات التدريبية ضمن النافذة الزمنية وترتيبها تصاعدياً لترقيمها زمنياً (من 1 إلى N)
            val trainingMeetings = activities
                .filter { it.activityType == ActivityType.TRAINING_MEETING && it.startDate >= sinceTimestamp }
                .sortedWith(compareBy<Activity> { it.startDate }.thenBy { it.createdAt })

            val attendanceByActivity = allAttendance.groupBy { it.activityId }

            val meetingsWithAttendance = trainingMeetings.mapIndexed { index, activity ->
                val meetingAttendanceMap = attendanceByActivity[activity.id]?.associateBy { it.scoutId } ?: emptyMap()
                val rows = activeScouts.map { scout ->
                    AttendanceRow(
                        scout = scout,
                        attendance = meetingAttendanceMap[scout.id]
                    )
                }
                val presentCount = rows.count {
                    it.attendance?.attendanceStatus == AttendanceStatus.PRESENT
                }
                MeetingWithAttendance(
                    activity = activity,
                    number = index + 1,
                    rows = rows,
                    presentCount = presentCount,
                    totalScouts = activeScouts.size
                )
            }

            // عرض الأحدث أولاً في واجهة السجل
            meetingsWithAttendance.sortedByDescending { it.number }
        }
    }

    override suspend fun getTrainingMeetingNumber(activityId: String): Int {
        return try {
            val activities = activityDataSource.observeActivities().first()
            val trainingMeetings = activities
                .filter { it.activityType == ActivityType.TRAINING_MEETING }
                .sortedWith(compareBy<Activity> { it.startDate }.thenBy { it.createdAt })
            val index = trainingMeetings.indexOfFirst { it.id == activityId }
            if (index >= 0) index + 1 else 0
        } catch (_: Exception) {
            0
        }
    }

    override fun observeAllAttendance(sinceTimestamp: Long): Flow<List<Attendance>> {
        return combine(
            dataSource.observeAllAttendance(sinceTimestamp),
            dataSource.observePointsSettings()
        ) { allList, settings ->
            allList.map { it.withDynamicPoints(settings) }
        }
    }

    private fun Attendance.withDynamicPoints(settings: AttendancePointsSettings): Attendance {
        val dynamicPoints = when (status) {
            "present" -> settings.presentPoints
            "late" -> settings.latePoints
            "very_late" -> settings.veryLatePoints
            "absent_excused" -> settings.absentExcusedPoints
            "absent_unexcused" -> settings.absentUnexcusedPoints
            else -> settings.getPointsForStatus(attendanceStatus)
        }
        return copy(points = dynamicPoints)
    }
}

