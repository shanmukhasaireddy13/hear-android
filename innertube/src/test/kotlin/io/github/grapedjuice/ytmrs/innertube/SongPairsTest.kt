package io.github.grapedjuice.ytmrs.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongPairsTest {
    private fun item(id: String, title: String, kind: String) =
        """{"playlistPanelVideoRenderer":{"videoId":"$id","title":{"runs":[{"text":"$title"}]},"lengthText":{"runs":[{"text":"3:34"}]},
        "longBylineText":{"runs":[{"text":"Rick Astley"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"$id",
        "watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"$kind"}}}}}}"""

    private fun next(vararg items: String) = InnerTube.json.parseToJsonElement(
        """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[{"tabRenderer":
        {"content":{"musicQueueRenderer":{"content":{"playlistPanelRenderer":{"contents":[${items.joinToString(",")}]}}}}}}]}}}}}""",
    )

    private fun wrap(primary: String, counterpart: String) =
        """{"playlistPanelVideoWrapperRenderer":{"primaryRenderer":$primary,"counterpart":[{"counterpartRenderer":$counterpart}]}}"""

    @Test
    fun songsAskedForByTheirIds() {
        val one = item("one", "One", "MUSIC_VIDEO_TYPE_ATV")
        val two = item("two", "Two", "MUSIC_VIDEO_TYPE_OMV")
        val v = InnerTube.json.parseToJsonElement("""{"queueDatas":[{"content":$one},{"content":${wrap(two, one)}},{"content":{}}]}""")
        assertEquals(listOf("one", "two"), SongPairs.queued(v).map { it.id })
        assertEquals(listOf("Rick Astley"), SongPairs.queued(v)[0].artists.map { it.name })
        assertEquals(emptyList<Track>(), SongPairs.queued(null))
    }

    @Test
    fun aPremiumQueuePairsAMusicVideoWithItsSong() {
        val video = item("vid", "Never Gonna Give You Up (Official Video)", "MUSIC_VIDEO_TYPE_OMV")
        val song = item("song", "Never Gonna Give You Up", "MUSIC_VIDEO_TYPE_ATV")
        val v = next(wrap(video, song), item("other", "Together Forever", "MUSIC_VIDEO_TYPE_ATV"))
        val found = SongPairs.song(v, "vid")
        assertEquals("song", found?.id)
        assertEquals(false, found?.musicVideo)
        assertEquals(214, found?.duration)
        // A song's counterpart is its video: no song version of a song.
        assertNull(SongPairs.song(next(wrap(song, video)), "song"))
        // Not wrapped (no Premium), or another song's pair.
        assertNull(SongPairs.song(next(video), "vid"))
        assertNull(SongPairs.song(v, "other"))
    }
}
