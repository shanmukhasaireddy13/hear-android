package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NightTest {
    private val rates = listOf(44_100, 48_000, 96_000)

    private fun tone(frames: Int, rate: Int, hz: Double, amp: Double) = FloatArray(frames) { (amp * sin(2.0 * PI * hz * it / rate)).toFloat() }

    private fun Night.mono(x: Float): Float = floatArrayOf(x).also { process(it) }[0]

    /** How loud a tone comes out once it has settled. */
    private fun settled(rate: Int, hz: Double, amp: Double): Float {
        val night = Night(NightParams().apply { on = true }, rate, 1)
        val out = tone(rate, rate, hz, amp).map { night.mono(it) }
        return out.drop(rate / 2).maxOf { abs(it) }
    }

    @Test
    fun loudPartsComeDownAndQuietOnesStay() {
        for (rate in rates) {
            // At full scale 12 dB down, and a quiet tone as it was.
            assertTrue(abs(settled(rate, 1000.0, 1.0) - 0.25f) < 0.005f, "$rate")
            assertTrue(abs(settled(rate, 1000.0, 0.1) - 0.1f) < 0.002f, "$rate")
            // Louder in is still louder out.
            assertTrue(settled(rate, 1000.0, 0.5) in 0.19f..0.21f, "$rate")
        }
    }

    @Test
    fun theBassIsHalved() {
        for (rate in rates) assertTrue(abs(settled(rate, 40.0, 0.1) - 0.05f) < 0.002f, "$rate")
    }

    @Test
    fun nothingGetsLouderOrBreaks() {
        for (rate in rates) {
            val night = Night(NightParams().apply { on = true }, rate, 2)
            val random = Random(3)
            val frame = FloatArray(2)
            for (i in 0 until rate) {
                frame[0] = if (random.nextBoolean()) 1f else -1f
                frame[1] = random.nextFloat() * 2f - 1f
                night.process(frame)
                for (s in frame) assertTrue(s.isFinite() && abs(s) <= 1.01f, "$s at $i")
            }
        }
    }

    @Test
    fun silenceStaysSilent() {
        val night = Night(NightParams().apply { on = true }, 48_000, 2)
        val frame = FloatArray(2)
        repeat(10_000) {
            night.process(frame)
            assertContentEquals(floatArrayOf(0f, 0f), frame)
        }
    }

    @Test
    fun switchingItMakesNoClickAndLeavesNothingBehind() {
        val rate = 48_000
        val params = NightParams()
        val night = Night(params, rate, 1)
        assertTrue(night.idle)
        val song = tone(rate * 2, rate, 200.0, 0.8)
        val out = FloatArray(song.size) {
            if (it == rate / 2) params.on = true
            if (it == rate * 3 / 2) params.on = false
            if (it == rate) assertFalse(night.idle)
            night.mono(song[it])
        }
        // No step bigger than the tone's own.
        val own = (1 until song.size).maxOf { abs(song[it] - song[it - 1]) }
        for (i in 1 until out.size) assertTrue(abs(out[i] - out[i - 1]) < own * 1.05f, "a jump at $i")
        assertTrue(night.idle)
        assertContentEquals(song.copyOfRange(rate * 2 - 1000, rate * 2), out.copyOfRange(rate * 2 - 1000, rate * 2))
    }
}
