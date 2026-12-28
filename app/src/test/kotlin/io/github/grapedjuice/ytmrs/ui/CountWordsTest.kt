package io.github.grapedjuice.ytmrs.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "1 day in a row", not "1 days in a row": what is written next to a number, read from the string files. */
class CountWordsTest {
    private val files: List<String> = File("src/main/res/values").listFiles { f -> f.extension == "xml" }!!.map { it.readText() }

    /** Each plural's words, by their quantity. */
    private val plurals: Map<String, Map<String, String>> = files.flatMap { f ->
        Regex("""<plurals name="(\w+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(f).map { p ->
            p.groupValues[1] to Regex("""<item quantity="(\w+)">(.*?)</item>""", RegexOption.DOT_MATCHES_ALL).findAll(p.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
        }.toList()
    }.toMap()

    private val strings: Map<String, String> = files.flatMap { f ->
        Regex("""<string name="(\w+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f).map { it.groupValues[1] to it.groupValues[2] }.toList()
    }.toMap()

    @Test
    fun everyPluralHasWordsForOneAndForMore() {
        assertTrue(plurals.size > 30)
        for ((name, words) in plurals) assertEquals(name, setOf("one", "other"), words.keys)
    }

    @Test
    fun theFiguresInListeningStatsCanBeOne() {
        fun words(name: String) = plurals.getValue(name).let { it["one"] to it["other"] }
        assertEquals("Day in a row" to "Days in a row", words("stats_streak"))
        assertEquals("Play" to "Plays", words("stats_plays"))
        assertEquals("Song" to "Songs", words("stats_songs"))
        assertEquals("Artist" to "Artists", words("stats_artists"))
        assertEquals("minute of music" to "minutes of music", words("recap_minutes"))
    }

    @Test
    fun aNumberBeforeAWordForManyIsNeverOne() {
        val many = Regex("""%(\d\$)?[ds] (\w+ )?(plays|songs|artists|albums|playlists|episodes|days|nights|weeks|months|years|times|lines|sources|seconds|minutes|hours|subscribers|views|people|files|headphones)\b""")
        val found = strings.filterValues { many.containsMatchIn(it) }.keys
        assertEquals("A number that can be 1 needs a plural", emptySet<String>(), found - NEVER_ONE)
    }

    private companion object {
        /** What is said there starts at two or more. */
        val NEVER_ONE = setOf(
            // Out of several.
            "lyrics_picked", "lyrics_pick_full",
            "go_ahead_secs", "go_back_secs",
            "headphones_count",
            // Findings start at three plays, four days in a row, two nights, a month away; the rest are shares and ratios.
            "ins_song_day_body", "ins_song_day_row", "ins_comeback_body", "ins_found_body", "ins_find_body", "ins_song_streak_body", "ins_love_hate_body", "ins_late_body",
            "ins_weekends_body", "ins_weekdays_body", "ins_night_body",
        )
    }
}
