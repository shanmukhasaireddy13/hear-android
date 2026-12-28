package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is said of the audio once a crossfade put the next song in the last one's place. */
@OptIn(UnstableApi::class)
class SwapNewsTest {
    /** The tracks of an open file: a song's audio, as YouTube has nearly all of them. */
    private fun opus(sampleRate: Int = 48_000): Tracks {
        val format = Format.Builder().setSampleMimeType("audio/opus").setSampleRate(sampleRate).setChannelCount(2).build()
        return Tracks(listOf(Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))))
    }

    @Test
    fun theNextSongsQualityIsKnownThoughItsFileLooksTheSame() {
        val first = opus()
        val second = opus()
        assertNotSame(first, second)
        assertEquals(first, second, "two songs in the same format")
        assertTrue(SwapPlayer.tellsTracks(newSong = true, first, second))
        // So the audio is looked at again, and is the new song's.
        val sound = SoundInfoPart.soundOf("b", SoundStart(SoundOrigin.YouTube(premium = false), 126), second)
        assertEquals(listOf("b", "Opus", 126, "48"), listOf(sound?.videoId, sound?.codec, sound?.kbps, sound?.khz))
    }

    @Test
    fun aSongThatOnlyMovedIsToldOfWhenItsFileIsAnother() {
        assertFalse(SwapPlayer.tellsTracks(newSong = false, opus(), opus()))
        assertTrue(SwapPlayer.tellsTracks(newSong = false, opus(), opus(44_100)))
        assertTrue(SwapPlayer.tellsTracks(newSong = false, opus(), Tracks.EMPTY), "gone to a speaker")
    }

    @Test
    fun nothingIsSaidBeforeTheFileIsOpen() {
        val start = SoundStart(SoundOrigin.Downloaded, 126)
        assertNull(SoundInfoPart.soundOf("b", start, Tracks.EMPTY))
        assertNull(SoundInfoPart.soundOf("b", null, opus()))
    }
}
