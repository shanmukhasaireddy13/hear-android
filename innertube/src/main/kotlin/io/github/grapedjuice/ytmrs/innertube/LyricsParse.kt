package io.github.grapedjuice.ytmrs.innertube

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/** A TTML file read: its lines, whether words are timed, its language and songwriters. */
data class TtmlLyrics(
    val lines: List<LyricLine>,
    val wordSynced: Boolean,
    val language: String?,
    val songwriters: List<String>,
)

/**
 * Parsers for the lyrics formats: plain text, LRC (line and word timed) and TTML. Pure
 * functions of a string; times are milliseconds.
 */
object LyricsParse {
    /** Gaps over this long between sung lines become instrumental lines. */
    private const val INSTRUMENTAL_GAP_MS = 5000

    /** Longer TTML than this is not a song's. */
    private const val MAX_TTML = 4 * 1024 * 1024

    private class MPart(var start: Int, var dur: Int, var text: String, val bg: Boolean)

    private class MLine(
        var start: Int,
        var dur: Int,
        var text: String,
        var parts: MutableList<MPart> = mutableListOf(),
        var agent: String? = null,
        var instrumental: Boolean = false,
        var translations: MutableMap<String, String> = LinkedHashMap(),
        var romanization: String? = null,
        var romanParts: List<MPart> = emptyList(),
    ) {
        val end get() = start + dur
    }

    private fun MPart.out() = LyricWord(start, minus(start, -dur), text, bg)

    private fun MLine.out() = LyricLine(
        start, minus(start, -dur), text, parts.map { it.out() }, agent, instrumental, translations.toMap(), romanization, romanParts.map { it.out() },
    )

    // ------------------------------------------------------------------ plain

    /** Plain lyrics: a line each, no timing. */
    fun plain(text: String): List<LyricLine> =
        text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { LyricLine(0, 0, it.trimEnd()) }

    /** Word if a sung line has a timed word, none if no line is timed, else line. */
    fun deriveSync(lines: List<LyricLine>): LyricsSync = when {
        lines.any { l -> !l.instrumental && l.words.any { it.endMs != it.startMs } } -> LyricsSync.Word
        lines.all { it.startMs == 0 } -> LyricsSync.None
        else -> LyricsSync.Line
    }

    // Not the middle dot, which is punctuation; with the half-width ones.
    private val KANA = listOf(0x3041..0x3096, 0x309D..0x309F, 0x30A1..0x30FA, 0x30FC..0x30FF, 0x31F0..0x31FF, 0xFF66..0xFF9F)
    private val KANJI = listOf(0x3005..0x3007, 0x3400..0x4DBF, 0x4E00..0x9FFF, 0xF900..0xFAFF, 0x20000..0x3134F)

    private fun hasAny(s: String, ranges: List<IntRange>): Boolean = s.codePoints().anyMatch { c -> ranges.any { c in it } }

    /**
     * Which of a song's [lines] are Japanese: those with kana, and those with kanji alone when the
     * song is Japanese ([language] says so, or there is kana elsewhere and it doesn't say Chinese;
     * some Japanese lyrics say "en"). Kanji alone in a Chinese song are Chinese.
     */
    fun japaneseLines(language: String?, lines: List<String>): List<Boolean> {
        val says = language?.let { TranslateParse.base(it) }
        val song = says == "ja" || (says != "zh" && lines.any { hasAny(it, KANA) })
        return lines.map { hasAny(it, KANA) || (song && hasAny(it, KANJI)) }
    }

    // ------------------------------------------------------------------ credits

    private val WRITER_TAGS = setOf(
        "词", "詞", "作词", "作詞", "曲", "作曲", "词曲", "詞曲", "作词作曲", "作詞作曲", "writtenby", "lyricsby", "composedby", "lyricist", "composer",
    )
    private val CREDIT_TAGS = setOf(
        "编曲", "編曲", "和声", "和聲", "混音", "吉他", "制作人", "製作人", "演唱", "原唱", "翻唱", "后期", "後期", "和音", "录音", "錄音", "策划", "策劃",
        "伴奏", "美工", "海报", "海報", "旁白", "producedby", "arrangedby", "mixing", "mastering", "vocal", "vocals", "guitar", "bass", "drums",
        "producer", "arranger",
    )
    private const val CREDIT_SUFFIXES = "词詞曲声聲音"

