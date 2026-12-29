package io.github.grapedjuice.ytmrs.ui.lyrics

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.ui.LyricsTiming
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** [face] at [size] px, for text in [language]. */
internal fun lyricFont(face: Typeface, size: Float, language: String?): LyricFont {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    paint.typeface = face
    paint.textSize = size
    paint.color = Color.WHITE
    if (!language.isNullOrBlank()) paint.textLocale = Locale.forLanguageTag(language)
    val metrics = paint.fontMetrics
    return LyricFont(paint, size, ascent = -metrics.ascent, height = metrics.descent - metrics.ascent)
}

/** Measures with [font]. One thread at a time: it remembers the last text. */
internal class PaintMeasure(private val font: LyricFont) : PieceMeasure {
    override val size: Float get() = font.size
    override val space: Float = font.paint.measureText(" ")
    override val height: Float get() = font.height

    private var known = ""
    private var advances = FloatArray(0)

    /** What each character of [text] takes. The first one of what the font draws as one has all of it, the rest none. */
    private fun advances(text: String): FloatArray {
        if (text != known) {
            advances = FloatArray(text.length)
            font.paint.getTextWidths(text, advances)
            known = text
        }
        return advances
    }

    override fun widths(pieces: List<String>): FloatArray {
        val group = pieces.joinToString("")
        val byLetter = movesByLetter(group)
        if (byLetter && pieces.size == 1) return floatArrayOf(advances(group).sum())
        val out = FloatArray(pieces.size)
        var from = 0
        var before = 0f
        for ((i, piece) in pieces.withIndex()) {
            val until = from + piece.length
            if (byLetter) {
                val after = font.paint.getRunAdvance(group, 0, group.length, 0, group.length, false, until)
                out[i] = after - before
                before = after
            } else {
                // Drawn a piece at a time, joined to what is beside it.
                out[i] = font.paint.getRunAdvance(group, from, until, 0, group.length, readsRtl(piece), until)
            }
            from = until
        }
        return out
    }

    override fun units(group: String, from: Int, until: Int): Array<LyricUnit>? {
        val advances = advances(group)
        val out = ArrayList<LyricUnit>()
        var at = from
        var x = 0f
        for (letter in graphemes(group.substring(from, until))) {
            val end = at + letter.length
            var w = 0f
            for (i in at until end) w += advances[i]
            val last = out.lastOrNull()
            if (last != null && w <= 0f) {
                // Drawn as one with the letter before.
                out[out.lastIndex] = LyricUnit(last.from, end - from, last.x, last.w, last.colored || colored(letter))
            } else {
                out += LyricUnit(at - from, end - from, x, w, colored(letter))
            }
            x += w
            at = end
        }
        if (out.isEmpty()) return null
        // They don't fill their piece when what is drawn as one reaches out of it.
        val whole = if (from == 0 && until == group.length) {
            x
        } else {
            font.paint.getRunAdvance(group, 0, group.length, 0, group.length, false, until) -
                font.paint.getRunAdvance(group, 0, group.length, 0, group.length, false, from)
        }
        return if (abs(x - whole) <= 0.5f) out.toTypedArray() else null
    }
}

private const val EMOJI_LOOK = '\uFE0F'
private const val TEXT_LOOK = '\uFE0E'

/** Whether [letter] is drawn in colors of its own. */
@SuppressLint("InlinedApi")
private fun colored(letter: String): Boolean {
    val first = letter.codePointAt(0)
    if (first < 0x80 && letter.length == 1) return false
    return letter.last() != TEXT_LOOK &&
        (UCharacter.hasBinaryProperty(first, UProperty.EMOJI_PRESENTATION) || letter.indexOf(EMOJI_LOOK) > 0 && UCharacter.hasBinaryProperty(first, UProperty.EMOJI))
}

/** Lays out the lines of a song for one [style]. On any thread, one call at a time. */
internal class LineShaper(private val style: LyricsStyle) {
    /** A font and its measure. */
    private class Type(face: Typeface, size: Float, language: String?) {
        val font = lyricFont(face, size, language)
        val measure = PaintMeasure(font)
    }

