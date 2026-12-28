/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the player says while it casts, from what was asked and what the receiver reports. */
class RemotePlaybackTest {
    private var clock = 1_000_000L
    private val playback = RemotePlayback<String> { clock }

    /** Casting starts on song b, 30 s in, playing, and the receiver is sent it. */
    private fun casting(): RemoteCommand.Load<String> {
        playback.begin("b", 200_000, startMs = 30_000, play = true)
        return playback.prepare().load()
    }

    @Suppress("UNCHECKED_CAST")
    private fun List<RemoteCommand<String>>.load() = single() as RemoteCommand.Load<String>

    private fun report(state: ReceiverState, positionMs: Long = 0, durationMs: Long = 200_000, error: String? = null, ticket: Int = playback.ticket) =
        playback.onReceiver(
            ticket,
            ReceiverStatus(link = LinkState.CONNECTED, state = state, positionMs = positionMs, durationMs = durationMs, reportedAt = clock, error = error),
        )

    private fun later(ms: Long = RemotePlayback.ASK_GRACE_MS + 1) {
        clock += ms
    }

    @Test
    fun `casting starts with the song where the phone was`() {
        val load = casting()
        assertEquals("b", load.song)
        assertEquals(30_000, load.startMs)
        assertTrue(load.play)
        assertEquals(RemotePhase.BUFFERING, playback.phase)
        assertEquals(30_000, playback.positionMs())
    }

