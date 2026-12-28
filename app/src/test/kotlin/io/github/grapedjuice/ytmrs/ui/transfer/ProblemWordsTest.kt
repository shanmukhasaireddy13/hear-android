package io.github.grapedjuice.ytmrs.ui.transfer

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.transfer.ImportProblem
import org.junit.Assert.assertEquals
import org.junit.Test

/** The words for what went wrong with an import, and the code after them. */
class ProblemWordsTest {
    /** Each text of the app's as its number, and what goes in it. */
    private fun shown(code: String?) = problemWords(ImportProblem.SpotifyRefused, code) { id, args -> listOf<Any>(id, *args).joinToString("|") }

    @Test
    fun aCodeComesAfterTheWords() {
        val words = "${R.string.import_error_spotify_refused}"
        assertEquals(words, shown(null))
        assertEquals("${R.string.import_error_code}|$words|library 403", shown("library 403"))
    }
}
