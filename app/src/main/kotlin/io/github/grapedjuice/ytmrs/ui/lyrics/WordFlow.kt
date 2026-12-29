package io.github.grapedjuice.ytmrs.ui.lyrics

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * From a line's timed parts to words in rows. Pure: how wide text is comes from a PieceMeasure.
 */

/** White space, the no-break and the ideographic one too. */
private fun space(c: Char) = c in '\t'..'\r' || c == ' ' || c == '\u0085' || c == '\u00A0' || c == '\u1680' || c in '\u2000'..'\u200A' ||
    c == '\u2028' || c == '\u2029' || c == '\u202F' || c == '\u205F' || c == '\u3000'

private fun String.letters() = codePointCount(0, length)

/** [text] in runs of spaces and runs of anything else. */
private fun runs(text: String): List<String> {
    val out = ArrayList<String>()
    var from = 0
    for (i in 1..text.length) {
        if (i == text.length || space(text[i]) != space(text[from])) {
            out += text.substring(from, i)
            from = i
        }
    }
    return out
}

/** To the nearest whole number, a half away from zero. */
private fun rounded(x: Double): Double = if (x < 0) -rounded(-x) else floor(x).let { if (x - it >= 0.5) it + 1 else it }

/** A part's words, its time shared by their letters and rounded to ms, and the runs of spaces between them. */
internal fun splitPart(part: LyricWord): List<LyricToken> {
    val runs = runs(part.text)
    val total = runs.filterNot { space(it[0]) }.sumOf { it.letters() }
    val dur = part.endMs.toDouble() - part.startMs
    var done = 0
    return runs.map { text ->
        if (space(text[0])) {
            LyricToken(text, 0.0, 0.0, part.background, space = true)
        } else {
            val from = part.startMs + rounded(dur * done / total)
            done += text.letters()
            val until = part.startMs + rounded(dur * done / total)
            LyricToken(text, from / 1000.0, (until - from) / 1000.0, part.background)
        }
    }
}

/** A line without word times: its runs of text and of spaces, each word [LyricSeconds.STAGGER] after the last, of no length. */
internal fun staggered(line: LyricLine): List<LyricWord> {
    var word = 0
    return runs(line.text).map { text ->
        val start = line.startMs + (LyricSeconds.STAGGER * 1000 * word).toInt()
        if (!space(text[0])) word++
        LyricWord(start, start, text)
    }
}

/** A font, as far as rows are concerned. */
internal interface PieceMeasure {
    val size: Float

    /** The width of a space. */
    val space: Float

    /** The height of its text. */
    val height: Float

    /** Each piece's advance within all of them joined, so that kerning between them counts. */
    fun widths(pieces: List<String>): FloatArray

    /** The letters of [group] from [from] until [until], or null if that can only move whole. */
    fun units(group: String, from: Int, until: Int): Array<LyricUnit>?
}

/** A group before it has a place: its words, and whether a space goes before it. */
private class Piled(val spaced: Boolean) {
    val tokens = ArrayList<LyricToken>()
}

private fun piled(tokens: List<LyricToken>): List<Piled> {
    val out = ArrayList<Piled>()
    var spaced = false
    var open = false
    for (t in tokens) {
        if (t.space) {
            spaced = out.isNotEmpty()
            open = false
            continue
        }
        if (!open || out.last().tokens[0].background != t.background) out += Piled(spaced)
        out.last().tokens += t
        spaced = false
        open = true
    }
    return out
}

/** [token] in [pieces], which share its time by [weight]. */
private inline fun shared(token: LyricToken, pieces: List<String>, weight: (String) -> Int): List<LyricToken> {
    if (pieces.size < 2) return listOf(token)
    val total = pieces.sumOf { weight(it) }
    var done = 0
    return pieces.map {
        val n = weight(it)
        val start = token.start + token.dur * done / total
        done += n
        LyricToken(it, start, token.dur * n / total, token.background)
    }
}

/**
 * [token] as it can be drawn and wrapped: in its letters when it is wider than a row, as a phrase without a
 * space is, and in a piece for each way it reads. Joined and right-to-left letters stay together: laid out
 * one by one they would come apart, or read backwards.
 */
private fun fitted(token: LyricToken, measure: PieceMeasure, rowWidth: Float, rtl: Boolean): List<LyricToken> {
    val text = token.text
    return when {
        hasRtl(text) -> shared(token, directions(text, rtl)) { it.letters() }
        joiningScript(text) || text.letters() < 2 || measure.widths(listOf(text))[0] <= rowWidth -> listOf(token)
        else -> shared(token, graphemes(text)) { 1 }
    }
}

/**
 * [tokens] in rows at most [rowWidth] wide and [rowHeight] high, their places from the top left, the side they
 * are on ([align]) counted in. Words break only at spaces, but for a group that is long or wider than a row,
 * which breaks between its pieces. [rtl]: the line reads from the right.
 */
