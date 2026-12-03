package com.example.data.log

/**
 * منشئ موحد لوثائق سجل النشاط (activity_log) يضمن تطابق المفاتيح والأطوال مع قواعد Firestore.
 */
object ActivityLogEntryBuilder {
    const val DEFAULT_USER_NAME = "قائد كشفي"
    const val MAX_USER_NAME_LENGTH = 200
    const val MAX_ACTION_LENGTH = 50
    const val MAX_TARGET_TYPE_LENGTH = 50
    const val MAX_TARGET_ID_LENGTH = 200
    const val MAX_TARGET_NAME_LENGTH = 1000
    const val MAX_DETAILS_LENGTH = 20000

    val ALLOWED_KEYS: Set<String> = setOf(
        "timestamp",
        "userId",
        "userName",
        "action",
        "targetType",
        "targetId",
        "targetName",
        "details",
        "unitId",
        "meta"
    )

    val REQUIRED_KEYS: Set<String> = setOf(
        "timestamp",
        "userId",
        "userName",
        "action",
        "targetType",
        "targetName"
    )

    fun build(
        userId: String,
        userName: String,
        action: String,
        targetType: String,
        targetId: String = "",
        targetName: String,
        details: String? = null,
        meta: Map<String, Any?>? = null,
        unitId: String? = null,
        timestamp: Long = System.currentTimeMillis()
    ): HashMap<String, Any?>? {
        val cleanUserId = userId.trim()
        if (cleanUserId.isBlank()) return null

        val safeTimestamp: Long = if (timestamp > 0L) timestamp else System.currentTimeMillis()
        val safeUserName: String = userName.trim().ifBlank { DEFAULT_USER_NAME }.take(MAX_USER_NAME_LENGTH)
        val safeAction: String = action.trim().take(MAX_ACTION_LENGTH)
        val safeTargetType: String = targetType.trim().take(MAX_TARGET_TYPE_LENGTH)
        val safeTargetId: String = targetId.trim().take(MAX_TARGET_ID_LENGTH)
        val safeTargetName: String = targetName.trim().take(MAX_TARGET_NAME_LENGTH)

        val entry = hashMapOf<String, Any?>(
            "timestamp" to safeTimestamp,
            "userId" to cleanUserId,
            "userName" to safeUserName,
            "action" to safeAction,
            "targetType" to safeTargetType,
            "targetId" to safeTargetId,
            "targetName" to safeTargetName
        )

        val cleanDetails = details?.trim()
        if (!cleanDetails.isNullOrBlank()) {
            entry["details"] = cleanDetails.take(MAX_DETAILS_LENGTH)
        }

        val cleanUnitId = unitId?.trim()
        if (!cleanUnitId.isNullOrBlank()) {
            entry["unitId"] = cleanUnitId
        }

        if (meta != null) {
            entry["meta"] = meta
        }

        return entry
    }
}
