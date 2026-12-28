package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayingNowTest {
    private val dir = File.createTempFile("playing", "").let { it.delete(); it.mkdirs(); it }
    private val file = File(dir, "playing.json")

    private val song = PlayingNow(
        id = "JhulBGMA7G4", title = "Song", artist = "One, Two", album = "Album", cover = "https://lh3.googleusercontent.com/x=w1200",
        playing = true, hasNext = true, liked = true, positionMs = 60_000, durationMs = 240_000, moving = true, at = 1_000, speed = 1.5f,
    )

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
    }

    @Test
    fun readBackItIsTheSameSongStopped() {
        val back = PlayingNow.decode(song.encode())!!
        assertEquals(song.stopped().copy(at = 0, speed = 1f), back)
        assertFalse(back.playing)
        assertFalse(back.moving)
    }

    @Test
    fun aFileWithNoSongIsNothing() {
        assertNull(PlayingNow.decode(null))
        assertNull(PlayingNow.decode(kotlinx.serialization.json.JsonObject(emptyMap())))
    }

    @Test
    fun theLineMovesWithTheSongAndItsSpeed() {
        assertEquals(0.25f, song.progress(1_000), 0.0001f)
        // 40 s later at 1.5 times: 60 s further.
        assertEquals(0.5f, song.progress(41_000), 0.0001f)
        assertEquals(1f, song.progress(1_000_000), 0.0001f)
        // Stopped it stays, and a clock that went back (the phone started again) does no harm.
        assertEquals(0.25f, song.stopped().progress(41_000), 0.0001f)
        assertEquals(0.25f, song.progress(0), 0.0001f)
        assertEquals(0f, song.copy(durationMs = 0).progress(41_000), 0.0001f)
    }

    @Test
    fun thePlaceAloneIsNoOtherLook() {
        assertTrue(song.sameButPlace(song.copy(positionMs = 90_000, at = 31_000)))
        assertFalse(song.sameButPlace(song.copy(liked = false)))
        assertFalse(song.sameButPlace(null))
    }

    @Test
    fun whatPlayedIsThereAfterARestart() = runBlocking {
        val store = PlayingNowStore { file }
        assertNull(store.read())
        store.publish(song.stopped())
        // The next process: the file is written a moment after.
        for (i in 0 until 100) if (!file.exists()) Thread.sleep(20)
        val next = PlayingNowStore { file }.read()!!
        assertEquals("Song", next.title)
        assertEquals(60_000, next.positionMs)
        assertTrue(next.liked)
        assertFalse(next.playing)
    }
}