    private val em = style.em
    private val mainType by lazy(LazyThreadSafetyMode.NONE) { Type(style.faces.main, em, style.language) }
    private val smallType by lazy(LazyThreadSafetyMode.NONE) { Type(style.faces.background, em * LyricEm.BACKGROUND, style.language) }
    private val romanType by lazy(LazyThreadSafetyMode.NONE) { Type(style.faces.small, em * LyricEm.ROMAN, style.language) }

    /** Not in the lyrics' language, so with the phone's own shapes of letters. */
    private val translationType by lazy(LazyThreadSafetyMode.NONE) { Type(style.faces.small, em * LyricEm.TRANSLATION, null) }

    /**
     * [translation]: the text under a line, null for none. [before]: what is shown now. Where a line's text is
     * the same in it, for the same style, its words and texts are used again, as pictures are kept by them.
     */
    fun shape(
        lyrics: Lyrics,
        sync: LyricsSync,
        romanization: Boolean,
        translation: (LyricLine) -> String?,
        credits: CreditTexts?,
        before: LaidLyrics? = null,
    ): LaidLyrics {
        val old = before?.takeIf { it.style == style }
        val timed = sync == LyricsSync.Word
        return LaidLyrics(
            style = style,
            lines = lyrics.lines.mapIndexed { i, line ->
                if (line.instrumental) pause(lyrics.lines, i) else sung(i, line, timed, timed || lyrics.sync == LyricsSync.Line, romanization, translation(line), old?.lines?.getOrNull(i))
            },
            credits = credits?.let { creditsOf(it, old?.credits) },
            wordTimed = timed,
        )
    }

    private fun LyricLine.start() = startMs / 1000.0

    private fun LyricLine.dur() = max(endMs.toDouble() - startMs, 0.0) / 1000

    /** A break: the note, on the side of the singer it leads to. */
    private fun pause(lines: List<LyricLine>, i: Int): LaidLine {
        val line = lines[i]
        val align = sideOf(nearestAgent(lines, i), style.align, rtl = false)
        val side = em * LyricEm.NOTE
        val out = em * LyricEm.NOTE_OUT
        val x = style.inset + when (align) {
            RowAlign.Left -> -out
            RowAlign.Center -> (style.rowWidth - side) / 2
            RowAlign.Right -> style.rowWidth - side + out
        }
        return LaidLine(
            index = i,
            time = LineTime(line.start(), line.dur(), instrumental = true),
            align = align,
            height = whole(style.pad * 2 + style.row),
            note = LaidNote(x, style.pad + (style.row - side) / 2, side),
            left = x,
            right = x + side,
        )
    }

