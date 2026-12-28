package io.github.grapedjuice.ytmrs.player

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Whether Night is on: written by the UI, read by the playback thread. */
class NightParams {
    @Volatile var on = false
}

/**
 * Night: the loud parts are turned down, so they stay close to the quiet ones, and there is less
 * of the bass that goes through walls. What is under [THRESHOLD] is left as loud as it was, and
 * nothing gets louder. Both sides are turned down together, so the song stays where it is.
 *
 * Switching glides over [GLIDE_MS]. Off, it does nothing and keeps nothing.
 */
class Night(private val params: NightParams, rate: Int, private val channels: Int) {
    private val shelf = EqCurves.coefs(EqCurves.Filter(EqCurves.Kind.LowShelf, BASS_HZ, BASS_DB, sqrt(0.5)), rate.coerceAtLeast(1).toDouble())
    private val state = DoubleArray(channels * 2)

    /** The frame with less bass. */
    private val low = FloatArray(channels)
    private val attack = 1f - exp(-1000f / (ATTACK_MS * rate.coerceAtLeast(1)))
    private val release = exp(-1000f / (RELEASE_MS * rate.coerceAtLeast(1)))
    private val step = 1f / (rate * GLIDE_MS / 1000f).coerceAtLeast(1f)

    /** How much of it is in, 0 to 1. */
    private var mix = 0f

    /** The loudest peak of late, forgotten over [RELEASE_MS]. */
    private var loudest = 0f
    private var gain = 1f

    /** Off, and glided out. */
    val idle: Boolean get() = mix == 0f && !params.on

    fun process(frame: FloatArray) {
        val to = if (params.on) 1f else 0f
        if (mix != to) mix = if (mix < to) min(mix + step, to) else max(mix - step, to)
        if (mix == 0f) {
            // Glided out: the next time starts fresh.
            state.fill(0.0)
            loudest = 0f
            gain = 1f
            return
        }
        var peak = 0f
        for (c in 0 until channels) {
            val x = frame[c].toDouble()
            val y = shelf.b0 * x + state[2 * c]
            state[2 * c] = shelf.b1 * x - shelf.a1 * y + state[2 * c + 1]
            state[2 * c + 1] = shelf.b2 * x - shelf.a2 * y
            low[c] = y.toFloat()
            peak = max(peak, abs(low[c]))
        }
        loudest = max(peak, loudest * release)
        val want = if (loudest > THRESHOLD) (loudest / THRESHOLD).pow(SLOPE) else 1f
        // Down over a couple of milliseconds; up again as slowly as the peak is forgotten.
        gain = if (want < gain) gain + (want - gain) * attack else want
        for (c in 0 until channels) frame[c] += (low[c] * gain - frame[c]) * mix
    }

    internal companion object {
        /** -18 dBFS: above it, 3 dB more in is 1 dB more out, so a peak at full scale comes out 12 dB down. */
        const val THRESHOLD = 0.125f
        private const val SLOPE = 1f / 3f - 1f
        private const val BASS_HZ = 150.0
        private const val BASS_DB = -6.0
        private const val ATTACK_MS = 2f
        private const val RELEASE_MS = 200f
        const val GLIDE_MS = 50f
    }
}
