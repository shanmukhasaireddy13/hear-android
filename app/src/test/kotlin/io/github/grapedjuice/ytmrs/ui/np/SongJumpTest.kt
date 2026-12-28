package io.github.grapedjuice.ytmrs.ui.np

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongJumpTest {
    private val song = 200_000L

    @Test
    fun goesTenSecondsAheadAndBack() {
        assertEquals(40_000L, jumpFrom(30_000, 1, song))
        assertEquals(20_000L, jumpFrom(30_000, -1, song))
    }

    @Test
    fun stopsAtTheStart() {
        assertEquals(0L, jumpFrom(4_000, -1, song))
        assertNull(jumpFrom(0, -1, song))
    }

    @Test
    fun stopsJustBeforeTheEndSoTheSongIsNotSkipped() {
        assertEquals(199_000L, jumpFrom(195_000, 1, song))
        assertNull(jumpFrom(199_000, 1, song))
        assertNull(jumpFrom(199_800, 1, song))
        // Back from there is still ten seconds.
        assertEquals(189_800L, jumpFrom(199_800, -1, song))
    }

    @Test
    fun nowhereToGoInASongWithoutALength() {
        assertNull(jumpFrom(30_000, 1, 0))
        assertNull(jumpFrom(30_000, -1, 0))
        assertNull(jumpFrom(0, 1, 800))
    }
}
