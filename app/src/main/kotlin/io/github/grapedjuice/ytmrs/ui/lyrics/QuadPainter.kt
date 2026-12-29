package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.text.TextPaint
import android.util.SparseArray
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws text from its pictures, each letter where it is this frame and as lit as it is. One for all lines, for draw
 * blocks: it keeps its arrays and paints, so that a frame allocates nothing.
 */
internal class QuadPainter {
    private val letters = QuadBatch()
    private val glow = QuadBatch(64)
    private val ramp = Ramp()
    private val look = WordLook()
    private val pose = LetterPose()
    private val pop = GroupPop()
    private val blend = FloatArray(4)

    // Of the text being drawn. Four numbers a letter: where its ink is now, from the text's corner.
    private var boxes = FloatArray(64 * 4)
    private var lifts = FloatArray(64)
    private var swells = FloatArray(64)

    // Three a word: the middle of its group, how much wider it is, how far it has moved.
    private var pops = FloatArray(16 * 3)

    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pieces = Paint(Paint.FILTER_BITMAP_FLAG)
    private val layer = Paint()
    private val plain = TextPaint()
    private val from = Rect()
    private val to = RectF()
    private val tints = SparseArray<ColorFilter>()

    /**
     * [text], its unsung words at [dim] and what is lit of it over them, all of it at [opacity] and [dy] px further
     * down. Without a [light] nothing is lit and nothing moves.
     */
    fun words(canvas: Canvas, text: LaidText, pages: LyricsPages, light: LineLight?, style: LyricsStyle, ink: LyricsInk, dim: Float, opacity: Float, dy: Float) {
        val body = text.body
        val words = body.rows.words
        if (words.isEmpty() || opacity <= 0f) return
        // On whole px, so that letters at rest are as sharp as their picture.
        val x = text.x.roundToInt().toFloat()
        val y = text.y.roundToInt() + dy
        val page = pages.words(body)
        if (page == null) {
            unlit(canvas, body, ink, dim * opacity, x, y)
            return
        }
        place(body, page, light)
        letters.clear()
        for (i in words.indices) {
            val share = if (words[i].background) dim * LyricAlpha.BACKGROUND else dim
            addLetters(page, i, words[i], ink.text, share * opacity, null, style, x, y)
        }
        flush(canvas, letters, page.bitmap, page.shader)
        if (light == null || !light.live && !light.leaving) return
        for (i in words.indices) {
            val word = words[i]
            wordLook(word, light, look)
            if (look.opacity <= 0f || look.end <= 0f) continue
            if (style.glows && ink.glow ushr 24 != 0 && look.glow * style.em > LEAST_GLOW * style.dp) {
                val blurred = pages.glow(body)
                if (blurred != null) {
                    // Over the words before it, under its own letters.
                    flush(canvas, letters, page.bitmap, page.shader)
                    val share = look.opacity * opacity
                    glowMix(look.glow / LyricEm.GLOW, blend)
                    // One over the other they come to a little less than both together, by about this much.
                    val more = 1f + 0.6f * share * (ink.glow ushr 24) / 255f * blend[2] * blend[3]
                    for (m in 0..1) {
                        val step = blend[m].toInt()
                        val strength = share * blend[2 + m] * more
                        when {
                            strength <= 0f -> {}
                            step < GLOW_WHOLE -> addGlow(page, blurred, step, i, word, ink.glow, strength, style, x, y)
                            step < GLOW_SHARES.lastIndex -> addHalos(page, blurred, step, i, word, ink.glow, strength, style, x, y)
                            // As sharp as can be it is the letters themselves: all that is seen of it is at their edges.
                            else -> addLetters(page, i, word, ink.glow, strength, look, style, x, y)
                        }
                    }
                    flush(canvas, glow, blurred.bitmap, blurred.shader)
                }
            }
            addLetters(page, i, word, ink.lit, look.opacity * opacity, look, style, x, y)
        }
        flush(canvas, letters, page.bitmap, page.shader)
    }

