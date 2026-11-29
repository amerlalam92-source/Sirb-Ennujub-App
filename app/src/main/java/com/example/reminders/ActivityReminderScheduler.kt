package com.example.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.R
import java.util.concurrent.TimeUnit

/**
 * مجدول تذكيرات الأنشطة الدورية عبر WorkManager وقناة الإشعارات المحلية.
 * لا يستخدم منبهات دقيقة أو مستقبلات إقلاع أو خدمات أمامية.
 */
class ActivityReminderScheduler(
    private val context: Context
) {

    fun schedule() {
        ensureNotificationChannel(context)

        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<ActivityReminderWorker>(
            6, TimeUnit.HOURS,
            2, TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "activity_reminders"
        const val CHANNEL_ID = "activity_reminders"

        fun ensureNotificationChannel(context: Context) {
            val manager = NotificationManagerCompat.from(context)
            val name = context.getString(R.string.reminder_channel_name)
            val description = context.getString(R.string.reminder_channel_description)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    name,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    this.description = description
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            } else {
                val channel = NotificationChannelCompat.Builder(
                    CHANNEL_ID,
                    NotificationManagerCompat.IMPORTANCE_DEFAULT
                )
                    .setName(name)
                    .setDescription(description)
                    .setShowBadge(false)
                    .build()
                manager.createNotificationChannel(channel)
            }
        }

        fun areNotificationsAllowed(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return false
            }

            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val systemManager =
                    context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val channel = systemManager?.getNotificationChannel(CHANNEL_ID)
                if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                    return false
                }
            }

            return true
        }
    }
}