    private fun sung(index: Int, line: LyricLine, timed: Boolean, ownTimes: Boolean, romanization: Boolean, under: String?, old: LaidLine?): LaidLine {
        val rtl = rtlBase(line.text)
        val align = sideOf(line.agent, style.align, rtl)
        val tokens = (if (ownTimes && line.words.isNotEmpty()) line.words else staggered(line)).flatMap(::splitPart)
        val gap = em * LyricEm.DECO_GAP
        var y = style.pad

        val main = words(tokens.filterNot { it.background }, mainType, style.rowWidth, style.row, align, rtl, old?.main?.body)?.let { LaidText(it, style.inset, y) }
        if (main != null) y += main.body.rows.height
        val background = words(tokens.filter { it.background }, smallType, style.rowWidth, style.row, align, rtl, old?.background?.body)
            ?.let { LaidText(it, style.inset, y + em * LyricEm.BACKGROUND_GAP) }
        if (background != null) y = background.y + background.body.rows.height

        val sound = if (romanization) romanOf(line) else null
        val pill = sound?.let { pillOf(it, if (ownTimes) line.romanWords else emptyList(), align, y + gap, old?.roman) }
        if (pill != null) y = pill.y + pill.h

        val meaning = under?.trim()?.takeIf { it.isNotEmpty() && !it.equals(line.text.trim(), ignoreCase = true) }
        val translated = meaning?.let { still(it, translationType.font, style.rowWidth, align, old?.translation?.body) }
        val translatedX = style.inset + align.shift(style.rowWidth - (translated?.width ?: 0f))
        val translatedY = y + gap
        if (translated != null) y = translatedY + translated.height

        val sungWords = main?.body?.rows?.words.orEmpty().filter { !it.whole }
        val lit = listOfNotNull(main, background, pill?.words)
        return LaidLine(
            index = index,
            time = LineTime(
                start = line.start(),
                dur = line.dur(),
                words = lit.flatMap { text -> text.body.rows.words.map { WordTime(it.start, it.dur) } },
                sungAt = DoubleArray(sungWords.size) { sungWords[it].start },
                sungY = FloatArray(sungWords.size) { style.pad + sungWords[it].y },
            ),
            align = align,
            height = whole(y + style.pad),
            main = main,
            background = background,
            roman = pill,
            translation = translated?.let { placed(it, translatedX, translatedY, align) },
            left = listOfNotNull(main?.left(), background?.left(), pill?.x, translatedX.takeIf { translated != null }).minOrNull() ?: 0f,
            right = listOfNotNull(main?.right(), background?.right(), pill?.let { it.x + it.w }, translated?.let { translatedX + it.width }).maxOrNull() ?: 0f,
            spoken = listOfNotNull(LyricsTiming.lineText(line).trim(), sound, meaning).filter { it.isNotEmpty() }.joinToString("\n"),
        )
    }

    private fun LaidText.left() = x + body.rows.words.minOf { it.x }

    private fun LaidText.right() = x + body.rows.words.maxOf { it.x + it.w }

    /** How [line] sounds, unless that is what it says already. */
    private fun romanOf(line: LyricLine): String? =
        (line.romanization ?: line.romanWords.joinToString("") { it.text }).trim().takeIf { it.isNotEmpty() && !it.equals(line.text.trim(), ignoreCase = true) }

    /** The romanization in its pill, [y] down the block: [parts] when it has times, else [text]. */
    private fun pillOf(text: String, parts: List<LyricWord>, align: RowAlign, y: Float, old: LaidPill?): LaidPill {
        // The outline is outside the padding.
        val edge = style.dp * LyricDp.PILL_LINE
        val padX = em * LyricEm.PILL_X + edge
        val padY = em * LyricEm.PILL_Y + edge
        val room = max(style.rowWidth - padX * 2, 1f)
        val timed = words(parts.flatMap(::splitPart), romanType, room, romanType.font.height, RowAlign.Left, false, old?.words?.body)
        val plain = if (timed == null) still(text, romanType.font, room, align, old?.still?.body) else null
        val w = (timed?.rows?.width ?: plain!!.width) + padX * 2
        val h = (timed?.rows?.height ?: plain!!.height) + padY * 2
        val x = style.inset + align.shift(style.rowWidth - w)
        return LaidPill(
            x, y, w, h,
            radius = em * LyricEm.PILL_RADIUS,
            words = timed?.let { LaidText(it, x + padX, y + padY) },
            still = plain?.let { placed(it, x + padX, y + padY, align) },
        )
    }

    /** [tokens] in rows, or null when there is no word in them. The [old] ones if they are the same. */
    private fun words(tokens: List<LyricToken>, type: Type, width: Float, row: Float, align: RowAlign, rtl: Boolean, old: LaidWords?): LaidWords? {
        if (tokens.all { it.space }) return null
        val rows = flow(tokens, type.measure, width, row, align, rtl)
        return old?.takeIf { same(it.rows, rows) } ?: LaidWords(rows, type.font)
    }

    private fun same(a: WordRows, b: WordRows): Boolean = a.words.size == b.words.size && a.height == b.height && a.words.indices.all {
        val v = a.words[it]
        val w = b.words[it]
        v.text == w.text && v.start == w.start && v.dur == w.dur && v.background == w.background && v.group == w.group && v.x == w.x && v.y == w.y
    }

