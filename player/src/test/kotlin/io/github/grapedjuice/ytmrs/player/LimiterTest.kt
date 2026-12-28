package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LimiterTest {
    private val rate = 48_000

    /** Frames of [f] on both sides through it, and what comes out of the left. */
    private fun Limiter.run(frames: Int, on: (Int) -> Boolean, f: (Int) -> Float): List<Float> {
        val out = ArrayList<Float>()
        val frame = FloatArray(2)
        for (i in 0 until frames) {
            frame.fill(f(i))
            if (process(frame, on(i))) {
                assertEquals(frame[0], frame[1])
                out += frame[0]
            }
        }
        return out
    }

    private fun sine(i: Int, amp: Float) = amp * sin(i * 2.0 * PI * 440 / rate).toFloat()
    private fun List<Float>.top() = maxOf { abs(it) }

    @Test
    fun belowTheCeilingNothingChanges() {
        for (on in listOf(true, false)) {
            val l = Limiter(rate, 2)
            val out = l.run(4800, { on }) { sine(it, 0.8f) }
            assertEquals(4800 - l.lookahead, out.size)
            for (i in out.indices) assertEquals(sine(i, 0.8f), out[i])
        }
    }

    @Test
    fun whatIsHeldComesOutAtTheEnd() {
        for (frames in listOf(0, 1, 50, 96, 97, 1000)) {
            val l = Limiter(rate, 2)
            val out = l.run(frames, { false }) { sine(it, 0.8f) }.toMutableList()
            val frame = FloatArray(2)
            while (l.drain(frame)) out += frame[0]
            assertEquals(List(frames) { sine(it, 0.8f) }, out)
            // The next song starts as if nothing had happened.
            assertEquals(sine(0, 0.5f), l.run(200, { false }) { sine(it, 0.5f) }.first())
        }
    }

    @Test
    fun aSongTurnedUpTwiceStaysUnderTheCeiling() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val l = Limiter(rate, 2)
            // A full-scale song turned up 6 dB, then a click out of silence: no warning but the lookahead.
            val out = l.run(rate, { true }) { if (it < rate / 2) sine(it, 2f) else if (it == rate * 3 / 4) 2f else 0f }
            assertTrue(out.top() <= Limiter.CEILING * 1.01f, "at $rate: ${out.top()}")
            // Turned down, not cut off: the loud part still comes out near the ceiling.
            assertTrue(out.subList(rate / 3, rate / 2 - 1000).top() > Limiter.CEILING * 0.95f)
        }
    }

    @Test
    fun itLetsGoAfterThePeaksAndGoesIdle() {
        val l = Limiter(rate, 2)
        l.run(4800, { true }) { sine(it, 2f) }
        assertFalse(l.idle)
        val out = l.run(rate * 2, { false }) { sine(it, 0.5f) }
        assertTrue(l.idle)
        assertEquals(1f, l.gain)
        assertEquals(sine(rate, 0.5f), out[rate + l.lookahead])
    }

    @Test
    fun aBoostCoversItsPeaksUntilTheyAreOut() {
        val l = Limiter(rate, 2)
        // Turned up until the click goes in, then not.
        val out = l.run(4800, { it <= 1000 }) { if (it == 1000) 2f else 0f }
        assertTrue(out.top() <= Limiter.CEILING * 1.01f, "${out.top()}")
    }

    @Test
    fun turnedOnMidSongItCoversWhatItAlreadyHolds() {
        val l = Limiter(rate, 2)
        l.run(4800, { false }) { sine(it, 2f) }
        assertTrue(l.idle)
        val out = l.run(4800, { true }) { sine(it + 4800, 2f) }
        // What was already on its way out may still go past; after that, nothing.
        assertTrue(out.drop(l.lookahead).top() <= Limiter.CEILING * 1.01f)
    }
}
