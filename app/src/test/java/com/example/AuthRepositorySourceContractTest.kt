package com.example

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositorySourceContractTest {

    private fun readAuthSourceFile(fileName: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/example/data/auth/$fileName"),
            File("src/main/java/com/example/data/auth/$fileName")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $fileName from ${File(".").absolutePath}")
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
    fun `deleteAccount preserves activity_log and updateMainLeader delegates to atomic transfer executor`() {
        val repoSource = readAuthSourceFile("AuthRepositoryImpl.kt")
        val transferSource = readAuthSourceFile("LeadershipTransferExecutor.kt")

        val deleteAccountBody = extractFunctionBody(
            repoSource,
            "override suspend fun deleteAccount(user: FirebaseUser)"
        )
        assertFalse(
            "deleteAccount body must not reference or delete activity_log",
            deleteAccountBody.contains("activity_log")
        )

        val updateMainLeaderBody = extractFunctionBody(
            repoSource,
            "override suspend fun updateMainLeader(newLeaderId: String)"
        )
        assertTrue(
            "updateMainLeader must delegate to transferExecutor",
            updateMainLeaderBody.contains("transferExecutor.transfer")
        )

        val transferBody = extractFunctionBody(
            transferSource,
            "suspend fun transfer(currentUid: String, newLeaderId: String)"
        )
        assertTrue(
            "LeadershipTransferExecutor must run inside leaderStore.runTransaction",
            transferBody.contains("leaderStore.runTransaction")
        )
        assertTrue(
            "LeadershipTransferExecutor must clear successorUid during manual transfer",
            transferBody.contains("LeaderFields.SUCCESSOR_UID to \"\"")
        )
    }

    @Test
    fun `LeaderSnapshotMapper maps successor fields and auto-succession delegates to executor`() {
        val repoSource = readAuthSourceFile("AuthRepositoryImpl.kt")
        val storeSource = readAuthSourceFile("LeaderStore.kt")
        val executorSource = readAuthSourceFile("LeadershipSuccessionExecutor.kt")

        val mapBody = extractFunctionBody(
            storeSource,
            "fun map(doc: DocumentSnapshot"
        )
        assertTrue(mapBody.contains("LeaderFields.SUCCESSOR_UID"))
        assertTrue(mapBody.contains("LeaderFields.LAST_SEEN_MILLIS"))

        val repoSuccessionBody = extractFunctionBody(
            repoSource,
            "override suspend fun checkAndExecuteAutoSuccession()"
        )
        assertTrue(
            "checkAndExecuteAutoSuccession must delegate to successionExecutor",
            repoSuccessionBody.contains("successionExecutor.checkAndExecute")
        )

        val execBody = extractFunctionBody(
            executorSource,
            "suspend fun checkAndExecute(currentUid: String)"
        )
        assertTrue(execBody.contains("LeadershipSuccessionPolicy.evaluate"))
        assertTrue(execBody.contains("leaderStore.runTransaction"))
        assertTrue(execBody.contains("LeaderFields.SUCCESSOR_UID to \"\""))
        assertTrue(execBody.contains("LeaderFields.IS_MAIN_LEADER to true"))
        assertTrue(execBody.contains("LeaderFields.IS_MAIN_LEADER to false"))
        assertTrue(execBody.contains("LeaderFields.SUCCEEDED_FROM_UID"))
    }
}
