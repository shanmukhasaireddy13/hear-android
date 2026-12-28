package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.abs

/*
 * How Now Playing and the mini player are one shape: what it looks like at every open amount, 0 the
 * bar and 1 the whole screen, and where a finger that lets go sends it. All of it is plain sums, so it
 * can be tested without a phone.
 */

/** The shape at one moment: its edges on the screen in px, and how round its four corners are. */
internal class PlayerFrame(val left: Float, val top: Float, val right: Float, val bottom: Float, val corner: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * The shape at [open]. Each edge goes straight from the [bar]'s to the screen's ([width] by [height]):
 * from the screen the top comes down, the bottom up and the sides in, and at 0 it is the bar exactly.
 *
 * Its corners are the bar's ([barCorner]) at 0 and the phone's own ([screenCorner], 0 when it doesn't
 * say) at 1, where they can't be told from the screen's edge. As soon as it leaves the edge they
 * round up to [lifted], so it is seen to be one rounded thing all the way.
 */
internal fun playerFrame(open: Float, width: Float, height: Float, bar: Rect, barCorner: Float, screenCorner: Float, lifted: Float): PlayerFrame {
    val p = open.coerceIn(0f, 1f)
    val left = lerp(bar.left, 0f, p)
    val top = lerp(bar.top, 0f, p)
    val right = lerp(bar.right, width, p)
    val bottom = lerp(bar.bottom, height, p)
    val corner = if (p > LIFTED) lerp(lifted, screenCorner, (p - LIFTED) / (1f - LIFTED)) else lerp(barCorner, lifted, p / LIFTED)
    return PlayerFrame(left, top, right, bottom, minOf(corner, (right - left) / 2f, (bottom - top) / 2f).coerceAtLeast(0f))
}

/** Its corners are as round as they get here, a little way down from the whole screen. */
internal const val LIFTED = 0.96f

/** The bar's words and buttons are gone from here up. */
internal const val WORDS_GONE = 0.33f

/** Now Playing's parts are gone from here down: just above where the bar's words begin, so a slow finger finds no empty shape. */
private const val PARTS_GONE = 0.35f

/** How much of the bar's words and buttons shows: they come in over the last part of the way down. */
internal fun wordsAlpha(open: Float): Float = (1f - open / WORDS_GONE).coerceIn(0f, 1f)

/**
 * How far the bar's words make way for the [cover], which grows out of its place in the bar ([mini]): as far as
 * its edge on their side has come, so there is always the same room between the two. To the left, less than 0,
 * where the words are on that side ([rtl]).
 */
internal fun wordsAside(cover: Rect, mini: Rect, rtl: Boolean): Float =
    if (rtl) (cover.left - mini.left).coerceAtMost(0f) else (cover.right - mini.right).coerceAtLeast(0f)

/** How much of the bar's progress line shows: it is gone as soon as the shape is seen to be more than the bar. */
internal fun lineAlpha(open: Float): Float = (1f - open / LINE_GONE).coerceIn(0f, 1f)

/** The bar's progress line is gone from here up. */
private const val LINE_GONE = 0.08f

/** How much of Now Playing's words and controls shows: they go in the first part of the way down. */
internal fun partsAlpha(open: Float): Float = ((open - PARTS_GONE) / (0.92f - PARTS_GONE)).coerceIn(0f, 1f)

/** How much of Now Playing's backdrop lies over the bar's color, which is solid all along: always more than there is of the parts on it. */
internal fun backdropAlpha(open: Float): Float = ((open - WORDS_GONE) / (0.85f - WORDS_GONE)).coerceIn(0f, 1f)

/** How much of the bar's fine line around it shows: all of it but at the screen's edge. */
internal fun edgeAlpha(open: Float): Float = ((1f - open) / 0.08f).coerceIn(0f, 1f)

/**
 * Where the flying cover is: between its place in the bar ([mini]) and the one in Now Playing
 * ([big]), or on the Lyrics screen ([thumb], as far as [lyrics] says). It goes straight, as the
 * shape's edges do, so what starts and ends inside the shape never sticks out of it.
 */
internal fun coverRect(open: Float, lyrics: Float, mini: Rect, big: Rect, thumb: Rect): Rect =
    lerp(mini, lerp(big, thumb, lyrics.coerceIn(0f, 1f)), open.coerceIn(0f, 1f))

/** A finger faster than this (dp a second) sends it the way it goes, wherever it is. */
internal const val FLICK = 450f

/** Slower, it has to have taken it this much of the way to change where it goes: up from the bar, down from the screen. */
private const val UP_ENOUGH = 0.3f
private const val DOWN_ENOUGH = 0.28f

/** Brought this near to an end, it goes there. */
private const val NEAR = 0.15f

/**
 * Whether it opens (true) or closes as a finger lets go of it [at] some open amount, having taken
 * it over at [start], when it [wasOpen] or on its way there; [up] is the finger's speed, dp a second,
 * up being more than 0. A small slow move doesn't change where it was going.
 */
internal fun opensFrom(at: Float, start: Float, wasOpen: Boolean, up: Float): Boolean {
    val moved = at - start
    return when {
        abs(up) >= FLICK -> up > 0f
        moved > 0f && at > 1f - NEAR -> true
        moved < 0f && at < NEAR -> false
        wasOpen -> moved > -DOWN_ENOUGH
        else -> moved > UP_ENOUGH
    }
}
