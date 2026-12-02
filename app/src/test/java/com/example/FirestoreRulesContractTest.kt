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

        val financeSettingsRule = Regex(
            """match\s+/finance_settings/\{docId\}\s*\{[^}]*allow\s+create\s*:\s*if\s+isApprovedLeader\(\)\s*;[^}]*allow\s+update,\s*delete\s*:\s*if\s+isApprovedMainLeader\(\)\s*;"""
        )
        assertTrue(
            "finance_settings must restrict update/delete to isApprovedMainLeader()",
            financeSettingsRule.containsMatchIn(rules)
        )
    }
}
