package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class SongVersionsTest {
    private val video = Track("v", "Song (Official Video)", musicVideo = true, video = true)
    private val song = Track("s", "Song")

    @Test
    fun looksEachVideoUpOnce() = runBlocking {
        val asked = AtomicInteger()
        val v = SongVersions { _, clean -> asked.incrementAndGet(); if (clean) null else song }
        assertEquals(song, v.of(video, clean = false))
        assertEquals(song, v.of(video, clean = false))
        assertEquals(1, asked.get())
        // Without explicit songs it is another question.
        assertNull(v.of(video, clean = true))
        assertEquals(2, asked.get())
        // A song, or a video that is not an official one, is what it is.
        assertNull(v.of(song, clean = false))
        assertNull(v.of(video.copy(musicVideo = false), clean = false))
        assertEquals(2, asked.get())
    }

    @Test
    fun aFailedLookupIsAskedAgain() = runBlocking {
        val asked = AtomicInteger()
        val v = SongVersions { _, _ -> if (asked.incrementAndGet() == 1) throw IOException("offline") else song }
        assertNull(v.of(video, clean = false))
        assertEquals(song, v.of(video, clean = false))
    }

    @Test
    fun aSlowLookupIsKeptForTheNextTime() = runBlocking {
        val gate = CompletableDeferred<Track>()
        val v = SongVersions { _, _ -> gate.await() }
        assertNull(v.of(video, clean = false, waitMs = 20))
        gate.complete(song)
        assertEquals(song, v.of(video, clean = false))
    }
}