    /** [text] in [argb] at [share] of its strength, [dy] px further down. */
    fun still(canvas: Canvas, text: LaidStill, pages: LyricsPages, argb: Int, share: Float, dy: Float) {
        if (share <= 0f) return
        val x = text.x.roundToInt().toFloat()
        val y = text.y.roundToInt() + dy
        val page = pages.still(text.body)
        if (page == null) {
            // Whatever color the layout has: its paint isn't ours to change.
            val room = text.body.font.size
            layer.colorFilter = filter(argb or (0xFF shl 24))
            layer.alpha = faded(argb, share) ushr 24
            val saved = canvas.saveLayer(x - room, y - room, x + text.body.width + room, y + text.body.height + room, layer)
            canvas.translate(x, y)
            text.body.layout.draw(canvas)
            canvas.restoreToCount(saved)
            return
        }
        val w = page.bitmap.width.toFloat()
        val h = page.bitmap.height.toFloat()
        val l = x - page.left
        val t = y - page.top
        ramp.all()
        letters.clear()
        letters.add(l, t, l + w, t + h, 0f, 0f, w, h, argb, share, ramp)
        flush(canvas, letters, page.bitmap, page.shader)
    }

    /** The words as text, until there is a picture of them. */
    private fun unlit(canvas: Canvas, body: LaidWords, ink: LyricsInk, share: Float, x: Float, y: Float) {
        plain.set(body.font.paint)
        for (word in body.rows.words) {
            plain.color = faded(ink.text, if (word.background) share * LyricAlpha.BACKGROUND else share)
            canvas.drawTextRun(
                body.rows.groups[word.group].text, word.at, word.at + word.text.length, 0, body.rows.groups[word.group].text.length,
                x + word.x, y + word.y + body.font.baseline(word), word.rtl, plain,
            )
        }
    }

    /** Works out where all letters are now: they float, then their group pops. */
    private fun place(body: LaidWords, page: GlyphPage, light: LineLight?) {
        val rows = body.rows
        val size = body.font.size
        val count = page.boxes.size / BOX
        if (lifts.size < count) {
            boxes = FloatArray(count * 4)
            lifts = FloatArray(count)
            swells = FloatArray(count)
        }
        if (pops.size < rows.words.size * 3) pops = FloatArray(rows.words.size * 3)
        val t = light?.t ?: 0.0
        val moves = light != null && light.live && light.moves
        val on = light != null && moves && light.on
        for (group in rows.groups) {
            if (moves && group.pops) {
                groupPop(t - rows.words[group.first].start, pop)
            } else {
                pop.shift = 0f
                pop.width = 1f
            }
            for (i in group.first until group.until) {
                val word = rows.words[i]
                pops[i * 3] = group.mid
                pops[i * 3 + 1] = pop.width
                pops[i * 3 + 2] = pop.shift * size
                val floats = on && word.letters
                for (n in word.units.indices) {
                    val unit = word.units[n]
                    val k = page.firsts[i] + n
                    if (floats) {
                        letterFloat(t - word.start, word.waves[2 * n], word.waves[2 * n + 1], word.long, pose)
                    } else {
                        pose.lift = 0f
                        pose.scale = 1f
                    }
                    lifts[k] = pose.lift * size
                    swells[k] = pose.scale
                    val b = k * BOX
                    val seen = page.boxes[b + 2] > 0f
                    val left = word.x + unit.x
                    boxes[k * 4] = left + page.boxes[b]
                    boxes[k * 4 + 1] = word.y + page.boxes[b + 1]
                    // A letter there is nothing to see of has its place, too: the light goes over it.
                    boxes[k * 4 + 2] = boxes[k * 4] + if (seen) page.boxes[b + 2] else unit.w
                    boxes[k * 4 + 3] = boxes[k * 4 + 1] + page.boxes[b + 3]
                    moveLetter(boxes, k * 4, left + unit.w / 2, pose, group.mid, pop, size)
                }
            }
        }
    }

    /** The left end of word [i] with its group's pop, and its width. */
    private fun wordLeft(i: Int, word: LaidWord) = popped(word.x, pops[i * 3], pops[i * 3 + 1], pops[i * 3 + 2])

    private fun wordWidth(i: Int, word: LaidWord) = word.w * pops[i * 3 + 1]

