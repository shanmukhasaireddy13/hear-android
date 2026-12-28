package io.github.grapedjuice.ytmrs.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SoundChainTest {
    private val rates = listOf(44_100, 48_000, 96_000)

    private fun buffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder())

    private fun bytes(samples: FloatArray, float: Boolean): ByteArray {
        val b = buffer(samples.size * (if (float) 4 else 2))
        for (s in samples) Pcm.put(b, s, float)
        return b.array()
    }

    private fun samples(bytes: ByteArray, float: Boolean): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
        return FloatArray(bytes.size / (if (float) 4 else 2)) { Pcm.get(b, float) }
    }

    /** [input] through the chain in pieces of [block] bytes, to its end. */
    private fun SoundChain.play(input: ByteArray, block: Int, each: (Int) -> Unit = {}): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun take(room: Int, write: (ByteBuffer) -> Unit) {
            val o = buffer(room)
            write(o)
            out.write(o.array(), 0, o.position())
        }
        var at = 0
        var k = 0
        while (at < input.size) {
            each(k++)
            val n = minOf(block, input.size - at)
            val b = ByteBuffer.wrap(input, at, n).order(ByteOrder.nativeOrder())
            take(room(n)) { process(b, it) }
            assertFalse(b.hasRemaining())
            at += n
        }
        take(room(0)) { drain(it) }
        return out.toByteArray()
    }

    private fun SoundParams.everything() = apply {
        eq.set(true, EqMath.Preset.BassBoost.gains, false)
        reverb.set(60, RoomSize.Hall)
        stereo.set(Crossfeed.Medium, false, 30)
    }

    private fun tone(frames: Int, channels: Int, rate: Int, hz: Double, amp: Float) =
        FloatArray(frames * channels) { (amp * sin(2.0 * PI * hz * (it / channels) / rate)).toFloat() }

    @Test
    fun withEverythingOffTheMusicComesOutBitForBit() {
        val bits = Random(7).nextBytes(48_000)
        for (rate in rates) for (channels in 1..2) for (float in listOf(false, true)) {
            // Random bits are not all numbers as floats: samples then.
            val input = if (float) bytes(FloatArray(12_000) { Random(it).nextFloat() * 3 - 1.5f }, true) else bits
            for (block in listOf(16, 160, 4096, input.size)) {
                val chain = SoundChain(SoundParams(), rate, channels, float)
                assertTrue(chain.idle)
                assertContentEquals(input, chain.play(input, block), "$rate Hz, $channels channels, float $float, blocks of $block")
            }
        }
    }

    @Test
    fun asManyFramesComeOutAsWentInWithEverythingOn() {
        for (rate in rates) for (channels in 1..2) for (float in listOf(false, true)) {
            val input = bytes(tone(5_000, channels, rate, 300.0, 0.4f), float)
            val out = SoundChain(SoundParams().everything(), rate, channels, float).play(input, 1_920)
            assertEquals(input.size, out.size)
        }
    }

    @Test
    fun silenceInSilenceOut() {
        for (rate in rates) for (channels in 1..2) for (float in listOf(false, true)) {
            val out = SoundChain(SoundParams().everything(), rate, channels, float).play(ByteArray(rate * channels * 2), 3_840)
            assertTrue(samples(out, float).all { abs(it) < 1e-6f })
        }
    }

    @Test
    fun nothingGoesPastTheCeilingOrIsNotANumber() {
        for (rate in rates) for (channels in 1..2) for (float in listOf(false, true)) {
            val rnd = Random(3)
            val noise = FloatArray(rate * channels) { if (it / 3000 % 2 == 0) rnd.nextFloat() * 2 - 1 else 0f }
            if (float) noise[100] = Float.NaN
            val out = samples(SoundChain(SoundParams().everything(), rate, channels, float).play(bytes(noise, float), 4_096), float)
            assertTrue(out.all { it.isFinite() })
            val top = out.maxOf { abs(it) }
            assertTrue(top <= Limiter.CEILING * 1.01f && top > 0.5f, "$rate Hz, $channels channels, float $float: $top")
        }
    }

    /** Every setting changed over and over under a low tone: nothing ever jumps. */
    @Test
    fun aSettingChangedWhilePlayingMakesNoClick() {
        val rate = 48_000
        val params = SoundParams()
        val chain = SoundChain(params, rate, 2, true)
        val input = bytes(tone(rate * 6, 2, rate, 100.0, 0.25f), true)
        val block = 480 * 8
        val out = samples(
            chain.play(input, block) { k ->
                when (k) {
                    50 -> params.stereo.set(Crossfeed.Strong, false, 0)
                    100 -> params.stereo.set(Crossfeed.Light, false, 60)
                    150 -> params.reverb.set(80, RoomSize.Hall)
                    200 -> params.stereo.set(Crossfeed.Off, true, -100)
                    250 -> params.eq.set(true, EqMath.Preset.BassBoost.gains, true)
                    300 -> params.reverb.set(40, RoomSize.BigHall)
                    350 -> params.eq.set(false, EqMath.Preset.BassBoost.gains, true)
                    400 -> params.reverb.set(0, RoomSize.Room)
                    450 -> params.stereo.set(Crossfeed.Off, false, 0)
                }
            },
            true,
        )
        var jump = 0f
        for (i in 2 until out.size) jump = max(jump, abs(out[i] - out[i - 2]))
        // The tone itself moves 0.0033 a sample, and up to twice that boosted.
        assertTrue(jump < 0.012f, "a jump of $jump")
        // And back to the very samples that went in.
        assertTrue(chain.idle)
        assertContentEquals(input.copyOfRange(input.size - block, input.size), bytes(out, true).copyOfRange(input.size - block, input.size))
    }

    @Test
    fun twoPlayersShareTheSettingsAndNothingElse() {
        val params = SoundParams()
        val a = SoundChain(params, 48_000, 2, true)
        val b = SoundChain(params, 44_100, 2, true)
        params.stereo.set(Crossfeed.Off, true, 0)
        assertFalse(a.idle || b.idle)
        val left = FloatArray(4_000) { if (it % 2 == 0) 0.5f else 0f }
        a.play(bytes(left, true), 4_000)
        // What one plays never comes out of the other.
        assertTrue(samples(b.play(ByteArray(16_000), 4_000), true).all { it == 0f })
    }

    @Test
    fun afterAJumpNothingOfTheOldPlaceIsHeard() {
        val chain = SoundChain(SoundParams(), 48_000, 2, false)
        chain.process(ByteBuffer.wrap(bytes(FloatArray(2_000) { 0.5f }, false)).order(ByteOrder.nativeOrder()), buffer(chain.room(4_000)))
        chain.jump()
        val next = bytes(FloatArray(2_000) { -0.25f }, false)
        assertContentEquals(next, chain.play(next, 800))
    }

    @Test
    fun aLoudEqualizerIsHeldRatherThanCutOff() {
        val rate = 48_000
        val params = SoundParams().apply { eq.set(true, FloatArray(EqMath.COUNT).also { it[5] = 12f }, false) }
        val out = samples(SoundChain(params, rate, 1, false).play(bytes(tone(rate, 1, rate, 1000.0, 0.9f), false), 4_096), false)
        val late = out.drop(rate / 2)
        assertTrue(late.maxOf { abs(it) } in 0.85f..0.9f)
        // Still a sine, not a square: hardly any of it is at the top.
        assertTrue(late.count { abs(it) > 0.88f } < late.size / 5)
    }

    @Test
    fun aQuietSongIsTurnedUpAndItsPeaksHeld() {
        val rate = 48_000
        for (float in listOf(false, true)) {
            val chain = SoundChain(SoundParams(), rate, 2, float)
            chain.turnUp(2f, now = true)
            // Quiet, with loud stretches in between.
            val song = tone(rate, 2, rate, 440.0, 0.2f)
            for (i in song.indices) if (i / 9_600 % 4 == 3) song[i] *= 4.5f
            val out = samples(chain.play(bytes(song, float), 4_096), float)
            assertTrue(out.maxOf { abs(it) } <= Limiter.CEILING * 1.01f)
            // The quiet part before the first loud one: twice as loud, to the sample.
            for (i in 2_000 until 20_000) assertTrue(abs(out[i] - 2f * song[i]) < 1e-4f, "$i: ${out[i]} for ${song[i]}")
        }
    }

    @Test
    fun aNewLevelGlidesAndNormalIsUntouchedAgain() {
        val rate = 48_000
        val chain = SoundChain(SoundParams(), rate, 1, true)
        val input = bytes(tone(rate * 3, 1, rate, 50.0, 0.4f), true)
        val block = 1_920
        val out = samples(
            chain.play(input, block) { k ->
                if (k == 50) chain.turnUp(1.9f, now = false)
                if (k == 100) chain.turnUp(1f, now = false)
            },
            true,
        )
        for (i in 1 until out.size) assertTrue(abs(out[i] - out[i - 1]) < 0.008f, "a jump at $i")
        assertTrue(chain.idle)
        assertContentEquals(input.copyOfRange(input.size - block, input.size), bytes(out, true).copyOfRange(input.size - block, input.size))
    }
}