    private fun normTag(t: String) = t.lowercase().filter { !it.isWhitespace() }

    private fun isCreditTag(t: String) =
        t in WRITER_TAGS || t in CREDIT_TAGS || (t.codePointCount(0, t.length) <= 4 && t.isNotEmpty() && t.last() in CREDIT_SUFFIXES)

    private fun tagPieces(n: String): List<String> =
        n.filter { it !in 'a'..'z' }.split('/', '&', '、', ',', '，', '・', '·').filter { it.isNotEmpty() }

    /** A label that only names credits. */
    internal fun isCreditLabel(t: String): Boolean {
        val n = normTag(t)
        if (n in WRITER_TAGS || n in CREDIT_TAGS) return true
        val pieces = tagPieces(n)
        return pieces.isNotEmpty() && pieces.all { isCreditTag(it) }
    }

    private fun isWriterLabel(t: String): Boolean {
        val n = normTag(t)
        return n in WRITER_TAGS || (isCreditLabel(t) && tagPieces(n).any { it in WRITER_TAGS })
    }

    private fun splitLabel(t: String): Pair<String, String>? {
        val i = t.indexOfFirst { it == ':' || it == '：' }
        if (i < 0) return null
        val name = t.substring(0, i)
        val rest = t.substring(i + 1).trimStart()
        return if (name.isNotEmpty() && rest.isNotEmpty()) name to rest else null
    }

    /** A "Label: names" credit line rather than a lyric. */
    fun isCreditLine(t: String): Boolean = splitLabel(t.trim())?.let { isCreditLabel(it.first) } ?: false

    private fun splitNames(t: String) = t.split('/', '、', '，', ',').map { it.trim() }.filter { it.isNotEmpty() }

    internal fun writersOn(t: String): List<String> =
        splitLabel(t.trim())?.takeIf { isWriterLabel(it.first) }?.let { splitNames(it.second) } ?: emptyList()

    internal fun dedup(names: List<String>): List<String> = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    // ------------------------------------------------------------------ LRC

    /** Between a stamp's brackets there is never more than this. */
    private const val LONGEST_STAMP = 32

    /** Lines sung several times are written out up to this many letters more: a text can be made up to fill the memory. */
    private const val MAX_REPEATED = 4L * 1024 * 1024

    /** A time in a line: where it is, with its brackets, and what is between them. */
    private class Stamp(val at: IntRange, val time: String)

    /** `[mm:ss.xx]` stamps, and `[mm:ss]` ones in front of the words. */
    private fun lineStamps(s: String) = stamps(s, '[', ']')

    /** `<mm:ss.xx>` word stamps. */
    private fun wordStamps(s: String) = stamps(s, '<', '>')

    private fun stamps(s: String, open: Char, close: Char): List<Stamp> {
        val out = ArrayList<Stamp>()
        // Nothing but line stamps so far. Further on, "[12:30]" is one of the words.
        var front = open == '['
        var end = -1
        var i = s.indexOf(open)
        while (i >= 0) {
            if (end < i) end = s.indexOf(close, i)
            if (end < 0) break
            if (front && s.substring(out.lastOrNull()?.let { it.at.last + 1 } ?: 0, i).isNotBlank()) front = false
            val time = if (end - i <= LONGEST_STAMP) s.substring(i + 1, end) else ""
            if (isTime(time, wholeSeconds = front)) {
                out += Stamp(i..end, time)
                i = s.indexOf(open, end + 1)
            } else {
                i = s.indexOf(open, i + 1)
            }
        }
        return out
    }

    private fun isTime(t: String, wholeSeconds: Boolean): Boolean {
        fun digits(d: String) = d.isNotEmpty() && d.all { it in '0'..'9' }
        val colon = t.indexOf(':')
        if (colon < 0 || !digits(t.substring(0, colon))) return false
        val seconds = t.substring(colon + 1)
        val dot = seconds.indexOf('.')
        return if (dot < 0) wholeSeconds && digits(seconds) else digits(seconds.substring(0, dot)) && digits(seconds.substring(dot + 1))
    }

