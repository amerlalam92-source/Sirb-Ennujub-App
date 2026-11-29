package com.example.reminders

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.ScoutApplication
import com.example.data.preferences.ReminderDedupStore
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

enum class WorkerOutcome {
    SKIP,
    RETRY,
    SUCCESS_GIVE_UP
}

/**
 * سياسات التحقق المسبق وتصنيف الأخطاء الخاصة بعامل تذكيرات الأنشطة (Pure Kotlin).
 */
object ActivityReminderWorkerPolicy {

    const val MAX_RETRY_ATTEMPTS = 3

    fun shouldRun(
        remindersEnabled: Boolean,
        notificationsAllowed: Boolean,
        hasCurrentUser: Boolean,
        leaderStatus: String?,
        isEmailVerified: Boolean
    ): Boolean {
        return remindersEnabled &&
            notificationsAllowed &&
            hasCurrentUser &&
            leaderStatus == "approved" &&
            isEmailVerified
    }

    fun isTransientError(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 5) {
            when (current) {
                is TimeoutCancellationException -> return true
                is IOException -> return true
                is FirebaseFirestoreException -> {
                    val code = current.code
                    if (code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                        code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
                    ) {
                        return true
                    }
                }
            }
            current = current.cause
            depth++
        }
        return false
    }

    fun firestoreErrorCodeOrNull(throwable: Throwable): String? {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 5) {
            if (current is FirebaseFirestoreException) {
                return current.code.name
            }
            current = current.cause
            depth++
        }
        return null
    }

    fun classifyFailure(throwable: Throwable, runAttemptCount: Int): WorkerOutcome {
        return if (isTransientError(throwable) && runAttemptCount < MAX_RETRY_ATTEMPTS) {
            WorkerOutcome.RETRY
        } else {
            WorkerOutcome.SUCCESS_GIVE_UP
        }
    }
}

/**
 * عامل WorkManager للتحقق الدوري من الأنشطة المخططة وإرسال التذكيرات المحلية بأمان.
 */
class ActivityReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "ActivityReminderWorker"
    }

    override suspend fun doWork(): Result {
        val container = (applicationContext as? ScoutApplication)?.container
            ?: return Result.success()

        return try {
            val prefs = container.reminderPreferences
            val auth = container.authRepository
            val notificationsAllowed =
                ActivityReminderScheduler.areNotificationsAllowed(applicationContext)

            if (!prefs.enabled || !notificationsAllowed || auth.currentUser == null || !auth.isEmailVerified) {
                return Result.success()
            }

            val leader = auth.getCurrentLeader()
            if (!ActivityReminderWorkerPolicy.shouldRun(
                    remindersEnabled = prefs.enabled,
                    notificationsAllowed = ActivityReminderScheduler.areNotificationsAllowed(applicationContext),
                    hasCurrentUser = auth.currentUser != null,
                    leaderStatus = leader?.status,
                    isEmailVerified = auth.isEmailVerified
                )
            ) {
                return Result.success()
            }

            val fetchResult = container.activityRepository.getUpcomingActivitiesOnce(limit = 50)
            if (fetchResult.isFailure) {
                val error = fetchResult.exceptionOrNull() ?: IllegalStateException("Unknown fetch failure")
                return handleFailure(error)
            }

            val activities = fetchResult.getOrDefault(emptyList())
            val nowMillis = System.currentTimeMillis()
            val planned = ActivityReminderPlanner.plan(
                activities = activities,
                nowMillis = nowMillis,
                remindDayBefore = prefs.remindDayBefore,
                remindSameDay = prefs.remindSameDay,
                dedupStore = prefs
            )

            if (planned.isNotEmpty()) {
                val postedKeys = ActivityReminderNotifier(applicationContext).postReminders(planned)
                if (postedKeys.isNotEmpty()) {
                    prefs.add(postedKeys)
                }
            }

            prefs.prune(ReminderDedupStore.defaultCutoffMillis(nowMillis))
            Result.success()
        } catch (e: TimeoutCancellationException) {
            handleFailure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            handleFailure(t)
        }
    }

    private fun handleFailure(throwable: Throwable): Result {
        val code = ActivityReminderWorkerPolicy.firestoreErrorCodeOrNull(throwable) ?: "none"
        Log.w(TAG, "Reminder worker failed: exception=${throwable.javaClass.simpleName}, code=$code")
        return when (ActivityReminderWorkerPolicy.classifyFailure(throwable, runAttemptCount)) {
            WorkerOutcome.RETRY -> Result.retry()
            WorkerOutcome.SKIP,
            WorkerOutcome.SUCCESS_GIVE_UP -> Result.success()
        }
    }
}
