package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A downloaded music video that is its song's file plays as that song. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DownloadPlaybackTest {
    private val video = Track("v1", "Song (Official Video)", duration = 300, musicVideo = true, video = true)
    private val song = Track("s1", "Song", duration = 200)
    private val kept = Downloaded(video, at = 1, mime = "audio/webm", size = 3_000, song = song)

    @Test
    fun aVideoKeptAsItsSongPlaysAsTheSong() {
        val item = downloadedAs(video.toMediaItem(origin = Origin.User), kept)
        assertEquals("s1", item.mediaId)
        assertEquals("v1", item.listedId)
        assertEquals("Song", item.mediaMetadata.title.toString())
        assertEquals(Origin.User, item.origin)
        // Prepared again, it is left alone.
        assertSame(item, downloadedAs(item, kept))
    }

    @Test
    fun aVideoKeptAsItselfStaysTheVideo() {
        val item = video.toMediaItem()
        assertSame(item, downloadedAs(item, kept.copy(song = null)))
    }

    @Test
    fun theFileIsReadUnderTheDownloadsOwnId() {
        for (asked in listOf(downloadedAs(video.toMediaItem(), kept), song.toMediaItem())) {
            val file = downloadedFile(asked, kept).localConfiguration!!
            assertEquals("v1", file.customCacheKey)
            assertEquals(ChunkedDataSource.uriFor("v1"), file.uri)
            assertEquals("audio/webm", file.mimeType)
        }
    }

    @Test
    fun theSongAloneFindsTheVideosFile() {
        val file = File.createTempFile("downloads", ".json").apply { delete() }
        val index = DownloadIndex { file }
        // Read first, so that reading doesn't race the changes below.
        runBlocking { index.loaded() }
        index.add(video, listId = null, now = 1)
        index.finish("v1", "audio/webm", 3_000, null, song = song)
        assertEquals("v1", index.playing("s1") { true }?.id)
        assertEquals("v1", index.playing("v1") { true }?.id)
        assertNull(index.playing("s1") { false })
        // With no song recorded, only its own id finds it.
        index.finish("v1", "audio/webm", 3_000, null)
        assertNull(index.playing("s1") { true })
        assertEquals("v1", index.playing("v1") { true }?.id)
    }
}
