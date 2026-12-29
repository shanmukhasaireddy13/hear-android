package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlin.math.max

/*
 * The note of a break filling up: a wave that rises over the break, rocking, and is flat by its end.
 */

/** How the note of a break [dur] long stands. */
internal fun noteLook(light: LineLight, dur: Double, out: NoteLook) {
    val e = light.t - light.start
    out.opacity = when {
        light.leaving -> exitLight(light.exitFor)
        light.on -> Curves.EASE.at(e / LyricSeconds.NOTE_IN)
        else -> 0f
    }
    val p = (e / max(dur, 0.001)).coerceIn(0.0, 1.0).toFloat()
    out.travel = mix(TRAVEL_FROM, TRAVEL_TO, p) * NOTE_UNITS
    out.flatten = mix(CRESTS, 0f, Curves.EASE_IN.at(p))
    val phase = (max(e, 0.0) % LyricSeconds.NOTE_WAVE / LyricSeconds.NOTE_WAVE).toFloat()
    out.morph = Curves.EASE_IN_OUT.at(if (phase < 0.5f) phase * 2f else (1f - phase) * 2f)
}

/**
 * The filled part's upper edge, in the note's units: the x and y it starts at, then the control point and the end
 * of each of four quadratic curves, 18 numbers.
 */
internal fun noteWave(look: NoteLook, out: FloatArray) {
    for (i in 0 until WAVE.size / 2) {
        val y = WAVE[2 * i + 1]
        // The curves' ends stay; their control points swing to the other side of them.
        val swung = if (i % 2 == 1) mix(y, 2f * WAVE_MIDDLE - y, look.morph) else y
        out[2 * i] = WAVE[2 * i]
        out[2 * i + 1] = WAVE_BASE - (WAVE_BASE - swung) * look.flatten + look.travel
    }
}

/** How far down the wave is at the start and the end, in heights of the note. */
private const val TRAVEL_FROM = 0.78f
private const val TRAVEL_TO = -0.04f

/** How high the crests are at the start, 1 being the height they are drawn at. */
private const val CRESTS = 1.2f

private const val WAVE_MIDDLE = 3f

/** Where the wave lies when it is flat. */
private const val WAVE_BASE = 4f

private val WAVE = floatArrayOf(-4f, 3f, 1f, 2f, 5f, 3f, 10f, 4f, 14f, 3f, 18f, 2f, 22f, 3f, 26f, 4f, 30f, 3f)
