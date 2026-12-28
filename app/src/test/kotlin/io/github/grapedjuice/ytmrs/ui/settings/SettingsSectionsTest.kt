package io.github.grapedjuice.ytmrs.ui.settings

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSectionsTest {
    @Test
    fun everyPageIsListedOnce() {
        assertEquals(SettingsPage.entries.filter { it != SettingsPage.Root }.toSet(), sections.mapNotNull { it.page }.toSet())
        assertEquals(sections.mapNotNull { it.page }.distinct(), sections.mapNotNull { it.page })
    }

    /** A search looks for lowercase text in them. */
    @Test
    fun wordsAreLowercase() {
        for (s in sections) assertEquals(s.words.lowercase(), s.words)
    }

    @Test
    fun theListIsInItsOrder() {
        val list = sections.filter { it.group != null }.groupBy({ it.group }, { it.title }).toList()
        assertEquals(
            listOf(
                R.string.grp_sound to listOf(R.string.audio_quality, R.string.equalizer, R.string.speed_and_effects, R.string.set_playback, R.string.set_lyrics),
                R.string.nav_library to listOf(R.string.import_playlists, R.string.set_storage, R.string.sources, R.string.set_history, R.string.grp_backup),
                R.string.grp_content to listOf(R.string.home_sections, R.string.set_hidden, R.string.set_content),
                R.string.grp_look to listOf(R.string.set_theme, R.string.set_motion),
                R.string.grp_connect to listOf(R.string.nav_listen_together, R.string.link_page, R.string.set_connections),
                R.string.grp_app to listOf(R.string.grp_updates, R.string.set_about),
            ),
            list,
        )
    }

    @Test
    fun everyRowHasAnIconOfItsOwn() {
        val icons = sections.filter { it.group != null }.map { it.icon.name }
        assertEquals(icons.distinct(), icons)
    }
}
