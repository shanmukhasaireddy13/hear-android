package io.github.grapedjuice.ytmrs.player

import java.text.Normalizer

/**
 * How well a name matches what somebody said, as speech recognition wrote it down: other
 * spellings, words in another order, no accents and no punctuation, and the artist said along
 * with the title.
 */
internal object SpokenNames {
    /** From here on a name is taken to be the one that was said. */
    const val STRONG = 0.60

    private const val SAME_WORD = 0.85
    private const val OTHER_ORDER = 0.99
    private const val BEST_FUZZY = 0.98
    private const val BEST_TITLE_LEFT = 0.95
    private const val BEST_CORE = 0.94

    private val NOT_WORDS = Regex("[^\\p{L}\\p{N}\\s]")
    private val SPACES = Regex("\\s+")
    private val MARKS = Regex("\\p{Mn}+")
    private val BRACKETS = Regex("""\([^()]*\)|\[[^\[\]]*]""")

    /**
     * How well [title] by [artists] matches [said], 0 to 1. With [brackets] set, what a title
     * has in brackets ("(Remastered 2011)") may be left unsaid.
     */
    fun score(said: String, title: String, artists: List<String> = emptyList(), brackets: Boolean = false): Double {
        val words = words(said)
        if (words.isEmpty()) return 0.0
        val left = withoutArtists(words.toSet(), artists)
        val full = scoreTitle(words, words(title), left)
        if (!brackets) return full
        val core = withoutBrackets(title)
        if (core == title) return full
        return maxOf(full, scoreTitle(words, words(core), left).coerceAtMost(BEST_CORE))
    }

    /** Whether [name] is exactly what was [said]: the words in any order, or the same letters with other spaces ("new jeans", "NewJeans"). */
    fun same(name: String, said: String): Boolean {
        val a = words(name)
        val b = words(said)
        return a.isNotEmpty() && (a.sorted() == b.sorted() || joined(a) == joined(b))
    }

    /** Whether [said] is [title] and then one of [artists], and nothing else: "one more time daft punk", with or without "by". Spaces within a name don't matter. */
    fun titleThenArtist(said: String, title: String, artists: List<String>): Boolean {
        val all = words(said)
        val t = joined(words(title))
        if (t.isEmpty()) return false
        return (1 until all.size).any { i ->
            if (joined(all.take(i)) != t) return@any false
            val rest = all.drop(i)
            val after = joined(rest)
            val afterBy = if (rest.first() == "by") joined(rest.drop(1)) else after
            artists.any { a -> joined(words(a)).let { it.isNotEmpty() && (it == after || it == afterBy) } }
        }
    }

    private fun joined(words: List<String>): String = words.joinToString("")

    private fun scoreTitle(said: List<String>, title: List<String>, left: Set<String>): Double {
        if (joined(title) == joined(said)) return 1.0
        val saidSet = said.toSet()
        val titleSet = title.toSet()
        if (titleSet == saidSet) return OTHER_ORDER
        // Nothing but the artist was said: any song of theirs is as good as another.
        if (left.isEmpty()) return 0.5
        if (titleSet == left) return BEST_TITLE_LEFT
        // "Go" or "up" is in half of all titles.
        if ((saidSet.size == 1 && saidSet.first().length < 4) || said.sumOf { it.length } + said.size - 1 < 5) return 0.0
        return overlap(left, titleSet).coerceAtMost(BEST_FUZZY)
    }

    /** The words said that are not one of the artists' names. */
    private fun withoutArtists(said: Set<String>, artists: List<String>): Set<String> {
        val names = artists.flatMap(::words)
        return said.filterNotTo(LinkedHashSet()) { w -> if (w.length < 4) w in names else names.any { alike(w, it) >= SAME_WORD } }
    }

    /** How much of each side the other one has, 0 to 1. */
    private fun overlap(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        fun has(w: String, others: Set<String>) = others.any { it == w || alike(w, it) >= SAME_WORD }
        val ofA = a.count { has(it, b) }.toDouble() / a.size
        val ofB = b.count { has(it, a) }.toDouble() / b.size
        return if (ofA + ofB > 0) 2 * ofA * ofB / (ofA + ofB) else 0.0
    }

    /** [s] as words: no case, accents or punctuation. An apostrophe joins ("don't" is said as one word). */
    fun words(s: String): List<String> {
        val plain = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").uppercase().lowercase()
        val joined = plain.replace("'", "").replace("\u2019", "")
        return NOT_WORDS.replace(Normalizer.normalize(joined, Normalizer.Form.NFC), " ").split(SPACES).filter { it.isNotEmpty() }
    }

    private fun withoutBrackets(title: String): String {
        var s = title
        while (true) {
            val next = BRACKETS.replace(s, " ")
            if (next == s) return s
            s = next
        }
    }

    /** The Jaro-Winkler likeness of two words, 0 to 1. */
    internal fun alike(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val reach = maxOf(a.length, b.length) / 2 - 1
        if (reach < 0) return 0.0
        val inA = BooleanArray(a.length)
        val inB = BooleanArray(b.length)
        var matches = 0
        for (i in a.indices) {
            for (j in maxOf(0, i - reach)..minOf(b.length - 1, i + reach)) {
                if (inB[j] || a[i] != b[j]) continue
                inA[i] = true
                inB[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0.0
        var swapped = 0
        var k = 0
        for (i in a.indices) {
            if (!inA[i]) continue
            while (!inB[k]) k++
            if (a[i] != b[k]) swapped++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / a.length + m / b.length + (m - swapped / 2.0) / m) / 3
        if (jaro <= 0.7) return jaro
        return jaro + a.commonPrefixWith(b).length.coerceAtMost(4) * 0.1 * (1 - jaro)
    }
}
