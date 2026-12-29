package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import java.util.Locale
import kotlin.math.abs

/** The offset of lyrics, which line is sung, and what a line says. Pure. */
object LyricsTiming {
    /** The line on Now Playing changes this much before its time. */
    private const val LEAD_MS = 50L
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

    /** Where the player goes for the line starting at [startMs]: right there, the offset counted in. */
    fun seekFor(startMs: Int, offsetMs: Int): Long = (startMs.toLong() + offsetMs).coerceAtLeast(0)

    /** The index of the line sung at [posMs], as Now Playing shows it: the last one that has started, or -1 before the first. */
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
}

/**
 * The place in the song as the lyrics show it: it doesn't step back when the player corrects itself.
 * A seek or another song does move it back.
 */
class SteadyPlace {
    private var mediaId: String? = null
    private var jumps = 0
    private var shown: Long? = null

    /** The place to show when the player says [playerMs], in the song [mediaId] after [jumps] jumps. */
    fun at(playerMs: Long, mediaId: String?, jumps: Int): Long {
        val same = mediaId == this.mediaId && jumps == this.jumps
        this.mediaId = mediaId
        this.jumps = jumps
        // A little behind is a correction: stand still until the player has caught up. Further is a seek
        // or a new song whose news isn't here yet.
        val held = shown?.takeIf { same && playerMs < it && it - playerMs < JUMP_MS }
        return (held ?: playerMs).also { shown = it }
    }

    private companion object {
        /** The limit Aeri Link too tells a jump from a correction by. */
        const val JUMP_MS = 1_000L
    }
}
