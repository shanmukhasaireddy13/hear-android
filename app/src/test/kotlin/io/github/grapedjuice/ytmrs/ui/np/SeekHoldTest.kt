package io.github.grapedjuice.ytmrs.ui.np

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekHoldTest {
    private val hold = SeekHold()

    @Test
    fun showsThePlayersPlaceUntilASeek() {
        assertFalse(hold.on)
        assertEquals(12_000L, hold.shown(12_000))
        assertFalse(hold.waits(12_000, "a", now = 0))
    }

    @Test
    fun staysWhereItWasLetGoUntilThePlayerIsNear() {
        hold.letGo(90_000, "a", now = 100)
        assertEquals(90_000L, hold.shown(12_000))
        assertTrue(hold.waits(12_000, "a", now = 200))
        assertTrue(hold.waits(88_400, "a", now = 300))
        assertFalse(hold.waits(88_600, "a", now = 400))
        // Done: the player's place shows, wherever it goes from here.
        assertEquals(88_600L, hold.shown(88_600))
        assertFalse(hold.waits(12_000, "a", now = 500))
    }

    @Test
    fun aPlayerThatIsThereAlreadyIsNotWaitedFor() {
        hold.letGo(90_000, "a", now = 0)
        assertFalse(hold.waits(90_000, "a", now = 1))
        assertFalse(hold.on)
    }

    @Test
    fun aPlayerThatDoesNotGoThereIsNotWaitedForLong() {
        hold.letGo(90_000, "a", now = 1_000)
        assertTrue(hold.waits(12_000, "a", now = 1_000 + SeekHold.WAIT_MS - 1))
        assertFalse(hold.waits(12_000, "a", now = 1_000 + SeekHold.WAIT_MS))
        assertEquals(12_000L, hold.shown(12_000))
    }

    @Test
    fun anotherSongEndsIt() {
        hold.letGo(90_000, "a", now = 0)
        assertFalse(hold.waits(0, "b", now = 10))
        assertEquals(0L, hold.shown(0))
    }

    @Test
    fun aSecondSeekStartsAgain() {
        hold.letGo(90_000, "a", now = 0)
        hold.letGo(30_000, "a", now = 3_900)
        assertEquals(30_000L, hold.shown(12_000))
        assertTrue(hold.waits(12_000, "a", now = 5_000))
    }

    @Test
    fun theRightTimeIsTheLengthOrWhatIsLeft() {
        assertEquals("3:48", endTime(164_000, 228_000, left = false))
        assertEquals("\u200E-1:04", endTime(164_000, 228_000, left = true))
        // It goes down in step with the elapsed time.
        assertEquals("\u200E-1:04", endTime(164_900, 228_400, left = true))
        assertEquals("\u200E-0:00", endTime(230_000, 228_000, left = true))
        assertEquals("", endTime(5_000, 0, left = true))
        assertEquals("", endTime(5_000, 0, left = false))
    }
}
