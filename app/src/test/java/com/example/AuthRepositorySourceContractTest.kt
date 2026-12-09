package com.example

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositorySourceContractTest {

    private fun readAuthRepositoryImpl(): String {
        val candidates = listOf(
            File("app/src/main/java/com/example/data/auth/AuthRepositoryImpl.kt"),
            File("src/main/java/com/example/data/auth/AuthRepositoryImpl.kt")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate AuthRepositoryImpl.kt from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun extractFunctionBody(source: String, signaturePrefix: String): String {
        val sigIdx = source.indexOf(signaturePrefix)
        require(sigIdx >= 0) { "Function not found: $signaturePrefix" }
        val openBrace = source.indexOf('{', sigIdx)
        require(openBrace >= 0) { "Opening brace not found for: $signaturePrefix" }

        var depth = 0
        var i = openBrace
        var inString = false
        var escaped = false
        while (i < source.length) {
            val c = source[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return source.substring(openBrace, i + 1)
                        }
                    }
                }
            }
            i++
        }
        error("Closing brace not found for: $signaturePrefix")
    }

    @Test
    fun `deleteAccount preserves activity_log and updateMainLeader uses runTransaction`() {
        val source = readAuthRepositoryImpl()

        val deleteAccountBody = extractFunctionBody(
            source,
            "override suspend fun deleteAccount(user: FirebaseUser)"
        )
        assertFalse(
            "deleteAccount body must not reference or delete activity_log",
            deleteAccountBody.contains("activity_log")
        )

        val updateMainLeaderBody = extractFunctionBody(
            source,
            "override suspend fun updateMainLeader(newLeaderId: String)"
        )
        assertTrue(
            "updateMainLeader body must use firestore.runTransaction",
            updateMainLeaderBody.contains("runTransaction")
        )
    }

    @Test
    fun `AuthRepositoryImpl maps successor fields and executes auto-succession via runTransaction`() {
        val source = readAuthRepositoryImpl()

        val mapBody = extractFunctionBody(
            source,
            "private fun mapSnapshotToLeader(doc: DocumentSnapshot)"
        )
        assertTrue(mapBody.contains("LeaderFields.SUCCESSOR_UID"))
        assertTrue(mapBody.contains("LeaderFields.LAST_SEEN_MILLIS"))

        val successionBody = extractFunctionBody(
            source,
            "override suspend fun checkAndExecuteAutoSuccession()"
        )
        assertTrue(
            "checkAndExecuteAutoSuccession must evaluate LeadershipSuccessionPolicy",
            successionBody.contains("LeadershipSuccessionPolicy.evaluate")
        )
        assertTrue(
            "checkAndExecuteAutoSuccession must use firestore.runTransaction",
            successionBody.contains("runTransaction")
        )
        assertTrue(
            "checkAndExecuteAutoSuccession must clear successorUid",
            successionBody.contains("LeaderFields.SUCCESSOR_UID to \"\"")
        )
        assertTrue(
            "checkAndExecuteAutoSuccession must promote current leader",
            successionBody.contains("LeaderFields.IS_MAIN_LEADER to true")
        )
        assertTrue(
            "checkAndExecuteAutoSuccession must demote old main leader",
            successionBody.contains("LeaderFields.IS_MAIN_LEADER to false")
        )
    }
}
