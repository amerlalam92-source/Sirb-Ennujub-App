package com.example

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestoreRulesContractTest {

    private fun readFirestoreRules(): String {
        val candidates = listOf(
            File("firestore.rules"),
            File("../firestore.rules")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate firestore.rules from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `firestore rules contain hardened helper functions and closed collections`() {
        val rules = readFirestoreRules()

        assertTrue("Missing validNewTx helper", rules.contains("function validNewTx(d)"))
        assertTrue("Missing auditTxUpdateOk helper", rules.contains("function auditTxUpdateOk()"))
        assertTrue("Missing validLog helper", rules.contains("function validLog(d)"))
        assertTrue("Missing isApprovedMainLeader helper", rules.contains("function isApprovedMainLeader()"))

        val legacyTransactionsRule = Regex(
            """match\s+/finance_transactions/\{docId\}\s*\{\s*allow\s+read\s*,\s*write\s*:\s*if\s+isApprovedLeader\(\)\s*;"""
        )
        assertFalse(
            "Over-permissive finance_transactions wildcard rule must not be present",
            legacyTransactionsRule.containsMatchIn(rules)
        )

        val legacySettingsRule = Regex(
            """allow\s+write\s*:\s*if\s+isApprovedLeader\(\)\s*&&\s*docId\s*!=\s*['"]app_update['"]"""
        )
        assertFalse(
            "Legacy non-main-leader settings write rule must not be present",
            legacySettingsRule.containsMatchIn(rules)
        )

        val appUpdateLockedRule = Regex(
            """match\s+/settings/app_update\s*\{[^}]*allow\s+read\s*:\s*if\s+isSignedIn\(\)\s*;[^}]*allow\s+write\s*:\s*if\s+false\s*;"""
        )
        assertTrue(
            "settings/app_update must enforce allow write: if false",
            appUpdateLockedRule.containsMatchIn(rules)
        )

        val settingsSplitRule = Regex(
            """match\s+/settings/\{docId\}\s*\{[^}]*allow\s+create\s*:\s*if\s*\(isApprovedLeader\(\)\s*&&\s*docId\s*==\s*'attendance_points'\)\s*\|\|\s*\(isApprovedMainLeader\(\)\s*&&\s*docId\s+in\s+\['branding',\s*'custom_terms'\]\)\s*;[^}]*allow\s+update,\s*delete\s*:\s*if\s+isApprovedMainLeader\(\)\s*&&\s*docId\s+in\s+\['attendance_points',\s*'branding',\s*'custom_terms'\]\s*;"""
        )
        assertTrue(
            "settings/{docId} must allow leader create only for attendance_points and restrict branding/custom_terms + updates/deletes to main leader",
            settingsSplitRule.containsMatchIn(rules)
        )

        val activitiesMainLeaderDelete = Regex(
            """match\s+/activities/\{activityId\}\s*\{[^}]*allow\s+read,\s*create,\s*update\s*:\s*if\s+isApprovedLeader\(\)\s*;[^}]*allow\s+delete\s*:\s*if\s+isApprovedMainLeader\(\)\s*;"""
        )
        assertTrue(
            "activities/{activityId} must restrict delete to isApprovedMainLeader()",
            activitiesMainLeaderDelete.containsMatchIn(rules)
        )

        assertFalse(
            "finance_transactions delete rule must not allow isRolledBack bypass for non-main leaders",
            rules.contains("resource.data.get('isRolledBack', false) == true || isApprovedMainLeader()")
        )

        val financeSubscriptionsRule = Regex(
            """match\s+/finance_subscriptions/\{docId\}\s*\{[^}]*allow\s+read,\s*create,\s*update\s*:\s*if\s+isApprovedLeader\(\)\s*;[^}]*allow\s+delete\s*:\s*if\s+isApprovedMainLeader\(\)\s*;"""
        )
        assertTrue(
            "finance_subscriptions must restrict delete to isApprovedMainLeader()",
            financeSubscriptionsRule.containsMatchIn(rules)
        )

        val financeSettingsRule = Regex(
            """match\s+/finance_settings/\{docId\}\s*\{[^}]*allow\s+create\s*:\s*if\s+isApprovedLeader\(\)\s*&&\s*docId\s*==\s*'defaults'\s*;[^}]*allow\s+update,\s*delete\s*:\s*if\s+isApprovedMainLeader\(\)\s*&&\s*docId\s*==\s*'defaults'\s*;"""
        )
        assertTrue(
            "finance_settings must restrict docId to defaults and restrict update/delete to isApprovedMainLeader()",
            financeSettingsRule.containsMatchIn(rules)
        )
    }

    @Test
    fun `leaders and activity_log rules allow atomic self-demotion and preserve audit log immutability`() {
        val rules = readFirestoreRules()

        val leadersBlockMatch = Regex("""match\s+/leaders/\{uid\}\s*\{([^}]*)\}""").find(rules)
        assertTrue("Missing /leaders/{uid} match block", leadersBlockMatch != null)
        val leadersBlock = leadersBlockMatch!!.groupValues[1]

        val updateLineMatch = Regex("""allow\s+update\s*:[^;]*;""").find(leadersBlock)
        assertTrue("Missing allow update rule inside /leaders/{uid}", updateLineMatch != null)
        val updateRule = updateLineMatch!!.value

        assertTrue(
            "leaders update rule must allow self-demotion via request.auth.uid == uid",
            updateRule.contains("request.auth.uid == uid")
        )
        assertTrue(
            "leaders update rule must restrict self-demotion keys via hasOnly(['isMainLeader'])",
            updateRule.contains("hasOnly(['isMainLeader'])")
        )
        assertTrue(
            "leaders update rule must restrict self-update of isMainLeader to false",
            updateRule.contains("request.resource.data.isMainLeader == false")
        )
        assertFalse(
            "leaders update rule must never allow setting isMainLeader == true",
            updateRule.contains("isMainLeader == true")
        )

        val deleteLineMatch = Regex("""allow\s+delete\s*:[^;]*;""").find(leadersBlock)
        assertTrue("Missing allow delete rule inside /leaders/{uid}", deleteLineMatch != null)
        val deleteRule = deleteLineMatch!!.value
        assertTrue(
            "leaders delete rule must preserve !isApprovedMainLeader() self-delete guard",
            deleteRule.contains("!isApprovedMainLeader()")
        )
        assertTrue(
            "leaders delete rule must preserve request.auth.uid != uid for main-leader delete",
            deleteRule.contains("request.auth.uid != uid")
        )

        val activityLogBlockMatch = Regex("""match\s+/activity_log/\{docId\}\s*\{([^}]*)\}""").find(rules)
        assertTrue("Missing /activity_log/{docId} match block", activityLogBlockMatch != null)
        val activityLogBlock = activityLogBlockMatch!!.groupValues[1]
        assertTrue(
            "activity_log must forbid updates",
            activityLogBlock.contains("allow update: if false")
        )
        assertTrue(
            "activity_log must restrict delete to isApprovedMainLeader()",
            activityLogBlock.contains("allow delete: if isApprovedMainLeader()")
        )
    }

    @Test
    fun `leaders rules allow heartbeat, successor selection, and 7-day atomic succession`() {
        val rules = readFirestoreRules()
        val leadersBlockMatch = Regex("""match\s+/leaders/\{uid\}\s*\{([^}]*)\}""").find(rules)
        assertTrue("Missing /leaders/{uid} match block", leadersBlockMatch != null)
        val leadersBlock = leadersBlockMatch!!.groupValues[1]

        val createLineMatch = Regex("""allow\s+create\s*:[^;]*;""").find(leadersBlock)
        assertTrue("Missing allow create rule inside /leaders/{uid}", createLineMatch != null)
        val createRule = createLineMatch!!.value
        assertTrue("create rule must allow successorUid", createRule.contains("'successorUid'"))
        assertTrue("create rule must allow lastSeenMillis", createRule.contains("'lastSeenMillis'"))

        val updateLineMatch = Regex("""allow\s+update\s*:[^;]*;""").find(leadersBlock)
        assertTrue("Missing allow update rule inside /leaders/{uid}", updateLineMatch != null)
        val updateRule = updateLineMatch!!.value
        assertTrue("update rule must allow lastSeenMillis heartbeat", updateRule.contains("hasOnly(['lastSeenMillis'])"))
        assertTrue("update rule must allow main leader successorUid update", updateRule.contains("hasOnly(['successorUid'])"))
        assertTrue("update rule must check 7-day threshold 604800000", updateRule.contains("604800000"))
        assertTrue("update rule must verify old main leader demotion atomically with getAfter", updateRule.contains("getAfter("))
        assertFalse("leaders update rule must never allow setting isMainLeader == true", updateRule.contains("isMainLeader == true"))
    }
}
