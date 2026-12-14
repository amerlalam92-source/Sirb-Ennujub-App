package com.example.presentation.settings

enum class SettingsHubSection {
    GENERAL,
    EVALUATION_POINTS,
    FINANCE,
    MAIN_LEADER,
    ACCOUNT
}

object SettingsHubSectionPolicy {
    fun visibleSections(isMainLeader: Boolean): List<SettingsHubSection> {
        return if (isMainLeader) {
            listOf(
                SettingsHubSection.GENERAL,
                SettingsHubSection.EVALUATION_POINTS,
                SettingsHubSection.FINANCE,
                SettingsHubSection.MAIN_LEADER,
                SettingsHubSection.ACCOUNT
            )
        } else {
            listOf(
                SettingsHubSection.GENERAL,
                SettingsHubSection.ACCOUNT
            )
        }
    }
}