    /** [s] with the [stamps] in it taken out. */
    private fun without(s: String, stamps: List<Stamp>): String {
        val out = StringBuilder(s.length)
        var at = 0
        for (t in stamps) {
            out.append(s, at, t.at.first)
            at = t.at.last + 1
        }
        return out.append(s, at, s.length).toString()
    }

    private val LRC_META_TAGS = setOf("ti", "ar", "al", "au", "lr", "length", "by", "offset", "re", "tool", "ve", "#")

    /** An LRC time (`mm:ss.xx`, `h:mm:ss.xx` or seconds) in ms. */
    fun lrcTime(t: String): Int {
        val p = t.split(':')
        fun d(s: String) = s.toDoubleOrNull() ?: 0.0
        val ms = when (p.size) {
            1 -> d(p[0]) * 1000
            2 -> d(p[0]).toLong() * 60_000.0 + d(p[1]) * 1000
            3 -> d(p[0]).toLong() * 3_600_000.0 + d(p[1]).toLong() * 60_000.0 + d(p[2]) * 1000
            else -> 0.0
        }
        return ms.roundToInt()
    }

    /** Text and word stamps alternating, text first (the way a split with a capture group returns them). */
    private fun splitStamps(s: String): List<String> {
        val out = mutableListOf<String>()
        var at = 0
        for (t in wordStamps(s)) {
            out += s.substring(at, t.at.first)
            out += t.time
            at = t.at.last + 1
        }
        out += s.substring(at)
        return out
    }

    private fun metaOf(a: String): Pair<String, String>? {
        if (!a.startsWith('[') || !a.endsWith(']')) return null
        val inner = a.substring(1, a.length - 1)
        val i = inner.indexOf(':')
        if (i < 0) return null
        val tag = inner.substring(0, i)
        if (tag.isEmpty() || !tag.all { it.isLetterOrDigit() || it == '_' } || tag !in LRC_META_TAGS) return null
        return tag to inner.substring(i + 1)
    }

    /**
     * Line LRC, enhanced (word by word) LRC and `[bg: ...]` background vocals. A line with several
     * times is sung at each, and the lines come in the order they are sung.
     */
    fun lrc(text: String, songMs: Int): List<LyricLine> {
        val lines = mutableListOf<MLine>()
        var room = MAX_REPEATED
        val meta = HashMap<String, String>()
        for (raw in text.split('\n')) {
            val a = raw.trim()
            val tag = metaOf(a)
            if (tag != null) {
                meta[tag.first] = tag.second
                continue
            }
            val stamps = lineStamps(a)
            if (stamps.isEmpty()) continue
            val times = stamps.map { lrcTime(it.time) }
            val g = without(a, stamps).trim()
            // `[bg: ...]` at the end of the line.
            val bgAt = g.lastIndexOf("[bg:")
            val hasBg = bgAt >= 0 && g.substring(bgAt).trimEnd().endsWith(']')
            val main = if (hasBg) g.substring(0, bgAt) else g
            val bg = if (hasBg) g.substring(bgAt + 4).trimEnd().dropLast(1) else null
            val o = splitStamps(main)
            // Whitespace-only text between two stamps: the words are spaced by their own segments.
            val spaced = o.indices.any { e -> e % 2 == 0 && e > 0 && e < o.size - 1 && o[e].isNotEmpty() && o[e].isBlank() }
            val parts = mutableListOf<MPart>()
            var prev: Int? = null
            val b = StringBuilder()
            fun walk(w: String, isBg: Boolean) {
                for ((m, seg) in splitStamps(w).withIndex()) {
                    if (m % 2 == 0) {
                        var d = seg
                        if (spaced) {
                            val t = d.trim()
                            d = if (t.isEmpty() && d.isNotEmpty()) " " else t
                        }
                        b.append(d)
                        parts.lastOrNull()?.let { it.text += d }
                    } else {
                        val d = lrcTime(seg)
                        val p = prev
                        val l = parts.lastOrNull()
                        if (p != null && l != null) l.dur = d - p
                        parts += MPart(d, 0, "", isBg)
                        prev = d
                    }
                }
            }
            walk(main, false)
            if (bg != null) walk(bg, true)
            if (isCreditLine(without(main, wordStamps(main)))) continue
            val words = b.toString().trim()
            if (parts.isEmpty()) {
                // A file can write a chorus once, with all of its times.
                room -= (times.size - 1L) * words.length
                for (t in if (room >= 0) times else times.take(1)) lines += MLine(t, 0, words)
            } else {
                val first = times.min()
                lines += MLine(first, times.max() - first, words, parts)
            }
        }
        // Repeats belong further down, and files have the odd time out of order.
        lines.sortBy { it.start }
        val n = lines.size
        for (l in 0 until n) {
            val a = lines[l]
            if (l + 1 < n) {
                val next = lines[l + 1].start
                if (a.dur == 0) a.dur = maxOf(next - a.start, 0)
                if (a.parts.isNotEmpty()) {
                    var c = next
                    for (f in a.parts) c = maxOf(c, f.start)
                    a.parts.last().dur = maxOf(next - a.parts.last().start, 0)
                    a.dur = maxOf(c - a.start, 0)
                }
            } else {
                val i = songMs - a.start
                if (a.dur == 0 && i > 0) a.dur = i
                a.parts.lastOrNull()?.let { last ->
                    val u = songMs - last.start
                    if (u > 0) last.dur = u
                }
            }
        }
        meta["offset"]?.trim()?.let { off ->
            // A whole number is milliseconds, the tag's own unit; a decimal one is seconds.
            val shift = off.toLongOrNull()?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
                ?: ((off.toDoubleOrNull() ?: 0.0) * 1000).toInt()
            for (a in lines) {
                a.start = minus(a.start, shift)
                for (p in a.parts) p.start = minus(p.start, shift)
            }
        }
        return lines.map { it.out() }
    }

