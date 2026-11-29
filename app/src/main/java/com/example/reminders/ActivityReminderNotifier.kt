package com.example.reminders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R

data class ReminderNotificationContent(
    val privateTitle: String,
    val privateBody: String,
    val publicTitle: String,
    val publicBody: String,
    val notificationId: Int,
    val keys: List<String>
)

data class ReminderNotificationStrings(
    val publicTitle: String = DEFAULT_PUBLIC_TITLE,
    val publicBody: String = DEFAULT_PUBLIC_BODY,
    val singleTitleFormat: String = DEFAULT_SINGLE_TITLE_FORMAT,
    val bodyTomorrow: String = DEFAULT_BODY_TOMORROW,
    val bodyToday: String = DEFAULT_BODY_TODAY,
    val bodyWithTimeFormat: String = DEFAULT_BODY_WITH_TIME_FORMAT,
    val groupedTitleFormat: String = DEFAULT_GROUPED_TITLE_FORMAT,
    val groupedBody: String = DEFAULT_GROUPED_BODY
) {
    companion object {
        const val DEFAULT_PUBLIC_TITLE = "تذكير بنشاط كشفي"
        const val DEFAULT_PUBLIC_BODY = "لديك نشاط قادم، افتح التطبيق لعرض التفاصيل"
        const val DEFAULT_SINGLE_TITLE_FORMAT = "تذكير: %1\$s"
        const val DEFAULT_BODY_TOMORROW = "النشاط غداً"
        const val DEFAULT_BODY_TODAY = "النشاط اليوم"
        const val DEFAULT_BODY_WITH_TIME_FORMAT = "%1\$s — %2\$s"
        const val DEFAULT_GROUPED_TITLE_FORMAT = "لديك %1\$d أنشطة قادمة"
        const val DEFAULT_GROUPED_BODY = "افتح التطبيق لعرض تفاصيل الأنشطة القادمة"
    }
}

/**
 * منشئ نصوص ومحتوى الإشعارات النقي (Pure Kotlin) القابل للاختبار بدون إطار أندرويد.
 * يضمن عدم تسرب أي تفاصيل حساسة (المكان، الملاحظات، اسم المسؤول) لا في الإشعار العام ولا الخاص.
 */
object ReminderNotificationContentBuilder {

    const val GROUP_NOTIFICATION_ID = 900_001
    const val GROUP_THRESHOLD = 3

    fun notificationIdForKey(key: String): Int {
        val positiveHash = key.hashCode() and 0x7FFFFFFF
        return if (positiveHash == GROUP_NOTIFICATION_ID) positiveHash + 1 else positiveHash
    }

    fun buildSingle(
        reminder: PlannedReminder,
        strings: ReminderNotificationStrings = ReminderNotificationStrings()
    ): ReminderNotificationContent {
        val safeTitle = reminder.title.trim().ifBlank { strings.publicTitle }
        val privateTitle = String.format(strings.singleTitleFormat, safeTitle)
        val dayLabel = when (reminder.kind) {
            ReminderKind.DAY_BEFORE -> strings.bodyTomorrow
            ReminderKind.SAME_DAY -> strings.bodyToday
        }
        val cleanTime = reminder.startTime.trim()
        val privateBody = if (cleanTime.isNotBlank()) {
            String.format(strings.bodyWithTimeFormat, dayLabel, cleanTime)
        } else {
            dayLabel
        }
        return ReminderNotificationContent(
            privateTitle = privateTitle,
            privateBody = privateBody,
            publicTitle = strings.publicTitle,
            publicBody = strings.publicBody,
            notificationId = notificationIdForKey(reminder.key),
            keys = listOf(reminder.key)
        )
    }

    fun buildGrouped(
        reminders: List<PlannedReminder>,
        strings: ReminderNotificationStrings = ReminderNotificationStrings()
    ): ReminderNotificationContent {
        return ReminderNotificationContent(
            privateTitle = String.format(strings.groupedTitleFormat, reminders.size),
            privateBody = strings.groupedBody,
            publicTitle = strings.publicTitle,
            publicBody = strings.publicBody,
            notificationId = GROUP_NOTIFICATION_ID,
            keys = reminders.map { it.key }
        )
    }

    fun buildBatch(
        reminders: List<PlannedReminder>,
        strings: ReminderNotificationStrings = ReminderNotificationStrings()
    ): List<ReminderNotificationContent> {
        if (reminders.isEmpty()) return emptyList()
        return if (reminders.size > GROUP_THRESHOLD) {
            listOf(buildGrouped(reminders, strings))
        } else {
            reminders.map { buildSingle(it, strings) }
        }
    }
}

/**
 * ناشر إشعارات تذكيرات الأنشطة مع مراعاة الخصوصية على شاشة القفل وبدون أي تفاصيل حساسة.
 */
class ActivityReminderNotifier(
    private val context: Context
) {

    fun postReminders(reminders: List<PlannedReminder>): List<String> {
        if (reminders.isEmpty()) return emptyList()
        ActivityReminderScheduler.ensureNotificationChannel(context)
        if (!ActivityReminderScheduler.areNotificationsAllowed(context)) return emptyList()

        val strings = ReminderNotificationStrings(
            publicTitle = context.getString(R.string.reminder_public_title),
            publicBody = context.getString(R.string.reminder_public_body),
            singleTitleFormat = context.getString(R.string.reminder_single_title_format),
            bodyTomorrow = context.getString(R.string.reminder_body_tomorrow),
            bodyToday = context.getString(R.string.reminder_body_today),
            bodyWithTimeFormat = context.getString(R.string.reminder_body_with_time_format),
            groupedTitleFormat = context.getString(R.string.reminder_grouped_title_format),
            groupedBody = context.getString(R.string.reminder_grouped_body)
        )

        val batch = ReminderNotificationContentBuilder.buildBatch(reminders, strings)
        val notificationManager = NotificationManagerCompat.from(context)
        val postedKeys = mutableListOf<String>()

        for (content in batch) {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                content.notificationId,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val publicNotification = NotificationCompat.Builder(
                context,
                ActivityReminderScheduler.CHANNEL_ID
            )
                .setSmallIcon(R.drawable.ic_stat_reminder)
                .setContentTitle(content.publicTitle)
                .setContentText(content.publicBody)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()

            val privateNotification = NotificationCompat.Builder(
                context,
                ActivityReminderScheduler.CHANNEL_ID
            )
                .setSmallIcon(R.drawable.ic_stat_reminder)
                .setContentTitle(content.privateTitle)
                .setContentText(content.privateBody)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicNotification)
                .setContentIntent(pendingIntent)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()

            val posted = try {
                notificationManager.notify(content.notificationId, privateNotification)
                true
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }

            if (posted) {
                postedKeys.addAll(content.keys)
            }
        }

        return postedKeys
    }
}
