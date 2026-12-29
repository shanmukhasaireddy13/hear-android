package io.github.grapedjuice.ytmrs.player

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Playback speed and pitch, with the desktop app's rules (`audio/tempo.rs`): the speed from
 * [MIN_SPEED] to [MAX_SPEED] in steps of [STEP], the pitch kept or going with it like a record,
 * and a transpose in semitones. Pure, so the rules are tested.
 */
object Tempo {
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.0f
    const val STEP = 0.05f

    /** Transpose, in semitones either way: an octave. */
    const val MAX_SEMITONES = 12

    /** Rounded, so a slider's steps land on exactly 1×. */
    fun speed(v: Float): Float = (v.coerceIn(MIN_SPEED, MAX_SPEED) * 1000f).roundToInt() / 1000f

    /** [v] moved to the nearest step of the speed slider. */
    fun snap(v: Float): Float = speed((v / STEP).roundToInt() * STEP)

    /** How much higher (above 1) or lower [semitones] make the song: exactly 1 at 0. */
    fun pitchRatio(semitones: Int): Float = 2.0.pow(semitones.coerceIn(-MAX_SEMITONES, MAX_SEMITONES) / 12.0).toFloat()

    /**
     * The lowest transpose that is heard as asked at [speed]: fast with the pitch kept, the
     * stretch cannot go further, so none at 2× and five down at 1.5×.
     */
    fun lowestSemitones(speed: Float, keepPitch: Boolean): Int {
        if (!keepPitch) return -MAX_SEMITONES
        val lowest = ceil(12.0 * log2((speed / MAX_SPEED).toDouble()) - 0.05).toInt()
        return lowest.coerceIn(-MAX_SEMITONES, 0)
    }

    /** What the player is set to: the tempo, and the pitch as a ratio. */
    data class Params(val speed: Float, val pitch: Float)

    /**
     * The player's speed and pitch for the settings. Normal (1×, the song's own pitch) while
     * the feature is off ([on]) or in a jam, where everyone hears the same song at the same
     * moment. With the pitch kept, only the transpose moves it; without, it goes with the speed.
     */
    fun params(on: Boolean, inJam: Boolean, speed: Float, keepPitch: Boolean, transpose: Int): Params {
        if (!on || inJam) return Params(1f, 1f)
        val s = speed(speed)
        val t = transpose.coerceIn(lowestSemitones(s, keepPitch), MAX_SEMITONES)
        val pitch = (if (keepPitch) 1f else s) * pitchRatio(t)
        return Params(s, pitch)
    }

    /** Whether silence is skipped: as set ([on]), but not in a jam, where it would move one phone ahead of the rest. */
    fun skipSilence(on: Boolean, inJam: Boolean): Boolean = on && !inJam

    /** Speed or transpose moved off normal. */
    fun changed(speed: Float, transpose: Int): Boolean = abs(speed - 1f) > 0.001f || transpose != 0

    /** A speed as it is shown: 1×, 1.5×, 1.25×. */
    fun times(v: Float): String {
        val r = (v * 100f).roundToInt()
        val text = when {
            r % 100 == 0 -> (r / 100).toString()
            r % 10 == 0 -> "${r / 100}.${r % 100 / 10}"
            else -> "${r / 100}.${(r % 100).toString().padStart(2, '0')}"
        }
        return "$text×"
    }

    /** A transpose as it is shown: 0, +2, −3. */
    fun semitones(n: Int): String = when {
        n == 0 -> "0"
        n > 0 -> "+$n"
        else -> "−${-n}"
    }
}
