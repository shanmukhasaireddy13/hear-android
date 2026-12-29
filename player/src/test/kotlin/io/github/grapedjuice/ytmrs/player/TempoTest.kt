package io.github.grapedjuice.ytmrs.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TempoTest {
    @Test
    fun normalWhileOffOrInAJam() {
        assertEquals(Tempo.Params(1f, 1f), Tempo.params(on = false, inJam = false, speed = 1.5f, keepPitch = true, transpose = 3))
        assertEquals(Tempo.Params(1f, 1f), Tempo.params(on = true, inJam = true, speed = 1.5f, keepPitch = false, transpose = -4))
        assertEquals(Tempo.Params(1f, 1f), Tempo.params(on = true, inJam = false, speed = 1f, keepPitch = true, transpose = 0))
    }

    @Test
    fun silenceIsNotSkippedInAJam() {
        assertTrue(Tempo.skipSilence(on = true, inJam = false))
        assertFalse(Tempo.skipSilence(on = true, inJam = true))
        assertFalse(Tempo.skipSilence(on = false, inJam = false))
    }

    @Test
    fun keepingThePitchChangesOnlyTheSpeed() {
        assertEquals(Tempo.Params(1.25f, 1f), Tempo.params(true, false, 1.25f, keepPitch = true, transpose = 0))
        // Off, the pitch goes with the speed, like a record.
        assertEquals(Tempo.Params(1.25f, 1.25f), Tempo.params(true, false, 1.25f, keepPitch = false, transpose = 0))
        assertEquals(Tempo.Params(0.5f, 0.5f), Tempo.params(true, false, 0.5f, keepPitch = false, transpose = 0))
    }

    @Test
    fun transposeIsSemitones() {
        assertEquals(1f, Tempo.pitchRatio(0))
        assertEquals(2f, Tempo.pitchRatio(12))
        assertEquals(0.5f, Tempo.pitchRatio(-12))
        assertEquals(2f, Tempo.pitchRatio(40))
        assertTrue(abs(Tempo.pitchRatio(7) - 1.4983f) < 0.001f)
        assertEquals(Tempo.Params(1f, 2f), Tempo.params(true, false, 1f, keepPitch = true, transpose = 12))
    }

    @Test
    fun fastWithThePitchKeptTheTransposeOnlyGoesSoLow() {
        assertEquals(0, Tempo.lowestSemitones(2f, true))
        assertEquals(-5, Tempo.lowestSemitones(1.5f, true))
        assertEquals(-12, Tempo.lowestSemitones(1f, true))
        assertEquals(-12, Tempo.lowestSemitones(0.5f, true))
        assertEquals(-12, Tempo.lowestSemitones(2f, false))
        // What is heard is held there too.
        assertEquals(Tempo.Params(2f, 1f), Tempo.params(true, false, 2f, keepPitch = true, transpose = -7))
    }

    @Test
    fun theSpeedStaysInRangeOnItsSteps() {
        assertEquals(0.5f, Tempo.speed(0.1f))
        assertEquals(2f, Tempo.speed(9f))
        assertEquals(1f, Tempo.snap(1.02f))
        assertEquals(1.25f, Tempo.snap(1.26f))
        var v = Tempo.MIN_SPEED
        var steps = 0
        while (v < Tempo.MAX_SPEED) {
            v = Tempo.snap(v + Tempo.STEP)
            steps++
        }
        assertEquals(30, steps)
        assertEquals(2f, v)
    }

    @Test
    fun shownAsTheDesktopShowsThem() {
        assertEquals("1×", Tempo.times(1f))
        assertEquals("1.5×", Tempo.times(1.5f))
        assertEquals("1.25×", Tempo.times(1.25f))
        assertEquals("0.55×", Tempo.times(0.55f))
        assertEquals("1.05×", Tempo.times(1.05f))
        assertEquals("2×", Tempo.times(2f))
        assertEquals("0", Tempo.semitones(0))
        assertEquals("+2", Tempo.semitones(2))
        assertEquals("−3", Tempo.semitones(-3))
        assertFalse(Tempo.changed(1f, 0))
        assertTrue(Tempo.changed(1.05f, 0))
        assertTrue(Tempo.changed(1f, -1))
    }
}
