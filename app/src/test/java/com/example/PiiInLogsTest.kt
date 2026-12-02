package com.example

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiInLogsTest {

    private fun resolveMainSourceDir(): File {
        val candidates = listOf(
            File("app/src/main/java"),
            File("src/main/java")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate main java dir from ${File(".").absolutePath}")
    }

    @Test
    fun `no Log calls contain PII field interpolations or identifiers`() {
        val root = resolveMainSourceDir()
        val piiPattern = Regex("""(fullName|\.email|phone|targetName|guardian)""")
        val logCallStart = Regex("""\bLog\.(v|d|i|w|e|wtf)\s*\(""")
        val violations = mutableListOf<String>()

        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                var idx = 0
                while (idx < text.length) {
                    val match = logCallStart.find(text, idx) ?: break
                    val openParen = text.indexOf('(', match.range.first)
                    var depth = 0
                    var i = openParen
                    var inString = false
                    var escaped = false
                    while (i < text.length) {
                        val c = text[i]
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
                                '(' -> depth++
                                ')' -> {
                                    depth--
                                    if (depth == 0) {
                                        i++
                                        break
                                    }
                                }
                            }
                        }
                        i++
                    }
                    val callExpr = text.substring(match.range.first, i)
                    if (piiPattern.containsMatchIn(callExpr)) {
                        val lineNum = text.substring(0, match.range.first).count { it == '\n' } + 1
                        violations.add("${file.path}:$lineNum -> ${callExpr.replace('\n', ' ')}")
                    }
                    idx = i
                }
            }

        assertTrue(
            "Found PII references in Log.* calls:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }
}
