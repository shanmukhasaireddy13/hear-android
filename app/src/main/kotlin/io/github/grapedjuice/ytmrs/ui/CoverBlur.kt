/*
 *  Description : Array and textureless GLSL 2D simplex noise function.
 *       Author : Ian McEwan, Ashima Arts.
 *   Maintainer : stegu
 *      Lastmod : 20110822 (ijm)
 *      License : Copyright (C) 2011 Ashima Arts. All rights reserved.
 *                Distributed under the MIT License. See LICENSE file.
 *                https://github.com/ashima/webgl-noise
 *                https://github.com/stegu/webgl-noise
 *
 * From webgl-noise (https://github.com/ashima/webgl-noise), changed for Aeri in December 2026.
 * This covers the noise function. See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The playing cover blurred until only its colors are left, for [BackdropKind.Cover]. It is made
 * once per cover, [SIDE] points across, and stretched over the screen: that is as soft as it is
 * meant to be. However bright the cover, the result leaves the text over it readable.
 */
internal object CoverBlur {
    const val SIDE = 64

    /** The most light (relative luminance) a dark page has under its text, and Now Playing under its own, which is larger and white. */
    const val PAGE_MOST = 0.033f
    const val PLAYER_MOST = 0.095f

    /** The least light a light page has under its dark text. */
    const val LIGHT_LEAST = 0.6f

    /** How far dark parts of the cover are pulled toward its accent, so a nearly black cover still gives a color. */
    private const val TINT = 0.45f

    /** The accent is dimmed to this much light for that, or it would glow brighter than the cover it stands for. */
    private const val TINT_LUMA = 110f / 255f

    /** The gray that has [y] of the light white has. */
    fun gray(y: Float): Color = encoded(y).let { Color(it, it, it) }

    /**
     * [pixels], the cover [SIDE] by [SIDE], tinted with [accent] where it is dark and blurred.
     * Red, green and blue of each point in turn, 0 to 1.
     */
    fun soften(pixels: IntArray, accent: Color): FloatArray {
        val n = SIDE * SIDE
        var px = FloatArray(n * 3)
        var level = 0f
        for (i in 0 until n) {
            px[i * 3] = (pixels[i] shr 16 and 0xFF) / 255f
            px[i * 3 + 1] = (pixels[i] shr 8 and 0xFF) / 255f
            px[i * 3 + 2] = (pixels[i] and 0xFF) / 255f
            level += maxOf(px[i * 3], px[i * 3 + 1], px[i * 3 + 2])
        }
        level /= n
        val tint = floatArrayOf(accent.red, accent.green, accent.blue)
        // Never brighter than the cover itself is.
        val k = minOf(TINT_LUMA / max(luma(tint, 0), 0.004f), level / max(maxOf(tint[0], tint[1], tint[2]), 0.004f), 1f)
        val colorful = colorfulness(px)
        for (i in 0 until n) {
            val pull = (1f - smooth(0f, 0.5f, luma(px, i * 3))) * TINT * colorful
            // The tint is mixed as the picture looks, the blur in linear light.
            for (c in 0 until 3) px[i * 3 + c] = linear(px[i * 3 + c] + (tint[c] * k - px[i * 3 + c]) * pull)
        }
        repeat(3) { px = boxBlur(px, 6) }
        for (i in px.indices) px[i] = encoded(px[i])
        return px
    }

    /**
     * [soft] as [look] wants it, in the colors that are drawn (ARGB). [brightness] is the cover's.
     * On a dark page no point has more light than [limit], on a [light] one none has less.
     */
    fun grade(soft: FloatArray, look: CoverLook, brightness: Float, limit: Float, light: Boolean): IntArray {
        val level = if (light) 1f else levelFor(look.level, brightness)
        val c = FloatArray(3)
        return IntArray(SIDE * SIDE) { i ->
            val gray = luma(soft, i * 3)
            for (k in 0 until 3) {
                val v = gray + (soft[i * 3 + k] - gray) * look.saturation
                c[k] = (v * level).coerceIn(0f, 1f)
            }
            if (light) pale(c, limit) else shade(c, limit)
            argb(c[0], c[1], c[2])
        }
    }

