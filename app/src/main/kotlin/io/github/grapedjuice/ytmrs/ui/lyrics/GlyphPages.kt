package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Shader
import android.text.TextPaint
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How many numbers a piece of a picture has in `boxes`: left, top, width, height, u, v. */
internal const val BOX = 6

/** Free px around each piece of a picture, so that smoothing one doesn't bring in the next. */
internal const val FREE = 2

/** The letters of one [LaidWords], white, emoji in their own colors. */
internal class GlyphPage(
    val bitmap: Bitmap,
    /**
     * [BOX] numbers for each unit: its ink's left and top from its place, which is `word.x + unit.x`, `word.y`; its
     * width and height; where that is in the picture. No width: nothing to see.
     */
    val boxes: FloatArray,
    /** Each word's first unit. */
    val firsts: IntArray,
) {
    val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
}

/** Text that doesn't light, white, emoji in their own colors. [left], [top]: where the text's own corner is in it. */
internal class StillPage(val bitmap: Bitmap, val left: Float, val top: Float) {
    val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
}

/** Where the baseline of [word] is drawn, from its top: on a whole px of its rows, so that letters at rest are sharp. */
internal fun LyricFont.baseline(word: LaidWord): Float = (word.y + ascent).roundToInt() - word.y

/** Draws [unit] of [word] as it is joined and set in its whole group, from [x] on. */
internal fun Canvas.drawUnit(group: LaidGroup, word: LaidWord, unit: LyricUnit, x: Float, baseline: Float, paint: TextPaint) {
    drawTextRun(group.text, word.at + unit.from, word.at + unit.until, 0, group.text.length, x, baseline, word.rtl, paint)
}

/** [LyricFont.paint] in white, for a picture that takes its color as it is drawn. */
internal fun LyricFont.white() = TextPaint(paint).apply { color = Color.WHITE }

/** The room around text while its ink is looked for: accents and slanted letters reach out of their own box. */
internal fun LyricFont.reach(): Int = ceil(size * 0.5f).toInt() + 1

/** Puts pieces side by side in rows, at most [most] wide, with [FREE] px around each. */
internal class Shelves(private val most: Int) {
    var width = 0
        private set
    var height = FREE
        private set
    private var x = FREE
    private var y = FREE

    /** Where the last piece went. */
    var u = 0
        private set
    var v = 0
        private set

    fun put(w: Int, h: Int) {
        if (x > FREE && x + w + FREE > most) {
            x = FREE
            y = height
        }
        u = x
        v = y
        x += w + FREE
        width = max(width, x)
        height = max(height, y + h + FREE)
    }
}

/** How wide a picture may be, if none of its pieces is wider. */
internal const val PAGE_WIDTH = 1024

/** The smallest part of a picture with anything in it. */
internal class Ink {
    var left = 0
    var top = 0
    var right = 0
    var bottom = 0
    val none: Boolean get() = right <= left

    /** Of [pixels], [w] wide and [h] high. */
    fun find(pixels: IntArray, w: Int, h: Int) {
        left = w
        top = h
        right = 0
        bottom = 0
        for (y in 0 until h) {
            val row = y * w
            var first = 0
            while (first < w && pixels[row + first] ushr 24 == 0) first++
            if (first == w) continue
            var last = w - 1
            while (pixels[row + last] ushr 24 == 0) last--
            if (first < left) left = first
            if (last + 1 > right) right = last + 1
            if (y < top) top = y
            bottom = y + 1
        }
    }
}

/** Draws every unit of [body] once. Null if there is nothing to see. For any thread but the main one: it takes some ms. */
internal fun glyphPage(body: LaidWords): GlyphPage? {
    val words = body.rows.words
    val font = body.font
    val firsts = IntArray(words.size)
    var count = 0
    var widest = 0f
    for ((i, word) in words.withIndex()) {
        firsts[i] = count
        count += word.units.size
        for (unit in word.units) widest = max(widest, unit.w)
    }
    if (count == 0) return null
    val reach = font.reach()
    val sheetW = ceil(widest).toInt() + 2 * reach + 1
    val sheetH = ceil(font.height).toInt() + 2 * reach + 1
    val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(sheet)
    val paint = font.white()
    val pixels = IntArray(sheetW * sheetH)
    val base = reach + ceil(font.ascent).toInt()
    val boxes = FloatArray(count * BOX)
    val pieces = arrayOfNulls<IntArray>(count)
    val ink = Ink()
    var k = 0
    for (word in words) {
        val group = body.rows.groups[word.group]
        val down = font.baseline(word) - base
        for (unit in word.units) {
            // Set as far between two px as it is in its row, so that it is as sharp as text drawn there.
            val place = word.x + unit.x
            val part = place - floor(place)
            sheet.eraseColor(Color.TRANSPARENT)
            canvas.drawUnit(group, word, unit, reach + part, base.toFloat(), paint)
            val w = ceil(unit.w).toInt() + 2 * reach + 1
            sheet.getPixels(pixels, 0, w, 0, 0, w, sheetH)
            ink.find(pixels, w, sheetH)
            if (!ink.none) {
                val inkW = ink.right - ink.left
                val inkH = ink.bottom - ink.top
                val piece = IntArray(inkW * inkH)
                for (y in 0 until inkH) System.arraycopy(pixels, (ink.top + y) * w + ink.left, piece, y * inkW, inkW)
                pieces[k] = piece
                val b = k * BOX
                boxes[b] = ink.left - reach - part
                boxes[b + 1] = ink.top + down
                boxes[b + 2] = inkW.toFloat()
                boxes[b + 3] = inkH.toFloat()
            }
            k++
        }
    }
    sheet.recycle()
    val bitmap = page(boxes, pieces) ?: return null
    return GlyphPage(bitmap, boxes, firsts)
}

