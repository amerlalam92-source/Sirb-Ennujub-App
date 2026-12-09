package com.example.data.auth

/**
 * ثوابت أسماء حقول وقيم مجموعة القادة (leaders) المتوافقة مع قواعد Firestore.
 */
object LeaderFields {
    const val COLLECTION_LEADERS = "leaders"

    const val UID = "uid"
    const val FULL_NAME = "fullName"
    const val EMAIL = "email"
    const val PHOTO_URL = "photoUrl"
    const val CREATED_AT = "createdAt"
    const val ROLE = "role"
    const val IS_MAIN_LEADER = "isMainLeader"
    const val STATUS = "status"
    const val UNIT_ID = "unitId"
    const val SUCCESSOR_UID = "successorUid"
    const val LAST_SEEN_MILLIS = "lastSeenMillis"
    const val SUCCEEDED_FROM_UID = "succeededFromUid"

    const val ROLE_LEADER = "leader"
    const val STATUS_PENDING = "pending"
    const val STATUS_APPROVED = "approved"
    const val DEFAULT_UNIT_ID = "default"
    const val DEFAULT_FULL_NAME = "قائد كشفي"

    const val MAX_FULL_NAME_LENGTH = 200
    const val MAX_EMAIL_LENGTH = 320

    val ALLOWED_CREATE_KEYS = setOf(
        UID,
        FULL_NAME,
        EMAIL,
        PHOTO_URL,
        CREATED_AT,
        ROLE,
        IS_MAIN_LEADER,
        STATUS,
        UNIT_ID,
        SUCCESSOR_UID,
        LAST_SEEN_MILLIS
    )

    val SELF_ALLOWED_UPDATE_KEYS = setOf(
        PHOTO_URL,
        FULL_NAME,
        EMAIL,
        CREATED_AT
    )
}
