package io.github.grapedjuice.ytmrs.ui.lyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.screens.PHONE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Lyrics drawn from their pictures, looked at px by px. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class QuadPainterTest {
    private val face: Typeface = ApplicationProvider.getApplicationContext<Context>().resources.getFont(R.font.inter_extrabold)
    private val font = lyricFont(face, EM, null)
    private val style = LyricsStyle(EM, 1f, W.toFloat(), RowAlign.Left, 1f, LyricsFaces(face, face, face), null, moves = false, glows = false)
    private val ink = LyricsInk(Color.WHITE, Color.WHITE, 0x80FFFFFF.toInt(), lightPage = false)
    private val painter = QuadPainter()

    private fun word(text: String, start: Double, dur: Double) = LyricToken(text, start, dur)

    private val space = LyricToken(" ", 0.0, 0.0, space = true)

    private fun text(vararg tokens: LyricToken) =
        LaidText(LaidWords(flow(tokens.toList(), PaintMeasure(font), W.toFloat(), EM * LyricEm.ROW, RowAlign.Left, rtl = false), font), X.toFloat(), Y.toFloat())

    /** Its pictures, all there. */
    private fun pages(text: LaidText, style: LyricsStyle = this.style): LyricsPages {
        val laid = LaidLyrics(style, listOf(LaidLine(0, LineTime(10.0, 5.0), RowAlign.Left, H.toFloat(), main = text)), null, wordTimed = true)
        lateinit var pages: LyricsPages
        runBlocking {
            pages = LyricsPages(this)
            pages.want(laid, 0..0, 0..0)
        }
        assertNotNull(pages.words(text.body))
        return pages
    }

    private fun light(t: Double) = LineLight().also {
        it.t = t
        it.start = 10.0
        it.selected = true
        it.on = true
        it.scale = 1f
        it.moves = false
    }

    private fun drawn(on: Int = Color.BLACK, draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(on)
            draw(Canvas(it))
        }

    private fun Bitmap.greens() = IntArray(W * H).also { getPixels(it, 0, W, 0, 0, W, H) }.map { Color.green(it) }

    /** How much of each px the letters cover, 0 to 1. */
    private fun coverage(text: LaidText, pages: LyricsPages) =
        drawn { painter.words(it, text, pages, null, style, ink, 1f, 1f, 0f) }.greens().map { it / 255f }.toFloatArray()

    private fun List<Int>.most(from: Float, until: Float) = (0 until W * H).filter { it % W >= from && it % W < until }.maxOf { this[it] }

    @Test
    fun unsungWordsAreThirtyPercentOfTheirColor() {
        val text = text(word("HH", 10.0, 1.0))
        val pages = pages(text)
        val onBlack = drawn { painter.words(it, text, pages, null, style, ink, LyricAlpha.UNSUNG, 1f, 0f) }
        assertEquals(0.30f * 255, onBlack.greens().max().toFloat(), 1f)
        val on = Color.rgb(100, 60, 0)
        val covered = coverage(text, pages).indexOfFirst { it == 1f }
        val px = drawn(on) { painter.words(it, text, pages, null, style, ink, LyricAlpha.UNSUNG, 1f, 0f) }.getPixel(covered % W, covered / W)
        assertEquals(100 + 155 * 0.3f, Color.red(px).toFloat(), 1.5f)
        assertEquals(60 + 195 * 0.3f, Color.green(px).toFloat(), 1.5f)
        assertEquals(255 * 0.3f, Color.blue(px).toFloat(), 1.5f)
    }

    /** Nothing jumps when the pictures come in. */
    @Test
    fun aPictureIsWhereTheTextWas() {
        val text = text(word("Hey", 10.0, 1.0), space, word("you", 11.0, 1.0))
        val none = LyricsPages(CoroutineScope(Dispatchers.Unconfined))
        assertNull(none.words(text.body))
        val before = drawn { painter.words(it, text, none, null, style, ink, 1f, 1f, 0f) }.greens()
        val after = drawn { painter.words(it, text, pages(text), null, style, ink, 1f, 1f, 0f) }.greens()
        assertEquals(255, before.max())
        // To the px: its left, top and bottom.
        fun edges(seen: List<Int>) = seen.indices.filter { seen[it] > 128 }.let { on -> listOf(on.minOf { it % W }, on.minOf { it / W }, on.maxOf { it / W }) }
        assertEquals(edges(before), edges(after))
        val off = before.indices.sumOf { abs(before[it] - after[it]) }.toFloat()
        assertTrue("$off of ${before.sum()}", off < before.sum() * 0.1f)
    }

    @Test
    fun aWordHalfSungIsLitUpToThere() {
        val text = text(word("HHHH", 10.0, 1.0))
        val pages = pages(text)
        // The edge goes from 1.8 letters in to 2.2.
        val seen = drawn { painter.words(it, text, pages, light(10.55), style, ink, LyricAlpha.UNSUNG, 1f, 0f) }.greens()
        val letters = text.body.rows.words[0].units
        assertEquals(4, letters.size)
        fun most(i: Int, from: Float, until: Float) = seen.most(X + letters[i].x + letters[i].w * from, X + letters[i].x + letters[i].w * until)
        assertEquals(255, most(0, 0f, 1f))
        assertEquals(255, most(1, 0f, 0.5f))
        assertTrue("${most(1, 0.8f, 1f)}", most(1, 0.8f, 1f) in 120..254)
        assertEquals(77f, most(2, 0.4f, 1f).toFloat(), 1f)
        assertEquals(77f, most(3, 0f, 1f).toFloat(), 1f)
    }

    /**
     * Two words side by side glow, each in its own strength: as white letters at half their strength, blurred by half the
     * radius and drawn over each other would. That also means that no glow ends at the edge of its picture.
     */
    @Test
    fun wordsGlowAsTheDesktopsDo() {
        val text = text(word("HO", 10.0, 0.05), space, word("OH", 10.1, 0.05))
        val glows = style.copy(glows = true)
        val pages = pages(text, glows)
        assertNotNull(pages.glow(text.body))
        val seen = drawn { painter.words(it, text, pages, light(10.2), glows, ink, 0f, 1f, 0f) }.greens()
        val all = coverage(text, pages)
        val words = text.body.rows.words
        val between = X + (words[0].w + words[1].x) / 2
        val clear = FloatArray(W * H) { 1f }
        for ((i, e) in listOf(0.2, 0.1).withIndex()) {
            val own = FloatArray(W * H) { if ((it % W < between) == (i == 0)) all[it] else 0f }
            val blurred = own.copyOf()
            GlowBlur.blur(blurred, W, H, glowRadius(e, LyricSeconds.GLOW_LEAST, LyricEm.GLOW) * EM / 2)
            for (p in clear.indices) clear[p] *= (1 - blurred[p] * 128 / 255) * (1 - own[p])
        }
        for (p in clear.indices) assertEquals("at ${p % W}, ${p / W}", (1 - clear[p]) * 255, seen[p].toFloat(), 9f)
        // And there is one: a few px over the letters, and nothing at the edges of the view.
        val top = all.indices.first { all[it] > 0.5f } / W
        assertTrue((0 until W).maxOf { seen[(top - 4) * W + it] } > 8)
        assertEquals(0, (0 until W).maxOf { seen[it] })
    }

    /**
     * A glow gets thinner until it is a line around the letters, which has not faded; and it goes where they go as they
     * float, swell and pop. Drawn without it, blurred and laid under itself, a word shows what there should be.
     */
    @Test
    fun aGlowStaysAroundItsLetters() {
        val glows = style.copy(glows = true)
        for (dur in listOf(0.4, 2.0)) {
            val text = text(word("HOLD", 10.0, dur))
            val pages = pages(text, glows)
            for (share in listOf(0.2, 0.45, 0.6, 0.75, 0.9)) {
                val e = share * maxOf(dur * LyricShare.GLOW_LENGTH, LyricSeconds.GLOW_LEAST)
                val light = light(10.0 + e).also { it.moves = true }
                val radius = glowRadius(e, maxOf(dur * LyricShare.GLOW_LENGTH, LyricSeconds.GLOW_LEAST), LyricEm.GLOW) * EM
                if (radius <= 0.05f) continue
                val own = drawn { painter.words(it, text, pages, light, style, ink, 0f, 1f, 0f) }.greens().map { it / 255f }.toFloatArray()
                val seen = drawn { painter.words(it, text, pages, light, glows, ink, 0f, 1f, 0f) }.greens()
                val blurred = own.copyOf()
                GlowBlur.blur(blurred, W, H, GlowBlur.sigma(radius))
                for (p in own.indices) {
                    val want = 1 - (1 - blurred[p] * 128 / 255) * (1 - own[p])
                    assertEquals("$dur long, $e in, at ${p % W}, ${p / W}", want * 255, seen[p].toFloat(), 22f)
                }
                // And it is there: what is missing without it is much more than that.
                assertTrue("$dur long, $e in", own.indices.maxOf { seen[it] - own[it] * 255 } > 25)
            }
        }
    }

    /** A glow goes along with the light: there is none yet around letters that aren't lit. */
    @Test
    fun theGlowFollowsTheLight() {
        val text = text(word("HHHHHH", 10.0, 0.6))
        val glows = style.copy(glows = true)
        val seen = drawn { painter.words(it, text, pages(text, glows), light(10.2), glows, ink, 0f, 1f, 0f) }.greens()
        val w = text.body.rows.words[0].w
        assertTrue(seen.most(X - 4f, X.toFloat()) > 10)
        assertTrue(seen.most(X + w * 0.8f, X + w + EM) <= 1)
    }

    @Test
    fun emojiKeepTheirColors() {
        val plain = text(word("H", 10.0, 1.0)).body
        val word = plain.rows.words[0]
        val unit = word.units[0]
        val own = LaidWord(
            word.text, word.start, word.dur, word.background, word.group, word.at, word.rtl, word.letters,
            arrayOf(LyricUnit(unit.from, unit.until, unit.x, unit.w, colored = true)), word.waves, word.w, word.h,
        ).also { it.y = word.y }
        val text = LaidText(LaidWords(WordRows(arrayOf(own), plain.rows.groups, 1, plain.rows.width, plain.rows.height), font), X.toFloat(), Y.toFloat())
        val dark = ink.copy(text = Color.BLACK, lit = Color.BLACK)
        // White in the picture, white on the screen, whatever the ink is.
        assertEquals(77f, drawn { painter.words(it, text, pages(text), null, style, dark, LyricAlpha.UNSUNG, 1f, 0f) }.greens().max().toFloat(), 1f)
    }

    /** On older phones the letters go out one by one, the soft edge in steps. */
    @Test
    fun pieceByPieceItLooksTheSame() {
        val page = glyphPage(text(word("H", 10.0, 1.0)).body)!!
        val batch = QuadBatch()
        val w = page.boxes[2]
        val h = page.boxes[3]
        val u = page.boxes[4]
        val v = page.boxes[5]
        batch.add(50f, 40f, 50f + w, 40f + h, u, v, u + w, v + h, Color.WHITE, 1f, Ramp().also {
            it.lo = 50f
            it.hi = 50f + w
        })
        val pieces = drawn { painter.drawPieces(it, batch, page.bitmap) }.greens()
        val whole = drawn {
            it.drawVertices(
                Canvas.VertexMode.TRIANGLES, batch.count * 8, batch.vertices, 0, batch.textures, 0, batch.colors, 0,
                batch.indices, 0, batch.count * 6, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { shader = page.shader },
            )
        }.greens()
        assertTrue(whole.max() > 200)
        for (p in whole.indices) assertEquals("at ${p % W}, ${p / W}", whole[p].toFloat(), pieces[p].toFloat(), 22f)
    }

    private companion object {
        const val EM = 60f
        const val W = 420
        const val H = 180
        const val X = 40
        const val Y = 50
    }
}
