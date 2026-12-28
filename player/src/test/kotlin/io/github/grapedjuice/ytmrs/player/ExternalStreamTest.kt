package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.Format
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ExternalStreamTest {
    private val song = Track("a1", "First")
    private val first = Resolved.External("one", "k", "https://example.com/0", expiresAt = 100)
    private var now = 0L
    private var pauses = 0

    /** Gives [fresh]'s addresses one after another. */
    private inner class Fake(vararg fresh: Resolved.External?, private val song: Boolean = true) : AudioProvider {
        private val left = ArrayDeque(fresh.toList())
        var refreshes = 0
        override val id = "one"
        override suspend fun find(request: AudioRequest): Resolved.External? = null
        override suspend fun refresh(track: Track, audio: Resolved.External): Resolved.External? {
            refreshes++
            return left.removeFirst()
        }
        override fun accepts(track: Track, audio: Resolved.External, durationMs: Long?, format: Format?) = song
    }

    private fun stream(p: AudioProvider?, from: Resolved.External = first) = ExternalStream(song, from, p, { now }, { pauses++ })

    private fun at(n: Int, expiresAt: Long? = null) = first.copy(url = "https://example.com/$n", expiresAt = expiresAt)

    @Test
    fun anExpiredAddressIsSwappedBeforeItIsUsed() {
        val p = Fake(at(1, expiresAt = 200), at(2))
        val s = stream(p)
        assertEquals(first, s.current())
        now = 100
        assertEquals(at(1, expiresAt = 200), s.current())
        assertEquals(at(1, expiresAt = 200), s.current())
        now = 200
        assertEquals(at(2), s.current())
        assertEquals(2, p.refreshes)
    }

    @Test
    fun anExpiredAddressWithNoOtherIsAFailureForGood() {
        now = 100
        for (p in listOf(null, Fake(null), Fake(at(1, expiresAt = 100)), Fake(at(1).copy(key = "other")), Fake(at(1).copy(url = "http://example.com/1")))) {
            val s = stream(p)
            val e = assertFailsWith<ExternalFailed> { s.current() }
            assertEquals("a1", e.videoId)
            assertSame(e, assertFailsWith<ExternalFailed> { s.keepTrying { "read" } })
        }
    }

    @Test
    fun aDroppedReadIsTriedAgainThenWithAFreshAddress() {
        val p = Fake(at(1))
        val s = stream(p)
        val seen = ArrayList<String>()
        val got = s.keepTrying {
            seen += s.current().url.substringAfterLast('/')
            if (seen.size < 3) throw SocketTimeoutException("timeout")
            "read"
        }
        assertEquals("read", got)
        assertEquals(listOf("0", "0", "1"), seen)
        assertEquals(1, pauses)
    }

    /** The player asks for a piece again itself: only so many in a row, and then the song goes elsewhere. */
    @Test
    fun aPieceThatKeepsBreakingOffIsAFailureForGood() {
        val p = Fake(at(1))
        val s = stream(p)
        val down = SocketTimeoutException("timeout")
        repeat(ExternalStream.MAX_BREAKS - 1) { assertSame(down, assertFailsWith<SocketTimeoutException> { s.piece { throw down } }) }
        assertEquals("read", s.piece { "read" })
        s.wholePiece()
        // Read whole meanwhile, it starts over.
        repeat(ExternalStream.MAX_BREAKS - 1) { assertFailsWith<SocketTimeoutException> { s.piece { throw down } } }
        val e = assertFailsWith<ExternalFailed> { s.piece { throw down } }
        assertSame(down, e.cause)
        assertSame(e, assertFailsWith<ExternalFailed> { s.piece { "read" } })
        assertEquals(0, p.refreshes)
        assertEquals(0, pauses)
    }

    @Test
    fun aFileThatKeepsFailingIsGivenUp() {
        val p = Fake(at(1), at(2), at(3))
        val s = stream(p)
        var reads = 0
        val e = assertFailsWith<ExternalFailed> {
            s.keepTrying<Unit> {
                reads++
                throw IOException("broken")
            }
        }
        assertEquals("broken", e.cause?.message)
        assertEquals(ExternalStream.MAX_REFRESHES, p.refreshes)
        assertEquals(2 + ExternalStream.MAX_REFRESHES, reads)
        assertTrue(NoRetryOnRefusal.isFinal(IOException("wrapped", e)))
    }

    @Test
    fun aReadCalledOffIsNotAFailure() {
        val s = stream(Fake())
        val off = IOException("closed", InterruptedIOException())
        assertSame(off, assertFailsWith<IOException> { s.keepTrying<Unit> { throw off } })
        assertNull(s.failure)
    }

    @Test
    fun aFileOfAnotherSizeIsAnotherFile() {
        val s = stream(null)
        s.opened(1_000)
        s.opened(1_000)
        assertFailsWith<ExternalFailed> { s.opened(1_001) }
        assertFailsWith<ExternalFailed> { stream(null, first.copy(size = 5)).opened(6) }
    }

    @Test
    fun aFileThatIsNotTheSongIsNotRead() {
        assertTrue(stream(Fake()).accepted(200_000, null))
        assertTrue(stream(null).accepted(null, null))
        val s = stream(Fake(song = false))
        assertFalse(s.accepted(30_000, null))
        assertFailsWith<ExternalFailed> { s.keepTrying { "read" } }
    }
}
