package com.example.domain.attendance

/**
 * حالات حضور الشبل في الأنشطة الكشفية
 */
enum class AttendanceStatus(val key: String, val arabicLabel: String) {
    PRESENT("present", "حاضر"),
    LATE("late", "متأخر"),
    VERY_LATE("very_late", "متأخر جداً"),
    ABSENT_EXCUSED("absent_excused", "غائب بعذر"),
    ABSENT_UNEXCUSED("absent_unexcused", "غائب بدون عذر");

    val isPresentOrLate: Boolean
        get() = this == PRESENT || this == LATE || this == VERY_LATE

    val isAbsent: Boolean
        get() = this == ABSENT_EXCUSED || this == ABSENT_UNEXCUSED

    companion object {
        fun fromKey(key: String): AttendanceStatus {
            return entries.find { it.key.equals(key, ignoreCase = true) } ?: PRESENT
        }

        fun fromKeyOrNull(key: String?): AttendanceStatus? {
            val normalized = key?.trim().orEmpty()
            if (normalized.isEmpty()) return null
            return entries.find { it.key.equals(normalized, ignoreCase = true) }
        }

        fun fromKeyOrLabelOrNull(raw: String?): AttendanceStatus? {
            val normalized = raw?.trim().orEmpty()
            if (normalized.isEmpty()) return null
            return entries.find {
                it.key.equals(normalized, ignoreCase = true) ||
                    it.arabicLabel == normalized
            }
        }

        fun getAllKeys(): List<String> = entries.map { it.key }
    }
}
