package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.KeptLyrics
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

class LyricsCacheFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private var now = 1_700_000_000L
    private val day = 24L * 3600

    private fun cache(max: Long = 1024 * 1024) = DiskLyricsCache({ tmp.root }, max) { now }

    private fun set(text: String) = LyricsSet(listOf(Lyrics(listOf(LyricLine(1000, 2000, text)), LyricsSync.Line, LyricsProvider.BetterSynced)))

    @Test
    fun `lyrics and a confirmed none last over a restart, each for its time`() {
        cache().put("song", set("la"))
        cache().put("none", LyricsSet())
        assertEquals(set("la"), cache().get("song"))
        assertEquals(LyricsSet(), cache().get("none"))
        now += 3 * day
        assertNull(cache().get("none"))
        assertNotNull(cache().get("song"))
        now += 25 * day
        assertNull(cache().get("song"))
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test
    fun `what cannot be read is a miss, and older files go`() {
        File(tmp.root, "bad.json.gz").writeText("junk")
        File(tmp.root, "old.json").writeText("""{"sources":[]}""")
        val c = cache()
        assertNull(c.get("bad"))
        assertNull(c.get("old"))
        c.put("new", set("la"))
        assertEquals(listOf("new.json.gz"), tmp.root.list()!!.toList())
    }

    private fun of(vararg from: LyricsProvider) = LyricsSet(from.map { Lyrics(listOf(LyricLine(1000, 2000, "la")), it.sync, it) })

    /** What the app before this one left. */
    private fun older(id: String, set: LyricsSet) = GZIPOutputStream(File(tmp.root, "$id.json.gz").outputStream()).use {
        it.write(InnerTube.json.encodeToString(KeptLyrics.serializer(), KeptLyrics(id, now, set, 1)).encodeToByteArray())
    }

    @Test
    fun `what version 1 kept is looked up again, unless the song shows its words timed`() {
        older("words", of(LyricsProvider.BetterRich, LyricsProvider.YoutubePlain))
        older("lines", of(LyricsProvider.LrclibSynced))
        older("plain", of(LyricsProvider.YoutubePlain))
        older("none", LyricsSet())
        assertNotNull(cache().get("words"))
        for (id in listOf("lines", "plain", "none")) assertNull(cache().get(id))
        // It goes by what the listener sees.
        assertNull(DiskLyricsCache({ tmp.root }, shown = { _, set -> set.get(LyricsProvider.YoutubePlain) }) { now }.get("words"))
    }

    @Test
    fun `what version 1 kept can be shown until there is something newer`() {
        older("lines", of(LyricsProvider.LrclibSynced))
        older("plain", of(LyricsProvider.YoutubePlain))
        older("none", LyricsSet())
        // Neither a look nor clearing out takes it away.
        assertNull(cache().get("lines"))
        cache().put("new", set("la"))
        assertEquals(of(LyricsProvider.LrclibSynced), cache().older("lines"))
        assertNull(cache().older("none"))
        assertNull(cache().older("never"))
        cache().put("lines", set("newer"))
        assertEquals(set("newer"), cache().get("lines"))
        // But not for longer than any other.
        now += 28 * day
        assertNull(cache().older("plain"))
        cache().put("last", set("la"))
        assertEquals(listOf("last.json.gz"), tmp.root.list()!!.toList())
    }

    @Test
    fun `lyrics a source is missing from can be shown, and are asked for again`() {
        val part = of(LyricsProvider.LrclibSynced).copy(incomplete = true)
        cache().putPart("song", part)
        assertNull(cache().get("song"))
        assertEquals(part, cache().older("song"))
        // Less doesn't take the place of more, nor anything that of the whole.
        cache().putPart("song", LyricsSet(incomplete = true))
        assertEquals(part, cache().older("song"))
        val more = of(LyricsProvider.LrclibSynced, LyricsProvider.LrclibPlain).copy(incomplete = true)
        cache().putPart("song", more)
        cache().putPart("song", part)
        assertEquals(more, cache().older("song"))
        cache().put("song", set("whole"))
        cache().putPart("song", more)
        assertEquals(set("whole"), cache().get("song"))
    }

    @Test
    fun `lyrics picked by hand or read from a file last over a new version`() {
        val file = LyricsSet(of(LyricsProvider.LocalSynced).sources, chosen = true)
        val pick = LyricsSet(of(LyricsProvider.LrclibPlain).sources, chosen = true)
        older("file", file)
        older("pick", pick)
        now += 365 * day
        val own = OwnLyrics({ tmp.root }) { now }
        assertEquals(file, own.get("file"))
        assertEquals(pick, own.get("pick"))
    }

    @Test
    fun `only a video id names a file`() {
        val c = cache()
        for (id in listOf("../x", "", "a/b", "a".repeat(33))) {
            c.put(id, set("la"))
            assertNull(cache().get(id))
        }
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test
    fun `past its size the least recently used go`() {
        val noise = Random(1)
        fun big() = set(String(CharArray(8000) { 'a' + noise.nextInt(26) }))
        val c = cache(40_000)
        for (i in 0 until 25) {
            now += 10
            c.put("s$i", big())
            // The first song is played again and again.
            cache(40_000).get("s0")
        }
        now += 10
        c.put("last", big())
        assertTrue(c.bytes() <= 40_000)
        assertTrue(File(tmp.root, "last.json.gz").exists())
        assertTrue(File(tmp.root, "s0.json.gz").exists())
        assertFalse(File(tmp.root, "s1.json.gz").exists())
        c.clear()
        assertEquals(0L, c.bytes())
        assertNull(c.get("last"))
    }

    @Test
    fun `lyrics are asked for at once when they are open, else once the song is heard`() {
        assertEquals(600L, LyricsTiming.askAfter(true, 0))
        assertEquals(0L, LyricsTiming.askAfter(true, 60_000))
        assertEquals(2500L, LyricsTiming.askAfter(false, 0))
        assertEquals(1000L, LyricsTiming.askAfter(false, 1500))
        assertEquals(0L, LyricsTiming.askAfter(false, 60_000))
    }
}