internal fun flow(tokens: List<LyricToken>, measure: PieceMeasure, rowWidth: Float, rowHeight: Float, align: RowAlign, rtl: Boolean): WordRows {
    val gap = max(measure.space, measure.size * LyricEm.SPACE)
    val words = ArrayList<LaidWord>()
    val groups = ArrayList<LaidGroup>()
    // Of each row, its first word and its width.
    val firsts = arrayListOf(0)
    val wide = arrayListOf(0f)
    val piles = piled(tokens)
    var x = 0f
    val down = (rowHeight - measure.height) / 2

    fun newRow() {
        firsts += words.size
        wide += 0f
        x = 0f
    }

    for ((g, pile) in piles.withIndex()) {
        val pieces = pile.tokens.flatMap { fitted(it, measure, rowWidth, rtl) }
        val text = pieces.joinToString("") { it.text }
        val widths = measure.widths(pieces.map { it.text })
        val w = widths.sum()
        val long = text.letters() > LyricShare.LONG_GROUP
        val byLetter = movesByLetter(text)
        val space = if (pile.spaced) gap else 0f
        // One that doesn't fit on a row of its own breaks between its pieces rather than run off the side.
        val breaks = long || w > rowWidth
        if (x > 0f && x + space + w > rowWidth && !breaks) newRow() else x += space
        val first = words.size
        var at = 0
        for ((i, piece) in pieces.withIndex()) {
            val width = widths[i]
            if (breaks && x > 0f && x + width > rowWidth) newRow()
            val until = at + piece.text.length
            val units = if (byLetter) measure.units(text, at, until) else null
            words += LaidWord(
                text = piece.text,
                start = piece.start,
                dur = piece.dur,
                background = piece.background,
                group = g,
                at = at,
                rtl = readsRtl(piece.text),
                letters = units != null,
                units = units ?: arrayOf(LyricUnit(0, piece.text.length, 0f, width)),
                waves = if (units != null) letterWaves(units.size, max(piece.dur, 0.0)) else DoubleArray(0),
                w = width,
                h = measure.height,
            ).also {
                it.x = x
                it.y = firsts.lastIndex * rowHeight + down
            }
            at = until
            x += width
            wide[wide.lastIndex] = x
        }
        // Its middle is only known once the rows are in order.
        groups += LaidGroup(text, first, words.size, mid = 0f, pops = !long)
    }

    for (r in firsts.indices) {
        val row = words.subList(firsts[r], firsts.getOrElse(r + 1) { words.size })
        inOrder(row, wide[r], rtl)
        val shift = max(align.shift(rowWidth - wide[r]), 0f)
        for (word in row) word.x += shift
    }
    return WordRows(
        words = words.toTypedArray(),
        groups = Array(groups.size) { i ->
            val g = groups[i]
            LaidGroup(g.text, g.first, g.until, middle(words.subList(g.first, g.until)), g.pops)
        },
        rows = if (words.isEmpty()) 0 else firsts.size,
        width = wide.max(),
        height = if (words.isEmpty()) 0f else firsts.size * rowHeight,
    )
}

/** How far from the left something on this side starts when there is [room] to spare. */
internal fun RowAlign.shift(room: Float): Float = when (this) {
    RowAlign.Left -> 0f
    RowAlign.Center -> room / 2
    RowAlign.Right -> room
}

private fun middle(words: List<LaidWord>): Float {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    for (w in words) {
        left = min(left, w.x)
        right = max(right, w.x + w.w)
    }
    return (left + right) / 2
}

/**
 * Puts the words of a row, set from the left, in the order they are read. From the right in a right-to-left
 * line, but runs of words that read the other way keep their own order; and the reverse in other lines. Numbers
 * in the digits of a right-to-left script follow each other as its words do, though each reads from the left.
 */
private fun inOrder(row: List<LaidWord>, width: Float, rtl: Boolean) {
    if (rtl) for (w in row) w.x = width - w.x - w.w
    var i = 0
    while (i < row.size) {
        var j = i
        while (j < row.size && hasRtl(row[j].text) != rtl) j++
        if (j > i + 1) {
            val run = row.subList(i, j)
            val ends = 2 * middle(run)
            for (w in run) w.x = ends - w.x - w.w
        }
        i = max(j, i + 1)
    }
}

/** Where a line by [agent] goes: the second and third singer on the right, all together in the middle, else [own]. Right-to-left lines ([rtl]) swap left and right. */
internal fun sideOf(agent: String?, own: RowAlign, rtl: Boolean): RowAlign {
    val side = when (agent) {
        "v2", "v3" -> RowAlign.Right
        "v1000" -> RowAlign.Center
        else -> own
    }
    return when {
        !rtl || side == RowAlign.Center -> side
        side == RowAlign.Left -> RowAlign.Right
        else -> RowAlign.Left
    }
}

/** The singer whose side the break at [i] takes: of the next line that has one, else of the last before it. */
internal fun nearestAgent(lines: List<LyricLine>, i: Int): String? {
    fun of(at: Int) = lines[at].takeIf { !it.instrumental }?.agent
    return (i + 1 until lines.size).firstNotNullOfOrNull(::of) ?: (i - 1 downTo 0).firstNotNullOfOrNull(::of)
}
