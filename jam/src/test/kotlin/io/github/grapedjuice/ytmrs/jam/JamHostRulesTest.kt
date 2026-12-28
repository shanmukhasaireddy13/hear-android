package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the desktop host does with the queue and its state, which the phone as host does the same. */
class JamHostRulesTest {
    private val guest = QueueEntry.new("m1", "Sam")
    private val host = QueueEntry.new("h", null)

    @Test
    fun aGuestsSongGoesAfterEveryJamSongTheHostsOwnToo() {
        // After the current song: a guest's, the host's own add, another guest's, then the list.
        assertEquals(3, HostSender.guestAddAfter(listOf(guest, host, QueueEntry.new("m2", "Kim"), null, guest)))
        // Nothing queued: right after the current song.
        assertEquals(0, HostSender.guestAddAfter(listOf(null, null)))
        // Only jam songs, or nothing at all.
        assertEquals(2, HostSender.guestAddAfter(listOf(host, guest)))
        assertEquals(0, HostSender.guestAddAfter(emptyList()))
    }

    @Test
    fun theCheckIsQuickWhileTheSongPlaysOrStartsAndSlowWhenPaused() {
        // Playing, or loading with play wanted: four times a second, as before.
        assertEquals(JamRules.CHECK_MS, JamRules.checkEveryMs(joined = true, playWanted = true, opening = false))
        // A guest's song opened for the room that has not started yet.
        assertEquals(JamRules.CHECK_MS, JamRules.checkEveryMs(joined = true, playWanted = false, opening = true))
        // Paused: nothing changes by itself, so only as often as a playing host's position goes out.
        assertEquals(JamRules.TICK_EVERY_MS, JamRules.checkEveryMs(joined = true, playWanted = false, opening = false))
        // Joining, or joining again after a drop: nothing to send or follow until the room answers.
        assertEquals(JamRules.TICK_EVERY_MS, JamRules.checkEveryMs(joined = false, playWanted = true, opening = true))
        assertEquals(250L, JamRules.CHECK_MS)
        assertEquals(15_000L, JamRules.TICK_EVERY_MS)
    }

    private val new = Track(id = "dQw4w9WgXcQ", title = "new")

    /** [n] songs guest "g" has waiting. */
    private fun waiting(n: Int) = List(n) { QueueEntry.new("g", "Guest") }

    private fun takes(adding: Boolean, playNow: Boolean, cmd: Cmd, waiting: Int = 0, cap: Int? = 5, from: String = "g") =
        HostSender.takes("host", adding, playNow, cap, from, cmd, waiting(waiting))

    @Test
    fun theHostPlaysAGuestsSongRightAwayOnlyWhileItLetsThem() {
        assertEquals(true, takes(true, true, Cmd.Next(new, now = true)))
        // Off: it waits next in line instead.
        assertEquals(false, takes(true, false, Cmd.Next(new, now = true)))
        // Play next stays Play next.
        assertEquals(false, takes(true, true, Cmd.Next(new)))
        // No adding: nothing a guest sends goes in, now or not.
        for (now in listOf(true, false)) {
            assertEquals(null, takes(false, true, Cmd.Next(new, now)))
            assertEquals(null, takes(false, false, Cmd.Next(new, now)))
        }
        assertEquals(null, takes(false, true, Cmd.Add(new)))
        // The host's own songs always go in.
        assertEquals(false, takes(false, false, Cmd.Next(new), waiting = 9, from = "host"))
    }

    @Test
    fun theCapHoldsWaitingSongsNotOnesPlayedRightAway() {
        assertEquals(true, takes(true, true, Cmd.Next(new, now = true), waiting = 5))
        assertEquals(null, takes(true, true, Cmd.Next(new), waiting = 5))
        assertEquals(null, takes(true, true, Cmd.Add(new), waiting = 5))
        // Not allowed: it would wait, so the cap holds it.
        assertEquals(null, takes(true, false, Cmd.Next(new, now = true), waiting = 5))
        assertEquals(false, takes(true, false, Cmd.Next(new, now = true), waiting = 4))
        // Another number, and no limit.
        assertEquals(false, takes(true, false, Cmd.Add(new), waiting = 5, cap = 10))
        assertEquals(null, takes(true, false, Cmd.Add(new), waiting = 10, cap = 10))
        assertEquals(false, takes(true, false, Cmd.Add(new), waiting = 500, cap = null))
    }

    @Test
    fun whatAGuestsPlayAsksFor() {
        // Right away while the host lets it, from a card or a list; the song playing toggles.
        for (card in listOf(true, false)) {
            assertEquals(Cmd.Next(new, now = true), JamRules.playCmd(true, "other", new, card))
            assertEquals(Cmd.Next(new, now = true), JamRules.playCmd(true, null, new, card))
            assertEquals(Cmd.Toggle, JamRules.playCmd(true, new.id, new, card))
            assertEquals(Cmd.Add(new), JamRules.playCmd(false, "other", new, card))
        }
        // Otherwise a card only ever adds, and a list's row still toggles.
        assertEquals(Cmd.Add(new), JamRules.playCmd(false, new.id, new, card = true))
        assertEquals(Cmd.Toggle, JamRules.playCmd(false, new.id, new, card = false))
    }

    @Test
    fun songsPeopleQueuedComeBackAfterANewList() {
        val upcoming = listOf(guest, null, host, null, guest)
        assertEquals(listOf(0, 2, 4), HostSender.queuedToCome(upcoming))
        assertEquals(emptyList(), HostSender.queuedToCome(listOf(null, null)))
        assertEquals(emptyList(), HostSender.queuedToCome(emptyList()))
    }

    @Test
    fun aStateGoesOutWhileBufferingButTicksWait() {
        val h = HostSender()
        val loading = Tick("dQw4w9WgXcQ", 0, true)
        // The first state is sent although the song is still loading.
        assertEquals(HostSend.State, h.decide(7, loading, 0, buffering = true))
        // A tick (here a seek) waits for the song to play, and comes once it does.
        val jumped = loading.copy(pos = 40_000)
        assertEquals(HostSend.Nothing, h.decide(7, jumped, 100, buffering = true))
        assertIs<HostSend.Tick>(h.decide(7, jumped, 200, buffering = false))
        // A change of what guests see is still sent at once while loading.
        assertEquals(HostSend.State, h.decide(8, jumped, 300, buffering = true))
    }

    @Test
    fun guestsAreOnlySentWhatTheyCanPlay() {
        // All playable: the whole window, the current one where it was.
        val all = HostSender.guestWindow(listOf(true, true, true), 1)
        assertEquals(GuestWindow(listOf(0, 1, 2), 1, true), all)
        // A private upload before and after the current song is left out.
        assertEquals(GuestWindow(listOf(1, 3), 0, true), HostSender.guestWindow(listOf(false, true, false, true), 1))
        // The current song is the upload: the next playable one shows, paused.
        val w = HostSender.guestWindow(listOf(true, false, true, true), 1)
        assertEquals(GuestWindow(listOf(2, 3), 0, false), w)
        assertFalse(w.playing)
        // Nothing playable left.
        assertTrue(HostSender.guestWindow(listOf(false, false), 0).keep.isEmpty())
        assertTrue(HostSender.guestWindow(emptyList(), 0).keep.isEmpty())
    }
}
