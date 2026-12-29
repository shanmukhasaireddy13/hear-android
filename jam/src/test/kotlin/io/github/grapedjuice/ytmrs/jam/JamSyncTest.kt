package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JamSyncTest {
    // ------------------------------------------------------------------ host

    @Test
    fun theWindowIs20BeforeAndTheRestUpTo100() {
        assertEquals(0 until 5, HostSender.window(0, 5))
        assertEquals(10 until 130, HostSender.window(30, 500))
        assertEquals(479 until 500, HostSender.window(499, 500))
        assertEquals(0 until 0, HostSender.window(0, 0))
    }

    @Test
    fun aStateWhenWhatGuestsSeeChangesThenTicks() {
        val h = HostSender()
        val t = Tick("dQw4w9WgXcQ", 1000, true)
        assertEquals(HostSend.State, h.decide(7, t, 0))
        assertEquals(HostSend.Nothing, h.decide(7, t.copy(pos = 1500), 500))
        // Playing: every 15 s a tick.
        assertEquals(HostSend.Nothing, h.decide(7, t.copy(pos = 15_900), 14_900))
        assertIs<HostSend.Tick>(h.decide(7, t.copy(pos = 16_000), 15_000))
        // A seek: more than 1.5 s from where it should be.
        assertEquals(HostSend.Nothing, h.decide(7, t.copy(pos = 17_400), 16_000))
        assertIs<HostSend.Tick>(h.decide(7, t.copy(pos = 60_000), 16_100))
        // Paused, no ticks with time; a seek while paused still sends one.
        assertEquals(HostSend.State, h.decide(8, Tick("dQw4w9WgXcQ", 60_000, false), 17_000))
        assertEquals(HostSend.Nothing, h.decide(8, Tick("dQw4w9WgXcQ", 60_000, false), 60_000))
        assertIs<HostSend.Tick>(h.decide(8, Tick("dQw4w9WgXcQ", 2_000, false), 61_000))
        // Joining again (or becoming host) sends the state again.
        h.sentSig = 0
        assertEquals(HostSend.State, h.decide(8, Tick("dQw4w9WgXcQ", 2_000, false), 62_000))
    }

    private fun song(id: String) = Track(id = id, title = id)

    @Test
    fun theSignatureFollowsWhatGuestsWouldSee() {
        val ids = listOf(song("aaaaaaaaaaa").id, song("bbbbbbbbbbb").id)
        val entries = listOf(null, QueueEntry("e", "m", "Sam"))
        val base = HostSender.signature(ids, entries, 0, "aaaaaaaaaaa", true, 1)
        assertEquals(base, HostSender.signature(ids, entries, 0, "aaaaaaaaaaa", true, 1))
        assertNotEquals(0, base)
        assertNotEquals(base, HostSender.signature(ids, entries, 1, "aaaaaaaaaaa", true, 1))
        assertNotEquals(base, HostSender.signature(ids, entries, 0, "aaaaaaaaaaa", false, 1))
        assertNotEquals(base, HostSender.signature(ids, entries, 0, "aaaaaaaaaaa", true, 2))
        assertNotEquals(base, HostSender.signature(ids.reversed(), entries, 0, "aaaaaaaaaaa", true, 1))
        assertNotEquals(base, HostSender.signature(ids, listOf(null, null), 0, "aaaaaaaaaaa", true, 1))
    }

    @Test
    fun aJumpLandsInTheQueueOrNowhere() {
        assertEquals(5, HostSender.jumpTarget(3, 2, 10))
        assertNull(HostSender.jumpTarget(3, 7, 10))
        assertNull(HostSender.jumpTarget(3, Long.MAX_VALUE, 10))
        assertNull(HostSender.jumpTarget(3, -1, 10))
    }

    @Test
    fun waitingCountsOnlyThatMembersSongs() {
        val e = { o: String -> QueueEntry.new(o, o) }
        assertEquals(2, HostSender.waiting(listOf(e("a"), null, e("b"), e("a")), "a"))
        assertEquals(0, HostSender.waiting(emptyList(), "a"))
    }

    /** The owners in By listener's order. */
    private fun turns(owners: List<String?>, listeners: List<String>, after: String?): List<String?> =
        HostSender.byListener(owners, listeners, after).map { owners[it] }

    @Test
    fun listenersTakeTurnsAndThoseOutOfSongsAreSkipped() {
        assertEquals(listOf("a", "b", "c", "a", "c", "a"), turns(listOf("a", "a", "a", "b", "c", "c"), listOf("a", "b", "c"), null))
        // Each one's songs stay in their order.
        assertEquals(listOf(0, 2, 1, 3), HostSender.byListener(listOf("a", "a", "b", "a"), listOf("a", "b"), null))
    }

    @Test
    fun turnsStartAfterWhoeverAddedTheSongPlaying() {
        assertEquals(listOf("b", "c", "a"), turns(listOf("a", "b", "c"), listOf("a", "b", "c"), "a"))
        assertEquals(listOf("c", "a"), turns(listOf("a", "c"), listOf("a", "b", "c"), "b"))
        assertEquals(listOf("a", "b"), turns(listOf("b", "a"), listOf("a", "b"), "x"))
        assertEquals(listOf("y", "a", "b"), turns(listOf("y", "a", "b"), listOf("a", "b"), "x"))
    }

    @Test
    fun songsNoOneAddedGoAfterInTheirOrder() {
        assertEquals(listOf(1, 4, 3, 0, 2, 5), HostSender.byListener(listOf(null, "a", null, "a", "b", null), listOf("a", "b"), null))
        assertEquals(listOf(0, 1), HostSender.byListener(listOf(null, null), listOf("a"), null))
        assertTrue(HostSender.byListener(emptyList(), listOf("a"), null).isEmpty())
    }

    @Test
    fun someoneWhoLeftKeepsATurnAfterThoseHere() {
        assertEquals(listOf("a", "b", "gone", "gone"), turns(listOf("gone", "gone", "a", "b"), listOf("a", "b"), null))
        assertEquals(listOf("a", "x", "y"), turns(listOf("y", "x", "a"), listOf("a", "b"), null))
        assertEquals(listOf("a", "x", "y"), turns(listOf("x", "y", "a"), listOf("a", "b"), null))
        assertEquals(listOf("y", "a", "x"), turns(listOf("y", "a", "x"), listOf("a", "b"), "x"))
    }

    // ------------------------------------------------------------------ guest

    private val id = "dQw4w9WgXcQ"
    private fun local(vid: String? = id, idle: Boolean = false, buffering: Boolean = false, playing: Boolean = true, pos: Long = 0) =
        LocalPlayback(vid, idle, buffering, playing, pos)
    private val indexOf = { v: String -> if (v == id) 3 else null }

    @Test
    fun aSongTheHostPlaysOpensAheadByHowLongSongsTakeToStart() {
        val g = GuestSync()
        g.last = Tick(id, 10_000, true) to 1_000
        // At local 2000 the host is at 11 s: open at 11.8 s.
        assertEquals(GuestStep.Open(3, 11_800), g.step(2_000, local(vid = "other"), indexOf))
        // It took 1.6 s to start: next time 1.2 s ahead.
        assertEquals(1_600L, g.started(3_600))
        assertEquals(1_200, g.loadMs)
        // Never below 200, and a very slow start counts as 8 s.
        repeat(10) { g.last = Tick(id, 0, true) to 0; g.step(0, local(idle = true), indexOf); g.started(0) }
        assertEquals(200, g.loadMs)
        g.step(0, local(idle = true), indexOf)
        g.started(60_000)
        assertEquals(4_100, g.loadMs)
    }

    @Test
    fun aTickForASongNotInTheQueueWaitsForItsState() {
        val g = GuestSync()
        g.last = Tick("zzzzzzzzzzz", 0, true) to 0
        assertEquals(GuestStep.None, g.step(0, local(), indexOf))
        g.last = Tick("", 0, true) to 0
        assertEquals(GuestStep.None, g.step(0, local(), indexOf))
    }

    @Test
    fun aPausedHostIsShownWithoutLoadingOnce() {
        val g = GuestSync()
        g.last = Tick(id, 42_000, false) to 0
        assertEquals(GuestStep.ShowPaused(3, 42_000), g.step(5_000, local(vid = "other", playing = false), indexOf))
        assertEquals(GuestStep.None, g.step(6_000, local(idle = true, playing = false, pos = 42_000), indexOf))
        // The host seeks while paused: shown there.
        g.last = Tick(id, 50_000, false) to 7_000
        assertEquals(GuestStep.ShowPaused(3, 50_000), g.step(7_000, local(idle = true, playing = false, pos = 42_000), indexOf))
    }

    @Test
    fun driftOver350MsSeeksButNotMoreOftenThanEvery3s() {
        val g = GuestSync()
        g.last = Tick(id, 10_000, true) to 0
        // 300 ms behind: fine.
        assertEquals(GuestStep.None, g.step(1_000, local(pos = 10_700), indexOf))
        // 500 ms behind: seek to the host, ahead by how long a seek takes.
        assertEquals(GuestStep.Follow(null, 12_200), g.step(2_000, local(pos = 11_500), indexOf))
        // Still behind a second later (the seek is landing): left alone.
        assertEquals(GuestStep.None, g.step(3_000, local(pos = 12_400), indexOf))
        assertEquals(GuestStep.Follow(null, 15_200), g.step(5_000, local(pos = 14_400), indexOf))
        // Buffering: nothing until it plays.
        assertEquals(GuestStep.None, g.step(9_000, local(buffering = true, pos = 0), indexOf))
    }

    /** A guest on the host's song, opened and started: the host is at 10 s at local 0. */
    private fun following(): GuestSync {
        val g = GuestSync()
        g.last = Tick(id, 10_000, true) to 0
        g.step(0, local(vid = "other"), indexOf)
        g.started(0)
        return g
    }

    @Test
    fun aCheckSeeksWhenTheSongPlayingHereFallsBehind() {
        val g = following()
        assertEquals(GuestStep.None, g.check(1_000, local(pos = 10_700)))
        assertEquals(GuestStep.Follow(null, 14_200), g.check(4_000, local(pos = 12_000)))
    }

    @Test
    fun aCheckOnlySeeksTheOpenedSongPlayingWithAPlayingHost() {
        val g = following()
        assertEquals(GuestStep.None, g.check(5_000, local(vid = "other", pos = 0)))
        assertEquals(GuestStep.None, g.check(5_000, local(idle = true)))
        assertEquals(GuestStep.None, g.check(5_000, local(buffering = true)))
        assertEquals(GuestStep.None, g.check(5_000, local(playing = false)))
        g.notOpened()
        assertEquals(GuestStep.None, g.check(5_000, local()))
        val h = following()
        h.last = Tick(id, 10_000, false) to 0
        assertEquals(GuestStep.None, h.check(5_000, local()))
        h.reset()
        assertEquals(GuestStep.None, h.check(5_000, local()))
    }

    @Test
    fun aSeekAimsAheadByTheQuickerOfTheLastTwo() {
        val g = following()
        fun seek(t: Long, took: Long) {
            assertIs<GuestStep.Follow>(g.step(t, local(pos = 0), indexOf))
            g.landed(t + 10, local(buffering = true))
            g.landed(t + took, local())
        }
        seek(1_000, 1_500)
        // One slow seek: still the quick one.
        assertEquals(200, g.seekMs)
        seek(5_000, 1_200)
        assertEquals(1_200, g.seekMs)
        assertEquals(GuestStep.Follow(null, 20_000 + 1_200), g.step(10_000, local(pos = 0), indexOf))
        // Never more than 4 s.
        g.landed(70_000, local())
        seek(80_000, 60_000)
        assertEquals(4_000, g.seekMs)
        // A paused host is not moving: no lead.
        g.last = Tick(id, 30_000, false) to 200_000
        assertEquals(GuestStep.Follow(false, 30_000), g.step(200_000, local(pos = 0), indexOf))
    }

    /** After [forget], the 2 s until the song plays are not taken for a seek's. */
    private fun assertForgotten(forget: (GuestSync) -> Unit) {
        val g = following()
        repeat(2) { n ->
            val t = 10_000L * n
            g.last = Tick(id, 10_000, true) to t
            assertIs<GuestStep.Follow>(g.step(t + 1_000, local(pos = 0), indexOf))
            forget(g)
            g.landed(t + 3_000, local())
        }
        assertEquals(200, g.seekMs)
    }

    @Test
    fun aHostPauseForgetsASeekBeingTimed() = assertForgotten {
        it.last = Tick(id, 10_000, false) to 0
        it.step(1_100, local(buffering = true), indexOf)
    }

    @Test
    fun anotherSongForgetsASeekBeingTimed() = assertForgotten { it.landed(1_100, local(vid = "other")) }

    @Test
    fun aResetForgetsASeekBeingTimed() = assertForgotten { it.reset(); it.last = Tick(id, 10_000, true) to 0 }

    @Test
    fun aHeldOpenForgetsASeekBeingTimed() = assertForgotten { it.notOpened() }

    @Test
    fun aSeekOvertakenByACallOrASoundIsNotTimed() =
        // Ready, play still wanted, but nothing heard: what the app says then is not playing.
        assertForgotten { it.landed(1_500, local(playing = false)) }

    @Test
    fun aCheckThatDoesNotHelpWaitsLongerEachTime() {
        val g = following()
        fun seeksAt(from: Long, to: Long) = (from..to step 250).filter { g.check(it, local(pos = 0)) != GuestStep.None }
        // 3, 6, 12 and then every 15 s.
        assertEquals(listOf(250L, 3_250L, 9_250L, 21_250L, 36_250L, 51_250L), seeksAt(250, 60_000))
        // In step again: back to 3 s.
        g.check(60_000, local(pos = 70_000))
        assertEquals(listOf(70_000L, 73_000L), seeksAt(70_000, 75_000))
    }

    @Test
    fun theHostsWordStillSeeksAfter3sWhileChecksWaitLonger() {
        val g = following()
        g.check(1_000, local(pos = 0))
        g.check(4_000, local(pos = 0))
        assertEquals(GuestStep.None, g.check(7_500, local(pos = 0)))
        assertIs<GuestStep.Follow>(g.step(7_500, local(pos = 0), indexOf))
    }

    @Test
    fun noSeekNearTheSongsEndWhileTheHostPlays() {
        val g = following()
        val end = { pos: Long -> local(pos = pos).copy(durationMs = 20_000) }
        // The host at 21 s of 20: nothing to seek to.
        assertEquals(GuestStep.None, g.check(11_000, end(0)))
        assertEquals(GuestStep.None, g.step(11_000, end(0), indexOf))
        // Paused, the host is not moving on.
        g.last = Tick(id, 19_500, false) to 12_000
        assertEquals(GuestStep.Follow(false, 19_500), g.step(15_000, end(0), indexOf))
        // Well short of the end it seeks as ever.
        assertIs<GuestStep.Follow>(following().check(7_000, end(0)))
    }

    @Test
    fun aPauseWhileLoadingIsNotCountedAsLoadTime() {
        for (buffering in listOf(true, false)) {
            val g = GuestSync()
            g.last = Tick(id, 0, true) to 0
            assertIs<GuestStep.Open>(g.step(0, local(vid = "other"), indexOf))
            g.last = Tick(id, 300, false) to 300
            assertEquals(GuestStep.Follow(false, null), g.step(300, local(buffering = buffering, pos = 300), indexOf))
            assertNull(g.loadStarted)
            assertNull(g.started(9_000))
            assertEquals(800, g.loadMs)
        }
    }

    @Test
    fun playAndPauseFollowTheHost() {
        val g = GuestSync()
        g.last = Tick(id, 10_000, false) to 0
        assertEquals(GuestStep.Follow(false, null), g.step(500, local(playing = true, pos = 10_100), indexOf))
        g.last = Tick(id, 10_000, true) to 1_000
        assertEquals(GuestStep.Follow(true, null), g.step(1_000, local(playing = false, pos = 10_000), indexOf))
    }

    @Test
    fun theOffsetIsMeasuredOnTheHostsSongOnly() {
        val g = GuestSync()
        assertNull(g.offset(0, local()))
        g.last = Tick(id, 10_000, true) to 0
        assertEquals(-200, g.offset(1_000, local(pos = 10_800)))
        assertNull(g.offset(1_000, local(vid = "other")))
    }

    @Test
    fun aSongThatLoadsAsTheHostStartsItIsOpenedNotLeftPaused() {
        val g = GuestSync()
        // The host skips: its app says the next song is there, paused, and 2 ms later that it plays.
        g.last = Tick(id, 0, false) to 0
        assertEquals(GuestStep.ShowPaused(3, 0), g.step(0, local(vid = "other"), indexOf))
        g.last = Tick(id, 2, true) to 2
        // By then our player is loading it, paused: it has to be told to play, where the host is.
        assertEquals(GuestStep.Open(3, 802), g.step(2, local(buffering = true, playing = false), indexOf))
        // Opened once: the host's next word while it loads does not start it over.
        assertEquals(GuestStep.None, g.step(100, local(buffering = true), indexOf))
        assertEquals(1_998L, g.started(2_000))
    }

    @Test
    fun aQueuePutInAPlayerStillLoadedOpensAtTheHostToo() {
        // First join with a song already loaded here: the room's song loads at once from 0.
        val g = GuestSync()
        g.last = Tick(id, 30_000, true) to 0
        assertEquals(GuestStep.Open(3, 30_800), g.step(0, local(buffering = true, playing = false), indexOf))
        // Playing at the time: it would start from 0 otherwise.
        val h = GuestSync()
        h.last = Tick(id, 30_000, true) to 0
        assertEquals(GuestStep.Open(3, 30_800), h.step(0, local(buffering = true, playing = true), indexOf))
    }

    @Test
    fun theHostsWordWhileBufferingIsCaughtUpOn() {
        val g = GuestSync()
        g.last = Tick(id, 10_000, true) to 0
        g.step(0, local(vid = "other"), indexOf)
        g.started(1_000)
        // The host pauses while we rebuffer: paused at once, lined up once loaded.
        g.last = Tick(id, 20_000, false) to 10_000
        assertEquals(GuestStep.Follow(false, null), g.step(10_000, local(buffering = true, pos = 18_000), indexOf))
        assertTrue(g.waiting)
        assertEquals(GuestStep.Follow(null, 20_000), g.step(11_000, local(playing = false, pos = 18_000), indexOf))
        assertTrue(!g.waiting)
    }

    @Test
    fun aSongTheQueueWentOnToByItselfIsFollowedAsItPlays() {
        val g = GuestSync()
        g.last = Tick(id, 0, true) to 0
        // Already on it and playing: nothing starts over, a small drift is left alone.
        assertEquals(GuestStep.None, g.step(300, local(pos = 100), indexOf))
        assertNull(g.loadStarted)
    }

    @Test
    fun aHeldOpenLeavesNothingOpening() {
        val g = GuestSync()
        g.last = Tick(id, 0, true) to 0
        assertIs<GuestStep.Open>(g.step(0, local(vid = "other"), indexOf))
        g.notOpened()
        assertNull(g.loadStarted)
        // Once it is not held, the song opens again.
        assertIs<GuestStep.Open>(g.step(500, local(buffering = true, playing = false), indexOf))
    }

    @Test
    fun aGuestThatStayedInSyncDoesNotJumpWhenItComesBack() {
        val old = RoomState(listOf(song(id)), 0, vid = id, pos = 0, playing = true)
        // 80 s into the song: the state is from its start, the host's last tick from 12 s ago.
        val w = InMsg.Welcome("g", "h", false, true, emptyList(), old, 1_000, Tick(id, 68_000, true), 69_000, 81_000)
        val clock = JamClock().apply { welcome(81_000, 81_000) }
        val (state, ts, tick) = w.replay()
        assertNull(tick)
        val g = GuestSync()
        g.last = state!!.tick to (81_000 - clock.age(ts, 81_000))
        assertEquals(GuestStep.None, g.step(81_000, local(pos = 80_100), indexOf))
        assertEquals(100, g.offset(81_000, local(pos = 80_100)))
        // Read by itself the old state would have pulled the guest back (its age stops at a minute).
        assertEquals(60_000, clock.age(w.stateTs, 81_000))
    }

    @Test
    fun aReplayedTickOfAnotherSongOrAnOlderOneLeavesTheStateAlone() {
        val s = RoomState(listOf(song(id)), 0, vid = id, pos = 5_000, playing = true)
        fun welcome(tick: Tick?, ts: Long) = InMsg.Welcome("g", "h", false, true, emptyList(), s, 10, tick, ts, 99)
        val other = Tick("zzzzzzzzzzz", 1, true)
        assertEquals(Triple(s, 10L, other), welcome(other, 20).replay())
        val older = Tick(id, 1, true)
        assertEquals(Triple(s, 10L, older), welcome(older, 5).replay())
        assertEquals(Triple(s, 10L, null), welcome(null, 0).replay())
        // The host paused since: paused where it did.
        assertEquals(Triple(s.copy(pos = 9_000, playing = false), 20L, null), welcome(Tick(id, 9_000, false), 20).replay())
    }

    // ------------------------------------------------------------------ clock

    @Test
    fun theQuickestPingSetsTheClock() {
        val c = JamClock()
        c.welcome(serverNow = 10_000, localNow = 9_000)
        assertEquals(1_000, c.offset)
        // Sent at 100, back at 300 (200 ms round trip), stamped 1250: offset 1250 - 200 = 1050.
        c.pong(100, 1_250, 300)
        assertEquals(1_050, c.offset)
        // A slower one changes nothing.
        c.pong(400, 9_999, 1_000)
        assertEquals(1_050, c.offset)
        c.pong(500, 1_560, 520)
        assertEquals(1_050, c.offset)
        // Server time 5000 is, here at local 4000 (server 5050), 50 ms ago.
        assertEquals(50, c.age(5_000, 4_000))
        // Never in the future, never more than a minute.
        assertEquals(0, c.age(9_000, 4_000))
        assertEquals(60_000, c.age(0, 4_000_000))
    }

    @Test
    fun aTickAdvancesOnlyWhilePlaying() {
        assertEquals(1_500, Tick(id, 1_000, true).positionAt(100, 600))
        assertEquals(1_000, Tick(id, 1_000, false).positionAt(100, 600))
    }
}
