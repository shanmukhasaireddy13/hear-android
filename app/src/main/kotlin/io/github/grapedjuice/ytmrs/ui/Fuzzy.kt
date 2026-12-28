package io.github.grapedjuice.ytmrs.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Finding what was meant in a short list that is already on the phone: a few letters, a part of a word, a slip of the finger. */
internal object Fuzzy {
    /** One text a thing goes by, and how much a match in it counts. [text] is as [plain] writes it. */
    class Field(val text: String, val weight: Int = 1)

    /** Lowercase without accents, anything that is no letter or digit a space. */
    fun plain(text: String): String = SongList.fold(text).map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").trim()

    /**
     * How well [query] matches a thing by its [fields], the first its name; null when a word of it
     * matches none of them. The start of a field counts most, then the start of a word, then a
     * part of one, then, when [loose], a word with letters left out ("amld") and one with a slip
     * ("quailty").
     */
    fun score(query: String, fields: List<Field>, loose: Boolean = true): Int? {
        val tokens = plain(query).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty() || fields.isEmpty()) return null
        var total = 0
        for (t in tokens) total += fields.mapNotNull { f -> token(t, f.text, loose)?.let { it * f.weight } }.maxOrNull() ?: return null
        // Of two names that match alike, the shorter is the closer one.
        return total - fields.first().text.length / 8
    }

    private fun token(token: String, field: String, loose: Boolean): Int? {
        if (field.startsWith(token)) return 120
        val words = field.split(' ').filter { it.isNotEmpty() }
        val at = words.indexOfFirst { it.startsWith(token) }
        if (at >= 0) return 100 - min(at, 8)
        // Two letters are inside of nearly everything.
        if (token.length >= 3 && token in field) return 70
        if (!loose || token.length < 4) return null
        words.firstOrNull { it[0] == token[0] && it.length <= token.length * 2 && lettersOf(token, it) }?.let { return max(36, 55 - (it.length - token.length)) }
        // The fewer slips, the likelier it is meant.
        val slips = (1..if (token.length <= 5) 1 else 2).firstOrNull { n -> words.any { slip(token, it, n) } }
        return slips?.let { 45 - 10 * it }
    }

    /** Every letter of [token] is in [word], in the same order. */
    private fun lettersOf(token: String, word: String): Boolean {
        var at = 0
        for (c in word) if (at < token.length && token[at] == c) at++
        return at == token.length
    }

    /** [word], or as much of its start as was typed, is at most [limit] letters away from [token]. */
    private fun slip(token: String, word: String, limit: Int): Boolean =
        word.length >= 3 && (distance(token, word, limit) <= limit || (word.length > token.length && distance(token, word.take(token.length), limit) <= limit))

    /** How many letters have to be put in, taken out or changed (two swapped neighbors count once) to turn [a] into [b]; more than [limit] when that is not enough. */
    fun distance(a: String, b: String, limit: Int): Int {
        if (a == b) return 0
        if (abs(a.length - b.length) > limit) return limit + 1
        var before = IntArray(b.length + 1)
        var last = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) {
                var n = min(min(row[j - 1], last[j]) + 1, last[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) n = min(n, before[j - 2] + 1)
                row[j] = n
            }
            if (row.min() > limit && last.min() > limit) return limit + 1
            before = last
            last = row
        }
        return last[b.length]
    }

    /**
     * The one of [offered] that is what was [typed] with its spelling put right: a few letters away
     * and not the same. One that goes on after it counts as far as [typed] goes ("neon tidewater
     * lyrics" for "neon tidewatr" is "neon tidewater").
     */
    fun spelled(typed: String, offered: List<String>): String? {
        val q = words(plain(typed)).joinToString(" ")
        if (q.length < 3) return null
        val limit = (q.length / 4).coerceIn(1, 4)
        val count = words(q).size
        return offered.flatMap { o -> listOf(o.trim(), words(o).take(count).joinToString(" ")) }
            .map { it to distance(q, words(plain(it)).joinToString(" "), limit) }
            .filter { it.second in 1..limit }
            .minByOrNull { it.second }?.first
    }

    private fun words(s: String): List<String> = s.split(' ').filter { it.isNotEmpty() }
}
