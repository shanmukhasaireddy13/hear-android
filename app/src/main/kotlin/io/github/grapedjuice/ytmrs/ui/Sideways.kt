package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

/** Whether the app's language is read from right to left: rows turn around by themselves then, but not what is drawn or dragged. */
@Composable
@ReadOnlyComposable
internal fun rightToLeft(): Boolean = LocalLayoutDirection.current == LayoutDirection.Rtl

/**
 * [text], a number with its sign or its unit ("-1:04", "+0.3 s"), read from left to right in every language: in one
 * that goes the other way the sign would stand behind the number. The mark in front of it can't be seen.
 */
internal fun leftToRight(text: String): String = "\u200E$text"

/**
 * Where a place on a line is on the screen, and back: 0 is the line's start and 1 its end, the left
 * and the right, or the other way around in a language read from right to left ([rtl]).
 */
internal object Sideways {
    /** How far from the left [t] is, on a line [width] long that begins [pad] in on both sides. */
    fun x(t: Float, width: Float, pad: Float, rtl: Boolean): Float = pad + (if (rtl) 1f - t else t) * (width - 2f * pad)

    /** The place on that line [x] from the left, no further than its ends. */
    fun at(x: Float, width: Float, pad: Float, rtl: Boolean): Float {
        val t = ((x - pad) / (width - 2f * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return if (rtl) 1f - t else t
    }

    /** A way or a speed to the right ([dx]), as one toward the end. */
    fun along(dx: Float, rtl: Boolean): Float = if (rtl) -dx else dx
}

/** The three tabs' pill as plain numbers: it is at 0 under the first tab and at 2 under the last, and between them on its way. */
internal object TabSlide {
    private const val TABS = 3
    private const val LAST = TABS - 1f

    /** How far from the left the pill's middle is at [p], in a bar [width] wide with a rim of [pad]. */
    fun middle(p: Float, width: Float, pad: Float, rtl: Boolean): Float = Sideways.x((p + 0.5f) / TABS, width, pad, rtl)

    /** Where the pill is once a finger has dragged it [dx] to the right from [from], a tab being [third] wide: a little past the ends at most. */
    fun dragged(from: Float, dx: Float, third: Float, rtl: Boolean): Float {
        val p = from + Sideways.along(dx, rtl) / third
        return when {
            p < 0f -> p * 0.3f
            p > LAST -> LAST + (p - LAST) * 0.3f
            else -> p
        }
    }

    /** The tab it settles on, let go of at [p] with [speed] (tabs a second toward the last). */
    fun landing(p: Float, speed: Float): Int = (p + speed * 0.08f).roundToInt().coerceIn(0, TABS - 1)
}
