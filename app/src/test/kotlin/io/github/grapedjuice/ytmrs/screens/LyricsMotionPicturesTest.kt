package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.UnisonCredit
import io.github.grapedjuice.ytmrs.ui.Follow
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.lyrics.CreditText
import io.github.grapedjuice.ytmrs.ui.lyrics.CreditTexts
import io.github.grapedjuice.ytmrs.ui.lyrics.LaidLine
import io.github.grapedjuice.ytmrs.ui.lyrics.LaidLyrics
import io.github.grapedjuice.ytmrs.ui.lyrics.LaidPill
import io.github.grapedjuice.ytmrs.ui.lyrics.LaidText
import io.github.grapedjuice.ytmrs.ui.lyrics.LineLight
import io.github.grapedjuice.ytmrs.ui.lyrics.LineShaper
import io.github.grapedjuice.ytmrs.ui.lyrics.LineTime
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricAlpha
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricDp
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricEm
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricShare
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricSize
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsCredits
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsFaces
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsFont
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsInk
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsLine
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsPages
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsStage
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsStyle
import io.github.grapedjuice.ytmrs.ui.lyrics.NoteLook
import io.github.grapedjuice.ytmrs.ui.lyrics.NotePainter
import io.github.grapedjuice.ytmrs.ui.lyrics.PlainLyrics
import io.github.grapedjuice.ytmrs.ui.lyrics.QuadPainter
import io.github.grapedjuice.ytmrs.ui.lyrics.RowAlign
import io.github.grapedjuice.ytmrs.ui.lyrics.creditTexts
import io.github.grapedjuice.ytmrs.ui.lyrics.drawLyricsLine
import io.github.grapedjuice.ytmrs.ui.lyrics.rememberLyricsInk
import io.github.grapedjuice.ytmrs.ui.lyrics.step
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * How a line of lyrics looks at fixed times, with all that can be under it, measured and in pictures. The lyrics are
 * made up. Brightness is of white letters on black: 255 is fully lit.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LyricsMotionPicturesTest {
    @get:Rule
    val screen = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dark = LyricsInk(text = WHITE, lit = WHITE, glow = 0x80FFFFFF.toInt(), lightPage = false)
    private val lightPage = LyricsInk(text = BLACK, lit = BLACK, glow = 0, lightPage = true)

    @After
    fun reset() {
        scope.cancel()
        uiFont = null
    }

    // ------------------------------------------------------------------ setting out

    private fun face(id: Int): Typeface = ResourcesCompat.getFont(context, id)!!

    private fun style(width: Float = 411f - 2 * LyricDp.MARGIN, align: RowAlign = RowAlign.Left, glows: Boolean = true): LyricsStyle {
        val dp = context.resources.displayMetrics.density
        return LyricsStyle(
            em = LyricSize.text(width, 1f, 1f) * dp, dp = dp, width = width * dp, align = align, spacing = 1f,
            faces = LyricsFaces(face(R.font.inter_extrabold), face(R.font.inter_semibold), face(R.font.inter_regular)),
            language = null, glows = glows,
        )
    }

    /** Lyrics laid out, with every picture of them made. */
    private inner class Song(val lines: List<LyricLine>, val style: LyricsStyle = style(), sync: LyricsSync = LyricsSync.Word, credits: CreditTexts? = null, ready: Boolean = true) {
        val laid: LaidLyrics = LineShaper(style).shape(
            Lyrics(lines, sync, if (sync == LyricsSync.Word) LyricsProvider.BetterRich else LyricsProvider.BetterSynced),
            sync, romanization = true, translation = { it.translations.values.firstOrNull() }, credits = credits,
        )
        val pages = LyricsPages(scope)
        val painter = QuadPainter()

        init {
            if (ready) {
                pages.want(laid, laid.lines.indices, laid.lines.indices)
                val until = System.currentTimeMillis() + 20_000
                while (!there()) {
                    check(System.currentTimeMillis() < until) { "The letters' pictures were not made" }
                    Thread.sleep(5)
                    shadowOf(Looper.getMainLooper()).idle()
                }
            }
        }

        private fun there() = laid.lines.all { line ->
            listOfNotNull(line.main, line.background, line.roman?.words).all { pages.words(it.body) != null && (!style.glows || pages.glow(it.body) != null) } &&
                listOfNotNull(line.translation, line.roman?.still).all { pages.still(it.body) != null }
        } && (listOfNotNull(laid.credits?.writers) + laid.credits?.links.orEmpty().map { it.text }).all { pages.still(it.body) != null }

        fun line(i: Int = 0): LaidLine = laid.lines[i]

        /** Line [i] on black (white on a light page), as it stands at song time [t], or [since] seconds after its end. */
        fun drawn(i: Int = 0, t: Double = -10.0, since: Double = -1.0, ink: LyricsInk = dark, mark: Float = 0f, picking: Boolean = false): Bitmap {
            val line = line(i)
            val bitmap = Bitmap.createBitmap(ceil(style.width).toInt(), line.height.toInt(), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(if (ink.lightPage) WHITE else BLACK)
            val light = LineLight().apply { stand(line.time, t, since) }
            CanvasDrawScope().draw(Density(style.dp), LayoutDirection.Ltr, Canvas(android.graphics.Canvas(bitmap)), Size(bitmap.width.toFloat(), bitmap.height.toFloat())) {
                drawLyricsLine(line, light, pages, painter, style, ink, LyricAlpha.UNSUNG, mark, picking, line.note?.let { NotePainter(it) }, NoteLook())
            }
            return bitmap
        }
    }

    /** As the line stands at song time [t] while playing, or, with [since], that long after its end. */
    private fun LineLight.stand(line: LineTime, t: Double, since: Double) {
        selected = false
        on = false
        exitFor = -1.0
        // Nothing follows for a second, so that a break is seen full.
        val next = line.end + 1.0
        if (since < 0.0) {
            step(line, next, t, 0.0, playing = true, jumped = false, moves = true)
        } else {
            step(line, next, next - 0.01, 0.0, playing = true, jumped = false, moves = true)
            step(line, next, next + 0.01, 0.0, playing = true, jumped = false, moves = true)
            step(line, next, next + 0.01 + since, since, playing = true, jumped = false, moves = true)
        }
        roman = 1f
        translation = 1f
    }

    private fun words(start: Int, each: Int, text: String, background: Boolean = false) =
        text.split(' ').mapIndexed { i, w -> LyricWord(start + i * each, start + (i + 1) * each, "$w ", background) }

    /** Four words of a second each. */
    private fun line(
        start: Int = 10_000, text: String = "Harbor lights over water", agent: String? = null, roman: String? = null, timed: Boolean = false,
        translation: String? = null, background: String? = null,
    ) = LyricLine(
        startMs = start, endMs = start + 4_000, text = text,
        words = words(start, 1_000, text) + background?.let { words(start + 2_000, 500, it, background = true) }.orEmpty(),
        agent = agent, romanization = roman, romanWords = if (timed && roman != null) words(start, 1_000, roman) else emptyList(),
        translations = if (translation == null) emptyMap() else mapOf("en" to translation),
    )

    private fun pause(start: Int = 10_000) = LyricLine(startMs = start, endMs = start + 8_000, text = "", instrumental = true)

    // ------------------------------------------------------------------ measuring

    private fun Bitmap.level(x: Int, y: Int): Int = getPixel(x.coerceIn(0, width - 1), y.coerceIn(0, height - 1)) and 0xFF

    /** The brightest there is in a box. */
    private fun Bitmap.most(left: Float, top: Float, right: Float, bottom: Float): Int {
        var most = 0
        for (y in top.toInt()..bottom.toInt()) for (x in left.toInt()..right.toInt()) most = max(most, level(x, y))
        return most
    }

    private fun Bitmap.count(over: Int): Int {
        var n = 0
        for (y in 0 until height) for (x in 0 until width) if (level(x, y) > over) n++
        return n
    }

    /** The brightest there is in word [i] of [text]. */
    private fun Bitmap.word(text: LaidText, i: Int): Int {
        val w = text.body.rows.words[i]
        return most(text.x + w.x, text.y + w.y, text.x + w.x + w.w, text.y + w.y + w.h)
    }

    /** The first row from the top with something seen in it, in the columns of the first letter of [text]. */
    private fun Bitmap.top(text: LaidText): Int {
        val w = text.body.rows.words[0]
        val from = (text.x + w.x).toInt()
        val to = (text.x + w.x + w.units[0].w).toInt()
        return (0 until height).first { y -> (from..to).any { x -> level(x, y) > 40 } }
    }

    private fun close(what: String, share: Float, found: Int, within: Int = 6) =
        assertTrue("$what: ${share * 255} wanted, $found found", abs(share * 255 - found) <= within)

    // ------------------------------------------------------------------ the words

    @Test
    fun `words light one after the other, and fade together`() {
        val set = Song(listOf(line()))
        val main = set.line().main!!
        close("before", 0.30f, set.drawn(t = 9.0).word(main, 0))
        // Well into the third word: two are sung, the last is far from any light.
        val mid = set.drawn(t = 12.4)
        close("sung", 1f, mid.word(main, 0))
        close("sung", 1f, mid.word(main, 1))
        val settled = set.drawn(t = 14.9)
        for (i in 0..3) close("word $i at the end", 1f, settled.word(main, i))
        val early = set.drawn(t = 10.05)
        close("the last word, as the first begins", 0.30f, early.word(main, 3))
        // The lit words fade over the unsung ones: 0.1976 of them is left after a quarter of a second.
        close("fading", 0.30f + 0.70f * 0.1976f, set.drawn(since = 0.25).word(main, 0))
        close("over", 0.30f, set.drawn(since = 0.6).word(main, 0))
    }

    @Test
    fun `a letter floats up, and settles a little above its place`() {
        val set = Song(listOf(line(text = "Tall lights over water")), style(glows = false))
        val main = set.line().main!!
        val em = set.style.em
        val rest = set.drawn(t = 7.0).top(main)
        val crest = rest - set.drawn(t = 10.35).top(main)
        val settled = rest - set.drawn(t = 12.0).top(main)
        assertTrue("up by $crest of ${LyricEm.LIFT * em}", abs(crest - LyricEm.LIFT * em) <= 1.6f)
        assertTrue("stays up by $settled of ${LyricEm.SETTLE * em}", abs(settled - LyricEm.SETTLE * em) <= 1.6f)
        assertTrue("back in its place once the line is over", abs(rest - set.drawn(since = 0.1).top(main)) <= 1)
    }

    @Test
    fun `a line without word times lights word after word too`() {
        val set = Song(listOf(LyricLine(10_000, 14_000, "Paper kites all morning")), sync = LyricsSync.Line)
        val main = set.line().main!!
        val soon = set.drawn(t = 10.08)
        assertTrue(soon.word(main, 0) > soon.word(main, 3))
        close("the last word", 0.30f, soon.word(main, 3))
        close("all of it", 1f, set.drawn(t = 11.5).word(main, 3))
    }

    @Test
    fun `without pictures yet, the text is there, unsung and in the same place`() {
        val lines = listOf(line(roman = "habaa raitsu", translation = "The port is lit"))
        val with = Song(lines).drawn(t = 7.0)
        val without = Song(lines, ready = false).drawn(t = 12.0)
        val main = Song(lines).line().main!!
        close("unsung", 0.30f, without.word(main, 0))
        assertTrue(abs(with.top(main) - without.top(main)) <= 1)
        val a = with.count(40)
        val b = without.count(40)
        assertTrue("$a and $b pixels", abs(a - b) < a / 10)
    }

    @Test
    fun `background vocals have a smaller row of their own, and light too`() {
        val set = Song(listOf(line(background = "(over water)")))
        val line = set.line()
        val back = line.background!!
        assertEquals(LyricEm.BACKGROUND * set.style.em, back.body.font.size, 0.01f)
        assertTrue(back.y >= line.main!!.y + line.main.body.rows.height)
        close("unsung", 0.30f * 0.78f, set.drawn(t = 9.0).word(back, 0))
        close("sung", 1f, set.drawn(t = 13.9).word(back, 0))
    }

    // ------------------------------------------------------------------ under the line

    /** What the pill has to measure, whatever is in it. */
    private fun measured(pill: LaidPill, textW: Float, textH: Float, style: LyricsStyle) {
        assertEquals("width", textW + 2 * (LyricEm.PILL_X * style.em + style.dp), pill.w, 1.5f)
        assertEquals("height", textH + 2 * (LyricEm.PILL_Y * style.em + style.dp), pill.h, 1.5f)
        assertEquals("corners", LyricEm.PILL_RADIUS * style.em, pill.radius, 0.01f)
    }

    /** The pill's fill, beside its text, and its outline, at the top. */
    private fun seen(what: String, bitmap: Bitmap, pill: LaidPill, style: LyricsStyle) {
        close("$what: fill", 0.05f, bitmap.level((pill.x + 0.12f * style.em).toInt(), (pill.y + pill.h / 2).toInt()), within = 2)
        // Beside the fill, not over it: it would be half as strong again.
        close("$what: outline", 0.10f, bitmap.most(pill.x + pill.w / 2 - 2, pill.y, pill.x + pill.w / 2 + 2, pill.y + style.dp), within = 3)
        assertEquals("$what: nothing above it", 0, bitmap.level((pill.x + pill.w / 2).toInt(), (pill.y - 3).toInt()))
    }

    @Test
    fun `romanization is in its pill, as strong on a sung line as on any other`() {
        val set = Song(listOf(line(text = "Aa bb cc dd", roman = "habaa raitsu", translation = "The port is lit")))
        val line = set.line()
        val pill = line.roman!!
        val still = pill.still!!
        assertNull(pill.words)
        measured(pill, still.body.width, still.body.height, set.style)
        val main = line.main!!
        assertEquals("room above it", main.body.rows.height + set.style.pad + LyricEm.DECO_GAP * set.style.em, pill.y, 1.5f)
        for ((what, t) in listOf("unsung" to 7.0, "sung" to 14.9)) {
            val bitmap = set.drawn(t = t)
            seen(what, bitmap, pill, set.style)
            close("$what: its text", 0.60f + 0.40f * 0.05f, bitmap.most(still.x, still.y, still.x + still.body.width, still.y + still.body.height))
            val under = line.translation!!
            close("$what: translation", 0.60f, bitmap.most(under.x, under.y, under.x + under.body.width, under.y + under.body.height))
            assertEquals("$what: no pill around the translation", 0, bitmap.level((under.x - 4).toInt(), (under.y + under.body.height / 2).toInt()))
        }
    }

    @Test
    fun `timed romanization lights word by word inside the pill`() {
        val set = Song(listOf(line(text = "Aa bb cc dd", roman = "ha baa rai tsu", timed = true)))
        val pill = set.line().roman!!
        val text = pill.words!!
        assertNull(pill.still)
        measured(pill, text.body.rows.width, text.body.rows.height, set.style)
        val before = set.drawn(t = 7.0)
        seen("unsung", before, pill, set.style)
        close("unsung", 0.30f + 0.70f * 0.05f, before.word(text, 0))
        val mid = set.drawn(t = 11.4)
        close("sung", 1f, mid.word(text, 0))
        close("not yet", 0.30f + 0.70f * 0.05f, mid.word(text, 3))
    }

    @Test
    fun `a long romanization goes on two rows in one pill`() {
        val set = Song(listOf(line(roman = "habaa raitsu oobaa uootaa, soshite mata asa ga kuru made", timed = false)))
        val pill = set.line().roman!!
        val still = pill.still!!
        assertTrue(still.body.layout.lineCount >= 2)
        measured(pill, still.body.width, still.body.height, set.style)
        assertTrue(pill.w <= set.style.rowWidth + 1f)
        seen("two rows", set.drawn(t = 7.0), pill, set.style)
    }

    @Test
    fun `on a light page the ink is stronger and the pill is not`() {
        val set = Song(listOf(line(text = "Aa bb cc dd", roman = "habaa raitsu")))
        val pill = set.line().roman!!
        val bitmap = set.drawn(t = 7.0, ink = lightPage)
        close("fill", 0.95f, bitmap.level((pill.x + 0.12f * set.style.em).toInt(), (pill.y + pill.h / 2).toInt()), within = 2)
        // The whole px in the middle of the line, at the left.
        close("outline", 0.90f, bitmap.level((pill.x + set.style.dp / 2).toInt(), (pill.y + pill.h / 2).toInt()), within = 3)
        val word = set.line().main!!.let { it to it.body.rows.words[0] }
        var least = 255
        for (y in 0 until word.second.h.toInt()) for (x in 0 until word.second.w.toInt()) {
            least = minOf(least, bitmap.level((word.first.x + word.second.x).toInt() + x, (word.first.y + word.second.y).toInt() + y))
        }
        close("words", 1f - (0.30f + 0.70f * 0.22f), least)
    }

    // ------------------------------------------------------------------ sides, breaks, picking

    @Test
    fun `singers are on their own sides`() {
        val set = Song(listOf(line(agent = "v1", text = "Aa bb"), line(20_000, agent = "v2", text = "Cc dd", roman = "sii"), line(30_000, agent = "v1000", text = "Ee ff")))
        val edge = set.style.inset + set.style.rowWidth
        assertEquals(listOf(RowAlign.Left, RowAlign.Right, RowAlign.Center), set.laid.lines.map { it.align })
        assertEquals(set.style.inset, set.line(0).left, 1.5f)
        assertEquals(edge, set.line(1).right, 1.5f)
        val pill = set.line(1).roman!!
        assertEquals(edge, pill.x + pill.w, 1.5f)
        assertEquals(set.style.inset + set.style.rowWidth / 2, (set.line(2).left + set.line(2).right) / 2, 1.5f)
    }

    @Test
    fun `the note of a break fills from below`() {
        val set = Song(listOf(pause()))
        val line = set.line()
        val note = line.note!!
        assertEquals(set.style.em, note.side, 0.01f)
        assertEquals(set.style.inset - LyricEm.NOTE_OUT * set.style.em, note.x, 0.5f)
        val rest = set.drawn(t = 7.0)
        close("at rest", 0.30f, rest.most(note.x, note.y, note.x + note.side, note.y + note.side))
        val all = rest.count(60)
        assertEquals("nothing lit at its start", 0, set.drawn(t = 10.0).count(200))
        val some = set.drawn(t = 13.2)
        val part = some.count(200) / all.toFloat()
        assertTrue("$part of it at 40%", part in 0.15f..0.75f)
        val stem = (note.x + note.side * 13f / 24f).toInt()
        assertTrue("dark at the top", some.level(stem, (note.y + note.side * 5f / 24f).toInt()) < 200)
        val full = set.drawn(t = 18.0).count(200) / all.toFloat()
        assertTrue("$full of it at the end", full > 0.93f)
        // A blur a fifth of its size wide: a sixth of it away from the note's head there still is some light.
        val glow = set.drawn(t = 18.0).level((note.x + note.side * 2f / 24f).toInt(), (note.y + note.side * 17f / 24f).toInt())
        assertTrue("a glow of $glow beside it", glow in 6..40)
        assertEquals("none while lines are picked", 0, set.drawn(t = 18.0, picking = true).count(200))
        val fading = set.drawn(since = 0.25)
        close("fading", 0.30f + 0.70f * 0.1976f, fading.level((note.x + note.side * 10f / 24f).toInt(), (note.y + note.side * 17f / 24f).toInt()), within = 24)
    }

    @Test
    fun `picking lights the picked line whole and marks it`() {
        val set = Song(listOf(line()))
        val line = set.line()
        val main = line.main!!
        val not = set.drawn(t = 13.9, picking = true)
        close("not picked", 0.30f, not.word(main, 0))
        val picked = set.drawn(t = 7.0, picking = true, mark = 1f)
        close("picked", 1f, picked.word(main, 3))
        val beside = (line.left - 5 * set.style.dp).toInt()
        close("its mark", 0.12f, picked.level(beside, (line.height / 2).toInt()), within = 3)
        assertEquals(0, not.level(beside, (line.height / 2).toInt()))
    }

    // ------------------------------------------------------------------ on the screen

    @Composable
    private fun Stage(set: Song, stage: LyricsStage, picked: List<Int>? = null, onLine: (Int) -> Unit = {}, onHold: ((Int) -> Unit)? = null) {
        val ink = rememberLyricsInk()
        Column(Modifier.padding(horizontal = LyricDp.MARGIN.dp)) {
            for (line in set.laid.lines) {
                val scale = stage.light(line.index).scale
                LyricsLine(
                    line, stage, set.pages, set.painter, set.style, ink,
                    dim = remember { mutableFloatStateOf(LyricAlpha.UNSUNG) }, mark = remember { mutableFloatStateOf(if (picked != null && line.index in picked) 1f else 0f) },
                    picked = picked?.let { line.index in it }, onClick = { onLine(line.index) }, onHold = onHold?.let { hold -> { hold(line.index) } },
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(line.align.ordinal / 2f, 0.5f)
                    },
                )
            }
            set.laid.credits?.let { LyricsCredits(it, stage, set.pages, set.painter, set.style, ink) }
        }
    }

    /** Every line at its own time: the song time, or how long ago it ended. */
    private fun stage(set: Song, at: List<Pair<Double, Double>>, t: Double = 0.0) = LyricsStage(Follow()).apply {
        lay(set.laid, 2_000f, LyricShare.ANCHOR, t)
        at.forEachIndexed { i, (time, since) -> light(i).stand(set.line(i).time, time, since) }
    }

    private fun mode(mode: LookMode) {
        context.getSharedPreferences("look", Context.MODE_PRIVATE).edit().putString("mode", mode.name).commit()
    }

    private fun picture(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    /** The same line before, in the middle of a word, at the crest of a letter's float, settled and fading out. */
    private fun times(style: LookStyle, mode: LookMode) {
        val set = Song(List(5) { line(10_000 + it * 10_000) })
        val stage = stage(set, listOf(7.0 to -1.0, 21.5 to -1.0, 30.35 to -1.0, 44.9 to -1.0, 0.0 to 0.15))
        mode(mode)
        screen.show(style) { Stage(set, stage) }
        picture("lyrics_times_${style.id}_${mode.name.lowercase()}")
    }

    /** Always black. */
    @Test
    fun timesAeri() = times(LookStyle.Aeri, LookMode.Dark)

    @Test
    fun timesMaterialDark() = times(LookStyle.Material, LookMode.Dark)

    @Test
    fun timesMaterialLight() = times(LookStyle.Material, LookMode.Light)

    @Test
    fun timesGlassDark() = times(LookStyle.Glass, LookMode.Dark)

    @Test
    fun timesGlassLight() = times(LookStyle.Glass, LookMode.Light)

    /** The pill: plain on an unsung and a sung line, timed on both, and on two rows; one with a translation. */
    private fun pills(style: LookStyle, mode: LookMode) {
        val lines = listOf(
            line(10_000, "Aa bb cc dd", roman = "habaa raitsu"),
            line(20_000, "Aa bb cc dd", roman = "habaa raitsu", translation = "The port is lit"),
            line(30_000, "Aa bb cc dd", roman = "ha baa rai tsu", timed = true),
            line(40_000, "Aa bb cc dd", roman = "ha baa rai tsu", timed = true),
            line(50_000, "Aa bb cc dd", roman = "habaa raitsu oobaa uootaa, soshite mata asa ga kuru made"),
        )
        val set = Song(lines)
        val stage = stage(set, listOf(7.0 to -1.0, 22.5 to -1.0, 7.0 to -1.0, 42.5 to -1.0, 7.0 to -1.0))
        mode(mode)
        screen.show(style) { Stage(set, stage) }
        picture("lyrics_pills_${style.id}_${mode.name.lowercase()}")
    }

    @Test
    fun pillsAeri() = pills(LookStyle.Aeri, LookMode.Dark)

    @Test
    fun pillsMaterialLight() = pills(LookStyle.Material, LookMode.Light)

    @Test
    fun pillsMaterialDark() = pills(LookStyle.Material, LookMode.Dark)

    @Test
    fun pillsGlassDark() = pills(LookStyle.Glass, LookMode.Dark)

    @Test
    fun pillsGlassLight() = pills(LookStyle.Glass, LookMode.Light)

    @Test
    fun duetAndBackground() {
        val set = Song(
            listOf(
                line(10_000, agent = "v1"), line(20_000, "Paper kites all morning", agent = "v2", roman = "peepaa kaito"),
                line(30_000, "Together now again", agent = "v1000"), line(40_000, agent = "v2", background = "(over water)"),
            ),
        )
        val stage = stage(set, listOf(12.4 to -1.0, 22.4 to -1.0, 7.0 to -1.0, 42.7 to -1.0))
        screen.show { Stage(set, stage) }
        picture("lyrics_duet")
    }

    /** The note at the start, at 40% and at the end. */
    @Test
    fun breaks() {
        val set = Song(List(3) { pause(10_000 + it * 10_000) })
        val stage = stage(set, listOf(10.0 to -1.0, 23.2 to -1.0, 38.0 to -1.0))
        screen.show { Stage(set, stage) }
        picture("lyrics_breaks")
    }

    @Test
    fun `lines are told, picked and tapped`() {
        val set = Song(listOf(line(translation = "The port is lit"), pause(20_000)))
        val stage = stage(set, listOf(7.0 to -1.0, 7.0 to -1.0))
        val taps = mutableListOf<Int>()
        val holds = mutableListOf<Int>()
        screen.show { Stage(set, stage, picked = listOf(0), onLine = { taps += it }, onHold = { holds += it }) }
        val first = screen.onNodeWithText("Harbor lights over water", substring = true)
        first.assertIsSelected().assertHasClickAction().performClick()
        first.performTouchInput { longClick() }
        screen.onNodeWithContentDescription(context.getString(R.string.lyrics_break)).performClick()
        assertEquals(listOf(0, 1), taps)
        assertEquals(listOf(0), holds)
    }

    // ------------------------------------------------------------------ credits and plain lyrics

    private val unison = UnisonCredit("made-up", "Sam Example", "sam")

    /** What the credits of these say, read as the app does. */
    private fun texts(vararg all: Lyrics): List<CreditTexts?> {
        val read = mutableListOf<CreditTexts?>()
        screen.show {
            read.clear()
            for (lyrics in all) read += creditTexts(lyrics)
        }
        screen.waitForIdle()
        return read.toList()
    }

    @Test
    fun `the credits name the writers and the source`() {
        val lines = listOf(line())
        val (three, one, linked, file) = texts(
            Lyrics(lines, LyricsSync.Word, LyricsProvider.LrclibSynced, songwriters = listOf("A", "B", "C")),
            Lyrics(lines, LyricsSync.Word, LyricsProvider.YoutubePlain, songwriters = listOf("A"), source = "Source: Somebody"),
            Lyrics(lines, LyricsSync.Word, LyricsProvider.UnisonRich, songwriters = listOf("A"), credit = unison),
            Lyrics(lines, LyricsSync.Line, LyricsProvider.LocalSynced),
        )
        assertEquals("Written by A, B & C\nLyrics from LRCLib", three!!.writers)
        assertTrue(three.links.isEmpty())
        assertEquals("Written by A\nSource: Somebody", one!!.writers)
        assertEquals("Written by A", linked!!.writers)
        assertEquals(listOf("Lyrics from Unison", " · ", "submitted by Sam Example"), linked.links.map { it.words })
        assertEquals(listOf(unison.songUrl, null, unison.submitterUrl), linked.links.map { it.url })
        assertEquals("Lyrics from a file on this phone", file!!.writers)
    }

    private val credited = CreditTexts(
        "Written by A. Writer, B. Writer & C. Writer",
        listOf(
            CreditText("Lyrics from Unison", unison.songUrl),
            CreditText(" · ", null),
            CreditText("submitted by Sam Example", unison.submitterUrl),
        ),
    )

    /** The credits after the last line, at song time [t]. */
    private fun credits(t: Double, share: Float, name: String, handler: UriHandler? = null) {
        val set = Song(listOf(line()), credits = credited)
        assertNotNull(set.laid.credits)
        val stage = stage(set, listOf(t to -1.0), t)
        assertEquals(share, stage.creditsShare, 0.001f)
        screen.show {
            CompositionLocalProvider(LocalUriHandler provides (handler ?: LocalUriHandler.current)) { Stage(set, stage) }
        }
        picture(name)
    }

    @Test
    fun creditsBefore() = credits(11.0, LyricAlpha.CREDITS_REST, "lyrics_credits_before")

    @Test
    fun creditsAfter() {
        val opened = mutableListOf<String>()
        credits(14.5, LyricAlpha.CREDITS, "lyrics_credits_after", object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        })
        screen.onNodeWithText("Lyrics from Unison").performClick()
        screen.onNodeWithText("submitted by Sam Example").performClick()
        assertEquals(listOf(unison.songUrl, unison.submitterUrl), opened)
    }

    @Test
    fun `the links stay in their place on a phone read from the right`() {
        val set = Song(listOf(line()), credits = credited)
        val stage = stage(set, listOf(14.5 to -1.0), 14.5)
        screen.show { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Stage(set, stage) } }
        for (link in set.laid.credits!!.links) {
            if (link.credit.url == null) continue
            val left = screen.onNodeWithText(link.credit.words).fetchSemanticsNode().boundsInRoot.left
            assertEquals(link.credit.words, LyricDp.MARGIN * set.style.dp + link.text.x, left, 4f)
        }
    }

    private fun plain(style: LookStyle, mode: LookMode, name: String) {
        val lyrics = Lyrics(
            listOf(
                LyricLine(0, 0, "Harbor lights over water", romanization = "habaa raitsu", translations = mapOf("en" to "The port is lit")),
                LyricLine(0, 0, "Paper kites all morning", romanization = "paper KITES all morning "),
                LyricLine(0, 0, ""),
                LyricLine(0, 0, "A line that is too long for one row of a phone held upright"),
                LyricLine(0, 0, "שלום לכולם"),
            ),
            LyricsSync.None, LyricsProvider.UnisonPlain, songwriters = listOf("A. Writer", "B. Writer"), credit = unison,
        )
        mode(mode)
        screen.show(style) {
            PlainLyrics(
                lyrics, LyricSize.plain(411f - 2 * LyricDp.MARGIN, 1f, 1f), FontWeight.ExtraBold, LyricsFont, rememberLyricsInk(), LyricDp.MARGIN.dp,
                romanization = true, translation = { it.translations["en"] }, picked = null, onLine = {}, onHold = {},
                align = RowAlign.Left, spacing = 1f, scroll = rememberScrollState(),
            )
        }
        picture(name)
        screen.onNodeWithText(context.getString(R.string.lyrics_unsynced)).assertExists()
        screen.onNodeWithText("habaa raitsu", useUnmergedTree = true).assertExists()
        screen.onNodeWithText("The port is lit", useUnmergedTree = true).assertExists()
        // It says the same as its line.
        screen.onNodeWithText("paper KITES all morning ", useUnmergedTree = true).assertDoesNotExist()
        screen.onNodeWithText("Written by A. Writer & B. Writer").assertExists()
        screen.onNodeWithText("Lyrics from Unison").assertExists()
    }

    @Test
    fun plainAeri() = plain(LookStyle.Aeri, LookMode.Dark, "lyrics_plain_aeri")

    @Test
    fun plainMaterialDark() = plain(LookStyle.Material, LookMode.Dark, "lyrics_plain_material_dark")

    @Test
    fun plainMaterialLight() = plain(LookStyle.Material, LookMode.Light, "lyrics_plain_material_light")

    @Test
    fun plainGlass() = plain(LookStyle.Glass, LookMode.Dark, "lyrics_plain_glass")

    private companion object {
        const val WHITE = -1
        const val BLACK = 0xFF000000.toInt()
    }
}
