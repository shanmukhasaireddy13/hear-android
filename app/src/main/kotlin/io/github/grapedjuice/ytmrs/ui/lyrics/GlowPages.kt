package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Shader
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * All the strengths a glow is mixed from, as shares of the full radius: [GLOW_STEPS], then sharper ones, as a glow is
 * a thin line around the letters for half of its time. The last one, 0, is the letters themselves.
 */
internal val GLOW_SHARES = GLOW_STEPS + floatArrayOf(0.1f, 0.05f, 0f)

/**
 * The first few of [GLOW_SHARES] have a picture for each word. After them there is one for each letter, which goes where
 * the letter goes: that sharp, it is seen if a glow isn't exactly around its letter.
 */
internal const val GLOW_WHOLE = 3

/** How many of [GLOW_SHARES] have a picture for each letter. */
internal val GLOW_FINE = GLOW_SHARES.size - 1 - GLOW_WHOLE

/** How many numbers a letter has in `halos`: its width and height as drawn, where it is in the picture. */
internal const val HALO = 4

/**
 * The words and letters of a [LaidWords] blurred at each of [GLOW_SHARES] but the last, white: a wide blur has no
 * detail, so it is kept smaller. The glow is made from it as it is drawn, with the light of that frame.
 */
internal class GlowPage(
    val bitmap: Bitmap,
    /**
     * [BOX] numbers for word w at step s, from `(w * GLOW_WHOLE + s) * BOX`: left and top from the word's place,
     * width and height as drawn, where it is in the picture. No width: nothing to see.
     */
    val boxes: FloatArray,
    /** [HALO] numbers for letter k of all, counted as in a [GlyphPage], at step `GLOW_WHOLE + s`, from `(k * GLOW_FINE + s) * HALO`. */
    val halos: FloatArray,
    /** For each step, how many px of the picture there are to one on the screen. */
    val scales: FloatArray,
    /** For each step, how many px there are around the ink, on the screen. */
    val rooms: IntArray,
) {
    val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
}

/** The numbers of a blur, and the blur itself. Nothing of Android. */
internal object GlowBlur {
    /** The deviation of a glow of [radius], as a shadow in a web page has it. */
    fun sigma(radius: Float): Float = max(radius / 2, 0.3f)

    /** How far out of the letters it reaches: past three deviations there is nothing to see. */
    fun room(sigma: Float): Int = ceil(3 * sigma).toInt() + 2

    /** How much smaller a blur is kept. There are at least 1.2 px to a deviation, so it can't be told from one at full size once it is smoothed. */
    fun shrink(sigma: Float): Int = when {
        sigma >= 4.8f -> 4
        sigma >= 2.4f -> 2
        else -> 1
    }

    /**
     * Part of [from], which is [w] wide, blurred by [sigma]: from [ink] and [room] around it, [shrink] times smaller.
     * The sizes of what comes back are [size] of the ink's.
     */
    fun of(from: FloatArray, w: Int, ink: Ink, sigma: Float): FloatArray {
        val f = shrink(sigma)
        val room = room(sigma)
        val outW = size(ink.right - ink.left, sigma)
        val outH = size(ink.bottom - ink.top, sigma)
        val out = FloatArray(outW * outH)
        for (y in ink.top until ink.bottom) {
            val row = (y - ink.top + room) / f * outW
            for (x in ink.left until ink.right) out[row + (x - ink.left + room) / f] += from[y * w + x]
        }
        if (f > 1) for (i in out.indices) out[i] /= (f * f).toFloat()
        // Making it smaller and smoothing it as it is drawn blur it, too: by half of f together.
        val left = if (f == 1) sigma else sqrt(max(sigma * sigma - f * f / 4f, 0f)) / f
        blur(out, outW, outH, left)
        return out
    }

    /** How long a side of [ink] px is in the picture, its room included. */
    fun size(ink: Int, sigma: Float): Int = ceil((ink + 2 * room(sigma)) / shrink(sigma).toFloat()).toInt()