    @Test
    fun `playing reports carry the position on, up to the end`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 31_000)
        assertEquals(RemotePhase.READY, playback.phase)
        clock += 4_000
        assertEquals(35_000, playback.positionMs())
        clock += 1_000_000
        assertEquals(200_000, playback.positionMs())
    }

    @Test
    fun `a song that ends says so once, and the next one is loaded from its start`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 199_000)
        assertTrue(report(ReceiverState.ENDED))
        assertEquals(RemotePhase.ENDED, playback.phase)
        assertEquals(200_000, playback.positionMs())
        // The same end reported again must not skip another song.
        assertFalse(report(ReceiverState.ENDED))
        val next = playback.change("c", 180_000).load()
        assertEquals("c", next.song)
        assertEquals(0, next.startMs)
        assertTrue(next.play)
        assertEquals(RemotePhase.BUFFERING, playback.phase)
        assertEquals(180_000, playback.durationMs)
    }

    @Test
    fun `reports about a song already skipped past change nothing`() {
        val first = casting()
        playback.change("c", 180_000)
        assertFalse(report(ReceiverState.ENDED, ticket = first.ticket))
        assertEquals(RemotePhase.BUFFERING, playback.phase)
        assertEquals("c", playback.song)
        assertFalse(report(ReceiverState.FAILED, ticket = first.ticket))
        assertNull(playback.error)
    }

    @Test
    fun `the end of the queue holds the player ended, and playing on from there loads the song again`() {
        casting()
        later()
        assertTrue(report(ReceiverState.ENDED))
        assertEquals(RemotePhase.ENDED, playback.phase)
        val again = playback.seek(0).load()
        assertEquals("b", again.song)
        assertEquals(0, again.startMs)
    }

    @Test
    fun `a seek stays on the receiver's song, and an older report cannot pull it back`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 40_000)
        val seek = playback.seek(120_000).single() as RemoteCommand.Seek
        assertEquals(120_000, seek.positionMs)
        assertEquals(playback.ticket, seek.ticket)
        clock += 500
        report(ReceiverState.PLAYING, positionMs = 40_500)
        assertEquals(120_500, playback.positionMs())
        clock += 500
        report(ReceiverState.PLAYING, positionMs = 120_300)
        assertEquals(120_300, playback.positionMs())
        assertEquals(0, (playback.seek(Long.MIN_VALUE + 1).single() as RemoteCommand.Seek).positionMs)
    }

    @Test
    fun `a change or seek while idle only moves, and prepare loads there`() {
        playback.begin("a", 200_000, startMs = 0, play = false)
        assertTrue(playback.change("c", 90_000, startMs = 15_000).isEmpty())
        val load = playback.prepare().load()
        assertEquals("c", load.song)
        assertEquals(15_000, load.startMs)
        assertFalse(load.play)
    }

    @Test
    fun `pause freezes the position, and a late report cannot undo it`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 60_000)
        clock += 1_500
        assertEquals(listOf(RemoteCommand.Pause), playback.setPlayWhenReady(false))
        assertEquals(61_500, playback.positionMs())
        clock += 800
        report(ReceiverState.PLAYING, positionMs = 62_000)
        assertFalse(playback.playWhenReady)
        assertEquals(61_500, playback.positionMs())
        report(ReceiverState.PAUSED, positionMs = 61_600)
        assertEquals(61_600, playback.positionMs())
        assertFalse(playback.changedOnReceiver)
    }

    @Test
    fun `a report heard while a pause is on its way cannot undo it, however late`() {
        // A DLNA poll under way when pause is pressed holds the line: the pause waits for it, and
        // its "playing" comes back long after the press, past the grace, before the pause is sent.
        casting()
        playback.sending()
        playback.delivered()
        later()
        report(ReceiverState.PLAYING, positionMs = 60_000)
        assertEquals(listOf(RemoteCommand.Pause), playback.setPlayWhenReady(false))
        playback.sending()
        later(RemotePlayback.ASK_GRACE_MS * 2)
        report(ReceiverState.PLAYING, positionMs = 64_000)
        assertFalse(playback.playWhenReady)
        // Once through, the grace runs from then, and after it the receiver's word counts again.
        playback.delivered()
        clock += 500
        report(ReceiverState.PLAYING, positionMs = 64_500)
        assertFalse(playback.playWhenReady)
        later()
        report(ReceiverState.PLAYING, positionMs = 67_000)
        assertTrue(playback.playWhenReady)
        assertTrue(playback.changedOnReceiver)
    }

    @Test
    fun `a pause during a slow load is not undone by the load starting to play`() {
        casting()
        playback.sending()
        assertEquals(listOf(RemoteCommand.Pause), playback.setPlayWhenReady(false))
        playback.sending()
        // The load, sent to play, gets there and starts; the pause behind it has not yet.
        playback.delivered()
        later()
        report(ReceiverState.PLAYING, positionMs = 30_500)
        assertFalse(playback.playWhenReady)
        playback.delivered()
        later()
        report(ReceiverState.PAUSED, positionMs = 31_000)
        assertFalse(playback.changedOnReceiver)
        assertEquals(RemotePhase.READY, playback.phase)
    }

    @Test
    fun `play or pause pressed on the receiver is followed`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 60_000)
        later()
        report(ReceiverState.PAUSED, positionMs = 62_000)
        assertFalse(playback.playWhenReady)
        assertTrue(playback.changedOnReceiver)
        later()
        report(ReceiverState.PLAYING, positionMs = 62_000)
        assertTrue(playback.playWhenReady)
        assertEquals(listOf(RemoteCommand.Pause), playback.setPlayWhenReady(false))
        assertFalse(playback.changedOnReceiver)
    }

    @Test
    fun `a failure stops the player until it is prepared again`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 45_000)
        assertFalse(report(ReceiverState.FAILED, positionMs = 45_000, error = "Unsupported"))
        assertEquals(RemotePhase.IDLE, playback.phase)
        val first = playback.error
        assertEquals("Unsupported", first?.message)
        assertTrue(playback.playWhenReady)
        // Nothing more about that song counts.
        report(ReceiverState.PLAYING, positionMs = 50_000)
        assertEquals(RemotePhase.IDLE, playback.phase)
        val retry = playback.prepare().load()
        assertEquals(45_000, retry.startMs)
        assertNull(playback.error)
        later()
        report(ReceiverState.FAILED, error = "Unsupported")
        assertNotNull(playback.error)
        assertNotSame(first, playback.error)
    }

    @Test
    fun `a song that could not be sent fails only for its own load`() {
        val load = casting()
        playback.change("c", 100_000)
        playback.onLoadFailed(load.ticket, "Offline")
        assertNull(playback.error)
        playback.onLoadFailed(playback.ticket, "Offline")
        assertEquals("Offline", playback.error?.message)
        assertEquals(RemotePhase.IDLE, playback.phase)
    }

    @Test
    fun `stopped on the receiver holds the player paused where it was`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 70_000)
        clock += 1_000
        report(ReceiverState.IDLE)
        assertEquals(RemotePhase.IDLE, playback.phase)
        assertFalse(playback.playWhenReady)
        assertEquals(71_000, playback.positionMs())
        assertTrue(playback.setPlayWhenReady(true).isEmpty())
        val load = playback.prepare().load()
        assertEquals(71_000, load.startMs)
        assertTrue(load.play)
    }

    @Test
    fun `stop takes the song off and forgets its reports`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 80_000)
        val old = playback.ticket
        assertEquals(listOf(RemoteCommand.Stop), playback.stop())
        assertEquals(RemotePhase.IDLE, playback.phase)
        assertFalse(report(ReceiverState.ENDED, ticket = old))
        assertTrue(playback.stop().isEmpty())
        assertEquals(80_000, playback.prepare().load().startMs)
    }

    @Test
    fun `a queue run empty takes the song off, and the next one added starts`() {
        casting()
        assertEquals(listOf(RemoteCommand.Stop), playback.change(null, -1))
        assertEquals(RemotePhase.ENDED, playback.phase)
        assertEquals("d", playback.change("d", 1_000).load().song)
    }

    @Test
    fun `the queue's new item for the same song sends nothing`() {
        casting()
        playback.update("b, renamed", 210_000)
        assertEquals("b, renamed", playback.song)
        assertEquals(210_000, playback.durationMs)
        assertEquals(RemotePhase.BUFFERING, playback.phase)
    }

    @Test
    fun `the receiver fills in a length the app did not know`() {
        playback.begin("a", -1, startMs = 0, play = true)
        playback.prepare()
        later()
        report(ReceiverState.PLAYING, positionMs = 1_000, durationMs = 123_000)
        assertEquals(123_000, playback.durationMs)
        // One the app knows stays the app's.
        report(ReceiverState.PLAYING, positionMs = 2_000, durationMs = 124_000)
        assertEquals(123_000, playback.durationMs)
    }

    @Test
    fun `a receiver that is gone leaves the song paused where it was last heard of`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 50_000)
        // It takes a while to notice that nothing answers any more.
        clock += 12_000
        val ticket = playback.ticket
        playback.lost()
        assertFalse(playback.playWhenReady)
        assertEquals(50_000, playback.positionMs())
        clock += 60_000
        assertEquals(50_000, playback.positionMs())
        // A last word that was still on its way starts nothing again.
        report(ReceiverState.PLAYING, positionMs = 70_000, ticket = ticket)
        assertFalse(playback.playWhenReady)
        assertEquals(50_000, playback.positionMs())
    }

    @Test
    fun `a receiver that goes away while paused changes nothing about where the song is`() {
        casting()
        later()
        report(ReceiverState.PAUSED, positionMs = 50_000)
        clock += 12_000
        playback.lost()
        assertFalse(playback.playWhenReady)
        assertEquals(50_000, playback.positionMs())
    }

    @Test
    fun `buffering again holds the position still`() {
        casting()
        later()
        report(ReceiverState.PLAYING, positionMs = 50_000)
        clock += 1_000
        report(ReceiverState.LOADING, positionMs = 51_000)
        assertEquals(RemotePhase.BUFFERING, playback.phase)
        clock += 5_000
        assertEquals(51_000, playback.positionMs())
    }
}
