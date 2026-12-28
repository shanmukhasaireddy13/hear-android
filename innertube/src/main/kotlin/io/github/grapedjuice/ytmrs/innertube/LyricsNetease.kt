package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import java.text.Normalizer
import kotlin.math.abs

/**
 * Reading NetEase Cloud Music's answers: which of its songs is this one, and that song's lyrics.
 * It is strong on Chinese songs, and often has a Chinese translation and a romanization. Pure
 * functions; [LyricsClient] asks, and only while one of its sources is on.
 */
object LyricsNetease {
    private fun nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

    private inline fun String.codePointsAll(test: (Int) -> Boolean): Boolean {
        var i = 0
        while (i < length) {
            val c = codePointAt(i)
            if (!test(c)) return false
            i += Character.charCount(c)
        }
        return true
    }

    /**
     * A name for comparing: letters and digits only, in one width and case, with "Slowed Down"
     * and "Speed Up" spelt as the shorter forms other releases use.
     */
    internal fun norm(name: String): String {
        val b = StringBuilder()
        nfkc(name).codePoints().filter { Character.isLetterOrDigit(it) }.forEach { b.appendCodePoint(it) }
        return b.toString().lowercase().replace("sloweddown", "slowed").replace("speedup", "spedup")
    }

    /** A song's or artist's name and its other names, for comparing. */
    private fun names(v: JsonElement): List<String> =
        (listOf(v["name"].str) + listOf("alia", "alias", "tns", "transNames").flatMap { k -> v[k].items.map { it.str } })
            .filterNotNull().map(::norm).filter { it.isNotEmpty() }

    /** Latin letters, accented ones too. */
    private fun latin(s: String): Boolean =
        s.codePointsAll { c -> !Character.isLetter(c) || c < 0x80 || c in 0xC0..0x24F || c in 0x1E00..0x1EFF }

    private val VERSION_WORDS = setOf(
        "live", "remix", "mix", "edit", "slowed", "sped", "speed", "nightcore", "daycore", "reverb", "acoustic", "instrumental", "inst",
        "version", "ver", "cover", "demo", "karaoke", "remaster", "remastered", "piano", "tv", "short", "vocal", "from",
    )
    private val VERSION_SIGNS = listOf("版", "现场", "現場", "伴奏", "翻唱")
    private val GUEST_WORDS = setOf("feat", "ft", "featuring", "with", "w", "prod")
    private const val OPEN = "([（［【"
    private const val CLOSE = ")]）］】"
    private val DASHES = listOf(" - ", " – ", " — ", " － ")

    private fun hasLetter(s: String) = !s.codePointsAll { !Character.isLetter(it) }

    /**
     * The title before its translation: "晴天" for "晴天 (Sunny Day)", "孤勇者" for "孤勇者 -
     * Warrior of the Darkness", one at a time from the end. Only a title in another script has
     * one, and a bracket or dash naming a version ("(Live)", "- Slowed") or a guest ("(feat.
     * Someone)") isn't a translation. After a dash it's Latin letters alone, as "A - B" can be all
     * of a title. What's left is as it was written, full-width letters and all.
     */
    fun titleBeforeTranslation(title: String): String? {
        val t = title.trimEnd()
        val open = t.indexOfLast { it in OPEN }
        val (base, extra) = if (open >= 0 && t.isNotEmpty() && t.last() in CLOSE) {
            t.substring(0, open) to t.substring(open)
        } else {
            val dash = DASHES.firstOrNull { it in t } ?: return null
            val at = t.lastIndexOf(dash)
            val after = t.substring(at + dash.length)
            if (!hasLetter(after) || !latin(nfkc(after))) return null
            t.substring(0, at) to after
        }
        // A bracket inside another ("曲 (Foo (Bar))") isn't cut in two.
        if (extra.count { it in CLOSE } > 1 || base.count { it in OPEN } != base.count { it in CLOSE }) return null
        val folded = nfkc(extra).lowercase()
        val words = folded.split(NOT_WORD).filter { it.isNotEmpty() }
        if (words.firstOrNull() in GUEST_WORDS) return null
        if (words.any { it in VERSION_WORDS } || VERSION_SIGNS.any { it in folded }) return null
        if (!hasLetter(base) || latin(nfkc(base))) return null
        val own = base.trimEnd()
        return titleBeforeTranslation(own) ?: own
    }

    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

    private class Hit(
        val shortened: Boolean,
        /** Only another name of it ("Lemon (Live)", also known as "Lemon") is the title. */
        val aliased: Boolean,
        val delta: Long,
        val id: Long,
        val length: Long,
        val name: String,
        val first: String,
        val credits: List<String>,
    )

