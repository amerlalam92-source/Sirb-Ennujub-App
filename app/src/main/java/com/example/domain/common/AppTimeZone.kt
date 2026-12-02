package com.example.domain.common

import java.text.SimpleDateFormat
import java.time.ZoneId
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
}
