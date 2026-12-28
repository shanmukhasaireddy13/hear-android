package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EqualizerTest {
    private val rate = 48_000

    private fun params(on: Boolean, gains: FloatArray, noClip: Boolean = false) = EqParams().apply { set(on, gains, noClip) }

    private fun band(i: Int, db: Float) = FloatArray(EqMath.COUNT).also { it[i] = db }

    /** How loud a steady sine at [hz] comes out of the equalizer, in dB over how it went in. */
    private fun measure(p: EqParams, hz: Double, rate: Int = this.rate): Double {
        val eq = Eq(p, rate, 1)
        val n = rate * 2
        var sum = 0.0
        var count = 0
        for (i in 0 until n) {
            val y = eq.process((0.1 * sin(2.0 * PI * hz * i / rate)).toFloat(), 0)
            // Past the first second, where the filters have settled.
            if (i >= rate) {
                sum += y.toDouble() * y
                count++
            }
        }
        val rms = sqrt(sum / count)
        return 20.0 * log10(rms / (0.1 / sqrt(2.0)))
    }

    @Test
    fun flatLeavesTheSamplesAlone() {
        val eq = Eq(params(true, FloatArray(EqMath.COUNT)), rate, 2)
        assertFalse(eq.active)
        for (i in 0 until 5000) {
            val s = sin(i * 0.01).toFloat()
            assertEquals(s, eq.process(s, 0))
            assertEquals(-s, eq.process(-s, 1))
        }
    }

    @Test
    fun offLeavesTheSamplesAlone() {
        val eq = Eq(params(false, EqMath.Preset.Rock.gains), rate, 1)
        for (i in 0 until 5000) {
            val s = sin(i * 0.02).toFloat()
            assertEquals(s, eq.process(s, 0))
        }
    }

    @Test
    fun aBandBoostsItsOwnFrequency() {
        for ((i, db) in listOf(2 to 6f, 5 to 12f, 5 to -12f, 7 to -6f, 0 to 4.5f, 9 to 9f)) {
            val got = measure(params(true, band(i, db)), EqMath.BANDS[i].toDouble())
            assertTrue(abs(got - db) < 0.3, "band $i at $db dB measured $got")
        }
    }

    @Test
    fun aBandLeavesFarFrequenciesAlone() {
        val got = measure(params(true, band(9, 12f)), 100.0)
        assertTrue(abs(got) < 0.5, "100 Hz moved by $got dB")
    }

    @Test
    fun theCurveMeetsEverySlider() {
        for (preset in EqMath.Preset.entries) {
            for (r in listOf(44_100.0, 48_000.0)) {
                val coefs = EqMath.designAll(EqMath.fit(preset.gains, r), r)
                for (i in 0 until EqMath.COUNT) {
                    val at = EqMath.curveDb(coefs, EqMath.BANDS[i].toDouble(), r)
                    assertTrue(abs(at - preset.gains[i]) < 0.1, "$preset band $i at $r: $at, wanted ${preset.gains[i]}")
                }
            }
        }
    }

    @Test
    fun allSlidersUpIsFlatAtThatLevelBetweenTheBands() {
        val sliders = FloatArray(EqMath.COUNT) { 6f }
        val coefs = EqMath.designAll(EqMath.fit(sliders, 48_000.0), 48_000.0)
        for (i in 0 until EqMath.COUNT - 1) {
            val mid = sqrt(EqMath.BANDS[i].toDouble() * EqMath.BANDS[i + 1])
            assertTrue(abs(EqMath.curveDb(coefs, mid, 48_000.0) - 6.0) < 1.0)
        }
    }

    @Test
    fun noSampleIsEverBroken() {
        val p = params(true, FloatArray(EqMath.COUNT) { if (it % 2 == 0) 12f else -12f }, noClip = true)
        val eq = Eq(p, 44_100, 2)
        var seed = 12345L
        for (i in 0 until 60_000) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val s = ((seed shr 33).toInt() % 20000) / 20000f
            assertTrue(eq.process(s, 0).isFinite())
            assertTrue(eq.process(-s, 1).isFinite())
            // Settings changing under it, as a drag does.
            if (i % 7000 == 0) p.set(i % 14000 == 0, FloatArray(EqMath.COUNT) { ((i / 7000 + it) % 5 - 2) * 6f }, i % 21000 == 0)
        }
    }

    @Test
    fun aBrokenSampleDoesNotStay() {
        val eq = Eq(params(true, band(5, 6f)), rate, 1)
        assertEquals(0f, eq.process(Float.NaN, 0))
        assertEquals(0f, eq.process(Float.POSITIVE_INFINITY, 0))
        var last = 0f
        for (i in 0 until 2000) last = eq.process(0.25f, 0)
        assertTrue(last.isFinite())
        assertTrue(abs(last - 0.25f) < 0.01f, "steady input came out $last")
    }

    @Test
    fun headroomIsTheCurvesHighestBoost() {
        assertEquals(0f, EqMath.headroomDb(FloatArray(EqMath.COUNT), 48_000.0))
        // Only cuts need no room to speak of.
        assertTrue(EqMath.headroomDb(EqMath.fit(FloatArray(EqMath.COUNT) { -6f }, 48_000.0), 48_000.0) >= -0.2f)
        for (preset in EqMath.Preset.entries) {
            val gains = EqMath.fit(preset.gains, 48_000.0)
            val room = EqMath.headroomDb(gains, 48_000.0)
            val top = preset.gains.max()
            if (top <= 0f) continue
            // At least the highest slider, and not wildly more.
            assertTrue(-room >= top, "$preset: room $room for a top of $top")
            assertTrue(-room < top + 3f, "$preset: room $room for a top of $top")
            // With it, no frequency comes out over full scale.
            val coefs = EqMath.designAll(gains, 48_000.0)
            var f = 10.0
            while (f < 24_000.0) {
                assertTrue(EqMath.curveDb(coefs, f, 48_000.0) + room <= 0.0, "$preset over at $f Hz")
                f *= 1.01
            }
        }
    }

    @Test
    fun preventClippingKeepsAFullScaleToneUnderFullScale() {
        val gains = EqMath.Preset.BassBoost.gains
        // A full-scale tone where the preset boosts most.
        fun peak(noClip: Boolean): Float {
            val eq = Eq(params(true, gains, noClip), rate, 1)
            var top = 0f
            for (i in 0 until rate) {
                val y = eq.process(sin(2.0 * PI * 31.25 * i / rate).toFloat(), 0)
                if (i > rate / 2) top = max(top, abs(y))
            }
            return top
        }
        assertTrue(peak(noClip = false) > 1.5f, "6 dB over full scale without the guard")
        assertTrue(peak(noClip = true) <= 1f, "under full scale with it: ${peak(true)}")
    }

    @Test
    fun switchedOnPreventClippingHoldsFromThenOn() {
        val gains = EqMath.Preset.BassBoost.gains
        val tone = { i: Int -> sin(2.0 * PI * 31.25 * i / rate).toFloat() }
        // The equalizer switched on with the guard on already: never over, the glide included.
        val p = params(false, gains, noClip = true)
        val eq = Eq(p, rate, 1)
        var top = 0f
        for (i in 0 until rate * 2) {
            if (i == rate / 2) p.set(true, gains, true)
            top = max(top, abs(eq.process(tone(i), 0)))
        }
        assertTrue(top <= 1f, "over while it was switched on: $top")
        // The guard switched on while the tone is over full scale: under it once the level is down.
        val q = params(true, gains, noClip = false)
        val late = Eq(q, rate, 1)
        var after = 0f
        for (i in 0 until rate * 2) {
            if (i == rate / 2) q.set(true, gains, true)
            val y = abs(late.process(tone(i), 0))
            if (i > rate) after = max(after, y)
        }
        assertTrue(after <= 1f, "still over half a second later: $after")
    }

    @Test
    fun aChangeGlidesWithoutAJump() {
        val p = params(true, FloatArray(EqMath.COUNT))
        val eq = Eq(p, rate, 1)
        repeat(1000) { eq.process(0.5f, 0) }
        p.set(true, band(0, 12f), false)
        var last = 0.5f
        var jump = 0f
        for (i in 0 until rate) {
            val y = eq.process(0.5f, 0)
            jump = max(jump, abs(y - last))
            last = y
        }
        assertTrue(jump < 0.01f, "a step of $jump")
        assertEquals(eq.steps, eq.step)
        assertTrue(eq.active)
    }

    @Test
    fun turningItOffGoesBackToUntouched() {
        val p = params(true, EqMath.Preset.Electronic.gains, noClip = true)
        val eq = Eq(p, rate, 1)
        repeat(2000) { eq.process(0.3f, 0) }
        p.set(false, EqMath.Preset.Electronic.gains, true)
        repeat(rate * 2) { eq.process(0f, 0) }
        assertFalse(eq.active)
        assertEquals(0.3f, eq.process(0.3f, 0))
    }

    @Test
    fun bandsPastTheRateAreLeftOut() {
        // 16 kHz does not fit under 0.45 × 32 kHz.
        assertEquals(9, EqMath.bandsAt(32_000.0))
        assertEquals(10, EqMath.bandsAt(44_100.0))
        assertEquals(8, EqMath.bandsAt(16_000.0))
        val got = measure(params(true, band(9, 12f)), 1000.0, rate = 32_000)
        assertTrue(abs(got) < 0.01)
        val p = params(true, FloatArray(EqMath.COUNT) { 12f })
        val eq = Eq(p, 8000, 1)
        for (i in 0 until 20_000) assertTrue(eq.process(sin(i * 0.3).toFloat(), 0).isFinite())
    }

    @Test
    fun channelsDoNotHearEachOther() {
        val eq = Eq(params(true, band(4, 9f)), rate, 2)
        for (i in 0 until 5000) {
            eq.process(sin(i * 0.05).toFloat(), 0)
            assertEquals(0f, eq.process(0f, 1))
        }
    }

    @Test
    fun presetsAreFoundByTheirGains() {
        assertEquals(EqMath.Preset.Flat, EqMath.presetOf(FloatArray(EqMath.COUNT)))
        assertEquals(EqMath.Preset.Rock, EqMath.presetOf(EqMath.Preset.Rock.gains.copyOf()))
        assertNull(EqMath.presetOf(band(3, 1.5f)))
        for (p in EqMath.Preset.entries) {
            assertEquals(EqMath.COUNT, p.gains.size)
            assertTrue(p.gains.all { abs(it) <= EqMath.MAX_DB })
        }
    }

    @Test
    fun savedGainsAreReadBack() {
        val g = listOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, -3.5f, 0f)
        assertEquals(g, EqMath.parseGains(g.joinToString(",")))
        assertEquals(12f, EqMath.parseGains("99,0,0,0,0,0,0,0,0,0")!![0])
        assertNull(EqMath.parseGains(null))
        assertNull(EqMath.parseGains("1,2,3"))
        assertNull(EqMath.parseGains("a,0,0,0,0,0,0,0,0,0"))
        assertNull(EqMath.parseGains("NaN,0,0,0,0,0,0,0,0,0"))
        assertEquals(0.5f, EqMath.snap(0.6f))
        assertEquals(-12f, EqMath.snap(-40f))
    }
}
