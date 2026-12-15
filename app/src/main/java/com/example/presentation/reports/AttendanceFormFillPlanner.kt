package com.example.presentation.reports

import com.example.domain.attendance.AttendanceStatus
import com.example.domain.common.AppTimeZone
import com.example.domain.scout.Scout
import java.util.Date
import java.util.Locale

internal data class AttendanceFormRowDisplay(
    val prevDebtText: String,
    val amountText: String,
    val checkedStatusIdx: Int?
)

internal data class AttendanceFormSummary(
    val isFilled: Boolean,
    val totalAttendees: Int,
    val totalScouts: Int,
    val totalCollected: Int,
    val totalCellText: String,
    val attendanceSummaryText: String
)

/**
 * مخطط بيانات استمارة الحضور (فارغة للطباعة اليدوية أو مملوءة بعد تسجيل الحضور)
 * دوال نقية بدون أي تبعيات رسم Android لتسهيل الاختبار الصارم.
 */
internal object AttendanceFormFillPlanner {

    fun statusBoxIndex(status: AttendanceStatus): Int = when (status) {
        AttendanceStatus.PRESENT -> 0
        AttendanceStatus.LATE -> 1
        AttendanceStatus.VERY_LATE -> 2
        AttendanceStatus.ABSENT_EXCUSED -> 3
        AttendanceStatus.ABSENT_UNEXCUSED -> 4
    }

    fun checkColorArgb(status: AttendanceStatus): Int =
        if (status.isPresentOrLate) 0xFF2E7D32.toInt() else 0xFFD32F2F.toInt()

    fun boxTintColorArgb(status: AttendanceStatus): Int = when (status) {
        AttendanceStatus.PRESENT -> 0xFFE8F5E9.toInt()
        AttendanceStatus.LATE, AttendanceStatus.VERY_LATE -> 0xFFFFF8E1.toInt()
        AttendanceStatus.ABSENT_EXCUSED -> 0xFFFFE0B2.toInt()
        AttendanceStatus.ABSENT_UNEXCUSED -> 0xFFFFEBEE.toInt()
    }

    fun formatActivityDate(activityDateMillis: Long?): String {
        if (activityDateMillis == null || activityDateMillis <= 0L) return ""
        return AppTimeZone.newDateFormat("yyyy/MM/dd", Locale.US).format(Date(activityDateMillis))
    }

    fun buildRowDisplay(
        scoutId: String,
        isFilled: Boolean,
        attendanceByScout: Map<String, AttendanceStatus>,
        paidByScout: Map<String, Int>,
        preActivityDebtByScout: Map<String, Int>,
        remainingDebtsMap: Map<String, Int>
    ): AttendanceFormRowDisplay {
        if (!isFilled) {
            val prevDebt = remainingDebtsMap[scoutId] ?: 0
            return AttendanceFormRowDisplay(
                prevDebtText = if (prevDebt > 0) "$prevDebt" else "-",
                amountText = "",
                checkedStatusIdx = null
            )
        }
        val prevDebt = preActivityDebtByScout[scoutId] ?: 0
        val paid = paidByScout[scoutId] ?: 0
        val status = attendanceByScout[scoutId]
        return AttendanceFormRowDisplay(
            prevDebtText = if (prevDebt > 0) "$prevDebt" else "-",
            amountText = if (paid > 0) "$paid دج" else "-",
            checkedStatusIdx = status?.let { statusBoxIndex(it) }
        )
    }

    fun computeSummary(
        scouts: List<Scout>,
        attendanceByScout: Map<String, AttendanceStatus>,
        paidByScout: Map<String, Int>
    ): AttendanceFormSummary {
        val isFilled = attendanceByScout.isNotEmpty()
        if (!isFilled) {
            return AttendanceFormSummary(
                isFilled = false,
                totalAttendees = 0,
                totalScouts = scouts.size,
                totalCollected = 0,
                totalCellText = "",
                attendanceSummaryText = ""
            )
        }
        val totalAttendees = scouts.count { attendanceByScout[it.id]?.isPresentOrLate == true }
        val totalCollected = scouts.sumOf { paidByScout[it.id] ?: 0 }
        return AttendanceFormSummary(
            isFilled = true,
            totalAttendees = totalAttendees,
            totalScouts = scouts.size,
            totalCollected = totalCollected,
            totalCellText = "$totalCollected دج",
            attendanceSummaryText = "الحضور: $totalAttendees / ${scouts.size}"
        )
    }
}