/** All [pieces] in one picture, each as large as its box in [boxes] says; where it went is written there. Null without any. */
private fun page(boxes: FloatArray, pieces: Array<IntArray?>): Bitmap? {
    var widest = 0
    for (k in pieces.indices) widest = max(widest, boxes[k * BOX + 2].toInt())
    if (widest == 0) return null
    val shelves = Shelves(max(PAGE_WIDTH, widest + 2 * FREE))
    for (k in pieces.indices) {
        if (pieces[k] == null) continue
        val b = k * BOX
        shelves.put(boxes[b + 2].toInt(), boxes[b + 3].toInt())
        boxes[b + 4] = shelves.u.toFloat()
        boxes[b + 5] = shelves.v.toFloat()
    }
    val bitmap = Bitmap.createBitmap(shelves.width, shelves.height, Bitmap.Config.ARGB_8888)
    for (k in pieces.indices) {
        val piece = pieces[k] ?: continue
        val b = k * BOX
        val w = boxes[b + 2].toInt()
        bitmap.setPixels(piece, 0, w, boxes[b + 4].toInt(), boxes[b + 5].toInt(), w, boxes[b + 3].toInt())
    }
    bitmap.prepareToDraw()
    return bitmap
}

/** Draws [body] once. Null if there is nothing to see. */
internal fun stillPage(body: StillText): StillPage? {
    if (body.layout.text.isBlank()) return null
    val reach = body.font.reach()
    val w = ceil(body.width).toInt() + 2 * reach
    val h = ceil(body.height).toInt() + 2 * reach
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.translate(reach.toFloat(), reach.toFloat())
    body.layout.draw(canvas)
    // The layout's paint is everyone's, so its color stays: it is the ink that turns white, and an emoji isn't ink.
    val ink = body.layout.paint.color and 0xFFFFFF
    if (ink != 0xFFFFFF) {
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if (row[x] ushr 24 != 0 && row[x] and 0xFFFFFF == ink) row[x] = row[x] or 0xFFFFFF
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
    }
    bitmap.prepareToDraw()
    return StillPage(bitmap, reach.toFloat(), reach.toFloat())
}

/**
 * The pictures of the lyrics shown. For the main thread; it makes them on another. A picture that is let go of is
 * never recycled: the last frame may still be on its way with it, and it is freed once nothing holds it.
 */
@Stable
internal class LyricsPages(private val scope: CoroutineScope) {
    /** A picture, there or not. [T] is what it is a picture as. */
    private class Entry<T : Any>(val make: () -> T?, val size: (T) -> Int) {
        /** Of its own, so that a picture that comes in draws only its own line again. */
        val picture: MutableState<T?> = mutableStateOf(null)
        var asked = 0L
        var bytes = 0
        var making = false

        /** Made, if only to find that there is nothing to see. */
        var done = false

        fun drop() {
            bytes = 0
            done = false
            picture.value = null
        }

        suspend fun fill() {
            making = true
            try {
                val made = withContext(Dispatchers.Default) {
                    try {
                        make()
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                }
                done = true
                bytes = made?.let(size) ?: 0
                picture.value = made
            } finally {
                making = false
            }
        }
    }

    private val words = HashMap<LaidWords, Entry<GlyphPage>>()
    private val stills = HashMap<StillText, Entry<StillPage>>()
    private val glows = HashMap<LaidWords, Entry<GlowPage>>()

    /** What was asked for last, first what is needed first. */
    private val order = ArrayList<Entry<*>>()
    private var round = 0L
    private var shown: LaidLyrics? = null
    private var workers = 0

    /** Null until it is there. A draw block that reads it runs again when it comes. */
    fun words(body: LaidWords): GlyphPage? = wordsOf(body).picture.value

    fun still(body: StillText): StillPage? = stillOf(body).picture.value

