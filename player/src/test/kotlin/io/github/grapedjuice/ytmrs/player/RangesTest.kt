package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Source
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RangesTest {
    private val unset = -1L // C.LENGTH_UNSET

    @Test
    fun unboundedReadRunsToTheEndOfTheFile() {
        assertEquals(1000L, Ranges.end(0, unset, 1000))
        assertEquals(1000L, Ranges.end(400, unset, 1000))
    }

    @Test
    fun boundedReadStopsAtItsLength() {
        assertEquals(500L, Ranges.end(100, 400, 1000))
    }

    @Test
    fun boundedReadPastTheEndIsCutAtTheEnd() {
        assertEquals(1000L, Ranges.end(900, 400, 1000))
    }

    @Test
    fun readAtTheEndIsEmpty() {
        assertEquals(1000L, Ranges.end(1000, unset, 1000))
        assertEquals(1000L, Ranges.end(1000, 10, 1000))
    }

    @Test
    fun readPastTheEndIsRefused() {
        assertNull(Ranges.end(1001, unset, 1000))
        assertNull(Ranges.end(-1, unset, 1000))
    }

    @Test
    fun chunksAreAtMostChunkBytes() {
        val chunk = ChunkedDataSource.CHUNK
        assertEquals(chunk - 1, Ranges.chunkLast(0, 10 * chunk))
        assertEquals(3 * chunk - 1, Ranges.chunkLast(2 * chunk, 10 * chunk))
    }

    @Test
    fun lastChunkEndsAtTheLastByte() {
        assertEquals(999L, Ranges.chunkLast(900, 1000, chunk = 512))
        assertEquals(999L, Ranges.chunkLast(999, 1000, chunk = 512))
    }

    @Test
    fun chunksCoverTheFileWithoutGapsOrOverlap() {
        val size = 5 * 512L + 17
        var position = 0L
        var covered = 0L
        while (position < size) {
            val last = Ranges.chunkLast(position, size, chunk = 512)
            assertTrue(last >= position)
            covered += last - position + 1
            position = last + 1
        }
        assertEquals(size, covered)
    }

    private fun stream(refresh: () -> String) = FileStream("abc", Source.VisionOs, "u0", 1000, "ua", refresh)

    @Test
    fun refreshSwapsTheUrlAtMostTwice() {
        var n = 0
        val s = stream { "u${++n}" }
        s.refresh("u0")
        assertEquals("u1", s.url)
        s.refresh("u1")
        assertEquals("u2", s.url)
        val e = assertFailsWith<StreamRefused> { s.refresh("u2") }
        assertEquals("abc", e.videoId)
        assertEquals(2, n)
    }

    @Test
    fun refreshOfAnOldUrlKeepsTheNewOne() {
        var n = 0
        val s = stream { "u${++n}" }
        s.refresh("u0")
        // Another read saw the 403 on the old URL: it gets the new one, no second fetch.
        s.refresh("u0")
        assertEquals("u1", s.url)
        assertEquals(1, n)
    }

    @Test
    fun failedRefreshIsNotARefusal() {
        val sizeChanged = stream { throw IOException("the stream changed size") }
        val e1 = assertFailsWith<SongIOException> { sizeChanged.refresh("u0") }
        assertFalse(e1 is StreamRefused)

        val broken = stream { throw IllegalStateException("bad answer") }
        val e2 = assertFailsWith<SongIOException> { broken.refresh("u0") }
        assertFalse(e2 is StreamRefused)
        assertEquals("u0", broken.url)
    }

    @Test
    fun failedRefreshesDoNotUseUpTheBudget() {
        var fail = true
        var n = 0
        val s = stream { if (fail) throw IOException("offline") else "u${++n}" }
        repeat(3) { assertFailsWith<SongIOException> { s.refresh("u0") } }
        fail = false
        s.refresh("u0")
        assertEquals("u1", s.url)
    }

    @Test
    fun refusalsAndFailedResolvesAreFinal() {
        assertTrue(NoRetryOnRefusal.isFinal(StreamRefused("abc", Source.VisionOs)))
        assertTrue(NoRetryOnRefusal.isFinal(IOException("wrapped", ResolveFailed("abc", IOException("x")))))
        assertFalse(NoRetryOnRefusal.isFinal(IOException("HTTP 500")))
        assertFalse(NoRetryOnRefusal.isFinal(SongIOException("abc", "reading failed")))
    }
}
