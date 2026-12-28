package io.github.grapedjuice.ytmrs.player.releases

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HOUR = 3_600_000L

class ReleaseLogTest {
    private val ann = Link("Ann", "UCann")
    private val bo = Link("Bo", "UCbo")
    private val june = Instant.parse("2026-06-01T08:00:00Z").toEpochMilli()

    private fun album(id: String, title: String = id, detail: String = "Album • 2026") =
        Card(title, detail, listOf(Thumb("https://x/$id.jpg", 226, 226)), Target.Album(id), round = false, detail = detail)

    private fun ReleaseLog.news() = found.map { it.id }

    @Test
    fun theFirstLookOnlyWritesDown() {
        val log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1"), album("a2")), june)
        assertEquals(listOf("a1", "a2"), log.artists.getValue("UCann").ids)
        assertTrue(log.found.isEmpty())
        assertTrue(log.untold.isEmpty())
    }

    @Test
    fun whatWasNotThereBeforeIsNew() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("a2", "Fresh", "Single • 2026"), album("a1")), june + 24 * HOUR)
        assertEquals(listOf("a2"), log.news())
        assertEquals(setOf("a2"), log.untold)
        assertEquals("Ann • Single", log.found.single().line)
        // Once is enough.
        log = ReleaseRules.seen(log.copy(untold = emptySet()), ann, listOf(album("a2", "Fresh", "Single • 2026"), album("a1")), june + 48 * HOUR)
        assertEquals(listOf("a2"), log.news())
        assertTrue(log.untold.isEmpty())
    }

    @Test
    fun whatWasSeenIsNeverForgotten() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1"), album("a2")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("a2")), june + 24 * HOUR)
        log = ReleaseRules.seen(log, ann, listOf(album("a1"), album("a2")), june + 48 * HOUR)
        assertTrue(log.found.isEmpty())
    }

    @Test
    fun oldOnesPutBackAreNotNew() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("a1"), album("old", detail = "Album • 2019"), album("older", detail = "2025")), june + 24 * HOUR)
        assertTrue(log.found.isEmpty())
        assertEquals(listOf("a1", "old", "older"), log.artists.getValue("UCann").ids)
    }

    @Test
    fun lastYearCountsAroundNewYear() {
        val newYear = Instant.parse("2027-01-02T08:00:00Z").toEpochMilli()
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), newYear)
        log = ReleaseRules.seen(log, ann, listOf(album("a1"), album("late", detail = "EP • 2026")), newYear + 24 * HOUR)
        assertEquals(listOf("late"), log.news())
    }

    @Test
    fun noYearIsNoReasonToDoubt() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("a1"), album("a2", detail = "Single")), june + 24 * HOUR)
        assertEquals(listOf("a2"), log.news())
    }

    @Test
    fun aPageThatWasEmptyIsAFirstLook() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, emptyList(), june)
        log = ReleaseRules.seen(log, ann, listOf(album("a1")), june + 24 * HOUR)
        assertTrue(log.found.isEmpty())
        log = ReleaseRules.seen(log, ann, listOf(album("a1"), album("a2")), june + 48 * HOUR)
        assertEquals(listOf("a2"), log.news())
    }

    @Test
    fun aFloodIsNotNews() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, ann, (1..9).map { album("a$it") }, june + 24 * HOUR)
        assertTrue(log.found.isEmpty())
        assertEquals(9, log.artists.getValue("UCann").ids.size)
    }

    @Test
    fun oneByTwoArtistsComesOnce() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, bo, listOf(album("b1")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("duet"), album("a1")), june + 24 * HOUR)
        log = ReleaseRules.seen(log, bo, listOf(album("duet"), album("b1")), june + 24 * HOUR)
        assertEquals(listOf("duet"), log.news())
        assertEquals("Ann", log.found.single().artist.name)
    }

    @Test
    fun aSecondCopyIsNotNewButAnAlbumNamedLikeItsSingleIs() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("s1", "Glow", "Single • 2026"), album("a1")), june + 24 * HOUR)
        log = ReleaseRules.seen(log, ann, listOf(album("s2", "Glow", "Single • 2026"), album("s1", "Glow", "Single • 2026"), album("a1")), june + 48 * HOUR)
        assertEquals(listOf("s1"), log.news())
        log = ReleaseRules.seen(log, ann, listOf(album("a9", "Glow", "Album • 2026"), album("a1")), june + 72 * HOUR)
        assertEquals(listOf("a9", "s1"), log.news())
    }

    @Test
    fun artistsTakeTurns() {
        val log = ReleaseLog(mapOf("new" to SeenArtist(june - 2 * HOUR, emptyList()), "old" to SeenArtist(june - 90 * HOUR, emptyList()), "older" to SeenArtist(june - 99 * HOUR, emptyList())))
        assertEquals(listOf("never", "older", "old"), ReleaseRules.due(listOf("old", "new", "older", "never", "old"), log, june))
        assertEquals(ReleaseRules.A_GO, ReleaseRules.due((1..300).map { "UC$it" }, ReleaseLog(), june).size)
        // The clock was set back.
        assertEquals(listOf("new"), ReleaseRules.due(listOf("new"), log, june - 50 * HOUR))
    }

    @Test
    fun anArtistWhosePageDoesNotReadWaits() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.missed(log, "UCann", june + 24 * HOUR)
        assertEquals(SeenArtist(june + 24 * HOUR, listOf("a1")), log.artists["UCann"])
        assertTrue(ReleaseRules.due(listOf("UCann"), log, june + 25 * HOUR).isEmpty())
    }

    @Test
    fun theLogReadsBack() {
        var log = ReleaseRules.seen(ReleaseLog(), ann, listOf(album("a1")), june)
        log = ReleaseRules.seen(log, ann, listOf(album("a1"), album("a2", "A \"quoted\" é")), june + 24 * HOUR).copy(told = setOf("x"))
        assertEquals(log, ReleaseLog.decode(TrackJson.read(TrackJson.write(log.encode()))))
        assertEquals(ReleaseLog(), ReleaseLog.decode(null))
        assertEquals(ReleaseLog(), ReleaseLog.decode(TrackJson.read("""{"artists":[1],"found":[{"id":"a"}],"untold":7}""")))
    }
}
