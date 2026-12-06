package com.example.domain.activity

import com.example.domain.common.AppTimeZone
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * كائن النشاط الكشفي (Activity Domain Model)
 * يمثل نشاطاً مبرمجاً أو منجزاً ضمن أنشطة سرب النُّجُب.
 */
data class Activity(
    val id: String = "",
    val title: String = "",
    val type: String = ActivityType.TRAINING_MEETING.key,
    val startDate: Long = System.currentTimeMillis(),
    val endDate: Long = System.currentTimeMillis(),
    val startTime: String = "",
    val endTime: String = "",
    val location: String = "",
    val objectivesList: List<String> = emptyList(),
    val toolsList: List<String> = emptyList(),
    val responsibleNamesList: List<String> = emptyList(),
    val status: String = ActivityStatus.PLANNED.key,
    val notesList: List<String> = emptyList(),
    val meetingTopics: List<String> = emptyList(), // قائمة مواضيع الاجتماع (خاصة بأنشطة الاجتماعات)
    val finalReport: String = "", // التقرير الأدبي النهائي (يُسجل عند إنجاز النشاط)
    val subscriptionOverride: Map<String, Int>? = null, // مبالغ الاشتراكات المخصصة لهذا النشاط (حاضر، متأخر، بعذر، بدون عذر)
    val contributionRequired: Boolean = false, // هل يتطلب هذا النشاط مساهمة مالية من المشاركين
    val contributionDefaultAmount: Int? = null, // المبلغ الافتراضي لمساهمة الشبل في هذا النشاط
    val collectSubscriptions: Boolean = true, // تفعيل تحصيل الاشتراكات المالية لهذا النشاط
    val customSubscriptionAmount: Int? = null, // قيمة الاشتراك المخصصة للأنشطة غير التدريبية (رحلات، مخيمات...)
    val hasAttendanceRecorded: Boolean = false, // هل تم تسجيل حضور لهذا النشاط؟
    val unitId: String? = null, // معرف الوحدة الكشفية
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val createdBy: String = "",
    val updatedBy: String = ""
) {
    val activityType: ActivityType
        get() = ActivityType.fromKey(type)

    val activityStatus: ActivityStatus
        get() = ActivityStatus.fromKey(status)

    /**
     * هل النشاط قادم أو جاري اليوم؟ (تاريخ نهايته >= بداية اليوم الحالي)
     */
    fun isUpcoming(): Boolean {
        val todayStart = AppTimeZone.newCalendar().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return endDate >= todayStart
    }

    /**
     * هل النشاط سابق؟ (تاريخ نهايته < بداية اليوم الحالي)
     */
    fun isPast(): Boolean {
        return !isUpcoming()
    }

    /**
     * هل يمتد النشاط لعدة أيام؟
     */
    fun isMultiDay(): Boolean {
        val calStart = AppTimeZone.newCalendar(startDate)
        val calEnd = AppTimeZone.newCalendar(endDate)
        return calStart.get(Calendar.YEAR) != calEnd.get(Calendar.YEAR) ||
                calStart.get(Calendar.DAY_OF_YEAR) != calEnd.get(Calendar.DAY_OF_YEAR)
    }

    /**
     * مدة النشاط بالأيام (الحد الأدنى 1 يوم)
     */
    fun durationDays(): Int {
        val diffMillis = (endDate - startDate).coerceAtLeast(0)
        val days = TimeUnit.MILLISECONDS.toDays(diffMillis).toInt() + 1
        return days.coerceAtLeast(1)
    }

    /**
     * هل النشاط قديم (تم إنشاؤه قبل تحديث النظام المالي)؟
     */
    fun isLegacy(): Boolean {
        val referenceTimestamp = if (createdAt > 0L) createdAt else startDate
        return referenceTimestamp < LEGACY_CUTOFF_TIMESTAMP
    }

    companion object {
        const val LEGACY_CUTOFF_TIMESTAMP = 1762992000000L
    }
}
