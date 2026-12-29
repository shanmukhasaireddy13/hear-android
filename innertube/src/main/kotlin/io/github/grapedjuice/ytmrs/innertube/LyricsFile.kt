package io.github.grapedjuice.ytmrs.innertube

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** Reads a lyrics file from the phone: LRC, TTML or plain text. Pure functions. */
object LyricsFile {
    /** A larger file is not lyrics. */
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Why a file cannot be used. */
    enum class Problem {
        TooLarge,

        /** Not UTF-8, nor UTF-16 with its mark. */
        NotText,

        /** Text, without a line to sing in it. */
        Empty,
    }

    sealed interface Result {
        class Read(val lyrics: Lyrics) : Result
        class Failed(val problem: Problem) : Result
    }

    /** The lyrics in a file's [bytes], for a song [songMs] long (0 when not known). */
    fun read(bytes: ByteArray, songMs: Int): Result {
        if (bytes.size > MAX_BYTES) return Result.Failed(Problem.TooLarge)
        val text = decode(bytes) ?: return Result.Failed(Problem.NotText)
        return parse(text, songMs)?.let { Result.Read(it) } ?: Result.Failed(Problem.Empty)
    }

    /** UTF-8, or UTF-16 of either kind when the file starts with its mark; null when it is neither. */
    fun decode(bytes: ByteArray): String? {
        fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it].toInt() and 0xFF == b[it] }
        val (charset, mark) = when {
            starts(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            starts(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            starts(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> Charsets.UTF_8 to 0
        }
        val text = strict(bytes, mark, charset) ?: return null
        // A file with a zero in it is not text, though it can pass for UTF-8.
        return text.takeIf { '\u0000' !in it }
    }

    private fun strict(bytes: ByteArray, from: Int, charset: Charset): String? = try {
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, from, bytes.size - from)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /** The lyrics in [text], or null when there are none. */
    fun parse(text: String, songMs: Int): Lyrics? {
        if (TTML.containsMatchIn(text)) {
            val t = LyricsParse.ttml(text.trim(), songMs)
            // A file of tags is not shown as plain text.
            return LyricsClient.make(LyricsProvider.LocalSynced, t.lines, t.language, t.songwriters)?.takeIf { it.usable }
        }
        val lrc = plainStamps(text)
        if (lrc != null) {
            LyricsClient.make(LyricsProvider.LocalSynced, LyricsParse.lrc(lrc, songMs), null, LyricsParse.lrcSongwriters(lrc))
                ?.takeIf { it.usable && it.sync != LyricsSync.None }?.let { return it }
        }
        val lines = LyricsParse.plain(STAMP.replace(text, "")).map { it.copy(text = it.text.trim()) }
            .filterNot { TAG.matches(it.text) }.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
        return LyricsClient.make(LyricsProvider.LocalPlain, lines, null, emptyList())?.takeIf { it.usable }
    }

    private val TTML = Regex("""<(\w+:)?tt[\s>]""")

    /** A line's time as files write it: `[mm:ss]`, `[mm:ss.xx]` or `[mm:ss:xx]`. */
    private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val TAG = Regex("""\[\s*[A-Za-z#]+\s*:.*]""")
    private val OFFSET = Regex("""\[\s*offset\s*:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

    /**
     * An LRC [text] written so that [LyricsParse.lrc] reads every kind of file, or null when no line
     * has a time: a fraction on every time in front of a line, a line each for a line sung several
     * times (`[00:10][01:10]Chorus`), in the order they are sung, and the offset, which files give
     * in ms, in seconds. Further on, "[12:30]" is one of the words and stays. Null too for
     * a file made up to become many times its size that way.
     */
    private fun plainStamps(text: String): String? {
        val head = ArrayList<String>()
        val timed = ArrayList<Pair<Int, String>>()
        var room = 4L * MAX_BYTES
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            OFFSET.matchEntire(line)?.let { m ->
                head += "[offset:${(m.groupValues[1].toLongOrNull() ?: 0L) / 1000.0}]"
                continue
            }
            val stamps = ArrayList<MatchResult>()
            var at = 0
            while (true) {
                val m = STAMP.matchAt(line, at) ?: break
                stamps += m
                at = m.range.last + 1
                while (at < line.length && line[at] == ' ') at++
            }
            if (stamps.isEmpty()) {
                head += line
                continue
            }
            val rest = line.substring(at)
            room -= stamps.size.toLong() * rest.length
            if (room < 0) return null
            for (m in stamps) timed += LyricsParse.lrcTime(stamp(m).trim('[', ']')) to stamp(m) + rest
        }
        if (timed.isEmpty()) return null
        return (head + timed.sortedBy { it.first }.map { it.second }).joinToString("\n")
    }

    private fun stamp(m: MatchResult): String =
        String.format(Locale.US, "[%s:%s.%s]", m.groupValues[1].padStart(2, '0'), m.groupValues[2].padStart(2, '0'), m.groupValues[3].ifEmpty { "00" })
}

/** A song's length as typed: "3:45", "1:02:10", or seconds. Pure. */
object LyricsLength {
    /** The length in seconds; null when it is none, or longer than a day. */
    fun parse(typed: String): Int? {
        val parts = typed.trim().split(':')
        if (parts.size > 3 || parts.any { p -> p.isEmpty() || p.length > 6 || p.any { it !in '0'..'9' } }) return null
        val n = parts.map { it.toInt() }
        if (n.drop(1).any { it >= 60 }) return null
        return n.fold(0L) { sum, v -> sum * 60 + v }.takeIf { it in 1..86_400 }?.toInt()
    }

    fun format(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }
}