    /** How bright a cover this [bright] is shown: [level] as the look asks for, less for a bright cover, so white text reads. */
    fun levelFor(level: Float, bright: Float): Float {
        val shown = bright * level
        return if (shown <= 0.2f) level else level * (0.2f + 0.1f * (1f - exp(-(shown - 0.2f) / 0.1f))) / shown
    }

    /** Takes light from [c] until it has less than [most]: gently from 60% of that on, so bright parts keep their shape. */
    private fun shade(c: FloatArray, most: Float) {
        for (k in 0 until 3) c[k] = linear(c[k])
        val y = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
        val from = 0.6f * most
        val f = if (y <= from) 1f else (from + (most - from) * (1f - exp(-(y - from) / (most - from)))) / y
        for (k in 0 until 3) c[k] = encoded(c[k] * f)
    }

    /** [c] as a wash on a white page, with white added until it has [least] light. */
    private fun pale(c: FloatArray, least: Float) {
        for (k in 0 until 3) c[k] = linear(1f - (1f - c[k]) * 0.4f)
        val y = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
        val m = if (y >= least) 0f else (least - y) / (1f - y)
        for (k in 0 until 3) c[k] = encoded(c[k] + (1f - c[k]) * m)
    }

    /**
     * [px], colors from [grade], pushed out of shape and zoomed as [look] has it: the flowing
     * background's first moment, and all of it where nothing may move. The corners get [edges] darker.
     * The shader in CoverBackdrop.kt does the same for every moment after.
     */
    fun warp(px: IntArray, look: CoverLook, edges: Float): IntArray = IntArray(SIDE * SIDE) { i ->
        val u = (i % SIDE + 0.5f) / SIDE
        val v = (i / SIDE + 0.5f) / SIDE
        val x = (u - 0.5f) / look.zoom + 0.5f
        val y = (v - 0.5f) / look.zoom + 0.5f
        val push = if (look.warp == 0f) 0f else look.warp * (1f - smooth(0f, 0.7f, sqrt((x - 0.5f) * (x - 0.5f) + (y - 0.5f) * (y - 0.5f))))
        val dx = if (push == 0f) 0f else 0.65f * noise(x * 0.35f, y * 0.35f) + 0.35f * noise(x * 0.9f + 100f, y * 0.9f)
        val dy = if (push == 0f) 0f else 0.65f * noise(x * 0.35f + 50f, y * 0.35f + 50f) + 0.35f * noise(x * 0.9f, y * 0.9f + 100f)
        val times = 1f - edges * ((u - 0.5f) * (u - 0.5f) + (v - 0.5f) * (v - 0.5f))
        sample(px, (x + dx * push).coerceIn(0f, 1f), (y + dy * push).coerceIn(0f, 1f), times)
    }

    /** What the points of [px] in row [y] come to together. */
    fun rowOf(px: IntArray, y: Int): Color {
        fun mean(shift: Int) = (0 until SIDE).sumOf { px[y * SIDE + it] shr shift and 0xFF } / (SIDE * 255f)
        return Color(mean(16), mean(8), mean(0))
    }

    /** The color of [px] at [x], [y] (0 to 1) between its points, [times] as bright. */
    private fun sample(px: IntArray, x: Float, y: Float, times: Float): Int {
        val sx = (x * SIDE - 0.5f).coerceIn(0f, SIDE - 1f)
        val sy = (y * SIDE - 0.5f).coerceIn(0f, SIDE - 1f)
        val x0 = sx.toInt()
        val y0 = sy.toInt()
        val x1 = minOf(x0 + 1, SIDE - 1)
        val y1 = minOf(y0 + 1, SIDE - 1)
        fun channel(shift: Int): Float {
            fun at(cx: Int, cy: Int) = (px[cy * SIDE + cx] shr shift and 0xFF) / 255f
            val top = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * (sx - x0)
            val low = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * (sx - x0)
            return (top + (low - top) * (sy - y0)) * times
        }
        return argb(channel(16), channel(8), channel(0))
    }

