package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryDaysTest {
    private val hour = 3_600_000L

    private fun song(id: String, title: String = id, artist: String = "Ann", album: String? = null) = Track(id, title, listOf(Link(artist)), album?.let { Link(it) })

    private fun play(id: String, atMs: Long, offsetMin: Int = 0) = Play(song(id), atMs, offsetMin, 60_000, 200_000, PlayEnd.Done)

    @Test
    fun aDayIsWhereThePlayWas() {
        // 23:30 UTC on day 0: in Paris it is already day 1, in New York still day 0.
        assertEquals(1, play("a", 23 * hour + hour / 2, 60).day)
        assertEquals(0, play("a", 23 * hour + hour / 2, -300).day)
        assertEquals(-1, play("a", hour, -300).day)
    }

    @Test
    fun songsAreGroupedByDayNewestFirstOnceEach() {
        val plays = listOf(play("a", hour), play("b", 2 * hour), play("a", 25 * hour), play("c", 26 * hour), play("a", 27 * hour))
        val days = HistoryDays.of(plays, listOf(song("c"), song("old")))
        assertEquals(listOf(1L, 0L, null), days.map { it.day })
        assertEquals(listOf("a", "c"), days[0].rows.map { it.track.id })
        assertEquals(listOf(27 * hour, 25 * hour), days[0].rows[0].plays.map { it.startedMs })
        assertEquals(listOf("b", "a"), days[1].rows.map { it.track.id })
        // From before plays were noted.
        assertEquals(listOf(HistoryRow(song("old"), emptyList())), days[2].rows)
        assertEquals(emptyList(), HistoryDays.of(emptyList(), emptyList()))
    }

    @Test
    fun aSearchTakesAllItsWordsWhereverTheyAre() {
        val t = song("x", "Déjà Vu", "Beyoncé", "B'Day")
        assertEquals(true, HistoryDays.matches(t, HistoryDays.words("beyonce  DEJA")))
        assertEquals(true, HistoryDays.matches(t, HistoryDays.words("b'day")))
        assertEquals(false, HistoryDays.matches(t, HistoryDays.words("deja jay")))
        val plays = listOf(play("one", hour), play("two", 2 * hour))
        assertEquals(listOf("two"), HistoryDays.of(plays, listOf(song("one"), song("twofold")), "two").flatMap { d -> d.rows.map { it.track.id } }.filter { it != "twofold" })
        // A song noted but not matching is not "from before" either.
        assertEquals(1, HistoryDays.of(plays, listOf(song("one")), "one").size)
    }

    @Test
    fun daysAreNamedAsPeopleSayThem() {
        assertEquals(DayName.Today, HistoryDays.name(100, 100, true))
        assertEquals(DayName.Today, HistoryDays.name(101, 100, true))
        assertEquals(DayName.Yesterday, HistoryDays.name(99, 100, true))
        assertEquals(DayName.Weekday, HistoryDays.name(98, 100, true))
        assertEquals(DayName.Weekday, HistoryDays.name(94, 100, true))
        // A week ago is the same weekday as today: the date says which.
        assertEquals(DayName.Date, HistoryDays.name(93, 100, true))
        assertEquals(DayName.DateAndYear, HistoryDays.name(1, 100, false))
    }

    @Test
    fun playingFromHereGoesDownTheListOnceEach() {
        val rows = listOf("a", "b", "a", "c", "b").map { HistoryRow(song(it), emptyList()) }
        assertEquals(listOf("b", "a", "c"), HistoryDays.playFrom(rows, 1).map { it.id })
        assertEquals(listOf("a", "b"), HistoryDays.playFrom(rows, 0, max = 2).map { it.id })
    }
}
