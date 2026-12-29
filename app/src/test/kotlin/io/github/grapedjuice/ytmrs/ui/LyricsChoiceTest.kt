package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LyricsChoiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `each source has its own timing for a song`() {
        val songs = SongLyricsPrefs.read(
            mapOf(
                "ofs:one" to 300, "ofs:one|lrclib-synced" to -200, "ofs:one|local-synced" to 0, "ofs:one|gone" to 900,
                "src:one" to "LrclibSynced", "src:two" to "NoSuchSource", "ofs:-_x9|bLyrics-richsynced" to 1200, "size" to 3, "ofs:bad" to "text",
            ),
        )
        assertEquals(setOf("one", "-_x9"), songs.keys)
        val one = songs.getValue("one")
        assertEquals(LyricsProvider.LrclibSynced, one.source)
        assertEquals(-200, one.offsetFor(LyricsProvider.LrclibSynced))
        // Set back to 0 on purpose, unlike one that was never set: that follows the song's older offset.
        assertEquals(0, one.offsetFor(LyricsProvider.LocalSynced))
        assertEquals(300, one.offsetFor(LyricsProvider.UnisonRich))
        assertEquals(1200, songs.getValue("-_x9").offsetFor(LyricsProvider.BetterRich))
        assertEquals(0, songs.getValue("-_x9").offsetFor(null))
    }

    @Test
    fun `syllable sources are told apart from word ones`() {
        val syllable = LyricsProvider.entries.filter { it.syllable }
        assertEquals(listOf(LyricsProvider.BetterRich, LyricsProvider.UnisonRich, LyricsProvider.BiniRich), syllable)
        assertTrue(syllable.all { it.sync == LyricsSync.Word })
        assertEquals(R.string.sync_syllable, LyricsSync.Word.label(LyricsProvider.UnisonRich))
        assertEquals(R.string.sync_word, LyricsSync.Word.label(LyricsProvider.UnisonWord))
        assertEquals(R.string.sync_line, LyricsSync.Line.label(LyricsProvider.UnisonRich))
        // No two sources of one site read the same.
        val labels = LyricsProvider.ORDER.map { it.family() to it.sync.label(it) }
        assertEquals(labels.distinct(), labels)
    }

    @Test
    fun `lyrics picked by hand stay until they are taken off`() {
        val set = LyricsSet(listOf(Lyrics(listOf(LyricLine(1000, 2000, "la")), LyricsSync.Line, LyricsProvider.LocalSynced)), chosen = true)
        var now = 1_700_000_000L
        fun own() = OwnLyrics({ File(tmp.root, "lyrics") }) { now }
        assertNull(own().get("song"))
        assertTrue(own().put("song", set))
        now += 400L * 24 * 3600
        assertEquals(set, own().get("song"))
        assertTrue(own().get("song")!!.chosen)
        own().remove("song")
        assertNull(own().get("song"))
        assertFalse(own().put("../song", set))
        assertEquals(0, File(tmp.root, "lyrics").list()!!.size)
    }
}
