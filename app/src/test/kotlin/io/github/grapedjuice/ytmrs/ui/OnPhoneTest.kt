package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnPhoneTest {
    @Test
    fun aSongThatCantPlayIsDimmed() {
        assertTrue(rowDimmed(lit = false, dimmed = false, playable = false))
        assertTrue(rowDimmed(lit = false, dimmed = true, playable = true))
        assertFalse(rowDimmed(lit = false, dimmed = false, playable = true))
    }

    @Test
    fun theSongThatIsPlayingNeverIs() {
        assertFalse(rowDimmed(lit = true, dimmed = false, playable = false))
        assertFalse(rowDimmed(lit = true, dimmed = true, playable = true))
    }
}
