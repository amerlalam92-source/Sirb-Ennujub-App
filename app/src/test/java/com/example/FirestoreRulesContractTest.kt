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

    private fun extractMatchBlock(rules: String, matchHeaderPrefix: String): String {
        val startIdx = rules.indexOf(matchHeaderPrefix)
        require(startIdx >= 0) { "Match block not found: $matchHeaderPrefix" }
        val openBrace = rules.indexOf('{', startIdx + matchHeaderPrefix.length)
        require(openBrace >= 0) { "Opening brace not found for: $matchHeaderPrefix" }
        var depth = 0
        var i = openBrace
        while (i < rules.length) {
            when (rules[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return rules.substring(openBrace + 1, i)
                }
            }
            i++
        }
        error("Closing brace not found for: $matchHeaderPrefix")
    }

    private fun extractRuleStatement(block: String, rulePrefix: String): String {
        val startIdx = block.indexOf(rulePrefix)
        require(startIdx >= 0) { "Rule not found: $rulePrefix" }
        val semiIdx = block.indexOf(';', startIdx)
        require(semiIdx > startIdx) { "Terminating ';' not found for: $rulePrefix" }
        return block.substring(startIdx, semiIdx + 1)
    }

    private fun splitTopLevelOrClauses(allowStatement: String): List<String> {
        val ifIdx = allowStatement.indexOf("if")
        require(ifIdx >= 0) { "Missing 'if' in statement: $allowStatement" }
        val expr = allowStatement.substring(ifIdx + 2).trim().removeSuffix(";").trim()
        val clauses = mutableListOf<String>()
        var parenDepth = 0
        var inSingleQuote = false
        var start = 0
        var i = 0
        while (i < expr.length) {
            val c = expr[i]
            if (inSingleQuote) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '\'') inSingleQuote = false
            } else {
                when (c) {
                    '\'' -> inSingleQuote = true
                    '(' -> parenDepth++
                    ')' -> parenDepth--
                    '|' -> if (parenDepth == 0 && i + 1 < expr.length && expr[i + 1] == '|') {
                        clauses.add(expr.substring(start, i).trim())
                        start = i + 2
                        i++
                    }
                }
            }
            i++
        }
        clauses.add(expr.substring(start).trim())
        return clauses
    }

    @Test
    fun `structural rules check - leaders and activity_log enforce atomic self-demotion and audit log immutability`() {
        val rules = readFirestoreRules()
        assertTrue("Missing leaderPath(id) helper", rules.contains("function leaderPath(id)"))

        val leadersBlock = extractMatchBlock(rules, "match /leaders/{uid}")
        val updateRule = extractRuleStatement(leadersBlock, "allow update:")
        val clauses = splitTopLevelOrClauses(updateRule)
        assertTrue("Expected 7 top-level update clauses in /leaders/{uid}, got ${clauses.size}", clauses.size == 7)

        val selfDemoteClause = clauses[4]
        assertTrue(
            "Self-demotion clause must require isApprovedMainLeader() and request.auth.uid == uid",
            selfDemoteClause.contains("isApprovedMainLeader()") && selfDemoteClause.contains("request.auth.uid == uid")
        )
        assertTrue(
            "Self-demotion clause must allow ['isMainLeader', 'successorUid']",
            selfDemoteClause.contains("hasOnly(['isMainLeader', 'successorUid'])")
        )
        assertTrue(
            "Self-demotion clause must restrict isMainLeader == false and prevent non-empty successorUid",
            selfDemoteClause.contains("request.resource.data.isMainLeader == false") &&
                selfDemoteClause.contains("request.resource.data.successorUid == ''")
        )

        val deleteRule = extractRuleStatement(leadersBlock, "allow delete:")
        assertTrue(
            "leaders delete rule must preserve !isApprovedMainLeader() self-delete guard",
            deleteRule.contains("!isApprovedMainLeader()")
        )
        assertTrue(
            "leaders delete rule must preserve request.auth.uid != uid for main-leader delete",
            deleteRule.contains("request.auth.uid != uid")
        )

        val activityLogBlock = extractMatchBlock(rules, "match /activity_log/{docId}")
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
    fun `structural rules check - leaders 7-clause update rules enforce heartbeat bounds, successor validation, and mutual getAfter succession`() {
        val rules = readFirestoreRules()
        val leadersBlock = extractMatchBlock(rules, "match /leaders/{uid}")

        val createRule = extractRuleStatement(leadersBlock, "allow create:")
        assertTrue("create rule must allow successorUid", createRule.contains("'successorUid'"))
        assertTrue("create rule must allow lastSeenMillis", createRule.contains("'lastSeenMillis'"))
        assertTrue("create rule must enforce isMainLeader == false", createRule.contains("isMainLeader == false"))

        val updateRule = extractRuleStatement(leadersBlock, "allow update:")
        val clauses = splitTopLevelOrClauses(updateRule)
        assertTrue("Expected exactly 7 top-level || clauses, got ${clauses.size}", clauses.size == 7)

        // Clause 1: profile update
        assertTrue(clauses[0].contains("hasOnly(['photoUrl', 'fullName', 'email', 'createdAt'])"))

        // Clause 2: bounded, non-decreasing heartbeat
        assertTrue(clauses[1].contains("hasOnly(['lastSeenMillis'])"))
        assertTrue(clauses[1].contains("request.time.toMillis() + 300000"))
        assertTrue(clauses[1].contains("request.time.toMillis() - 86400000"))
        assertTrue(clauses[1].contains("resource.data.get('lastSeenMillis', 0)"))

        // Clause 3: main leader successorUid selection (non-self, '' or approved leader)
        assertTrue(clauses[2].contains("isApprovedMainLeader()"))
        assertTrue(clauses[2].contains("hasOnly(['successorUid'])"))
        assertTrue(clauses[2].contains("request.resource.data.successorUid != uid"))
        assertTrue(clauses[2].contains("request.resource.data.successorUid == ''"))
        assertTrue(clauses[2].contains("get(leaderPath(request.resource.data.successorUid)).data.get('status', '') == 'approved'"))

        // Clause 4: main leader updating other leader (status, isMainLeader, clearing successorUid)
        assertTrue(clauses[3].contains("isApprovedMainLeader() && request.auth.uid != uid"))
        assertTrue(clauses[3].contains("hasOnly(['status', 'isMainLeader', 'successorUid'])"))
        assertTrue(clauses[3].contains("request.resource.data.successorUid == ''"))

        // Clause 5: main leader self-demotion & clearing successorUid
        assertTrue(clauses[4].contains("isApprovedMainLeader() && request.auth.uid == uid"))
        assertTrue(clauses[4].contains("hasOnly(['isMainLeader', 'successorUid'])"))
        assertTrue(clauses[4].contains("request.resource.data.isMainLeader == false"))

        // Clause 6: succession step on old main leader with getAfter mutual promotion check
        assertTrue(clauses[5].contains("604800000"))
        assertTrue(clauses[5].contains("resource.data.get('successorUid', '') == request.auth.uid"))
        assertTrue(clauses[5].contains("request.resource.data.isMainLeader == false"))
        assertTrue(clauses[5].contains("getAfter(leaderPath(request.auth.uid)).data.get('isMainLeader', false) == true"))
        assertTrue(clauses[5].contains("getAfter(leaderPath(request.auth.uid)).data.get('succeededFromUid', '') == uid"))

        // Clause 7: succession step on successor with getAfter mutual demotion check
        assertTrue(clauses[6].contains("604800000"))
        assertTrue(clauses[6].contains("request.resource.data.get('isMainLeader', false) == true"))
        assertTrue(clauses[6].contains("get(leaderPath(request.resource.data.succeededFromUid)).data.get('successorUid', '') == request.auth.uid"))
        assertTrue(clauses[6].contains("getAfter(leaderPath(request.resource.data.succeededFromUid)).data.get('isMainLeader', true) == false"))
        assertTrue(clauses[6].contains("getAfter(leaderPath(request.resource.data.succeededFromUid)).data.get('successorUid', 'x') == ''"))
    }

    @Test
    fun `evaluations update rule allows leaderName unitId id and keeps scoutId activityId leaderId immutable`() {
        val rules = readFirestoreRules()
        val evalBlock = extractMatchBlock(rules, "match /evaluations/{docId}")
        val updateRule = extractRuleStatement(evalBlock, "allow update:")

        val hasOnlyRegex = Regex("""affectedKeys\(\)\.hasOnly\(\[(.*?)\]\)""", RegexOption.DOT_MATCHES_ALL)
        val match = hasOnlyRegex.find(updateRule)
            ?: error("Could not find affectedKeys().hasOnly([...]) in evaluations update rule")
        val keys = Regex("'([^']+)'").findAll(match.groupValues[1]).map { it.groupValues[1] }.toSet()

        assertTrue(keys.containsAll(listOf("criteriaScores", "penaltyAmount", "penaltyReason", "testedAmount", "createdAt", "leaderName", "unitId", "id")))
        assertFalse("scoutId must stay immutable", "scoutId" in keys)
        assertFalse("activityId must stay immutable", "activityId" in keys)
        assertFalse("leaderId must stay immutable", "leaderId" in keys)
    }

    @Test
    fun `academic results and config rules restrict writes to main leader and validate payload`() {
        val rules = readFirestoreRules()

        assertTrue("Missing validAcademicResult helper", rules.contains("function validAcademicResult(d)"))

        val configBlock = extractMatchBlock(rules, "match /settings/academic_results_config")
        assertTrue(
            "academic_results_config must allow read for approved leaders",
            configBlock.contains("allow read: if isApprovedLeader();")
        )
        assertTrue(
            "academic_results_config must restrict create/update/delete to main leader",
            configBlock.contains("allow create, update, delete: if isApprovedMainLeader();")
        )

        val resultsBlock = extractMatchBlock(rules, "match /academic_results/{docId}")
        assertTrue(
            "academic_results must allow read for approved leaders",
            resultsBlock.contains("allow read: if isApprovedLeader();")
        )
        assertTrue(
            "academic_results must restrict create/update to main leader with validAcademicResult",
            resultsBlock.contains("allow create, update: if isApprovedMainLeader() && validAcademicResult(request.resource.data);")
        )
        assertTrue(
            "academic_results must restrict delete to main leader",
            resultsBlock.contains("allow delete: if isApprovedMainLeader();")
        )

        assertTrue(rules.contains("'maxScale'"))
        assertTrue(rules.contains("['TERM_1', 'TERM_2', 'TERM_3', 'CERTIFICATE']"))
        assertTrue(rules.contains("d.updatedBy == request.auth.uid"))
    }
}