    /**
     * The songs among [hits] that are this one, best first: the same title (or the title before
     * its translation, or one of the hit's other names), an artist going by the artist's name,
     * and a length within 4 s. Slowed and sped-up releases say so in their titles, so they only
     * match their own entry. When the artist is written in another script here ("Kenshi Yonezu"
     * for 米津玄師), the title has to match, the length be within a second, and every such hit be by
     * the same artist. A hit with the whole title beats one with the title before its
     * translation. After the best come its other releases: the same name by the same artists,
     * within a second of its length.
     */
    fun matches(hits: JsonElement?, title: String, artist: String, durMs: Int): List<Long> {
        val titles = listOfNotNull(title, titleBeforeTranslation(title)).map(::norm).filter { it.isNotEmpty() }
        val latinArtist = latin(artist)
        val who = norm(artist)
        if (titles.isEmpty() || who.isEmpty()) return emptyList()
        val all = ArrayList<Hit>()
        val named = ArrayList<Hit>()
        val byLength = ArrayList<Hit>()
        for (song in hits.items) {
            val id = song["id"].double?.toLong() ?: continue
            val length = (song["dt"].double ?: song["duration"].double)?.toLong() ?: continue
            val delta = abs(length - durMs)
            val artists = song["ar"].items.ifEmpty { song["artists"].items }
            val own = names(song)
            if (delta > 4000 || own.none { it in titles }) continue
            val first = artists.firstOrNull()?.get("name").str.orEmpty()
            val name = norm(song["name"].str.orEmpty())
            val hit = Hit(
                shortened = titles[0] !in own, aliased = name !in titles, delta, id, length, name, first,
                credits = artists.map { norm(it["name"].str.orEmpty()) }.sorted(),
            )
            if (artists.any { who in names(it) }) {
                named += hit
            } else if (first.isNotEmpty() && delta <= 1000 && latin(first) != latinArtist) {
                byLength += hit
            }
            all += hit
        }
        // By length alone, only when every such hit is by one artist.
        val picks = if (named.isNotEmpty() || byLength.distinctBy { it.first }.size > 1) named else byLength
        val order = compareBy<Hit>({ it.shortened }, { it.aliased }, { it.delta }, { it.id })
        val best = picks.minWithOrNull(order) ?: return emptyList()
        return all.filter { it.name == best.name && it.credits == best.credits && abs(it.length - best.length) <= 1000 }
            .sortedWith(compareBy({ it.id != best.id }, { it.delta }, { it.id })).map { it.id }
    }

    /** Lines of its own that aren't lyrics: who holds the rights, and "pure music, enjoy" on instrumentals. */
    private fun notice(t: String): Boolean = "纯音乐，请欣赏" in t || t.trim().substringBefore(':').substringBefore('：').let { it != t.trim() && "版权" in it }

    /** The writers on its credit lines, which come as JSON ahead of the timed lines. */
    private fun songwriters(text: String): List<String> {
        val credits = text.lines().filter { it.trimStart().startsWith('{') }
            .mapNotNull { l -> runCatching { InnerTube.json.parseToJsonElement(l.trim()) }.getOrNull() }
            .map { v -> v["c"].items.joinToString("") { it["tx"].str.orEmpty() } }
        return LyricsParse.dedup(credits.flatMap { LyricsParse.writersOn(it) } + LyricsParse.lrcSongwriters(text))
    }

    private val YRC_LINE = Regex("""^\[\s*(\d{1,9})\s*,\s*(\d{1,9})\s*](.*)$""")
    private val YRC_WORD = Regex("""\(\s*(\d{1,9})\s*,\s*(\d{1,9})\s*,\s*-?\d{1,9}\s*\)""")

    /** A time in ms, if a song could have it (up to a day). */
    private fun ms(s: String): Int? = s.toIntOrNull()?.takeIf { it in 0..86_400_000 }

