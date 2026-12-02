package com.example.reminders

import com.example.data.preferences.ReminderDedupStore
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityStatus
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

enum class ReminderKind {
    DAY_BEFORE,
    SAME_DAY
}

data class PlannedReminder(
    val key: String,
    val activityId: String,
    val kind: ReminderKind,
    val startDate: Long,
    val title: String,
    val startTime: String = ""
)

/**
 * مخطط تذكيرات الأنشطة النقي (Pure Kotlin).
 * يحدد التذكيرات المستحقة بتوقيت الجزائر، ويحترم ساعات الهدوء، ويمنع التكرار.
 */
object ActivityReminderPlanner {

    val ALGIERS_ZONE: ZoneId = com.example.domain.common.AppTimeZone.ZONE_ID
    const val MAX_REMINDERS_PER_RUN = 10
    const val QUIET_END_HOUR_EXCLUSIVE = 7
    const val QUIET_START_HOUR_INCLUSIVE = 21
    private val SAME_DAY_NO_TIME_CUTOFF: LocalTime = LocalTime.of(14, 0)
    private val START_TIME_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT)

    fun keyFor(activityId: String, kind: ReminderKind, startDate: Long): String {
        return "$activityId|${kind.name}|$startDate"
    }

    fun isQuietHours(
        nowMillis: Long,
        zoneId: ZoneId = ALGIERS_ZONE
    ): Boolean {
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zoneId).hour
        return hour < QUIET_END_HOUR_EXCLUSIVE || hour >= QUIET_START_HOUR_INCLUSIVE
    }

    internal fun parseStartTimeOrNull(raw: String?): LocalTime? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            LocalTime.parse(trimmed, START_TIME_FORMATTER)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    fun plan(
        activities: List<Activity>,
        nowMillis: Long,
        remindDayBefore: Boolean,
        remindSameDay: Boolean,
        dedupStore: ReminderDedupStore,
        zoneId: ZoneId = ALGIERS_ZONE
    ): List<PlannedReminder> {
        if (!remindDayBefore && !remindSameDay) return emptyList()
        if (isQuietHours(nowMillis, zoneId)) return emptyList()

        val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val today = nowZoned.toLocalDate()
        val nowLocalTime = nowZoned.toLocalTime()
        val startOfTodayMillis = today.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val tomorrow = today.plusDays(1)

        return activities
            .asSequence()
            .filter { it.id.isNotBlank() }
            .filter { it.activityStatus == ActivityStatus.PLANNED }
            .filter { it.startDate >= startOfTodayMillis }
            .mapNotNull { activity ->
                val activityDate = Instant.ofEpochMilli(activity.startDate)
                    .atZone(zoneId)
                    .toLocalDate()

                val kind = when {
                    activityDate == tomorrow && remindDayBefore -> ReminderKind.DAY_BEFORE
                    activityDate == today && remindSameDay -> ReminderKind.SAME_DAY
                    else -> null
                } ?: return@mapNotNull null

                if (kind == ReminderKind.SAME_DAY) {
                    val parsedStartTime = parseStartTimeOrNull(activity.startTime)
                    if (parsedStartTime != null) {
                        val activityStartMillis = today.atTime(parsedStartTime)
                            .atZone(zoneId)
                            .toInstant()
                            .toEpochMilli()
                        if (nowMillis > activityStartMillis) return@mapNotNull null
                    } else {
                        if (!nowLocalTime.isBefore(SAME_DAY_NO_TIME_CUTOFF)) return@mapNotNull null
                    }
                }

                val key = keyFor(activity.id, kind, activity.startDate)
                if (dedupStore.contains(key)) return@mapNotNull null

                PlannedReminder(
                    key = key,
                    activityId = activity.id,
                    kind = kind,
                    startDate = activity.startDate,
                    title = activity.title.trim(),
                    startTime = activity.startTime.trim()
                )
            }
            .sortedWith(compareBy<PlannedReminder> { it.startDate }.thenBy { it.activityId })
            .take(MAX_REMINDERS_PER_RUN)
            .toList()
    }
}
