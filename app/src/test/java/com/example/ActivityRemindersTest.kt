package com.example

import com.example.data.preferences.InMemoryReminderDedupStore
import com.example.data.preferences.ReminderDedupStore
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityStatus
import com.example.reminders.ActivityReminderPlanner
import com.example.reminders.PlannedReminder
import com.example.reminders.ReminderKind
import com.example.reminders.ReminderNotificationContentBuilder
import com.example.reminders.ActivityReminderWorkerPolicy
import com.example.reminders.WorkerOutcome
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityRemindersTest {

    private val algiersZone: ZoneId = ZoneId.of("Africa/Algiers")

    private fun algiersMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, algiersZone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun `planner respects Africa_Algiers day boundaries across UTC midnight`() {
        // 2026-06-14 23:30 UTC is 2026-06-15 00:30 in Africa/Algiers (quiet hours),
        // so test 2026-06-14 06:30 UTC = 2026-06-14 07:30 Algiers,
        // and also verify UTC 22:30 on 2026-06-13 is 23:30 Algiers on 2026-06-13 (quiet),
        // while activity at 2026-06-14 23:30 UTC = 2026-06-15 00:30 Algiers (same Algiers day 2026-06-15).
        val nowMillis = ZonedDateTime.of(2026, 6, 14, 7, 30, 0, 0, algiersZone)
            .toInstant()
            .toEpochMilli()

        // Activity starts at 2026-06-14 23:30 UTC -> 2026-06-15 00:30 in Africa/Algiers ("tomorrow" in Algiers!)
        val activityUtcMidnightCross = ZonedDateTime.of(2026, 6, 14, 23, 30, 0, 0, ZoneId.of("UTC"))
            .toInstant()
            .toEpochMilli()

        val activity = Activity(
            id = "act-utc-cross",
            title = "نشاط منتصف الليل",
            startDate = activityUtcMidnightCross,
            endDate = activityUtcMidnightCross,
            status = ActivityStatus.PLANNED.key
        )

        val planned = ActivityReminderPlanner.plan(
            activities = listOf(activity),
            nowMillis = nowMillis,
            remindDayBefore = true,
            remindSameDay = true,
            dedupStore = InMemoryReminderDedupStore(),
            zoneId = algiersZone
        )

        assertEquals(1, planned.size)
        assertEquals(ReminderKind.DAY_BEFORE, planned.first().kind)
        assertEquals("act-utc-cross|DAY_BEFORE|$activityUtcMidnightCross", planned.first().key)
    }

    @Test
    fun `planner enforces quiet hours boundaries 06_59 07_00 20_59 21_00 in Algiers`() {
        val todayStart = algiersMillis(2026, 6, 15, 9, 0)
        val activity = Activity(
            id = "act-quiet",
            title = "اجتماع",
            startDate = todayStart,
            endDate = todayStart,
            startTime = "21:30",
            status = ActivityStatus.PLANNED.key
        )

        val at0659 = algiersMillis(2026, 6, 15, 6, 59)
        val at0700 = algiersMillis(2026, 6, 15, 7, 0)
        val at2059 = algiersMillis(2026, 6, 15, 20, 59)
        val at2100 = algiersMillis(2026, 6, 15, 21, 0)

        assertTrue(
            ActivityReminderPlanner.plan(
                listOf(activity), at0659, true, true, InMemoryReminderDedupStore(), algiersZone
            ).isEmpty()
        )
        assertEquals(
            1,
            ActivityReminderPlanner.plan(
                listOf(activity), at0700, true, true, InMemoryReminderDedupStore(), algiersZone
            ).size
        )
        assertEquals(
            1,
            ActivityReminderPlanner.plan(
                listOf(activity), at2059, true, true, InMemoryReminderDedupStore(), algiersZone
            ).size
        )
        assertTrue(
            ActivityReminderPlanner.plan(
                listOf(activity), at2100, true, true, InMemoryReminderDedupStore(), algiersZone
            ).isEmpty()
        )
    }

    @Test
    fun `planner filters only PLANNED activities and respects dayBefore_sameDay options`() {
        val now = algiersMillis(2026, 6, 15, 10, 0)
        val today = algiersMillis(2026, 6, 15, 15, 0)
        val tomorrow = algiersMillis(2026, 6, 16, 10, 0)
        val dayAfterTomorrow = algiersMillis(2026, 6, 17, 10, 0)
        val yesterday = algiersMillis(2026, 6, 14, 10, 0)

        val activities = listOf(
            Activity(id = "a-today", title = "اليوم", startDate = today, endDate = today, status = ActivityStatus.PLANNED.key),
            Activity(id = "a-tomorrow", title = "غدا", startDate = tomorrow, endDate = tomorrow, status = ActivityStatus.PLANNED.key),
            Activity(id = "a-done", title = "منجز", startDate = today, endDate = today, status = ActivityStatus.DONE.key),
            Activity(id = "a-cancelled", title = "ملغى", startDate = tomorrow, endDate = tomorrow, status = ActivityStatus.CANCELLED.key),
            Activity(id = "a-later", title = "بعيد", startDate = dayAfterTomorrow, endDate = dayAfterTomorrow, status = ActivityStatus.PLANNED.key),
            Activity(id = "a-past", title = "سابق", startDate = yesterday, endDate = today, status = ActivityStatus.PLANNED.key)
        )

        val both = ActivityReminderPlanner.plan(activities, now, true, true, InMemoryReminderDedupStore(), algiersZone)
        assertEquals(listOf("a-today", "a-tomorrow"), both.map { it.activityId })

        val onlyDayBefore = ActivityReminderPlanner.plan(activities, now, true, false, InMemoryReminderDedupStore(), algiersZone)
        assertEquals(listOf("a-tomorrow"), onlyDayBefore.map { it.activityId })

        val onlySameDay = ActivityReminderPlanner.plan(activities, now, false, true, InMemoryReminderDedupStore(), algiersZone)
        assertEquals(listOf("a-today"), onlySameDay.map { it.activityId })

        val neither = ActivityReminderPlanner.plan(activities, now, false, false, InMemoryReminderDedupStore(), algiersZone)
        assertTrue(neither.isEmpty())
    }

    @Test
    fun `planner deduplicates notified keys re-triggers when startDate changes and sorts_caps at 10`() {
        val now = algiersMillis(2026, 6, 15, 10, 0)
        val tomorrowOriginal = algiersMillis(2026, 6, 16, 9, 0)
        val tomorrowRescheduled = algiersMillis(2026, 6, 16, 14, 0)

        val dedupStore = InMemoryReminderDedupStore(
            setOf("act-rescheduled|DAY_BEFORE|$tomorrowOriginal")
        )

        val activities = (12 downTo 1).map { idx ->
            val start = if (idx == 1) tomorrowRescheduled else algiersMillis(2026, 6, 15, 8 + (idx % 10), idx)
            Activity(
                id = if (idx == 1) "act-rescheduled" else "act-$idx",
                title = "نشاط $idx",
                startDate = start,
                endDate = start,
                status = ActivityStatus.PLANNED.key
            )
        }

        val planned = ActivityReminderPlanner.plan(activities, now, true, true, dedupStore, algiersZone)

        assertEquals(10, planned.size)
        // Sorted by startDate ascending
        assertTrue(planned.zipWithNext().all { (a, b) -> a.startDate <= b.startDate })
        // Already-notified key with original startDate is excluded; rescheduled startDate is not blocked
        val rescheduledOnly = ActivityReminderPlanner.plan(
            listOf(
                Activity(
                    id = "act-rescheduled",
                    title = "نشاط معدل",
                    startDate = tomorrowRescheduled,
                    endDate = tomorrowRescheduled,
                    status = ActivityStatus.PLANNED.key
                )
            ),
            now,
            true,
            true,
            dedupStore,
            algiersZone
        )
        assertEquals(1, rescheduledOnly.size)
        assertEquals("act-rescheduled|DAY_BEFORE|$tomorrowRescheduled", rescheduledOnly.first().key)

        // Adding key deduplicates subsequent plan call
        dedupStore.add(rescheduledOnly.map { it.key })
        assertTrue(
            ActivityReminderPlanner.plan(
                listOf(
                    Activity(
                        id = "act-rescheduled",
                        title = "نشاط معدل",
                        startDate = tomorrowRescheduled,
                        endDate = tomorrowRescheduled,
                        status = ActivityStatus.PLANNED.key
                    )
                ),
                now,
                true,
                true,
                dedupStore,
                algiersZone
            ).isEmpty()
        )
    }

    @Test
    fun `dedup store prunes entries older than 14 days and retains recent ones`() {
        val now = algiersMillis(2026, 6, 20, 12, 0)
        val oldStart = now - TimeUnit.DAYS.toMillis(15)
        val recentStart = now - TimeUnit.DAYS.toMillis(5)
        val store = InMemoryReminderDedupStore(
            listOf(
                "old|DAY_BEFORE|$oldStart",
                "recent|SAME_DAY|$recentStart",
                "corrupt_key"
            )
        )

        store.prune(ReminderDedupStore.defaultCutoffMillis(now))

        assertFalse(store.contains("old|DAY_BEFORE|$oldStart"))
        assertFalse(store.contains("corrupt_key"))
        assertTrue(store.contains("recent|SAME_DAY|$recentStart"))
    }

    @Test
    fun `notification builder produces privacy-safe single and grouped content without sensitive fields`() {
        val secretLocation = "MARKER_LOCATION_XYZ"
        val secretNotes = "MARKER_NOTES_ABC"
        val secretResponsible = "MARKER_LEADER_NAME"

        val start = algiersMillis(2026, 6, 16, 9, 0)
        val activity = Activity(
            id = "act-priv",
            title = "رحلة كشفية",
            startDate = start,
            endDate = start,
            startTime = "08:30",
            location = secretLocation,
            notesList = listOf(secretNotes),
            responsibleNamesList = listOf(secretResponsible),
            status = ActivityStatus.PLANNED.key
        )

        val planned = ActivityReminderPlanner.plan(
            listOf(activity),
            algiersMillis(2026, 6, 15, 10, 0),
            remindDayBefore = true,
            remindSameDay = true,
            dedupStore = InMemoryReminderDedupStore(),
            zoneId = algiersZone
        )
        assertEquals(1, planned.size)

        val singleBatch = ReminderNotificationContentBuilder.buildBatch(planned)
        assertEquals(1, singleBatch.size)
        val single = singleBatch.first()
        assertEquals("تذكير: رحلة كشفية", single.privateTitle)
        assertEquals("النشاط غداً — 08:30", single.privateBody)
        assertEquals("تذكير بنشاط كشفي", single.publicTitle)
        assertEquals("لديك نشاط قادم، افتح التطبيق لعرض التفاصيل", single.publicBody)
        assertFalse(single.publicTitle.contains("رحلة كشفية"))
        assertFalse(single.publicBody.contains("رحلة كشفية"))

        listOf(single.privateTitle, single.privateBody, single.publicTitle, single.publicBody).forEach { text ->
            assertFalse(text.contains(secretLocation))
            assertFalse(text.contains(secretNotes))
            assertFalse(text.contains(secretResponsible))
        }

        // Same day without startTime
        val sameDayNoTime = ReminderNotificationContentBuilder.buildSingle(
            PlannedReminder(
                key = "k2",
                activityId = "a2",
                kind = ReminderKind.SAME_DAY,
                startDate = start,
                title = "اجتماع المساء",
                startTime = "   "
            )
        )
        assertEquals("النشاط اليوم", sameDayNoTime.privateBody)

        // > 3 reminders -> grouped into 1 notification without titles or sensitive data
        val many = (1..4).map { idx ->
            PlannedReminder(
                key = "k-$idx|SAME_DAY|$start",
                activityId = "k-$idx",
                kind = ReminderKind.SAME_DAY,
                startDate = start,
                title = "عنوان سري $idx $secretLocation",
                startTime = "10:00"
            )
        }
        val groupedBatch = ReminderNotificationContentBuilder.buildBatch(many)
        assertEquals(1, groupedBatch.size)
        val grouped = groupedBatch.first()
        assertEquals("لديك 4 أنشطة قادمة", grouped.privateTitle)
        assertEquals(4, grouped.keys.size)
        assertFalse(grouped.privateTitle.contains(secretLocation))
        assertFalse(grouped.privateBody.contains(secretLocation))
        assertFalse(grouped.privateTitle.contains("عنوان سري"))
        assertFalse(grouped.publicTitle.contains("عنوان سري"))

        // Stable notification IDs
        val id1 = ReminderNotificationContentBuilder.notificationIdForKey("a|DAY_BEFORE|123")
        val id2 = ReminderNotificationContentBuilder.notificationIdForKey("a|DAY_BEFORE|123")
        assertEquals(id1, id2)
        assertTrue(id1 >= 0)
        assertTrue(id1 != ReminderNotificationContentBuilder.GROUP_NOTIFICATION_ID)
    }

    @Test
    fun `worker policy validates all preconditions and classifies transient vs non-transient failures`() {
        assertTrue(
            ActivityReminderWorkerPolicy.shouldRun(
                remindersEnabled = true,
                notificationsAllowed = true,
                hasCurrentUser = true,
                leaderStatus = "approved",
                isEmailVerified = true
            )
        )
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(false, true, true, "approved", true))
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(true, false, true, "approved", true))
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(true, true, false, "approved", true))
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(true, true, true, "pending", true))
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(true, true, true, "rejected", true))
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(true, true, true, null, true))
        assertFalse(ActivityReminderWorkerPolicy.shouldRun(true, true, true, "approved", false))

        val unavailable = FirebaseFirestoreException("unavailable", FirebaseFirestoreException.Code.UNAVAILABLE)
        val deadline = FirebaseFirestoreException("deadline", FirebaseFirestoreException.Code.DEADLINE_EXCEEDED)
        val permissionDenied = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        val unauthenticated = FirebaseFirestoreException("unauth", FirebaseFirestoreException.Code.UNAUTHENTICATED)
        val ioEx = IOException("offline")

        val timeoutEx: TimeoutCancellationException = runCatching {
            runBlocking {
                withTimeout(1) { kotlinx.coroutines.delay(100) }
            }
        }.exceptionOrNull() as TimeoutCancellationException

        assertEquals(WorkerOutcome.RETRY, ActivityReminderWorkerPolicy.classifyFailure(unavailable, runAttemptCount = 0))
        assertEquals(WorkerOutcome.RETRY, ActivityReminderWorkerPolicy.classifyFailure(deadline, runAttemptCount = 2))
        assertEquals(WorkerOutcome.SUCCESS_GIVE_UP, ActivityReminderWorkerPolicy.classifyFailure(unavailable, runAttemptCount = 3))
        assertEquals(WorkerOutcome.RETRY, ActivityReminderWorkerPolicy.classifyFailure(ioEx, runAttemptCount = 1))
        assertEquals(WorkerOutcome.RETRY, ActivityReminderWorkerPolicy.classifyFailure(timeoutEx, runAttemptCount = 0))

        assertEquals(WorkerOutcome.SUCCESS_GIVE_UP, ActivityReminderWorkerPolicy.classifyFailure(permissionDenied, runAttemptCount = 0))
        assertEquals(WorkerOutcome.SUCCESS_GIVE_UP, ActivityReminderWorkerPolicy.classifyFailure(unauthenticated, runAttemptCount = 0))
        assertEquals(WorkerOutcome.SUCCESS_GIVE_UP, ActivityReminderWorkerPolicy.classifyFailure(IllegalStateException("bad"), runAttemptCount = 0))
        assertEquals("PERMISSION_DENIED", ActivityReminderWorkerPolicy.firestoreErrorCodeOrNull(permissionDenied))
    }

    @Test
    fun `same day reminder with valid startTime is planned before start and skipped after start`() {
        val today = algiersMillis(2026, 6, 15, 0, 0)
        val morningActivity = Activity(
            id = "act-morning",
            title = "اجتماع الصباح",
            startDate = today,
            endDate = today,
            startTime = "09:00",
            status = ActivityStatus.PLANNED.key
        )

        val beforeStart = algiersMillis(2026, 6, 15, 8, 59)
        val afterStart = algiersMillis(2026, 6, 15, 9, 1)
        val evening = algiersMillis(2026, 6, 15, 20, 0)

        val plannedBefore = ActivityReminderPlanner.plan(
            activities = listOf(morningActivity),
            nowMillis = beforeStart,
            remindDayBefore = true,
            remindSameDay = true,
            dedupStore = InMemoryReminderDedupStore(),
            zoneId = algiersZone
        )
        assertEquals(1, plannedBefore.size)
        assertEquals(ReminderKind.SAME_DAY, plannedBefore.first().kind)

        assertTrue(
            ActivityReminderPlanner.plan(
                activities = listOf(morningActivity),
                nowMillis = afterStart,
                remindDayBefore = true,
                remindSameDay = true,
                dedupStore = InMemoryReminderDedupStore(),
                zoneId = algiersZone
            ).isEmpty()
        )
        assertTrue(
            ActivityReminderPlanner.plan(
                activities = listOf(morningActivity),
                nowMillis = evening,
                remindDayBefore = true,
                remindSameDay = true,
                dedupStore = InMemoryReminderDedupStore(),
                zoneId = algiersZone
            ).isEmpty()
        )
    }

    @Test
    fun `same day reminder without valid startTime is planned at 13_59 and skipped at 14_00`() {
        val today = algiersMillis(2026, 6, 15, 0, 0)
        val blankTimeActivity = Activity(
            id = "act-no-time",
            title = "نشاط بدون توقيت",
            startDate = today,
            endDate = today,
            startTime = "",
            status = ActivityStatus.PLANNED.key
        )
        val invalidTimeActivity = Activity(
            id = "act-invalid-time",
            title = "نشاط بتوقيت غير صالح",
            startDate = today,
            endDate = today,
            startTime = "25:99",
            status = ActivityStatus.PLANNED.key
        )

        val at1359 = algiersMillis(2026, 6, 15, 13, 59)
        val at1400 = algiersMillis(2026, 6, 15, 14, 0)

        val plannedAt1359 = ActivityReminderPlanner.plan(
            activities = listOf(blankTimeActivity, invalidTimeActivity),
            nowMillis = at1359,
            remindDayBefore = true,
            remindSameDay = true,
            dedupStore = InMemoryReminderDedupStore(),
            zoneId = algiersZone
        )
        assertEquals(listOf("act-invalid-time", "act-no-time"), plannedAt1359.map { it.activityId })

        assertTrue(
            ActivityReminderPlanner.plan(
                activities = listOf(blankTimeActivity, invalidTimeActivity),
                nowMillis = at1400,
                remindDayBefore = true,
                remindSameDay = true,
                dedupStore = InMemoryReminderDedupStore(),
                zoneId = algiersZone
            ).isEmpty()
        )
    }
}
