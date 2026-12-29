package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * Letters as rectangles cut from a picture, each corner with a color of its own. Nothing here knows of Android.
 */

/** How lit things are from left to right: all left of [lo], not at all right of [hi], even between. The other way round if [fromRight]. */
internal class Ramp {
    var lo = Float.MAX_VALUE
    var hi = Float.MAX_VALUE
    var fromRight = false

    fun at(x: Float): Float = when {
        x <= lo -> if (fromRight) 0f else 1f
        x >= hi -> if (fromRight) 1f else 0f
        fromRight -> 1f - (hi - x) / (hi - lo)
        else -> 1f - (x - lo) / (hi - lo)
    }

    /** Lit everywhere. */
    fun all() {
        lo = Float.MAX_VALUE
        hi = Float.MAX_VALUE
        fromRight = false
    }
}

/**
 * The light over letter [i] of [n], drawn from [left] and [width] wide, in a word drawn from [wordLeft] and
 * [wordWidth] wide. With [letters] the edge goes from letter to letter, however wide they are; else through the
 * word, from its right end if [rtl]. [past]: how much further on the edge ends.
 */
internal fun litRamp(
    left: Float, width: Float, i: Int, n: Int, wordLeft: Float, wordWidth: Float,
    look: WordLook, letters: Boolean, rtl: Boolean, past: Float, out: Ramp,
) {
    out.fromRight = rtl && !letters
    if (letters) {
        val count = max(n, 1)
        val w = max(width, 1e-6f)
        out.lo = left + (look.start * count - i) * w
        out.hi = left + (look.end * count - i) * w + past
    } else if (rtl) {
        out.lo = wordLeft + wordWidth - wordWidth * look.end - past
        out.hi = wordLeft + wordWidth - wordWidth * look.start
    } else {
        out.lo = wordLeft + wordWidth * look.start
        out.hi = wordLeft + wordWidth * look.end + past
    }
}

/**
 * [ramp] as it is at [x] once letters lit by it are blurred with a deviation of [sigma]. The letters are taken to
 * fill the word evenly from [left] to [right], so what is ahead of the first one or past the last doesn't count.
 */
internal fun softLight(x: Float, sigma: Float, left: Float, right: Float, ramp: Ramp): Float {
    // From the right it is the same, mirrored.
    val from = (if (ramp.fromRight) -right else left).toDouble()
    val until = (if (ramp.fromRight) -left else right).toDouble()
    val lo = (if (ramp.fromRight) -ramp.hi else ramp.lo).toDouble()
    val hi = (if (ramp.fromRight) -ramp.lo else ramp.hi).toDouble()
    if (until <= from) return 0f
    if (lo >= until) return 1f
    if (hi <= from) return 0f
    val s = max(sigma, 0.3f).toDouble()
    // Further out there is hardly any glow, and nothing left to divide by.
    val at = (if (ramp.fromRight) -x else x).toDouble().coerceIn(from - 2.5 * s, until + 2.5 * s)
    val a = lo.coerceIn(from, until)
    val b = hi.coerceIn(from, until)
    val first = below((from - at) / s)
    val atA = below((a - at) / s)
    var lit = atA - first
    if (b > a) lit += ((hi - at) * (below((b - at) / s) - atA) + s * (bell((b - at) / s) - bell((a - at) / s))) / (hi - lo)
    val all = below((until - at) / s) - first
    return if (all <= 0.0) 0f else (lit / all).coerceIn(0.0, 1.0).toFloat()
}

private fun bell(z: Double) = 0.3989422804014327 * exp(-z * z / 2)

/** The share of a normal distribution below [z], to 0.0000001. */
private fun below(z: Double): Double {
    val t = 1 / (1 + 0.2316419 * abs(z))
    val above = bell(z) * t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
    return if (z >= 0) 1 - above else above
}

/**
 * Moves a letter's box, the four numbers of [box] from [at]: larger by its [pose] about [middle], the middle of
 * its advance, and its own middle in height, then up, then with its group's [pop] about [mid]. [size]: of its text.
 */
internal fun moveLetter(box: FloatArray, at: Int, middle: Float, pose: LetterPose, mid: Float, pop: GroupPop, size: Float) {
    val y = (box[at + 1] + box[at + 3]) / 2
    val s = pose.scale
    val lift = pose.lift * size
    box[at] = popped(middle + (box[at] - middle) * s, mid, pop.width, pop.shift * size)
    box[at + 1] = y + (box[at + 1] - y) * s - lift
    box[at + 2] = popped(middle + (box[at + 2] - middle) * s, mid, pop.width, pop.shift * size)
    box[at + 3] = y + (box[at + 3] - y) * s - lift
}

