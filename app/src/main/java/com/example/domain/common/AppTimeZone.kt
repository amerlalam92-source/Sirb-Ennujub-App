package com.example.domain.common

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * مصدر موحد للمنطقة الزمنية للتطبيق (توقيت الجزائر Africa/Algiers)
 * لمنع اختلاف التواريخ أو الحسابات عند تغير المنطقة الزمنية للجهاز.
 */
object AppTimeZone {
    val ZONE_ID: ZoneId = ZoneId.of("Africa/Algiers")
    val TIME_ZONE: TimeZone = TimeZone.getTimeZone("Africa/Algiers")

    fun newCalendar(): Calendar = Calendar.getInstance(TIME_ZONE)

    fun newCalendar(timeInMillis: Long): Calendar =
        Calendar.getInstance(TIME_ZONE).apply { this.timeInMillis = timeInMillis }

    fun newDateFormat(pattern: String, locale: Locale): SimpleDateFormat =
        SimpleDateFormat(pattern, locale).apply { timeZone = TIME_ZONE }

    /**
     * يحوّل الطابع الزمني المحفوظ في المنطقة الزمنية للتطبيق (Africa/Algiers)
     * إلى منتصف ليل UTC لليوم التقويمي الموافق، لأن Material3 DatePicker يقرأ القيم بتوقيت UTC.
     */
    fun toPickerMillis(localMillis: Long): Long {
        val localDate = Instant.ofEpochMilli(localMillis)
            .atZone(ZONE_ID)
            .toLocalDate()
        return localDate.atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
    }

    /**
     * يحوّل القيمة المرجعة من Material3 DatePicker (منتصف ليل UTC)
     * إلى طابع زمني في المنطقة الزمنية للتطبيق (Africa/Algiers)،
     * مع خيار الاحتفاظ بوقت اليوم (الساعة والدقيقة) من طابع مرجعي.
     */
    fun fromPickerMillis(pickerUtcMillis: Long, keepTimeOfDayFrom: Long? = null): Long {
        val localDate = Instant.ofEpochMilli(pickerUtcMillis)
            .atZone(ZoneOffset.UTC)
            .toLocalDate()
        val localTime = if (keepTimeOfDayFrom != null) {
            Instant.ofEpochMilli(keepTimeOfDayFrom)
                .atZone(ZONE_ID)
                .toLocalTime()
        } else {
            LocalTime.MIDNIGHT
        }
        return ZonedDateTime.of(localDate, localTime, ZONE_ID)
            .toInstant()
            .toEpochMilli()
    }
}