    /** Blurs [buf], [w] by [h], evenly around, with nothing past its edges. */
    fun blur(buf: FloatArray, w: Int, h: Int, sigma: Float) {
        val r = ceil(3 * sigma).toInt()
        val kernel = FloatArray(2 * r + 1) { exp(-(it - r).toFloat() * (it - r) / (2 * sigma * sigma)) }
        val sum = kernel.sum()
        for (i in kernel.indices) kernel[i] /= sum
        val half = FloatArray(buf.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val a = buf[row + x]
                if (a == 0f) continue
                for (k in max(0, r - x) until minOf(kernel.size, w - x + r)) half[row + x + k - r] += a * kernel[k]
            }
        }
        buf.fill(0f)
        for (y in 0 until h) {
            for (k in max(0, r - y) until minOf(kernel.size, h - y + r)) {
                val to = (y + k - r) * w
                val share = kernel[k]
                for (x in 0 until w) buf[to + x] += half[y * w + x] * share
            }
        }
    }
}

/**
 * Blurs every word and letter of [body] ahead of time. [em]: the size of the line's own text, which the glow goes by for
 * small text too. Null if there is nothing to see. For any thread but the main one.
 */
internal fun glowPage(body: LaidWords, em: Float): GlowPage? {
    val words = body.rows.words
    if (words.isEmpty()) return null
    val font = body.font
    val sigmas = FloatArray(GLOW_WHOLE + GLOW_FINE) { GlowBlur.sigma(GLOW_SHARES[it] * LyricEm.GLOW * em) }
    val reach = font.reach()
    val sheetH = ceil(font.height).toInt() + 2 * reach + 1
    val sheet = Bitmap.createBitmap(ceil(words.maxOf { it.w }).toInt() + 2 * reach + 1, sheetH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(sheet)
    val paint = font.white()
    val pixels = IntArray(sheet.width * sheetH)
    val cover = FloatArray(pixels.size)
    val base = reach + ceil(font.ascent).toInt()
    val ink = Ink()

    /** Finds what is on the sheet, [w] px of its width. False if there is nothing. */
    fun look(w: Int): Boolean {
        sheet.getPixels(pixels, 0, w, 0, 0, w, sheetH)
        ink.find(pixels, w, sheetH)
        if (ink.none) return false
        for (p in 0 until w * sheetH) cover[p] = (pixels[p] ushr 24) / 255f
        return true
    }

    val boxes = FloatArray(words.size * GLOW_WHOLE * BOX)
    val halos = FloatArray(words.sumOf { it.units.size } * GLOW_FINE * HALO)
    val ofWords = arrayOfNulls<Blurred>(words.size * GLOW_WHOLE)
    val ofLetters = arrayOfNulls<Blurred>(halos.size / HALO)
    var k = 0
    for ((i, word) in words.withIndex()) {
        val group = body.rows.groups[word.group]
        sheet.eraseColor(Color.TRANSPARENT)
        for (unit in word.units) canvas.drawUnit(group, word, unit, reach + unit.x, base.toFloat(), paint)
        val wide = ceil(word.w).toInt() + 2 * reach + 1
        if (look(wide)) {
            for (s in 0 until GLOW_WHOLE) {
                val piece = Blurred(cover, wide, ink, sigmas[s])
                val room = GlowBlur.room(sigmas[s])
                val f = GlowBlur.shrink(sigmas[s])
                val b = (i * GLOW_WHOLE + s) * BOX
                boxes[b] = (ink.left - room - reach).toFloat()
                boxes[b + 1] = ink.top - room + font.baseline(word) - base
                boxes[b + 2] = (piece.w * f).toFloat()
                boxes[b + 3] = (piece.h * f).toFloat()
                ofWords[i * GLOW_WHOLE + s] = piece
            }
        }
        for (unit in word.units) {
            // As between two px as in its own picture, so that its ink is the same px.
            val place = word.x + unit.x
            val part = place - floor(place)
            sheet.eraseColor(Color.TRANSPARENT)
            canvas.drawUnit(group, word, unit, reach + part, base.toFloat(), paint)
            val w = ceil(unit.w).toInt() + 2 * reach + 1
            if (look(w)) {
                for (s in 0 until GLOW_FINE) {
                    val sigma = sigmas[GLOW_WHOLE + s]
                    val piece = Blurred(cover, w, ink, sigma)
                    val b = (k * GLOW_FINE + s) * HALO
                    halos[b] = (piece.w * GlowBlur.shrink(sigma)).toFloat()
                    halos[b + 1] = (piece.h * GlowBlur.shrink(sigma)).toFloat()
                    ofLetters[k * GLOW_FINE + s] = piece
                }
            }
            k++
        }
    }
    sheet.recycle()

    val widest = max(ofWords.maxOf { it?.w ?: 0 }, ofLetters.maxOfOrNull { it?.w ?: 0 } ?: 0)
    if (widest == 0) return null
    // As wide as high for a long line: a picture can't be of any height.
    val area = (ofWords.asSequence() + ofLetters.asSequence()).sumOf { if (it == null) 0L else (it.w + FREE).toLong() * (it.h + FREE) }
    val shelves = Shelves(maxOf(PAGE_WIDTH, widest + 2 * FREE, sqrt(area.toFloat()).toInt()))
    // One step after the other: the pieces of a step are about as high as each other.
    for (s in 0 until GLOW_WHOLE) for (at in s until ofWords.size step GLOW_WHOLE) ofWords[at]?.let { shelves.put(it, boxes, at * BOX + 4) }
    for (s in 0 until GLOW_FINE) for (at in s until ofLetters.size step GLOW_FINE) ofLetters[at]?.let { shelves.put(it, halos, at * HALO + 2) }
    val bitmap = Bitmap.createBitmap(shelves.width, shelves.height, Bitmap.Config.ARGB_8888)
    for (piece in ofWords) piece?.write(bitmap)
    for (piece in ofLetters) piece?.write(bitmap)
    bitmap.prepareToDraw()
    return GlowPage(bitmap, boxes, halos, FloatArray(sigmas.size) { 1f / GlowBlur.shrink(sigmas[it]) }, IntArray(sigmas.size) { GlowBlur.room(sigmas[it]) })
}

/** The part of [from], [across] px wide, that is [ink], blurred by [sigma], on its way into a picture. */
private class Blurred(from: FloatArray, across: Int, ink: Ink, sigma: Float) {
    val w = GlowBlur.size(ink.right - ink.left, sigma)
    val h = GlowBlur.size(ink.bottom - ink.top, sigma)
    private val light = GlowBlur.of(from, across, ink, sigma)
    var u = 0
    var v = 0

    fun write(to: Bitmap) {
        to.setPixels(IntArray(light.size) { ((light[it].coerceIn(0f, 1f) * 255).roundToInt() shl 24) or 0xFFFFFF }, 0, w, u, v, w, h)
    }
}

/** Finds [piece] a place, and writes it to [numbers] from [at] on, too. */
private fun Shelves.put(piece: Blurred, numbers: FloatArray, at: Int) {
    put(piece.w, piece.h)
    piece.u = u
    piece.v = v
    numbers[at] = u.toFloat()
    numbers[at + 1] = v.toFloat()
}

/**
 * Which two of [GLOW_SHARES] make a glow of [radius], a share of the full one, and how strong each is: the step, the
 * next one, the strength of the first, of the second. Together they are as wide as it.
 */
internal fun glowMix(radius: Float, out: FloatArray) {
    val r = radius.coerceIn(0f, GLOW_SHARES[0])
    var i = 0
    while (r < GLOW_SHARES[i + 1]) i++
    // Blurs add up by the squares of their widths.
    val wide = GLOW_SHARES[i] * GLOW_SHARES[i]
    val narrow = GLOW_SHARES[i + 1] * GLOW_SHARES[i + 1]
    out[0] = i.toFloat()
    out[1] = i + 1f
    out[2] = (r * r - narrow) / (wide - narrow)
    out[3] = 1f - out[2]
}
