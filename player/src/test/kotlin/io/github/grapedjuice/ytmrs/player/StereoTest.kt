package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StereoTest {
    private val rate = 48_000

    private data class Set(val crossfeed: Crossfeed = Crossfeed.Off, val mono: Boolean = false, val balance: Int = 0)

    private fun params(s: Set) = StereoParams().apply { set(s.crossfeed, s.mono, s.balance) }

    private fun Stereo.run(l: Float, r: Float): FloatArray = floatArrayOf(l, r).also { process(it) }

    /** Each side's peak once settled, for a sine at [hz] that is [l] and [r] loud going in. */
    private fun peaks(st: Stereo, hz: Double, l: Float, r: Float): Pair<Float, Float> {
        var left = 0f
        var right = 0f
        for (k in 0 until rate) {
            val s = sin(2.0 * PI * hz * k / rate).toFloat()
            val y = st.run(s * l, s * r)
            if (k > rate / 2) {
                left = max(left, abs(y[0]))
                right = max(right, abs(y[1]))
            }
        }
        return left to right
    }

    @Test
    fun settingsSurviveTheirNumber() {
        for (c in Crossfeed.entries) {
            assertEquals(c, Crossfeed.fromKey(c.key))
            for (b in listOf(-100, -37, 0, 1, 100)) for (mono in listOf(true, false)) {
                val bits = params(Set(c, mono, b)).bits()
                assertEquals(Set(c, mono, b), Set(StereoParams.crossfeed(bits), StereoParams.mono(bits), StereoParams.balance(bits)))
            }
        }
        assertEquals(0, params(Set()).bits())
    }

    @Test
    fun neutralPassesFramesUnchanged() {
        val st = Stereo(params(Set()), rate)
        assertTrue(st.idle)
        val rnd = Random(1)
        repeat(1000) {
            val l = rnd.nextFloat() * 2 - 1
            val r = rnd.nextFloat() * 2 - 1
            assertContentEquals(floatArrayOf(l, r), st.run(l, r))
        }
    }

    @Test
    fun onlyTheFrontPairOfASurroundStreamIsTouched() {
        val st = Stereo(params(Set(Crossfeed.Strong, balance = 40)), rate)
        val f = floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f)
        st.process(f)
        assertContentEquals(floatArrayOf(0.3f, 0.4f, 0.5f, 0.6f), f.copyOfRange(2, 6))
        // One channel has no sides.
        val one = floatArrayOf(0.7f)
        st.process(one)
        assertEquals(0.7f, one[0])
    }

    @Test
    fun monoSumsBothSidesIntoEach() {
        val st = Stereo(params(Set(mono = true)), rate)
        val rnd = Random(2)
        repeat(1000) {
            val l = rnd.nextFloat() * 2 - 1
            val r = rnd.nextFloat() * 2 - 1
            val mid = (l + r) / 2f
            assertContentEquals(floatArrayOf(mid, mid), st.run(l, r))
        }
        // A voice in the middle stays as loud.
        assertContentEquals(floatArrayOf(0.8f, 0.8f), st.run(0.8f, 0.8f))
        assertContentEquals(floatArrayOf(0.4f, 0.4f), st.run(0.8f, 0f))
    }

    @Test
    fun theBalanceHoldsTheLevelAndItsCenterIsUnity() {
        for (b in -100..100) {
            val st = Stereo(params(Set(balance = b)), rate)
            assertTrue(abs(st.left * st.left + st.right * st.right - 2f) < 1e-5f, "$b")
            assertTrue((b <= 0 || st.right > st.left) && (b >= 0 || st.left > st.right), "$b")
        }
        assertContentEquals(floatArrayOf(0f, 0.5f * sqrt(2f)), Stereo(params(Set(balance = 100)), rate).run(0.5f, 0.5f))
        assertEquals(0f, Stereo(params(Set(balance = -100)), rate).run(0.5f, 0.5f)[1])
    }

    @Test
    fun crossfeedFeedsBassAcrossAndKeepsItLevelInTheMiddle() {
        for (c in listOf(Crossfeed.Light, Crossfeed.Medium, Crossfeed.Strong)) {
            val st = Stereo(params(Set(c)), rate)
            // Bass in the middle: as it was.
            val (ml, mr) = peaks(st, 50.0, 0.5f, 0.5f)
            assertTrue(abs(ml - 0.5f) < 0.01f && abs(mr - 0.5f) < 0.01f, "$c: $ml $mr")
            // Bass on the left only: the right gets it too, that much down.
            val (l, r) = peaks(st, 50.0, 0.5f, 0f)
            val db = 20f * log10(l / r)
            assertTrue(abs(db - c.db.toFloat()) < 0.3f, "$c: $db")
            // Treble on the left hardly crosses.
            val (hl, hr) = peaks(st, 10_000.0, 0.5f, 0f)
            assertTrue(hr < hl * 0.1f, "$c: $hl $hr")
        }
    }

    @Test
    fun changesGlideAndLandExactly() {
        val all = listOf(
            Set(), Set(Crossfeed.Strong), Set(Crossfeed.Light), Set(Crossfeed.Light, mono = true), Set(balance = -100), Set(balance = 100),
        )
        fun tone(k: Int) = sin(2.0 * PI * 200 * k / rate).toFloat() * 0.5f
        for (from in all) for (to in all) {
            val p = params(from)
            val st = Stereo(p, rate)
            for (k in 0 until 4800) st.run(tone(k), tone(k))
            p.set(to.crossfeed, to.mono, to.balance)
            var last = st.run(tone(4800), tone(4800))
            for (k in 4801 until 9600) {
                val y = st.run(tone(k), tone(k))
                // The tone moves at most 0.013 a sample, 0.019 turned up 3 dB.
                assertTrue(abs(y[0] - last[0]) < 0.03f && abs(y[1] - last[1]) < 0.03f, "$from to $to at $k")
                last = y
            }
            assertEquals(to.crossfeed, st.crossfeed)
            assertEquals(if (to.crossfeed != Crossfeed.Off && !to.mono) 1f else 0f, st.mix)
            assertEquals(if (to.mono) 1f else 0f, st.mono)
            assertEquals(to.balance / 100f, st.pan)
            assertEquals(to == Set(), st.idle, "$from to $to")
            if (to == Set()) assertFalse(st.boosts)
        }
    }
}
