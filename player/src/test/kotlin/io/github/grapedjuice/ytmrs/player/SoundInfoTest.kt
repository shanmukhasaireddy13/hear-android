package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SoundInfoTest {
    private fun file(itag: Int, size: Long = 4_000_000, ms: Long = 250_000) =
        SoundStart.of(Resolved.File(AudioStream("u", itag, size, ms, null, "audio/webm", "ua"), Source.VisionOs), 250) { null }

    @Test
    fun aStreamsBitrateIsItsSizeOverItsLength() {
        assertEquals(128, file(251).kbps)
        assertNull(file(251, size = 0).kbps)
        assertNull(file(251, ms = 0).kbps)
        assertEquals(SoundOrigin.YouTube(premium = false), file(251).origin)
        assertEquals(SoundOrigin.YouTube(premium = true), file(774).origin)
    }

    @Test
    fun aFileThatKeepsEverySampleHasADepthAndNoBitrate() {
        val from = Resolved.External("sources", "k", "https://example.com/a", bitDepth = 24, bitrate = 900, size = 60_000_000)
        val start = SoundStart.of(from, 250) { "Mine" }
        assertEquals(SoundOrigin.Source("Mine"), start.origin)
        val flac = SoundInfo.of("a1", start, "audio/flac", 16, 44_100)
        // By the file, and not by what its source said of it.
        assertEquals(listOf("FLAC", 16, null, "44.1"), listOf(flac.codec, flac.bitDepth, flac.kbps, flac.khz))
        val opus = SoundInfo.of("a1", file(251), "audio/opus", 16, 48_000)
        assertEquals(listOf("Opus", null, 128, "48"), listOf(opus.codec, opus.bitDepth, opus.kbps, opus.khz))
    }

    @Test
    fun whatIsntKnownIsLeftOut() {
        val some = SoundInfo.of("a1", SoundStart(SoundOrigin.Downloaded, null), "audio/ac3", null, -1)
        assertNull(some.codec)
        assertNull(some.kbps)
        assertNull(some.sampleRate)
        assertNull(some.khz)
    }

    @Test
    fun aDownloadIsMeasuredByItsSong() {
        assertEquals(160, SoundStart.of(Downloaded(Track("a1", "First", duration = 200), at = 1, size = 4_000_000)).kbps)
        assertNull(SoundStart.of(Downloaded(Track("a1", "First"), at = 1, size = 4_000_000)).kbps)
        // A video kept as its song: the song's length, not the video's.
        val video = Track("v1", "Video", duration = 300, musicVideo = true)
        assertEquals(160, SoundStart.of(Downloaded(video, at = 1, size = 4_000_000, song = Track("s1", "Song", duration = 200))).kbps)
    }
}
