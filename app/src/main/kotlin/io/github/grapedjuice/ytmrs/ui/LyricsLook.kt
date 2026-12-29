package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.ui.lyrics.LyricAlpha
import kotlin.math.abs

/** Where lyrics sit in the width. Saved by place, so new ones go at the end. */
enum class LyricsAlign { Left, Center, Right }

/** How lyrics go from line to line. Saved by place, so new ones go at the end. */
enum class LyricsMotion {
    /** Letters float and words pop as they are sung, the line grows, and the lines of the page move each at their own pace. */
    Glide,

    /** Not offered any more; saved from before, it counts as [Glide]. */
    Spring,

    /** Words light up and fade, and nothing but the page moves. */
    Fade,
}

/** The numbers behind the look of the Lyrics screen. Pure. */
object LyricsLook {
    /** Font weights to choose from: medium, bold and heavy (the usual one). */
    val WEIGHTS = listOf(500, 700, 800)

    /** The room between lines, times the usual. */
    val SPACINGS = listOf(0.6f, 1f, 1.6f)

    /** The movements to choose from. */
    val MOTIONS = listOf(LyricsMotion.Glide, LyricsMotion.Fade)

    /** The one of [MOTIONS] that a saved [motion] stands for. */
    fun offered(motion: LyricsMotion): LyricsMotion = if (motion in MOTIONS) motion else LyricsMotion.Glide

    /** How bright a line that is not sung is. */
    const val UNSUNG = LyricAlpha.UNSUNG

    /** The same while the person reads elsewhere and far lines are dimmed: all of them can be read. */
    const val READING = 0.6f

    /** How long the controls stay after the last touch. */
    const val HIDE_MS = 8_000L

    /** How bright lines 1, 2, 3... away from the sung one are, against [UNSUNG]. */
    private val FAR = floatArrayOf(1f, 0.81f, 0.65f, 0.54f, 0.51f)

    /** How bright line [i] is when it is not sung while line [current] is (-1 before the first); [far] dims the ones further away. */
    fun rest(i: Int, current: Int, far: Boolean, reading: Boolean): Float = when {
        !far -> UNSUNG
        reading -> READING
        else -> UNSUNG * FAR[(abs(i - current) - 1).coerceIn(0, FAR.lastIndex)]
    }
}