    /** [a] less [b], stopping at the ends of the range: a file can name any offset. */
    private fun minus(a: Int, b: Int): Int = (a.toLong() - b).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    /** The songwriters an LRC text credits (`[au:]`, `[lr:]` and "Written by: ..." lines). */
    fun lrcSongwriters(text: String): List<String> {
        val n = mutableListOf<String>()
        for (s in text.split('\n')) {
            val e = s.trim()
            val tag = metaOf(e)
            if (tag != null) {
                if (tag.first == "au" || tag.first == "lr") n += splitNames(tag.second)
                continue
            }
            val stamps = lineStamps(e)
            if (stamps.isNotEmpty()) {
                var o = without(e, stamps)
                val bg = o.lastIndexOf("[bg:")
                if (bg >= 0) o = o.substring(0, bg)
                n += writersOn(without(o, wordStamps(o)))
            }
        }
        return dedup(n)
    }

    // ------------------------------------------------------------------ TTML

    /** `1.5s`, `2m`, `1h`, `250ms`, or `h:m:s.fff`, `m:s.fff`, `s.fff`, in ms. */
    fun ttmlTime(input: String): Int {
        val t = input.trim()
        if (t.isEmpty()) return 0
        for ((suffix, mul) in listOf("ms" to 1.0, "h" to 3_600_000.0, "m" to 60_000.0, "s" to 1000.0)) {
            val n = t.removeSuffix(suffix)
            if (n.length != t.length && n.isNotEmpty() && n.all { it in '0'..'9' || it == '.' }) {
                return ((n.toDoubleOrNull() ?: 0.0) * mul).roundToInt()
            }
        }
        val s = t.split(':').map { p -> p.filter { it in '0'..'9' || it == '.' }.toDoubleOrNull() ?: 0.0 }
        val ms = when (s.size) {
            1 -> s[0] * 1000
            2 -> s[0].toLong() * 60_000.0 + s[1] * 1000
            3 -> s[0].toLong() * 3_600_000.0 + s[1].toLong() * 60_000.0 + s[2] * 1000
            else -> 0.0
        }
        return ms.roundToInt()
    }

    private fun local(n: Node) = n.nodeName.substringAfter(':')

    private fun elements(n: Node, name: String): List<Element> {
        val out = mutableListOf<Element>()
        var c = n.firstChild
        while (c != null) {
            if (c is Element && local(c) == name) out += c
            c = c.nextSibling
        }
        return out
    }

    private fun descendant(n: Node, name: String): Element? {
        var c = n.firstChild
        while (c != null) {
            if (c is Element) {
                if (local(c) == name) return c
                descendant(c, name)?.let { return it }
            }
            c = c.nextSibling
        }
        return null
    }

