package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.ServerQueue
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QueueAdoptTest {
    private fun track(id: String, explicit: Boolean = false) = Track(id = id, title = id, explicit = explicit)
    private fun queue(watchedAt: Long, index: Int = 1, explicit: Boolean = false) =
        ServerQueue(listOf(track("a"), track("b", explicit), track("c")), index, watchedAt)

    @Test
    fun itIsAskedAtStartThenOnlyOnRefocusAfterAMinute() {
        assertTrue(QueueAdopt.due(null, refocused = false, now = 5.0))
        assertTrue(QueueAdopt.due(null, refocused = true, now = 5.0))
        // Asked 30 s ago: not yet.
        assertFalse(QueueAdopt.due(100.0, refocused = true, now = 130.0))
        // Exactly a minute is not "more than".
        assertFalse(QueueAdopt.due(100.0, refocused = true, now = 160.0))
        assertTrue(QueueAdopt.due(100.0, refocused = true, now = 160.5))
        // Never without a refocus once asked.
        assertFalse(QueueAdopt.due(100.0, refocused = false, now = 10_000.0))
    }

    @Test
    fun itIsAskedOnlyWhenEnabledSignedInAndIdle() {
        assertTrue(QueueAdopt.wantsCheck(enabled = true, signedIn = true, idle = true, due = true))
        assertFalse(QueueAdopt.wantsCheck(enabled = false, signedIn = true, idle = true, due = true))
        assertFalse(QueueAdopt.wantsCheck(enabled = true, signedIn = false, idle = true, due = true))
        // Playing, loading or in a jam: not idle.
        assertFalse(QueueAdopt.wantsCheck(enabled = true, signedIn = true, idle = false, due = true))
        assertFalse(QueueAdopt.wantsCheck(enabled = true, signedIn = true, idle = true, due = false))
    }

    @Test
    fun aQueuePlayedElsewhereMoreThanAMinuteAfterTheLastPlayHereIsTakenIn() {
        assertTrue(QueueAdopt.adopts(queue(1000), enabled = true, idle = true, hideExplicit = false, listenedAt = 900, currentId = "a"))
        // The same minute: this app's own play reaches that queue too.
        assertFalse(QueueAdopt.adopts(queue(960), enabled = true, idle = true, hideExplicit = false, listenedAt = 900, currentId = "a"))
        assertFalse(QueueAdopt.adopts(queue(900), enabled = true, idle = true, hideExplicit = false, listenedAt = 900, currentId = "a"))
        // Nothing was ever played here.
        assertTrue(QueueAdopt.adopts(queue(1000), enabled = true, idle = true, hideExplicit = false, listenedAt = 0, currentId = null))
    }

    @Test
    fun itIsNotTakenInWhenOffBusyAlreadyQueuedOrHiddenAsExplicit() {
        val q = queue(1000)
        assertFalse(QueueAdopt.adopts(q, enabled = false, idle = true, hideExplicit = false, listenedAt = 0, currentId = null))
        assertFalse(QueueAdopt.adopts(q, enabled = true, idle = false, hideExplicit = false, listenedAt = 0, currentId = null))
        // Its song is the one queued here already.
        assertFalse(QueueAdopt.adopts(q, enabled = true, idle = true, hideExplicit = false, listenedAt = 0, currentId = "b"))
        assertFalse(QueueAdopt.adopts(queue(1000, explicit = true), enabled = true, idle = true, hideExplicit = true, listenedAt = 0, currentId = null))
        assertTrue(QueueAdopt.adopts(queue(1000, explicit = true), enabled = true, idle = true, hideExplicit = false, listenedAt = 0, currentId = null))
        // A selected index outside the list.
        assertFalse(QueueAdopt.adopts(queue(1000, index = 9), enabled = true, idle = true, hideExplicit = false, listenedAt = 0, currentId = null))
    }

    @Test
    fun theSleepTimerIsOffWhileAJamIsActive() {
        var now = 0L
        val timer = SleepTimer({ now }) { _, _ -> {} }
        timer.set(30)
        timer.followJam(false)
        assertTrue(timer.state.value is Sleep.After)
        timer.followJam(true)
        assertEquals(Sleep.Off, timer.state.value)
        timer.endOfSong()
        timer.followJam(true)
        assertEquals(Sleep.Off, timer.state.value)
    }

    @Test
    fun theFadeIsAStraightLineFromWhereItWasAndEndsAtItsTarget() {
        assertEquals(1f, PauseFader.factorAt(1f, 0f, 0, 200))
        assertEquals(0.5f, PauseFader.factorAt(1f, 0f, 100, 200), 0.001f)
        assertEquals(0f, PauseFader.factorAt(1f, 0f, 200, 200))
        assertEquals(0f, PauseFader.factorAt(1f, 0f, 5000, 200))
        // Turned back up from half way: it goes on from there, not from silence.
        assertEquals(0.5f, PauseFader.factorAt(0.5f, 1f, 0, 200))
        assertEquals(1f, PauseFader.factorAt(0.5f, 1f, 200, 200))
    }
}
