package com.example.data.preferences

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.TimeUnit

/**
 * واجهة مخزن منع تكرار التذكيرات (قابلة للاختبار في JVM بدون Android).
 */
interface ReminderDedupStore {
    fun contains(key: String): Boolean
    fun add(keys: Collection<String>)
    fun prune(cutoffMillis: Long)
    fun clear()

    companion object {
        const val RETENTION_DAYS = 14L

        fun defaultCutoffMillis(nowMillis: Long = System.currentTimeMillis()): Long {
            return nowMillis - TimeUnit.DAYS.toMillis(RETENTION_DAYS)
        }

        fun extractStartDateMillis(key: String): Long? {
            return key.substringAfterLast('|', missingDelimiterValue = "").toLongOrNull()
        }
    }
}

/**
 * مخزن ذاكري لمنع تكرار التذكيرات يُستخدم في الاختبارات.
 */
class InMemoryReminderDedupStore(
    initialKeys: Collection<String> = emptySet()
) : ReminderDedupStore {
    private val keys = initialKeys.toMutableSet()

    override fun contains(key: String): Boolean = key in keys

    override fun add(keys: Collection<String>) {
        this.keys.addAll(keys)
    }

    override fun prune(cutoffMillis: Long) {
        keys.removeAll { key ->
            val startDate = ReminderDedupStore.extractStartDateMillis(key)
            startDate == null || startDate < cutoffMillis
        }
    }

    override fun clear() {
        keys.clear()
    }

    fun snapshot(): Set<String> = keys.toSet()
}

/**
 * مدير تخزين تفضيلات تذكيرات الأنشطة محلياً لكل جهاز باستخدام SharedPreferences.
 */
class ReminderPreferences(context: Context) : ReminderDedupStore {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        const val PREFS_NAME = "scout_reminder_preferences"
        private const val KEY_ENABLED = "reminders_enabled"
        private const val KEY_REMIND_DAY_BEFORE = "remind_day_before"
        private const val KEY_REMIND_SAME_DAY = "remind_same_day"
        private const val KEY_DEDUP_SET = "notified_reminder_keys"
    }

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    var remindDayBefore: Boolean
        get() = prefs.getBoolean(KEY_REMIND_DAY_BEFORE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_REMIND_DAY_BEFORE, value).apply()
        }

    var remindSameDay: Boolean
        get() = prefs.getBoolean(KEY_REMIND_SAME_DAY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_REMIND_SAME_DAY, value).apply()
        }

    @Synchronized
    override fun contains(key: String): Boolean {
        val current = prefs.getStringSet(KEY_DEDUP_SET, null) ?: return false
        return key in current
    }

    @Synchronized
    override fun add(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val updated = HashSet(prefs.getStringSet(KEY_DEDUP_SET, null) ?: emptySet())
        updated.addAll(keys)
        prefs.edit().putStringSet(KEY_DEDUP_SET, updated).apply()
    }

    @Synchronized
    override fun prune(cutoffMillis: Long) {
        val existing = prefs.getStringSet(KEY_DEDUP_SET, null) ?: return
        if (existing.isEmpty()) return
        val retained = existing.filterTo(HashSet()) { key ->
            val startDate = ReminderDedupStore.extractStartDateMillis(key)
            startDate != null && startDate >= cutoffMillis
        }
        if (retained.size != existing.size) {
            prefs.edit().putStringSet(KEY_DEDUP_SET, retained).apply()
        }
    }

    @Synchronized
    override fun clear() {
        prefs.edit().remove(KEY_DEDUP_SET).apply()
    }

    @Synchronized
    fun clearAll() {
        prefs.edit().clear().apply()
    }
}
