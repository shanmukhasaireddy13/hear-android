package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.Want
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamHandoffTest {
    private var now = 1_000L
    private val handoff = StreamHandoff<String> { now }
    private val one = Any()
    private val two = Any()

    @Test fun `the other player gets it, once`() {
        handoff.offer("song", one, "stream")
        assertNull(handoff.take("other", two))
        assertEquals("stream", handoff.take("song", two))
        assertNull(handoff.take("song", two), "trying again asks again")
    }

    @Test fun `never the one that found it`() {
        handoff.offer("song", one, "stream")
        assertNull(handoff.take("song", one))
        assertEquals("stream", handoff.take("song", two), "still there for the other")
    }

    @Test fun `not after a while`() {
        handoff.offer("song", one, "stream")
        now += StreamHandoff.KEEP_MS + 1
        assertNull(handoff.take("song", two))
    }

    @Test fun `for as long as it is said to be of use`() {
        handoff.offer("song", one, "stream", keepMs = 2 * StreamHandoff.KEEP_MS)
        now += StreamHandoff.KEEP_MS + 1
        assertEquals("stream", handoff.take("song", two))
    }

    @Test fun `not once it is dropped`() {
        handoff.offer("song", one, "stream")
        handoff.offer("other", two, "stream")
        assertTrue(handoff.has(one))
        handoff.drop(one)
        assertFalse(handoff.has(one))
        assertNull(handoff.take("song", two))
        assertEquals("stream", handoff.take("other", one))
    }

    @Test
    fun aStreamFoundForAnotherQualityOrTooSoonForHighIsLookedForAnew() {
        val stream = AudioStream("https://example.com/a", 251, 1, 1, null, "audio/webm", "agent")
        val found = Looked(Resolved.File(stream, Source.VisionOs), Want.Play)
        assertTrue(found.fits(Want.Play))
        assertFalse(found.fits(Want.High))
        val early = Looked(Resolved.File(stream, Source.VisionOs, Want.Play, provisional = true), Want.High)
        assertFalse(early.fits(Want.High))
    }

    @Test
    fun aStreamFoundForAnotherAccountIsLookedForAnew() {
        val stream = AudioStream("https://example.com/a", 774, 1, 1, null, "audio/webm", "agent")
        val mine = Who("me", null)
        val found = Looked(Resolved.File(stream, Source.WebMusicSignedIn, Want.High), Want.High, mine)
        assertTrue(found.fits(Want.High, Who("me", null)))
        assertFalse(found.fits(Want.High, Who("me", "channel")))
        assertFalse(found.fits(Want.High, Who("other", null)))
        assertFalse(found.fits(Want.High, null))
    }

    @Test
    fun aStandardCopyPlayedOfflineIsNotHeldOnToForHigh() {
        val copy = SongCopies.choose(listOf(SongCopy("key", 251, 1, Want.Play)), Want.High, online = false)!!
        val stream = AudioStream("", copy.itag, copy.size, 1, null, "audio/webm", "agent")
        val played = standIn(Resolved.File(stream, Source.VisionOs, copy.want), Want.High)
        assertFalse(Looked(played, Want.High).fits(Want.High))
    }

    @Test
    fun aLesserKeptCopyIsNotPassedOnAsHigh() {
        val stream = AudioStream("", 251, 1, 1, null, "audio/webm", "agent")
        val lesser = standIn(Resolved.File(stream, Source.VisionOs, Want.Play), Want.High)
        assertFalse(Looked(lesser, Want.High).fits(Want.High))
        val high = standIn(Resolved.File(stream, Source.WebMusicSignedIn, Want.High), Want.High)
        assertTrue(Looked(high, Want.High).fits(Want.High))
        val standard = standIn(Resolved.File(stream, Source.VisionOs, Want.Play), Want.Play)
        assertTrue(Looked(standard, Want.Play).fits(Want.Play))
    }
}
