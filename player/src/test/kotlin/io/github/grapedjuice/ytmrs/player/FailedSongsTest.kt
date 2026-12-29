package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When a song that fails is tried again, and when playback stops instead of running through the queue. */
class FailedSongsTest {
    private val songs = FailedSongs()

    private fun again(id: String, otherStream: Boolean = false) = songs.again(id, otherStream, most = 2)

    @Test fun `a song is tried twice more, then given up`() {
        assertTrue(again("a"))
        assertTrue(again("a"))
        assertFalse(again("a"))
        assertTrue(again("b"), "another song has tries of its own")
    }

    @Test fun `a stream refused for the first time doesn't use up a try`() {
        repeat(5) { assertTrue(again("a", otherStream = true)) }
        assertTrue(again("a"))
        assertTrue(again("a"))
        assertFalse(again("a"))
    }

    @Test fun `a song that loaded has all its tries again`() {
        repeat(3) { again("a") }
        songs.loaded("a")
        assertTrue(again("a"))
    }

    @Test fun `songs cut off part way stop playback at the third`() {
        repeat(2) { n ->
            // It plays for a minute first.
            songs.loaded("$n")
            assertTrue(songs.skip(next = true))
            // The next one is hidden, and passed over as well.
            songs.songChanged()
            songs.songChanged()
        }
        songs.loaded("2")
        assertFalse(songs.skip(next = true))
        assertTrue(songs.skip(next = true), "Play starts over")
    }

    @Test fun `a song that played to its end, or was left, ends the row`() {
        repeat(5) {
            assertTrue(songs.skip(next = true))
            // The skip itself, then the end of the song after it.
            songs.songChanged()
            songs.loaded("good")
            songs.songChanged()
        }
    }

    @Test fun `with nothing to skip to, the next song change is somebody's`() {
        repeat(5) {
            assertTrue(songs.skip(next = false))
            songs.songChanged()
        }
    }
}