    /** [text] in rows of the font's own height, at most [width] wide, set to [align]. The [old] one if it is the same. */
    private fun still(text: String, font: LyricFont, width: Float, align: RowAlign, old: StillText?): StillText {
        val side = when {
            align == RowAlign.Center -> Layout.Alignment.ALIGN_CENTER
            (align == RowAlign.Right) == rtlBase(text) -> Layout.Alignment.ALIGN_NORMAL
            else -> Layout.Alignment.ALIGN_OPPOSITE
        }
        if (old != null && old.font.size == font.size && old.layout.alignment == side && old.layout.text.toString() == text) return old
        // Its own paint, so that the shared one stays as it is when this one is drawn in another color.
        val paint = TextPaint(font.paint)
        val rows = paint.fontMetricsInt.let { it.descent - it.ascent }
        fun layout(width: Int) = StaticLayout.Builder.obtain(text, 0, text.length, paint, max(width, 1))
            .setAlignment(side)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(false)
            .setLineSpacing(font.height - rows, 1f)
            .build()

        val full = layout(width.toInt())
        val widest = (0 until full.lineCount).maxOf { full.getLineMax(it) }
        // The same rows once more: never one more for a rounding.
        val snug = layout(ceil(widest).toInt()).takeIf { it.lineCount == full.lineCount } ?: layout(ceil(widest).toInt() + 1)
        return StillText(snug, font, widest, snug.lineCount * font.height)
    }

    /** [body] in a box as wide as its widest row, [x] and [y] being the box's corner. Its layout is in whole px, so it is off by what that adds. */
    private fun placed(body: StillText, x: Float, y: Float, align: RowAlign) =
        LaidStill(body, x + align.shift(body.width - body.layout.width), y + body.font.ascent - body.layout.getLineBaseline(0))

    /** The writers, and the credit under them: in one row if it fits, else a row for each part with a link. */
    private fun creditsOf(texts: CreditTexts, old: LaidCredits?): LaidCredits? {
        val names = texts.writers?.trim()?.takeIf { it.isNotEmpty() }
        if (names == null && texts.links.isEmpty()) return null
        val align = style.align
        val size = max(em * LyricEm.WRITERS, style.dp * LyricDp.WRITERS_LEAST)
        val writers = names?.let { still(it, lyricFont(style.faces.plain, size, style.language), style.rowWidth, align, old?.writers?.body) }
        var y = style.pad + if (writers != null) writers.height + size * LyricShare.UNISON_GAP else 0f

        val font = lyricFont(style.faces.plain, max(size * LyricShare.UNISON, style.dp * LyricDp.UNISON_LEAST), style.language)
        // The spaces at the ends count.
        val wide = texts.links.map { min(font.paint.measureText(it.words), style.rowWidth) }
        val parts = texts.links.indices.toList()
        val rows = when {
            parts.isEmpty() -> emptyList()
            wide.sum() <= style.rowWidth -> listOf(parts)
            else -> parts.filter { texts.links[it].url != null }.map { listOf(it) }
        }
        val links = ArrayList<LaidLink>()
        for (row in rows) {
            var x = style.inset + align.shift(style.rowWidth - row.sumOf { wide[it].toDouble() }.toFloat())
            var height = 0f
            for (i in row) {
                val text = still(texts.links[i].words, font, style.rowWidth, align, old?.links?.firstOrNull { it.credit.words == texts.links[i].words }?.text?.body)
                links += LaidLink(placed(text, x, y, align), texts.links[i])
                x += wide[i]
                height = max(height, text.height)
            }
            y += height
        }
        if (links.isEmpty() && writers != null) y = style.pad + writers.height
        return LaidCredits(align, whole(y + style.pad), writers?.let { placed(it, style.inset + align.shift(style.rowWidth - it.width), style.pad, align) }, links)
    }

    private fun whole(height: Float) = height.roundToInt().toFloat()
}
