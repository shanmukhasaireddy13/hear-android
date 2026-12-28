package io.github.grapedjuice.ytmrs.ui.np

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongSwapTest {
    @Test
    fun theShownSongIsNotHeld() {
        val s = SongSwap("a")
        assertFalse(s.held("a"))
    }

    @Test
    fun aNewSongIsHeldUntilItIsShown() {
        val s = SongSwap("a")
        s.heldPositionMs = 61_000
        s.heldDurationMs = 200_000
        assertTrue(s.held("b"))
        // The old song's place and length stay until the swap.
        assertEquals(61_000, s.heldPositionMs)
        assertEquals(200_000, s.heldDurationMs)
        s.shownId = "b"
        assertFalse(s.held("b"))
    }

    @Test
    fun goingBackToTheShownSongEndsTheHold() {
        val s = SongSwap("a")
        assertTrue(s.held("b"))
        assertFalse(s.held("a"))
    }

    @Test
    fun nothingPlayingCountsAsASong() {
        val s = SongSwap(null)
        assertFalse(s.held(null))
        assertTrue(s.held("a"))
    }

    @Test
    fun theStepIsTheTitles() {
        assertEquals(200, SongSwap.STEP_MS)
    }
}
