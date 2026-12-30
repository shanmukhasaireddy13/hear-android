package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Downloaded
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsForDownloadsTest {
    private val now = 1_700_000_000_000L
    private val downloads = MutableStateFlow<List<Downloaded>>(emptyList())
    private val allowed = MutableStateFlow(true)
    private val asked = ArrayList<String>()

    private fun track(id: String, by: Link = Link("Sam Example", "UCx")) = Track(id, id, artists = listOf(by))

    private fun song(id: String, ago: Long = 0, size: Long = 10) = Downloaded(track(id), now - ago, size = size)

    /** Runs it for [ms], with [then] after half of that; [answer] is what looking a song up comes to. */
    private fun run(vararg songs: Downloaded, pauseMs: Long = 60_000, ms: Long = 300, then: () -> Unit = {}, answer: (String) -> LyricsGot = { LyricsGot.Whole }): List<String> = runBlocking {
        downloads.value = songs.toList()
        val look = LyricsForDownloads(downloads, allowed, { t -> asked += t.id; answer(t.id) }, gapMs = 1, pauseMs = pauseMs, now = { now })
        val job = launch { look.run() }
        delay(ms / 2)
        then()
        delay(ms / 2)
        job.cancel()
        asked
    }

    @Test
    fun `finished downloads are asked for once each`() {
        assertEquals(listOf("a", "b", "new"), run(song("a"), song("b"), song("loading", size = 0), then = { downloads.value += song("new") }))
    }

    @Test
    fun `downloads from before are not all asked for`() {
        val limit = LyricsForDownloads.LATELY_MS
        assertEquals(listOf("yesterday"), run(song("yesterday", ago = limit - 1), song("old", ago = limit)))
    }

    @Test
    fun `episodes and people's own files are left out`() {
        val episode = Downloaded(track("episode", by = Link("A show", "MPSPx")), now, size = 10)
        val upload = Downloaded(track("upload").copy(uploadEntity = "e"), now, size = 10)
        assertEquals(emptyList<String>(), run(episode, upload))
    }

    @Test
    fun `a music video kept as its song gets that song's lyrics`() {
        assertEquals(listOf("song"), run(song("video").copy(song = track("song"))))
    }

    @Test
    fun `it waits while downloads do`() {
        allowed.value = false
        assertEquals(listOf("a"), run(song("a"), then = { assertEquals(emptyList<String>(), asked); allowed.value = true }))
    }

    @Test
    fun `songs of Smart downloads wait for Wi-Fi`() {
        val all = listOf(song("own"), song("smart").copy(auto = true))
        assertEquals(listOf("own"), mayAskLyrics(all, smartHeld = true).map { it.id })
        assertEquals(all, mayAskLyrics(all, smartHeld = false))
    }

    @Test
    fun `a song a source failed for is tried again after the others, a few times at most`() {
        val got = run(song("bad"), song("good"), pauseMs = 20, ms = 600) { if (it == "bad") LyricsGot.Partly else LyricsGot.Whole }
        assertEquals(listOf("bad", "good", "bad", "bad"), got)
    }

    @Test
    fun `a new download doesn't wait for one to be tried again`() {
        val got = run(song("bad"), then = { downloads.value += song("new") }) { if (it == "bad") LyricsGot.Partly else LyricsGot.Whole }
        assertEquals(listOf("bad", "new"), got)
    }

    @Test
    fun `after a few failures in a row the rest waits`() {
        val songs = List(10) { song("s$it") }
        assertEquals(listOf("s0", "s1", "s2"), run(*songs.toTypedArray()) { LyricsGot.Partly })
    }

    @Test
    fun `a try the network went away in doesn't count`() {
        val got = run(song("a"), then = { allowed.value = true }) {
            if (asked.size == 1) LyricsGot.Partly.also { allowed.value = false } else LyricsGot.Whole
        }
        assertEquals(listOf("a", "a"), got)
    }
}