    private fun attr(e: Element, name: String): String? {
        val m = e.attributes
        for (i in 0 until m.length) {
            val a = m.item(i)
            if (a.nodeName.substringAfter(':') == name && !a.nodeName.startsWith("xmlns")) return a.nodeValue
        }
        return null
    }

    private fun isText(n: Node) = n.nodeType == Node.TEXT_NODE || n.nodeType == Node.CDATA_SECTION_NODE

    /** The text of a node and its spans. */
    private fun spanText(n: Node): String {
        val s = StringBuilder()
        var c = n.firstChild
        while (c != null) {
            if (isText(c)) s.append(c.nodeValue) else if (c is Element && local(c) == "span") s.append(spanText(c))
            c = c.nextSibling
        }
        return s.toString()
    }

    private fun children(n: Node): List<Node> {
        val out = mutableListOf<Node>()
        var c = n.firstChild
        while (c != null) {
            out += c
            c = c.nextSibling
        }
        return out
    }

    /** A paragraph's (or transliteration's) children as parts, its text, and whether any part is timed. */
    private fun ttmlParts(node: Node, lineStart: Int): Triple<MutableList<MPart>, String, Boolean> {
        val s = StringBuilder()
        val parts = mutableListOf<MPart>()
        var timed = false
        for (u in children(node)) {
            val bg = u is Element && attr(u, "role") == "x-bg"
            val group = if (bg) children(u) else listOf(u)
            for (m in group) {
                if (isText(m)) {
                    val t = m.nodeValue.orEmpty()
                    if (t.isEmpty()) continue
                    s.append(t)
                    val start = parts.lastOrNull()?.let { it.start + it.dur } ?: lineStart
                    parts += MPart(start, 0, t, bg)
                } else if (m is Element && local(m) == "span") {
                    val p = spanText(m)
                    if (p.isEmpty()) continue
                    val b = ttmlTime(attr(m, "begin").orEmpty())
                    val e = ttmlTime(attr(m, "end").orEmpty())
                    parts += MPart(b, e - b, p, bg)
                    s.append(p)
                    timed = true
                }
            }
        }
        if (!timed) parts.clear()
        return Triple(parts, s.toString(), timed)
    }

    private fun parseXml(src: String): Element? = runCatching {
        // Lyrics bring no entities of their own, so a file that does is not read: nothing is fetched or blown up.
        if (src.length > MAX_TTML || src.contains("<!DOCTYPE", ignoreCase = true) || src.contains("<!ENTITY", ignoreCase = true)) return null
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        for ((feature, on) in listOf(
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
        )) {
            // Not every parser knows every feature.
            try {
                f.setFeature(feature, on)
            } catch (_: Exception) {
            }
        }
        f.newDocumentBuilder().apply { setErrorHandler(null) }
            .parse(org.xml.sax.InputSource(StringReader(src))).documentElement
    }.getOrNull()