    /** The word-timed format: `[start,length](start,length,0)word(start,length,0)word...` a line, in ms. */
    internal fun words(text: String, songMs: Int): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        for (raw in text.lines()) {
            val m = YRC_LINE.find(raw.trim()) ?: continue
            val start = ms(m.groupValues[1]) ?: continue
            val dur = ms(m.groupValues[2]) ?: continue
            val rest = m.groupValues[3]
            // A stamp with a time no song has is part of the word before it.
            val stamps = YRC_WORD.findAll(rest).filter { ms(it.groupValues[1]) != null && ms(it.groupValues[2]) != null }.toList()
            val parts = stamps.mapIndexed { i, s ->
                val from = ms(s.groupValues[1])!!
                LyricWord(from, from + ms(s.groupValues[2])!!, rest.substring(s.range.last + 1, stamps.getOrNull(i + 1)?.range?.first ?: rest.length))
            }
            val line = parts.joinToString("") { it.text }.trim()
            if (line.isEmpty() || LyricsParse.isCreditLine(line) || notice(line)) continue
            lines += LyricLine(start, start + dur, line, parts)
        }
        return LyricsParse.withInstrumentals(lines, songMs)
    }

    private fun sung(l: LyricLine) = !l.instrumental && l.text.isNotBlank()

    /**
     * Puts each line of a translation (or with [roman], a romanization) on the sung line starting
     * nearest it, within 80 ms. A line takes one, and the nearest line gets it.
     */
    private fun attach(lines: List<LyricLine>, extras: List<LyricLine>, roman: Boolean): List<LyricLine> {
        val out = lines.toMutableList()
        for (e in extras) {
            val i = out.indices.filter { sung(out[it]) && abs(out[it].startMs - e.startMs) <= 80 }.minByOrNull { abs(out[it].startMs - e.startMs) } ?: continue
            val line = out[i]
            if (line.text == e.text) continue
            if (roman) {
                if (line.romanization == null) out[i] = line.copy(romanization = e.text)
            } else if (line.translations.isEmpty()) {
                out[i] = line.copy(translations = mapOf(CHINESE to e.text))
            }
        }
        return out
    }

    /**
     * Its lyrics in every timing it has: word-timed, by line, or as plain text when its lines
     * have no times. Its translation (into Chinese) and romanization are LRC texts of their own,
     * stamped like the lines they are for.
     */
    fun lyrics(v: JsonElement?, songMs: Int): List<Lyrics> {
        fun text(k: String) = v[k]["lyric"].str.orEmpty()
        // The credit lines are JSON; the rest is LRC.
        fun lrcOnly(t: String) = t.lines().filter { !it.trimStart().startsWith('{') }.joinToString("\n")
        fun extra(k: String) = LyricsParse.lrc(lrcOnly(text(k)), songMs).filter { it.text.isNotBlank() }
        val writers = songwriters(text("lrc") + "\n" + text("yrc"))
        var lines = LyricsParse.lrc(lrcOnly(text("lrc")), songMs).filter { !notice(it.text) }
        lines = attach(attach(lines, extra("tlyric"), false), extra("romalrc"), true)
        var words = words(text("yrc"), songMs)
        words = attach(attach(words, extra("ytlrc"), false), extra("yromalrc"), true)
        // Without those, a word-timed line takes the extras of the line with the same words: in
        // order when both have the same lines, else the nearest within a second, as the two are
        // timed a little differently.
        fun same(a: LyricLine, b: LyricLine) = norm(a.text) == norm(b.text)
        val byLine = lines.filter(::sung)
        val sungWords = words.filter(::sung)
        val inOrder = byLine.size == sungWords.size && byLine.indices.all { same(byLine[it], sungWords[it]) }
        var k = 0
        words = words.map { line ->
            if (!sung(line)) return@map line
            val i = k++
            val from = if (inOrder) byLine[i] else byLine.filter { same(it, line) && abs(it.startMs - line.startMs) <= 1000 }.minByOrNull { abs(it.startMs - line.startMs) }
            if (from == null) line else line.copy(translations = line.translations.ifEmpty { from.translations }, romanization = line.romanization ?: from.romanization)
        }
        val out = ArrayList<Lyrics>()
        LyricsClient.make(LyricsProvider.NeteaseWord, words, null, writers)?.let { out += it }
        // Untimed lyrics come as bare lines, or every line at one time.
        val starts = byLine.map { it.startMs }
        if (starts.distinct().size > 1 || (starts.size == 1 && starts[0] > 0)) {
            LyricsClient.make(LyricsProvider.NeteaseSynced, lines, null, writers)?.let { out += it }
        } else {
            val plain = (if (lines.isEmpty()) LyricsParse.plain(lrcOnly(text("lrc"))) else lines.map { LyricLine(0, 0, it.text) })
                .filter { l -> l.text.trim().let { !(it.startsWith('[') && it.endsWith(']')) } && !notice(l.text) && !LyricsParse.isCreditLine(l.text) }
            LyricsClient.make(LyricsProvider.NeteasePlain, plain, null, writers)?.takeIf { it.usable }?.let { out += it }
        }
        return out
    }

    /** What its translations are in. */
    private const val CHINESE = "zh-Hans"
}