    /** Adds the letters of word [i], as lit as [look] says, or all over without one. */
    private fun addLetters(page: GlyphPage, i: Int, word: LaidWord, argb: Int, share: Float, look: WordLook?, style: LyricsStyle, x: Float, y: Float) {
        ramp.all()
        val n = word.units.size
        for (at in 0 until n) {
            val k = page.firsts[i] + at
            val b = k * BOX
            val w = page.boxes[b + 2]
            val h = page.boxes[b + 3]
            if (w <= 0f) continue
            val l = x + boxes[k * 4]
            val t = y + boxes[k * 4 + 1]
            val r = x + boxes[k * 4 + 2]
            val bottom = y + boxes[k * 4 + 3]
            if (look != null) litRamp(l, r - l, at, n, x + wordLeft(i, word), wordWidth(i, word), look, word.letters, word.rtl, style.dp, ramp)
            // With one of the free px around it, so that its edge is as soft between two px as on them.
            val sideX = (r - l) / w
            val sideY = (bottom - t) / h
            val u = page.boxes[b + 4]
            val v = page.boxes[b + 5]
            letters.add(
                l - sideX, t - sideY, r + sideX, bottom + sideY, u - 1f, v - 1f, u + w + 1f, v + h + 1f,
                if (word.units[at].colored) argb or 0xFFFFFF else argb, share, ramp,
            )
        }
    }

    /** The glow of word [i] at a sharp [step]: a blurred picture around each letter, as lit as the letter is. */
    private fun addHalos(page: GlyphPage, blurred: GlowPage, step: Int, i: Int, word: LaidWord, argb: Int, share: Float, style: LyricsStyle, x: Float, y: Float) {
        val n = word.units.size
        val room = blurred.rooms[step]
        val scale = blurred.scales[step]
        for (at in 0 until n) {
            val k = page.firsts[i] + at
            val b = (k * GLOW_FINE + step - GLOW_WHOLE) * HALO
            val w = blurred.halos[b]
            val h = blurred.halos[b + 1]
            val inkW = page.boxes[k * BOX + 2]
            val inkH = page.boxes[k * BOX + 3]
            if (w <= 0f || inkW <= 0f) continue
            val l = x + boxes[k * 4]
            val r = x + boxes[k * 4 + 2]
            litRamp(l, r - l, at, n, x + wordLeft(i, word), wordWidth(i, word), look, word.letters, word.rtl, style.dp, ramp)
            val sideX = (r - l) / inkW
            val sideY = (boxes[k * 4 + 3] - boxes[k * 4 + 1]) / inkH
            val left = l - room * sideX
            val top = y + boxes[k * 4 + 1] - room * sideY
            val u = blurred.halos[b + 2]
            val v = blurred.halos[b + 3]
            glow.add(left, top, left + w * sideX, top + h * sideY, u, v, u + w * scale, v + h * scale, argb, share, ramp)
        }
    }

    /**
     * The glow of word [i] at a wide [step]: its blurred picture, cut into columns that are as strong as the letters
     * around them are lit and as high as those float.
     */
    private fun addGlow(page: GlyphPage, blurred: GlowPage, step: Int, i: Int, word: LaidWord, argb: Int, share: Float, style: LyricsStyle, x: Float, y: Float) {
        val first = page.firsts[i]
        val last = first + word.units.size - 1
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (k in first..last) {
            if (page.boxes[k * BOX + 2] <= 0f) continue
            left = min(left, boxes[k * 4])
            right = max(right, boxes[k * 4 + 2])
        }
        if (right <= left) return
        if (word.letters) {
            ramp.fromRight = false
            ramp.lo = front(first, word.units.size, look.start)
            ramp.hi = front(first, word.units.size, look.end) + style.dp
        } else {
            litRamp(0f, 0f, 0, 1, wordLeft(i, word), wordWidth(i, word), look, letters = false, word.rtl, style.dp, ramp)
        }
        val allLit = if (ramp.fromRight) ramp.hi <= left else ramp.lo >= right
        val sigma = GlowBlur.sigma(look.glow * style.em)
        val b = (i * GLOW_WHOLE + step) * BOX
        val w = blurred.boxes[b + 2]
        val h = blurred.boxes[b + 3]
        if (w <= 0f) return
        val scale = blurred.scales[step]
        val u = blurred.boxes[b + 4]
        val v = blurred.boxes[b + 5]
        // A letter that swells doesn't make the room around it larger.
        val inked = max(1f - 2 * blurred.rooms[step] / h, 0f)
        val middle = y + word.y + blurred.boxes[b + 1] + h / 2
        val columns = ceil(w / if (allLit) max(2 * sigma, w / 12) else max(sigma, w / 40)).toInt().coerceAtLeast(1)
        var near = first
        var x0 = 0f
        var top0 = 0f
        var bottom0 = 0f
        var u0 = 0f
        var share0 = 0f
        for (c in 0..columns) {
            val across = w * c / columns
            val at = popped(word.x + blurred.boxes[b] + across, pops[i * 3], pops[i * 3 + 1], pops[i * 3 + 2])
            while (near < last && middleOf(near + 1) <= at) near++
            val on = if (near < last && at > middleOf(near)) (at - middleOf(near)) / (middleOf(near + 1) - middleOf(near)) else 0f
            val next = min(near + 1, last)
            val lift = mix(lifts[near], lifts[next], on)
            val half = h / 2 * (1f + (mix(swells[near], swells[next], on) - 1f) * inked)
            val x1 = x + at
            val top1 = middle - lift - half
            val bottom1 = middle - lift + half
            val u1 = u + across * scale
            val share1 = share * if (allLit) 1f else softLight(at, sigma, left, right, ramp)
            if (c > 0) glow.slant(x0, top0, bottom0, u0, x1, top1, bottom1, u1, v, v + h * scale, argb, share0, share1)
            x0 = x1
            top0 = top1
            bottom0 = bottom1
            u0 = u1
            share0 = share1
        }
    }

