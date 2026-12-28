package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind

/** The row of songs heard in Shorts. YouTube Music gives it no id, so its title is all there is to know it by. */
object ShortsShelf {
    private const val WORD = "shorts"

    /** The name YouTube uses in other scripts: Japanese, Korean, Hindi. */
    private val ELSEWHERE = listOf("\u30b7\u30e7\u30fc\u30c8", "\uc1fc\uce20", "\u0936\u0949\u0930\u094d\u091f\u094d\u0938")

    fun matches(shelf: Shelf): Boolean = shelf.kind is ShelfKind.Songs && named(shelf.title)

    fun named(title: String): Boolean {
        val t = title.lowercase()
        var at = t.indexOf(WORD)
        while (at >= 0) {
            // The word itself: in languages written without spaces it can touch other letters.
            val end = at + WORD.length
            if ((at == 0 || !latin(t[at - 1])) && (end == t.length || !latin(t[end]))) return true
            at = t.indexOf(WORD, at + 1)
        }
        return ELSEWHERE.any { it in title }
    }

    private fun latin(c: Char): Boolean = c.code < 0x0250 && c.isLetterOrDigit()
}
