package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DownloadSongTest {
    private val video = Track("v", "Song (Official Video)", musicVideo = true, video = true)
    private val song = Track("s", "Song")

    private suspend fun SongVersions.download(track: Track, playSongs: Boolean = true, clean: Boolean = false) =
        downloadSong(track, playSongs, clean, this)

    @Test
    fun aMusicVideoKeepsItsSongsAudio() = runBlocking {
        val v = SongVersions { _, clean -> if (clean) null else song }
        assertEquals(song, v.download(video))
        // No song that isn't explicit: the video's own audio.
        assertNull(v.download(video, clean = true))
    }

    @Test
    fun theRestKeepTheirOwnWithNothingLookedUp() = runBlocking {
        val v = SongVersions { _, _ -> error("not to be asked") }
        assertNull(v.download(song))
        assertNull(v.download(video.copy(musicVideo = false)))
        assertNull(v.download(video, playSongs = false))
    }

    @Test
    fun aVideoWithNoSongKeepsItsOwn() = runBlocking {
        assertNull(SongVersions { _, _ -> null }.download(video))
    }

    @Test
    fun aLookupThatFailedIsNotNoSong() {
        var asked = 0
        val v = SongVersions { _, _ -> if (++asked == 1) throw IOException("offline") else song }
        assertThrows(IOException::class.java) { runBlocking { v.download(video) } }
        // The download's next try asks again.
        assertEquals(song, runBlocking { v.download(video) })
    }

    @Test
    fun aLookupNotDoneInTimeIsNotNoSong() {
        val gate = CompletableDeferred<Track>()
        val v = SongVersions { _, _ -> gate.await() }
        assertThrows(IOException::class.java) { runBlocking { v.surely(video, clean = false, waitMs = 20) } }
        gate.complete(song)
        assertEquals(song, runBlocking { v.surely(video, clean = false) })
    }

    @Test
    fun aSongsFileIsMarkedAsItsOwn() {
        assertEquals("youtube-song:s", songMark(song))
        assertNull(songMark(null))
    }

    @Test
    fun aSongsFileIsLeftOutInAJamAndWhenExplicitSongsAreHidden() {
        assertTrue(keptSongPlays(song, inJam = false, clean = true))
        assertFalse(keptSongPlays(song, inJam = true, clean = false))
        val explicit = song.copy(explicit = true)
        assertTrue(keptSongPlays(explicit, inJam = false, clean = false))
        assertFalse(keptSongPlays(explicit, inJam = false, clean = true))
        // A file of the download's own id plays either way.
        assertTrue(keptSongPlays(null, inJam = true, clean = true))
    }

    @Test
    fun highNotHadYetIsTriedAgainTwice() {
        assertEquals(listOf(true, true, false, false), (0..3).map { holdsBack(Want.High, provisional = true, askedAgain = it) })
        assertFalse(holdsBack(Want.High, provisional = false, askedAgain = 0))
        assertFalse(holdsBack(Want.Play, provisional = true, askedAgain = 0))
        // Longer than the resolver remembers a failed Premium check.
        assertTrue(HIGH_WAIT_MS > 30_000)
    }

    @Test
    fun anotherFileStartsOver() {
        fun other(from: String? = null, size: Long = 3_000, itag: Long = 251) = otherFile(from, null, size, 3_000, itag, 251)
        assertFalse(other())
        // Nothing noted yet.
        assertFalse(other(size = -1, itag = -1))
        assertTrue(other(from = "youtube-song:s"))
        assertTrue(other(size = 4_000))
        assertTrue(other(itag = 774))
    }
}
