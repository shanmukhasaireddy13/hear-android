package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DownloadIndexTest {
    private val song = Track(
        "a1", "First", listOf(Link("Artist", "UC1")), Link("Album", "MPRE1"), 200,
        listOf(Thumb("https://lh3.googleusercontent.com/x=w120-h120", 120, 120)), explicit = true,
    )
    private val other = Track("b2", "Second")

    @Test
    fun entriesComeBackAsTheyWereWritten() {
        val list = listOf(
            Downloaded(song, at = 2_000, listId = "OLAK5uy_x", mime = "audio/webm", size = 4_000_000, loudnessDb = 2.5f),
            Downloaded(other, at = 1_000),
        )
        val back = DownloadsJson.decode(TrackJson.read(TrackJson.write(DownloadsJson.encode(list))))
        assertEquals(list, back)
        // Not finished yet: no file facts.
        assertEquals(0, back[1].size)
        assertNull(back[1].mime)
    }

    @Test
    fun newestFirstAndEachSongOnce() {
        var list = emptyList<Downloaded>()
        list = DownloadsJson.put(list, Downloaded(other, at = 1))
        list = DownloadsJson.put(list, Downloaded(song, at = 2))
        assertEquals(listOf("a1", "b2"), list.map { it.id })
        // The same song asked again (another album has it): once, and what its file is stays.
        list = DownloadsJson.finish(list, "b2", "audio/mp4", 3_000, -1f)
        list = DownloadsJson.put(list, Downloaded(other, at = 3, listId = "PL1"))
        assertEquals(listOf("b2", "a1"), list.map { it.id })
        assertEquals(Triple("audio/mp4", 3_000L, -1f), list[0].let { Triple(it.mime, it.size, it.loudnessDb) })
        assertEquals("PL1", list[0].listId)
    }

    @Test
    fun aProvidersFileSaysWhoseItIs() {
        val list = DownloadsJson.finish(listOf(Downloaded(song, at = 1)), "a1", "audio/flac", 9_000, null, from = "one")
        assertEquals("one", DownloadsJson.decode(TrackJson.read(TrackJson.write(DownloadsJson.encode(list))))[0].from)
        // Downloaded again, from YouTube.
        assertNull(DownloadsJson.finish(list, "a1", "audio/webm", 3_000, 1f)[0].from)
    }

    @Test
    fun aVideoKeptAsItsSongSaysWhichOne() {
        val video = Track("v1", "Video", musicVideo = true, video = true)
        var list = DownloadsJson.finish(listOf(Downloaded(video, at = 1)), "v1", "audio/webm", 3_000, 1f, song = other)
        assertEquals(other, DownloadsJson.decode(TrackJson.read(TrackJson.write(DownloadsJson.encode(list))))[0].song)
        // It stays the video that was asked for, also when asked again.
        list = DownloadsJson.put(list, Downloaded(video, at = 2, listId = "PL1"))
        assertEquals(listOf("v1" to other), list.map { it.id to it.song })
        // Downloaded again with no song: its own audio.
        assertNull(DownloadsJson.finish(list, "v1", "audio/webm", 3_000, 1f)[0].song)
    }

    @Test
    fun aBrokenFileIsAnEmptyList() {
        assertEquals(emptyList(), DownloadsJson.decode(TrackJson.read("not json")))
        // An entry without a song is skipped, the rest kept.
        val v = TrackJson.read("""[{"at":5},{"track":{"id":"c3","title":"Third"},"at":4}]""")
        assertEquals(listOf("c3"), DownloadsJson.decode(v).map { it.id })
    }
}
