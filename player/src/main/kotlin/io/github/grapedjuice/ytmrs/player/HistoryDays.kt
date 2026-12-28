package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import java.text.Normalizer

/** A song in the History page, once a day however often it played: [plays] newest first, none for a song from before plays were noted. */
data class HistoryRow(val track: Track, val plays: List<Play>)

/** One day's songs, newest first. [day] counts from 1970, null for what has no date. */
data class HistoryDay(val day: Long?, val rows: List<HistoryRow>)

/** The words a day goes by. */
enum class DayName { Today, Yesterday, Weekday, Date, DateAndYear }

/** The listening history as the History page shows it. */
object HistoryDays {
    private val MARKS = Regex("\\p{Mn}+")
    private val SPACE = Regex("\\s+")

    /**
     * [plays] (oldest first) by the day they were heard on, then the songs of [recent] (newest
     * first) that have no play noted. With a [query], only what matches all its words.
     */
    fun of(plays: List<Play>, recent: List<Track>, query: String = ""): List<HistoryDay> {
        val words = words(query)
        val days = LinkedHashMap<Long, LinkedHashMap<String, MutableList<Play>>>()
        val noted = HashSet<String>()
        for (p in plays.sortedByDescending { it.startedMs }) {
            noted += p.song.id
            if (matches(p.song, words)) days.getOrPut(p.day) { LinkedHashMap() }.getOrPut(p.song.id) { ArrayList(1) } += p
        }
        val earlier = recent.filter { it.id !in noted && matches(it, words) }.map { HistoryRow(it, emptyList()) }
        // By day again: a trip across time zones can put a later play on an earlier day.
        return days.entries.sortedByDescending { it.key }.map { (day, songs) ->
            HistoryDay(day, songs.values.map { HistoryRow(it.first().song, it) })
        } + listOfNotNull(HistoryDay(null, earlier).takeIf { earlier.isNotEmpty() })
    }

    /** The words of a search, without case or accents. */
    fun words(query: String): List<String> = plain(query).split(SPACE).filter { it.isNotEmpty() }

    fun matches(t: Track, words: List<String>): Boolean {
        if (words.isEmpty()) return true
        val text = plain("${t.title} ${t.artistLine} ${t.album?.name.orEmpty()}")
        return words.all { it in text }
    }

    private fun plain(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKD).replace(MARKS, "").lowercase()

    fun name(day: Long, today: Long, sameYear: Boolean): DayName = when {
        // A clock set back, or a play from further east: nothing is later than today.
        day >= today -> DayName.Today
        day == today - 1 -> DayName.Yesterday
        day > today - 7 -> DayName.Weekday
        sameYear -> DayName.Date
        else -> DayName.DateAndYear
    }

    /** The songs to play when [from] in [rows] is tapped: it and what follows, each once. */
    fun playFrom(rows: List<HistoryRow>, from: Int, max: Int = 300): List<Track> =
        rows.asSequence().drop(from).map { it.track }.distinctBy { it.id }.take(max).toList()
}