    private fun middleOf(k: Int) = (boxes[k * 4] + boxes[k * 4 + 2]) / 2

    /** Where the light is once it has gone over [share] of the [n] letters from [first] on. */
    private fun front(first: Int, n: Int, share: Float): Float {
        val i = floor(share * n).toInt().coerceIn(0, n - 1)
        val k = (first + i) * 4
        return boxes[k] + (share * n - i) * (boxes[k + 2] - boxes[k])
    }

    /** Draws what is in [batch], and empties it. */
    private fun flush(canvas: Canvas, batch: QuadBatch, bitmap: Bitmap, shader: BitmapShader) {
        if (batch.count == 0) return
        // The graphics chip can draw them since Android 10.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || !canvas.isHardwareAccelerated) {
            picture.shader = shader
            canvas.drawVertices(
                Canvas.VertexMode.TRIANGLES, batch.count * 8, batch.vertices, 0, batch.textures, 0, batch.colors, 0,
                batch.indices, 0, batch.count * 6, picture,
            )
        } else {
            drawPieces(canvas, batch, bitmap)
        }
        batch.clear()
    }

    /** The same with a drawing for each piece of one strength: a soft edge in [COLUMNS] of them, cut between px of the picture. */
    internal fun drawPieces(canvas: Canvas, batch: QuadBatch, bitmap: Bitmap) {
        for (q in 0 until batch.count) {
            val p = q * 8
            val x0 = batch.vertices[p]
            val x1 = batch.vertices[p + 2]
            val u0 = batch.textures[p]
            val u1 = batch.textures[p + 2]
            if (u1 <= u0) continue
            val perPx = (x1 - x0) / (u1 - u0)
            val first = u0.roundToInt()
            val wide = u1.roundToInt() - first
            val argb = batch.colors[q * 4]
            val a0 = argb ushr 24
            val a1 = batch.colors[q * 4 + 1] ushr 24
            from.top = batch.textures[p + 1].roundToInt()
            from.bottom = batch.textures[p + 5].roundToInt()
            to.top = (batch.vertices[p + 1] + batch.vertices[p + 3]) / 2
            to.bottom = (batch.vertices[p + 5] + batch.vertices[p + 7]) / 2
            pieces.colorFilter = tint(argb)
            val columns = if (a0 == a1) 1 else min(COLUMNS, wide)
            for (c in 0 until columns) {
                from.left = first + wide * c / columns
                from.right = first + wide * (c + 1) / columns
                if (from.right <= from.left) continue
                val on = (((from.left + from.right) / 2f - u0) / (u1 - u0)).coerceIn(0f, 1f)
                pieces.alpha = (a0 + (a1 - a0) * on).roundToInt()
                if (pieces.alpha == 0) continue
                to.left = x0 + (from.left - u0) * perPx
                to.right = x0 + (from.right - u0) * perPx
                canvas.drawBitmap(bitmap, from, to, pieces)
            }
        }
    }

    /** Turns white into [argb], whose strength doesn't count. Null for white. */
    private fun tint(argb: Int): ColorFilter? {
        val color = argb or (0xFF shl 24)
        return if (color == Color.WHITE) null else filter(color)
    }

    private fun filter(color: Int): ColorFilter {
        tints.get(color)?.let { return it }
        // A few at most, but colors that change must not pile up.
        if (tints.size() >= 8) tints.clear()
        return PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN).also { tints.put(color, it) }
    }

    private companion object {
        /** A glow of a smaller radius than this, in dp, isn't drawn. */
        const val LEAST_GLOW = 0.05f
        const val COLUMNS = 8
    }
}