/** Where [x] is in a group [width] times as wide about [mid], and moved by [shift]. */
internal fun popped(x: Float, mid: Float, width: Float, shift: Float): Float = mid + (x - mid) * width + shift

/** Rectangles for one draw call: 4 corners and 6 indices each. Grows when it must, and keeps its arrays from frame to frame. */
internal class QuadBatch(quads: Int = 128) {
    /** x and y of each corner: left top, right top, right bottom, left bottom. */
    var vertices = FloatArray(quads * 8)
        private set

    /** Where each corner is in the picture, in its px. */
    var textures = FloatArray(quads * 8)
        private set
    var colors = IntArray(quads * 4)
        private set
    var indices = ShortArray(quads * 6)
        private set

    /** How many there are. */
    var count = 0
        private set

    init {
        index(0)
    }

    fun clear() {
        count = 0
    }

    /**
     * The part [u0], [v0] to [u1], [v1] of the picture at [l], [t] to [r], [b], in [argb] at [share] of its strength and
     * as lit as [ramp] says. It is cut where the ramp starts and ends, so that the edge is exact, and parts that are clear are left out.
     */
    fun add(l: Float, t: Float, r: Float, b: Float, u0: Float, v0: Float, u1: Float, v1: Float, argb: Int, share: Float, ramp: Ramp) {
        if (r <= l) return
        val perPx = (u1 - u0) / (r - l)
        var x = l
        var light = ramp.at(l)
        while (x < r) {
            val until = when {
                ramp.lo > x && ramp.lo < r -> ramp.lo
                ramp.hi > x && ramp.hi < r -> ramp.hi
                else -> r
            }
            val then = ramp.at(until)
            slant(x, t, b, u0 + (x - l) * perPx, until, t, b, u0 + (until - l) * perPx, v0, v1, argb, share * light, share * then)
            x = until
            light = then
        }
    }

    /** One piece whose left and right end have heights and strengths of their own, not cut. Nothing if both are clear. */
    fun slant(
        x0: Float, top0: Float, bottom0: Float, u0: Float, x1: Float, top1: Float, bottom1: Float, u1: Float,
        v0: Float, v1: Float, argb: Int, share0: Float, share1: Float,
    ) {
        if (share0 <= 0f && share1 <= 0f) return
        if (count == colors.size / 4 && !grow()) return
        val p = count * 8
        vertices[p] = x0
        vertices[p + 1] = top0
        vertices[p + 2] = x1
        vertices[p + 3] = top1
        vertices[p + 4] = x1
        vertices[p + 5] = bottom1
        vertices[p + 6] = x0
        vertices[p + 7] = bottom0
        textures[p] = u0
        textures[p + 1] = v0
        textures[p + 2] = u1
        textures[p + 3] = v0
        textures[p + 4] = u1
        textures[p + 5] = v1
        textures[p + 6] = u0
        textures[p + 7] = v1
        val left = faded(argb, share0)
        val right = faded(argb, share1)
        val c = count * 4
        colors[c] = left
        colors[c + 1] = right
        colors[c + 2] = right
        colors[c + 3] = left
        count++
    }

    /** False if it is as large as it can be: what is too much then isn't drawn. */
    private fun grow(): Boolean {
        val had = colors.size / 4
        val quads = min(max(had * 2, 16), MOST)
        if (quads <= had) return false
        vertices = vertices.copyOf(quads * 8)
        textures = textures.copyOf(quads * 8)
        colors = colors.copyOf(quads * 4)
        indices = indices.copyOf(quads * 6)
        index(had)
        return true
    }

    /** They are the same in every frame. */
    private fun index(from: Int) {
        for (q in from until colors.size / 4) {
            val v = q * 4
            val i = q * 6
            indices[i] = v.toShort()
            indices[i + 1] = (v + 1).toShort()
            indices[i + 2] = (v + 2).toShort()
            indices[i + 3] = v.toShort()
            indices[i + 4] = (v + 2).toShort()
            indices[i + 5] = (v + 3).toShort()
        }
    }

    private companion object {
        /** As many as indices of 16 bits reach. */
        const val MOST = 16384
    }
}

/** [argb] at [share] of its strength. */
internal fun faded(argb: Int, share: Float): Int {
    val alpha = floor((argb ushr 24) * share.coerceIn(0f, 1f) + 0.5f).toInt()
    return (alpha shl 24) or (argb and 0xFFFFFF)
}
