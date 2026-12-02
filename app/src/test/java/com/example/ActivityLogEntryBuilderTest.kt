package com.example

import com.example.data.log.ActivityLogEntryBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityLogEntryBuilderTest {

    @Test
    fun `blank userId returns null so callers skip logging`() {
        assertNull(
            ActivityLogEntryBuilder.build(
                userId = "   ",
                userName = "أمين",
                action = "CREATE",
                targetType = "SCOUT",
                targetId = "s1",
                targetName = "شبل"
            )
        )
    }

    @Test
    fun `blank userName defaults to Arabic fallback and omits blank details and unitId`() {
        val entry = ActivityLogEntryBuilder.build(
            userId = "leader_1",
            userName = "   ",
            action = "UPDATE",
            targetType = "ACTIVITY",
            targetId = "act_1",
            targetName = "مخيم",
            details = "   ",
            unitId = "",
            timestamp = 1_750_000_000_000L
        )

        assertNotNull(entry)
        entry!!
        assertEquals(
            setOf("timestamp", "userId", "userName", "action", "targetType", "targetId", "targetName"),
            entry.keys
        )
        assertEquals(ActivityLogEntryBuilder.DEFAULT_USER_NAME, entry["userName"])
        assertFalse(entry.containsKey("details"))
        assertFalse(entry.containsKey("unitId"))
        assertFalse(entry.containsKey("meta"))
    }

    @Test
    fun `builder enforces Firestore rule character length limits on all string fields`() {
        val entry = ActivityLogEntryBuilder.build(
            userId = "u1",
            userName = "أ".repeat(500),
            action = "A".repeat(120),
            targetType = "T".repeat(120),
            targetId = "id_".repeat(150),
            targetName = "ن".repeat(2000),
            details = "ت".repeat(25000),
            meta = mapOf("score" to 10),
            unitId = "unit_a",
            timestamp = 0L
        )

        assertNotNull(entry)
        entry!!
        assertEquals(ActivityLogEntryBuilder.MAX_USER_NAME_LENGTH, (entry["userName"] as String).length)
        assertEquals(ActivityLogEntryBuilder.MAX_ACTION_LENGTH, (entry["action"] as String).length)
        assertEquals(ActivityLogEntryBuilder.MAX_TARGET_TYPE_LENGTH, (entry["targetType"] as String).length)
        assertEquals(ActivityLogEntryBuilder.MAX_TARGET_ID_LENGTH, (entry["targetId"] as String).length)
        assertEquals(ActivityLogEntryBuilder.MAX_TARGET_NAME_LENGTH, (entry["targetName"] as String).length)
        assertEquals(ActivityLogEntryBuilder.MAX_DETAILS_LENGTH, (entry["details"] as String).length)
        assertTrue((entry["timestamp"] as Long) > 0L)
        assertEquals("unit_a", entry["unitId"])
        assertEquals(mapOf("score" to 10), entry["meta"])
    }
}
