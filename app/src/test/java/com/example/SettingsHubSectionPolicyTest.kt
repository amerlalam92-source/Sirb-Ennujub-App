package com.example

import com.example.presentation.settings.SettingsHubSection
import com.example.presentation.settings.SettingsHubSectionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsHubSectionPolicyTest {

    @Test
    fun `normal leader sees only general and account sections in order`() {
        val sections = SettingsHubSectionPolicy.visibleSections(isMainLeader = false)

        assertEquals(
            listOf(SettingsHubSection.GENERAL, SettingsHubSection.ACCOUNT),
            sections
        )
        assertFalse(SettingsHubSection.EVALUATION_POINTS in sections)
        assertFalse(SettingsHubSection.FINANCE in sections)
        assertFalse(SettingsHubSection.MAIN_LEADER in sections)
    }

    @Test
    fun `main leader sees all five sections in expected order`() {
        val sections = SettingsHubSectionPolicy.visibleSections(isMainLeader = true)

        assertEquals(
            listOf(
                SettingsHubSection.GENERAL,
                SettingsHubSection.EVALUATION_POINTS,
                SettingsHubSection.FINANCE,
                SettingsHubSection.MAIN_LEADER,
                SettingsHubSection.ACCOUNT
            ),
            sections
        )
    }
}
