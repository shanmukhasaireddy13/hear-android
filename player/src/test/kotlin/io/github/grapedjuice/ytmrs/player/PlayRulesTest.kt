package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Watchtime
import io.github.grapedjuice.ytmrs.innertube.WatchtimeTracker
import io.github.grapedjuice.ytmrs.jam.GuestPlays
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which plays are reported to the account, and how a reported one is paced. */
class PlayRulesTest {
    @Test
    fun aSongFromItsBeginningIsANewPlay() {
        assertTrue(PlayRules.newPlay(0.0, joinedJam = false))
        assertTrue(PlayRules.newPlay(3.0, joinedJam = false))
    }

    @Test
    fun aSongPickedUpPartWayIsNot() {
        // A queue put back and played on, a resume on open, a link's start time.
        assertFalse(PlayRules.newPlay(3.1, joinedJam = false))
        assertFalse(PlayRules.newPlay(50.0, joinedJam = false))
    }

    @Test
    fun aGuestJoiningTheHostsSongPartWayIsAPlay() {
        val plays = GuestPlays()
        plays.joins("a")
        assertTrue(PlayRules.newPlay(90.0, plays.began("a")))
    }

    @Test
    fun catchingUpOnTheSameSongIsNotAnotherPlay() {
        val plays = GuestPlays()
        plays.joins("a")
        assertTrue(plays.began("a"))
        // A seek to the host, a pause and play, the song opened again: still that play.
        plays.joins("a")
        assertFalse(PlayRules.newPlay(120.0, plays.began("a")))
        // The host's next song is a new one, and going back to the first is too.
        plays.joins("b")
        assertTrue(plays.began("b"))
        plays.joins("a")
        assertTrue(plays.began("a"))
    }

    @Test
    fun aSongThatStartedByItselfIsNotJoinedLater() {
        val plays = GuestPlays()
        // The guest's player went on to the next song at its start, before the host said so.
        assertFalse(plays.began("b"))
        plays.joins("b")
        assertFalse(plays.began("b"))
    }

    @Test
    fun onlyTheSongJoinedCounts() {
        val plays = GuestPlays()
        plays.joins("a")
        assertFalse(plays.began("x"))
        assertFalse(plays.began("a"))
        plays.joins("c")
        plays.reset()
        assertFalse(plays.began("c"))
    }

    @Test
    fun aPlayingSongIsLookedAtEverySecond() {
        assertEquals(1000L, PlayRules.nextLookMs(playing = true, pending = false, elapsedSec = 4, dueSec = 10))
        assertEquals(1000L, PlayRules.nextLookMs(playing = true, pending = true, elapsedSec = 4, dueSec = 10))
    }

    @Test
    fun aPausedSongWaitsForPlaybackToChange() {
        assertNull(PlayRules.nextLookMs(playing = false, pending = false, elapsedSec = 4, dueSec = 10))
        // What was heard before the pause still goes out when its report is due.
        assertEquals(6000L, PlayRules.nextLookMs(playing = false, pending = true, elapsedSec = 4, dueSec = 10))
        assertEquals(1000L, PlayRules.nextLookMs(playing = false, pending = true, elapsedSec = 12, dueSec = 10))
    }

    @Test
    fun aLongPauseDoesNotBringABurstOfReports() {
        val w = Watchtime("https://example.invalid/w", "cpn", flushAt = listOf(10, 20, 30), flushEvery = 40)
        val t = WatchtimeTracker(w, 0.0)
        for (s in 1..5) assertNull(t.tick(s.toLong(), s.toDouble(), gone = false).send)
        // Paused at 5 s: the stretch heard goes out when it is due, then nothing is pending.
        assertTrue(t.pending)
        assertEquals(10L, t.dueSec)
        val sent = t.tick(10, 5.0, gone = false).send!!
        assertEquals(0.0, sent.from)
        assertEquals(5.0, sent.to)
        assertFalse(t.pending)
        // Ten minutes later it plays on: the reports due meanwhile had nothing to say.
        t.idled(610)
        assertTrue(t.dueSec > 610)
        assertNull(t.tick(610, 5.0, gone = false).send)
        assertNull(t.tick(611, 6.0, gone = false).send)
        // The next one is on the schedule again, with what was heard since.
        val due = t.dueSec
        for (s in 612 until due) assertNull(t.tick(s, 6.0 + (s - 611), gone = false).send)
        val next = t.tick(due, 6.0 + (due - 611), gone = false).send!!
        assertEquals(5.0, next.from)
        assertEquals(6.0 + (due - 611), next.to)
    }
}