    /** How much color a cover has, 0 to 1, by what shows: a dark cast counts for little, a bright red rose on black for some. */
    private fun colorfulness(px: FloatArray): Float {
        var chroma = 0f
        var vivid = 0
        for (i in px.indices step 3) {
            val hi = maxOf(px[i], px[i + 1], px[i + 2])
            val lo = minOf(px[i], px[i + 1], px[i + 2])
            chroma += hi - lo
            if (hi <= 0.45f) continue
            val s = (hi - lo) / hi
            if (s * s * (1f - abs(hi - 0.75f)) * smooth(0.45f, 0.6f, hi) > 0.05f) vivid++
        }
        val n = px.size / 3
        return smooth(0.05f, 0.26f, (chroma / n + vivid.toFloat() / n * 0.35f).coerceIn(0f, 1f))
    }

    /** Each point averaged with [r] on every side; three times over it is close to a wide, soft blur. */
    private fun boxBlur(src: FloatArray, r: Int): FloatArray = boxPass(boxPass(src, 1, SIDE, r), SIDE, 1, r)

    /** One direction of it: lines [line] apart, of points [step] apart. Past an edge it goes on in the edge's color. */
    private fun boxPass(src: FloatArray, step: Int, line: Int, r: Int): FloatArray {
        val out = FloatArray(src.size)
        val d = 2f * r + 1f
        for (l in 0 until SIDE) for (c in 0 until 3) {
            fun at(i: Int) = src[(l * line + i.coerceIn(0, SIDE - 1) * step) * 3 + c]
            var sum = 0f
            for (i in -r..r) sum += at(i)
            for (i in 0 until SIDE) {
                out[(l * line + i * step) * 3 + c] = sum / d
                sum += at(i + r + 1) - at(i - r)
            }
        }
        return out
    }

    /** Simplex noise in two dimensions, about -1 to 1: the same as the shader's. */
    fun noise(vx: Float, vy: Float): Float {
        val s = (vx + vy) * 0.36602540f
        val ix = floor(vx + s)
        val iy = floor(vy + s)
        val t = (ix + iy) * 0.21132487f
        val x0 = vx - ix + t
        val y0 = vy - iy + t
        val sideX = if (x0 > y0) 1f else 0f
        val sideY = 1f - sideX
        val jx = mod289(ix)
        val jy = mod289(iy)
        fun corner(cx: Float, cy: Float, dx: Float, dy: Float): Float {
            var m = max(0.5f - dx * dx - dy * dy, 0f)
            m *= m
            m *= m
            val p = permute(permute(jy + cy) + jx + cx) * 0.024390244f
            val x = 2f * (p - floor(p)) - 1f
            val h = abs(x) - 0.5f
            val a = x - floor(x + 0.5f)
            return m * (1.7928429f - 0.85373473f * (a * a + h * h)) * (a * dx + h * dy)
        }
        return 130f * (
            corner(0f, 0f, x0, y0) +
                corner(sideX, sideY, x0 + 0.21132487f - sideX, y0 + 0.21132487f - sideY) +
                corner(1f, 1f, x0 - 0.57735027f, y0 - 0.57735027f)
            )
    }

    private fun mod289(x: Float): Float = x - floor(x / 289f) * 289f

    private fun permute(x: Float): Float = mod289((x * 34f + 1f) * x)

    private fun luma(c: FloatArray, at: Int): Float = 0.299f * c[at] + 0.587f * c[at + 1] + 0.114f * c[at + 2]

    private fun smooth(a: Float, b: Float, x: Float): Float = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    fun linear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    fun encoded(v: Float): Float = v.coerceIn(0f, 1f).let { if (it <= 0.0031308f) 12.92f * it else 1.055f * it.pow(1f / 2.4f) - 0.055f }

    private fun argb(r: Float, g: Float, b: Float): Int {
        fun byte(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }
}
