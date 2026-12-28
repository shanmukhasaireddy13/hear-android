package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import java.util.Locale
import kotlin.math.abs

/** The timing math of the Lyrics screen: which line and word are sung, and the offset. Pure. */
object LyricsTiming {
    /** A line counts as started this much before its time, so it lights as it is sung, not after. */
    const val LEAD_MS = 50L
    const val MAX_OFFSET_MS = 3000

    /** The most one song's lyrics move: a file may be timed for another cut of it. */
    const val MAX_SONG_OFFSET_MS = 30_000
    const val OFFSET_STEP_MS = 100

    /** A song is heard this long before its lyrics are asked for, so songs skipped past ask for none. */
    const val SETTLE_MS = 2500L

    /** The same with the Lyrics screen open, where they are waited for: only quick skips are left out. */
    const val OPEN_SETTLE_MS = 600L

    /** How long to wait before asking for the lyrics of the song at [posMs]: shorter with the Lyrics screen open. */
    fun askAfter(lyricsOpen: Boolean, posMs: Long): Long =
        ((if (lyricsOpen) OPEN_SETTLE_MS else SETTLE_MS) - posMs.coerceAtLeast(0)).coerceAtLeast(0)

    /** Where the lyrics are at: the player's position less the offset (positive: words come later). */
    fun position(playerMs: Long, offsetMs: Int): Long = playerMs - offsetMs

    /** Where the player goes for the line starting at [startMs]: just where it lights, the offset counted in. */
    fun seekFor(startMs: Int, offsetMs: Int): Long = (startMs.toLong() + offsetMs - LEAD_MS).coerceAtLeast(0)

    /** The index of the line sung at [posMs]: the last one that has started, or -1 before the first. */
    fun lineAt(lines: List<LyricLine>, posMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= posMs + LEAD_MS) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /**
     * How far the lines are scrolled down, in px, when [line] is the one being sung: it begins at [anchor] of the
     * view, which is [viewH] tall. Before the first line (-1) they are at their top. The lines begin [above] of
     * the view down, each at its own of the [tops] from there, and all of it is [contentH] tall.
     */
    fun scrollTo(line: Int, tops: FloatArray, viewH: Float, above: Float, anchor: Float, contentH: Float): Float =
        if (line !in tops.indices) 0f else (viewH * above + tops[line] - viewH * anchor).coerceIn(-viewH, contentH)

    /** How much of [word] is sung at [posMs], 0 to 1. */
    fun wordProgress(word: LyricWord, posMs: Long): Float {
        val len = word.endMs - word.startMs
        if (len <= 0) return if (posMs >= word.startMs) 1f else 0f
        return ((posMs - word.startMs).toFloat() / len).coerceIn(0f, 1f)
    }

    /** The index of the word being sung in [words] (the last that has started), or -1. */
    fun wordAt(words: List<LyricWord>, posMs: Long): Int {
        var found = -1
        for (i in words.indices) if (words[i].startMs <= posMs) found = i else break
        return found
    }

    /**
     * Where the light ends in the word being sung, whose letters go [from] here [to] there across the row (to the
     * left in right-to-left text) and are sung up to [at]: solid up to the first of the two, gone from the second on.
     * The edge is [soft] to each side, and less near the word's ends, which it never crosses: what was sung before
     * is all lit, what comes after isn't yet, and the word is all lit the moment it ends.
     */
    fun litEdge(from: Float, to: Float, at: Float, soft: Float): Pair<Float, Float> {
        val way = if (to < from) -1f else 1f
        val whole = abs(to - from)
        val sung = ((at - from) * way).coerceIn(0f, whole)
        // Never of no width: such a gradient is all of it clear.
        val half = minOf(soft, sung, whole - sung).coerceAtLeast(0.5f)
        return from + way * (sung - half) to from + way * (sung + half)
    }

    /**
     * Where the glow around the lit letters is gone, for the same word: [soft] past what is sung. It may go on
     * over the word's end, as there are no letters lit by it, so at the end of a word it isn't cut off there.
     */
    fun glowEnd(from: Float, to: Float, at: Float, soft: Float): Float =
        at.coerceIn(minOf(from, to), maxOf(from, to)) + if (to < from) -soft else soft

    /** How strong the glow of a row's first word is, 0 to 1: it comes up over the first letters, not all at once. */
    fun glowStrength(from: Float, to: Float, at: Float, soft: Float): Float =
        (abs(at - from) / minOf(2 * soft, abs(to - from)).coerceAtLeast(1f)).coerceIn(0f, 1f)

    /** Stretches of a row, as left to right, in order: those that touch or lie over each other as one. */
    fun joined(stretches: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        for (s in stretches.sortedBy { it.first }) {
            val last = out.lastOrNull()
            // Letters stand side by side, but for a rounding.
            if (last != null && s.first <= last.second + 1f) out[out.lastIndex] = last.first to maxOf(last.second, s.second) else out += s
        }
        return out
    }

    /** [ms] moved by [steps] of 100 ms, kept within ±[max] (3 s). */
    fun nudge(ms: Int, steps: Int, max: Int = MAX_OFFSET_MS): Int = (ms + steps * OFFSET_STEP_MS).coerceIn(-max, max)

    /** The offset as the options sheet writes it: "+0.3 s", "−1.2 s", "0.0 s". */
    fun offsetLabel(ms: Int): String {
        val sign = when {
            ms > 0 -> "+"
            ms < 0 -> "−"
            else -> ""
        }
        return leftToRight(sign + String.format(Locale.US, "%.1f s", abs(ms) / 1000f))
    }

    /**
     * How the lyrics are drawn: word by word only when the source times words and the person
     * wants it ([wordSync]); line by line when lines are timed; otherwise as plain text.
     */
    fun shownSync(lyrics: Lyrics, wordSync: Boolean): LyricsSync = when (lyrics.sync) {
        LyricsSync.Word -> if (wordSync) LyricsSync.Word else LyricsSync.Line
        LyricsSync.Line -> LyricsSync.Line
        LyricsSync.None -> LyricsSync.None
    }

    /** A line's words as drawn: the main voice's, in order; background vocals are left out. */
    fun mainWords(line: LyricLine): List<LyricWord> = line.words.filter { !it.background }

    /** The text a line shows: its words joined as they were timed, or its own text. */
    fun lineText(line: LyricLine): String {
        val words = mainWords(line)
        return if (words.isEmpty()) line.text else words.joinToString("") { it.text }.trim().ifEmpty { line.text }
    }

    /**
     * Where each main word sits in [lineText]: start and end character offsets, in order.
     * Leading spaces trimmed off the line shift every word left by as many characters.
     */
    fun wordRanges(line: LyricLine): List<IntRange> {
        val words = mainWords(line)
        if (words.isEmpty()) return emptyList()
        val joined = words.joinToString("") { it.text }
        val lead = joined.length - joined.trimStart().length
        val out = ArrayList<IntRange>(words.size)
        var at = 0
        for (w in words) {
            val start = at
            at += w.text.length
            // The word's letters, without the space it carries after it.
            val text = w.text.trimEnd()
            val s = (start - lead).coerceAtLeast(0)
            val e = (start + text.length - lead).coerceAtLeast(s)
            out += s until e
        }
        return out
    }
}
