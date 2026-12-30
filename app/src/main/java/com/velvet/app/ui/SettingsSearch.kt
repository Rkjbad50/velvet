package com.velvet.app.ui

/**
 * Lightweight, zero-reflection search index for SettingsScreen.
 */
internal data class SettingSearchItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: String,
    val keywords: List<String> = emptyList(),
)

internal object SettingsSearch {
    val items: List<SettingSearchItem> = listOf(
        SettingSearchItem("theme", "Theme", "Accent color and dark/light presets", "Appearance & Theme", listOf("color", "accent", "dark", "amoled", "light")),
        SettingSearchItem("reduce_animations", "Reduce animations", "Disable heavy transitions & waves", "Appearance & Theme", listOf("motion", "fps", "battery", "smooth")),
        SettingSearchItem("home_cd_card", "Home Now Playing card", "Spinning CD showcase pill on Home", "Appearance & Theme", listOf("cd", "pill", "home", "card")),
        SettingSearchItem("languages", "Listening languages", "Preferred music languages", "Playback & Audio", listOf("hindi", "english", "bhojpuri", "punjabi", "tamil")),
        SettingSearchItem("country", "Chart region", "Trending & chart country", "Playback & Audio", listOf("country", "india", "charts")),
        SettingSearchItem("equalizer", "Equalizer", "Presets, bass boost & frequency bands", "Playback & Audio", listOf("eq", "bass", "sound", "audio")),
        SettingSearchItem("downloads", "Downloads", "Manage offline tracks and storage", "Storage & Backup", listOf("offline", "storage", "cache")),
        SettingSearchItem("developer", "Developer options", "Diagnostics, queue health & client controls", "About", listOf("debug", "logs", "jiosaavn", "newpipe")),
    )

    fun filter(query: String): List<SettingSearchItem> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        return items.filter { item ->
            val hay = "${item.title} ${item.subtitle} ${item.group} ${item.keywords.joinToString(" ")}".lowercase()
            tokens.all { it in hay }
        }
    }
}
