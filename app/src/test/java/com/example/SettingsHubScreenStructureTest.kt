package com.example

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHubScreenStructureTest {

    private fun readSettingsHubScreen(): String {
        val candidates = listOf(
            File("app/src/main/java/com/example/presentation/settings/SettingsHubScreen.kt"),
            File("src/main/java/com/example/presentation/settings/SettingsHubScreen.kt"),
            File("../app/src/main/java/com/example/presentation/settings/SettingsHubScreen.kt")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate SettingsHubScreen.kt from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun findEnclosingIfHeader(source: String, tagOffset: Int): String? {
        var idx = tagOffset
        var depth = 0
        while (idx >= 0) {
            when (source[idx]) {
                '}' -> depth++
                '{' -> {
                    if (depth == 0) {
                        val lineStart = source.lastIndexOf('\n', idx).let { if (it < 0) 0 else it + 1 }
                        val header = source.substring(lineStart, idx).trim()
                        if (header.startsWith("if (")) {
                            return header
                        }
                    } else {
                        depth--
                    }
                }
            }
            idx--
        }
        return null
    }

    private fun readSettingsScreen(relativePath: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/example/presentation/settings/$relativePath"),
            File("src/main/java/com/example/presentation/settings/$relativePath"),
            File("../app/src/main/java/com/example/presentation/settings/$relativePath")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `structure - main-only settings cards in SettingsHubScreen are strictly guarded by SettingsHubSection policy`() {
        val source = readSettingsHubScreen()
        assertTrue(
            "SettingsHubScreen must compute sections via SettingsHubSectionPolicy.visibleSections(isMainLeader)",
            source.contains("SettingsHubSectionPolicy.visibleSections(isMainLeader)")
        )

        val mainOnlyCards = listOf(
            "settings_card_evaluation_points" to "SettingsHubSection.EVALUATION_POINTS in sections",
            "settings_card_finance" to "SettingsHubSection.FINANCE in sections",
            "settings_card_main_leader" to "SettingsHubSection.MAIN_LEADER in sections"
        )

        mainOnlyCards.forEach { (testTag, expectedGuard) ->
            val tagOffset = source.indexOf("\"$testTag\"")
            assertTrue("Missing testTag $testTag in SettingsHubScreen.kt", tagOffset >= 0)
            val secondOccurrence = source.indexOf("\"$testTag\"", tagOffset + 1)
            assertTrue("Unexpected duplicate occurrence of $testTag", secondOccurrence < 0)

            val guardHeader = findEnclosingIfHeader(source, tagOffset)
            assertTrue(
                "Expected $testTag to be enclosed in 'if ($expectedGuard)', found: $guardHeader",
                guardHeader != null && guardHeader.contains(expectedGuard)
            )
        }
    }

    @Test
    fun `structure - GeneralSettingsScreen hosts ActivityRemindersSection without points or criteria, and EvaluationPointsSettingsScreen does the inverse`() {
        val generalSource = readSettingsScreen("screens/GeneralSettingsScreen.kt")
        assertTrue(generalSource.contains("ActivityRemindersSection("))
        assertTrue(!generalSource.contains("PointSettingRow("))
        assertTrue(!generalSource.contains("add_criteria_button"))

        val evalPointsSource = readSettingsScreen("screens/EvaluationPointsSettingsScreen.kt")
        assertTrue(evalPointsSource.contains("tag = \"base_points\""))
        assertTrue(evalPointsSource.contains("add_criteria_button"))
        assertTrue(!evalPointsSource.contains("ActivityRemindersSection("))
        assertTrue(!evalPointsSource.contains("reminders_enabled_switch"))
    }
}
