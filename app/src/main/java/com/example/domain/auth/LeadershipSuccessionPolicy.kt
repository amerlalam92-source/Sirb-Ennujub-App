package com.example.domain.auth

/**
 * سياسة الانتقال التلقائي للرئاسة الكشفية (Dead Man's Switch).
 * تتحقق من غياب القائد الرئيسي الحالي لأكثر من 7 أيام (604,800,000 مللي ثانية)
 * ووجود خليفة معتمَد محدّد في حقل successorUid ليتولى الرئاسة تلقائياً عند فتح التطبيق.
 */
object LeadershipSuccessionPolicy {
    const val SEVEN_DAYS_MILLIS = 7L * 24L * 60L * 60L * 1000L // 604_800_000L
    const val SUCCESSION_NOTICE_MESSAGE =
        "لقد تم نقل الرئاسة إليك تلقائياً بسبب غياب القائد السابق لأكثر من أسبوع. يرجى اختيار خليفة جديد من الإعدادات."

    sealed interface Decision {
        data object NotEligible : Decision
        data class TransferToCurrentLeader(val oldMainLeaderUid: String) : Decision
    }

    fun evaluate(
        currentLeader: Leader?,
        mainLeaders: List<Leader>,
        nowMillis: Long
    ): Decision {
        if (currentLeader == null) return Decision.NotEligible
        if (currentLeader.uid.isBlank() || currentLeader.status != "approved") {
            return Decision.NotEligible
        }
        if (currentLeader.isMainLeader) return Decision.NotEligible

        val activeMainLeader = mainLeaders.firstOrNull {
            it.isMainLeader && it.uid.isNotBlank() && it.uid != currentLeader.uid
        } ?: return Decision.NotEligible

        if (activeMainLeader.successorUid != currentLeader.uid) {
            return Decision.NotEligible
        }
        if (activeMainLeader.lastSeenMillis <= 0L) {
            return Decision.NotEligible
        }

        val elapsedMillis = nowMillis - activeMainLeader.lastSeenMillis
        if (elapsedMillis <= SEVEN_DAYS_MILLIS) {
            return Decision.NotEligible
        }

        return Decision.TransferToCurrentLeader(oldMainLeaderUid = activeMainLeader.uid)
    }
}