    /** Apple-style TTML with agents, background vocals, and the translations and transliterations in its metadata. */
    fun ttml(text: String, songMs: Int): TtmlLyrics {
        fun empty(lang: String?) = TtmlLyrics(emptyList(), false, lang, emptyList())
        val tt = parseXml(text.replace("\\\"", "\"")) ?: return empty(null)
        if (local(tt) != "tt") return empty(null)
        val body = elements(tt, "body").firstOrNull()
        val language = attr(tt, "lang") ?: body?.let { attr(it, "lang") }
        if (body == null) return empty(language)
        val headMeta = elements(tt, "head").firstOrNull()?.let { elements(it, "metadata").firstOrNull() }
        // Agents: people and characters are v1, v2, ...; anything else sings for everyone.
        val agents = HashMap<String, String>()
        if (headMeta != null) {
            var k = 0
            for (a in elements(headMeta, "agent")) {
                val id = attr(a, "id") ?: continue
                val kind = attr(a, "type").orEmpty()
                if (kind == "person" || kind == "character") {
                    k++
                    agents[id] = "v$k"
                } else {
                    agents[id] = "v1000"
                }
            }
        }
        val ps = elements(body, "div").flatMap { elements(it, "p") }
        if (ps.isEmpty()) return empty(language)
        val lines = mutableListOf<MLine>()
        val keys = HashMap<String, MutableList<Int>>()
        var wordSynced = false
        for (p in ps) {
            val begin = attr(p, "begin") ?: continue
            val start = ttmlTime(begin)
            val end = ttmlTime(attr(p, "end").orEmpty())
            val (parts, line, timed) = ttmlParts(p, start)
            wordSynced = wordSynced || timed
            val agent = attr(p, "agent")?.let { agents[it] ?: it }
            attr(p, "key")?.let { keys.getOrPut(it) { mutableListOf() } += lines.size }
            lines += MLine(start, end - start, line, parts, agent)
        }
        // Translations and transliterations, matched to lines by key.
        val metaRoot = headMeta?.let { descendant(it, "iTunesMetadata") ?: it }
        if (metaRoot != null) {
            descendant(metaRoot, "translations")?.let { ts ->
                val defaultLang = attr(ts, "lang")
                for (t in elements(ts, "translation")) {
                    val lang = attr(t, "lang") ?: defaultLang
                    for (item in children(t).filterIsInstance<Element>()) {
                        val key = attr(item, "for") ?: attr(t, "for") ?: continue
                        val txt = spanText(item)
                        if (lang == null || txt.isBlank()) continue
                        // Two in one language: the first is shown.
                        for (i in keys[key].orEmpty()) lines[i].translations.putIfAbsent(lang, txt)
                    }
                }
            }
            descendant(metaRoot, "transliterations")?.let { ts ->
                for (t in elements(ts, "transliteration")) {
                    for (item in children(t).filterIsInstance<Element>()) {
                        val key = attr(item, "for") ?: continue
                        for (i in keys[key].orEmpty()) {
                            val (parts, line, _) = ttmlParts(item, lines[i].start)
                            if (line.isEmpty()) continue
                            lines[i].romanization = line
                            lines[i].romanParts = parts
                        }
                    }
                }
            }
        }
        val song = attr(body, "dur")?.let { ttmlTime(it) } ?: songMs
        val writers = mutableListOf<String>()
        if (headMeta != null) {
            descendant(headMeta, "songwriters")?.let { sw -> for (w in elements(sw, "songwriter")) writers += spanText(w) }
            for (meta in elements(headMeta, "meta")) {
                val key = attr(meta, "key")
                if (key == "songwriter" || key == "songwriters") attr(meta, "value")?.let { writers += it }
            }
        }
        return TtmlLyrics(insertInstrumentals(lines, song).map { it.out() }, wordSynced, language, dedup(writers))
    }

    /** [lines] with the instrumental ones added. */
    internal fun withInstrumentals(lines: List<LyricLine>, songMs: Int): List<LyricLine> {
        fun part(w: LyricWord) = MPart(w.startMs, w.endMs - w.startMs, w.text, w.background)
        return insertInstrumentals(lines.mapTo(mutableListOf()) { MLine(it.startMs, it.endMs - it.startMs, it.text, it.words.mapTo(mutableListOf(), ::part), it.agent) }, songMs).map { it.out() }
    }

    /** Instrumental lines for long gaps before, between and after the sung lines. */
    private fun insertInstrumentals(lines: MutableList<MLine>, songMs: Int): List<MLine> {
        if (lines.isEmpty()) return lines
        // A line that ends before it starts (no `end`, or `end="00:00:00.000"`) runs to the next line, the last to the song's end.
        for (i in lines.indices) {
            if (lines[i].dur < 0) {
                val until = lines.getOrNull(i + 1)?.start ?: songMs
                lines[i].dur = maxOf(until - lines[i].start, 0)
            }
        }
        fun gap(start: Int, dur: Int) = MLine(start, dur, "", instrumental = true)
        val out = ArrayList<MLine>(lines.size + 4)
        if (lines[0].start > INSTRUMENTAL_GAP_MS) out += gap(0, lines[0].start)
        // The latest end, not the last line's: one with a bad end would put a break over the whole song.
        val lastEnd = lines.maxOf { it.end }
        for ((i, l) in lines.withIndex()) {
            out += l
            if (i + 1 < lines.size) {
                val f = lines[i + 1].start - l.end
                if (f > INSTRUMENTAL_GAP_MS) out += gap(l.end, f)
            }
        }
        if (songMs - lastEnd > INSTRUMENTAL_GAP_MS) out += gap(lastEnd, songMs - lastEnd)
        return out
    }
}
