package io.github.grapedjuice.ytmrs.innertube

import kotlin.math.abs

/** QRC, QQ Music's lyrics format, with every syllable timed. Pure functions; times are milliseconds. */
object LyricsQrc {
    private class Syllable(var text: String, val start: Int, val dur: Int)

    private class Line(var time: Int, var duration: Int, var text: String, val syllables: MutableList<Syllable>, var agent: String? = null) {
        /** The times of what is left once a singer's name came off the front. */
        fun retime() {
            val f = syllables.firstOrNull() ?: return
            val l = syllables.last()
            time = f.start
            duration = l.start + l.dur - f.start
        }
    }

    private class Singers {
        private val ids = HashMap<String, String>()
        private var next = 1
        var current: String? = null

        fun of(name: String): String = ids.getOrPut(name) {
            when (name.uppercase()) {
                "合", "ALL", "合唱" -> "v1000"
                else -> "v${next++}"
            }
        }
    }

    private const val CONTENT = "LyricContent=\""
    private val END = Regex("\"\\s*(?:/?>|[A-Za-z]+=)")
    private val HEADER = Regex("^\\[([+-]?\\d+),([+-]?\\d+)]")
    private val SYLLABLE = Regex("\\((\\d+),(\\d+)\\)")
    private val TAG = Regex("^\\[[A-Za-z]+:")

    /** The lyrics inside the XML wrapper, or the text itself. */
    private fun content(t: String): String {
        val i = t.indexOf(CONTENT).takeIf { it >= 0 }?.plus(CONTENT.length) ?: return t
        val end = END.find(t, i)?.range?.first ?: return t
        return t.substring(i, end).replace("&quot;", "\"").replace("&amp;", "&")
    }

    /** `[start,duration]text(start,duration)...` */
    private fun line(t: String): Line? {
        val h = HEADER.find(t) ?: return null
        val time = h.groupValues[1].toIntOrNull() ?: return null
        val duration = h.groupValues[2].toIntOrNull() ?: return null
        val rest = t.substring(h.range.last + 1)
        val syllables = mutableListOf<Syllable>()
        var at = 0
        for (m in SYLLABLE.findAll(rest)) {
            val start = m.groupValues[1].toIntOrNull() ?: continue
            val dur = m.groupValues[2].toIntOrNull() ?: continue
            syllables += Syllable(rest.substring(at, m.range.first), start, dur)
            at = m.range.last + 1
        }
        return Line(time, duration, syllables.joinToString("") { it.text }, syllables)
    }

    /** How alike two texts are, 0 to 1: the share of letter pairs they have in common. */
    private fun similarity(a: String, b: String): Float {
        val x = a.lowercase()
        val y = b.lowercase()
        if (x.length < 2 || y.length < 2) return 0f
        val pairs = HashMap<String, Int>()
        for (p in x.zipWithNext { c, d -> "$c$d" }) pairs[p] = (pairs[p] ?: 0) + 1
        var hits = 0
        for (p in y.zipWithNext { c, d -> "$c$d" }) {
            val c = pairs[p] ?: 0
            if (c > 0) {
                pairs[p] = c - 1
                hits++
            }
        }
        return hits * 2f / (x.length + y.length - 2)
    }

    private fun letters(t: String) =
        t.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it in '\u3000'..'\u9fff' || it in '\uac00'..'\ud7af' }

    private fun colonIn(t: CharSequence) = t.indexOfFirst { it == ':' || it == '：' }

    /** Whether a line near the top only names the song. */
    private fun namesSong(line: Line, title: String, artist: String): Boolean {
        if (title.isNotEmpty() || artist.isNotEmpty()) {
            val h = letters(line.text)
            val t = letters(title)
            val a = letters(artist)
            val hasTitle = t.isNotEmpty() && h.contains(t)
            if (hasTitle && a.isNotEmpty() && h.contains(a)) return true
            if (hasTitle && a.isEmpty() && h.length < t.length + 15) return true
            if (a.isNotEmpty() && h == a) return true
            if (similarity(line.text, "$title $artist") > 0.5f) return true
        }
        // Every syllable as long as the first: nobody timed it.
        return line.syllables.size > 2 && line.syllables.all { abs(it.dur - line.syllables[0].dur) < 10 }
    }

    /** Whether a line is sung, not the song's name or a credit. A singer's name in front ("Anna: ...") becomes its agent. */
    private fun keep(line: Line, singers: Singers, early: Boolean, title: String, artist: String): Boolean {
        val syl = line.syllables
        if (syl.isNotEmpty() && early && namesSong(line, title, artist)) return false
        line.agent = singers.current
        val head = StringBuilder()
        var used = 0
        for (s in syl) {
            head.append(s.text)
            used++
            if (colonIn(head) >= 0) break
            if (head.length > 40) return true
        }
        val colon = colonIn(head)
        if (colon < 0) return true
        val name = head.substring(0, colon).trim()
        val alone = head.substring(colon + 1).isBlank()
        if (name.isEmpty()) return true
        if (LyricsParse.isCreditLabel(name)) return false
        if (name.length > (if (alone) 30 else 20)) return true
        if (alone) {
            syl.subList(0, used).clear()
        } else {
            // The name ends inside a syllable: the rest of that one is sung.
            val last = syl[used - 1]
            last.text = last.text.substring(colonIn(last.text) + 1).trimStart()
            syl.subList(0, used - 1).clear()
        }
        line.text = syl.joinToString("") { it.text }
        line.agent = singers.of(name)
        singers.current = line.agent
        line.retime()
        return true
    }

    /** The lines. [title] and [artist] tell the ones that only name the song. */
    fun parse(text: String, songMs: Int, title: String, artist: String): List<LyricLine> {
        val singers = Singers()
        val r = ArrayList<Line>()
        for (raw in content(text).split('\n')) {
            val s = raw.trim()
            if (s.isEmpty() || TAG.containsMatchIn(s)) continue
            val line = line(s) ?: continue
            if (keep(line, singers, r.size < 5, title, artist)) r += line
        }
        val lines = r.mapIndexed { i, a ->
            val next = r.getOrNull(i + 1)?.time
            fun until(start: Int) = if (next != null) maxOf(next - start, 0) else songMs - start
            val words = a.syllables.mapIndexed { j, s ->
                val dur = if (s.dur == 0 && j == a.syllables.lastIndex) until(s.start) else s.dur
                LyricWord(s.start, s.start + dur, s.text)
            }
            LyricLine(a.time, a.time + if (a.duration == 0) until(a.time) else a.duration, a.text, words, a.agent)
        }
        return LyricsParse.withInstrumentals(lines, songMs)
    }

    /** The songwriters the text credits. */
    fun songwriters(text: String): List<String> =
        LyricsParse.dedup(content(text).split('\n').flatMap { s -> line(s.trim())?.let { LyricsParse.writersOn(it.text) } ?: emptyList() })
}