    /** Null, too, as long as nobody asked for its glow with [want]. */
    fun glow(body: LaidWords): GlowPage? = glows[body]?.picture?.value

    private fun wordsOf(body: LaidWords) = words.getOrPut(body) { Entry({ glyphPage(body) }, { it.bitmap.allocationByteCount }) }

    private fun stillOf(body: StillText) = stills.getOrPut(body) { Entry({ stillPage(body) }, { it.bitmap.allocationByteCount }) }

    private fun glowOf(body: LaidWords, em: Float) = glows.getOrPut(body) { Entry({ glowPage(body, em) }, { it.bitmap.allocationByteCount }) }

    /**
     * Makes what is missing for [lines] and the credits, and the glow for [glowing]. The first of those is the line
     * being sung, which goes before all others. What was asked for longest ago goes when there is more than [MOST].
     */
    fun want(laid: LaidLyrics, lines: IntRange, glowing: IntRange) {
        if (laid !== shown) {
            shown = laid
            forgetOthers(laid)
        }
        round++
        order.clear()
        val glows = laid.style.glows
        laid.lines.getOrNull(glowing.first)?.let {
            askWords(it)
            if (glows) askGlow(it, laid.style.em)
        }
        for (i in lines) {
            val line = laid.lines.getOrNull(i) ?: continue
            askWords(line)
            line.roman?.still?.let { ask(stillOf(it.body)) }
            line.translation?.let { ask(stillOf(it.body)) }
        }
        laid.credits?.let { credits ->
            credits.writers?.let { ask(stillOf(it.body)) }
            for (link in credits.links) ask(stillOf(link.text.body))
        }
        if (glows) for (i in glowing) laid.lines.getOrNull(i)?.let { askGlow(it, laid.style.em) }
        trim()
        repeat(min(WORKERS - workers, order.count(::missing))) {
            workers++
            scope.launch { work() }
        }
    }

    /** The lyrics are others now: only what is in them, too, stays. */
    private fun forgetOthers(laid: LaidLyrics) {
        val keep = HashSet<Any>()
        for (line in laid.lines) {
            line.main?.let { keep += it.body }
            line.background?.let { keep += it.body }
            line.roman?.words?.let { keep += it.body }
            line.roman?.still?.let { keep += it.body }
            line.translation?.let { keep += it.body }
        }
        laid.credits?.writers?.let { keep += it.body }
        laid.credits?.links?.forEach { keep += it.text.body }
        forget(words, keep)
        forget(stills, keep)
        forget(glows, keep)
    }

    private fun <K : Any, T : Any> forget(from: HashMap<K, Entry<T>>, keep: Set<Any>) {
        val all = from.entries.iterator()
        while (all.hasNext()) {
            val (body, entry) = all.next()
            if (body in keep) continue
            all.remove()
            entry.drop()
        }
    }

    private fun askWords(line: LaidLine) {
        line.main?.let { ask(wordsOf(it.body)) }
        line.background?.let { ask(wordsOf(it.body)) }
        line.roman?.words?.let { ask(wordsOf(it.body)) }
    }

    private fun askGlow(line: LaidLine, em: Float) {
        line.main?.let { ask(glowOf(it.body, em)) }
        line.background?.let { ask(glowOf(it.body, em)) }
        line.roman?.words?.let { ask(glowOf(it.body, em)) }
    }

    private fun ask(entry: Entry<*>) {
        // Once a round, at its first place.
        if (entry.asked == round) return
        entry.asked = round
        order += entry
    }

    private fun missing(entry: Entry<*>) = !entry.done && !entry.making

    private suspend fun work() {
        try {
            while (true) {
                val next = order.firstOrNull(::missing) ?: return
                next.fill()
                trim()
            }
        } finally {
            workers--
        }
    }

    /** Lets go of the oldest beyond [MOST], never of what is wanted now. */
    private fun trim() {
        var bytes = 0L
        for (e in words.values) bytes += e.bytes
        for (e in stills.values) bytes += e.bytes
        for (e in glows.values) bytes += e.bytes
        while (bytes > MOST) {
            var oldest: Entry<*>? = null
            fun look(e: Entry<*>) {
                if (e.bytes > 0 && e.asked < round && e.asked < (oldest?.asked ?: Long.MAX_VALUE)) oldest = e
            }
            words.values.forEach(::look)
            stills.values.forEach(::look)
            glows.values.forEach(::look)
            val gone = oldest ?: return
            bytes -= gone.bytes
            // Whoever still shows it draws again, and then asks for a new entry.
            words.values.removeAll { it === gone }
            stills.values.removeAll { it === gone }
            glows.values.removeAll { it === gone }
            gone.drop()
        }
    }

    private companion object {
        const val MOST = 32L shl 20
        const val WORKERS = 2
    }
}
