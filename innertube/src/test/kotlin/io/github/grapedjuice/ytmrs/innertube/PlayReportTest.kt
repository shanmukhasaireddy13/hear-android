package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayReportTest {
    private fun parse(s: String) = InnerTube.json.parseToJsonElement(s)

    private val player = parse(
        """{"playabilityStatus":{"status":"OK"},"playbackTracking":{
            "videostatsPlaybackUrl":{"baseUrl":"https://s.youtube.com/api/stats/playback?docid=abc&ei=E"},
            "videostatsWatchtimeUrl":{"baseUrl":"https://s.youtube.com/api/stats/watchtime?docid=abc&ei=E"},
            "videostatsDefaultFlushIntervalSeconds":40,
            "videostatsScheduledFlushWalltimeSeconds":[10,20,30]}}""",
    )

    @Test
    fun theBodyAsksForThePlayerWithTheSignatureTimestamp() {
        val b = PlayReport.playBody("abc", 20788)
        assertEquals("abc", b["videoId"].str)
        assertEquals(true, b["contentCheckOk"].bool)
        assertEquals(true, b["racyCheckOk"].bool)
        assertEquals(20788L, b["playbackContext"]["contentPlaybackContext"]["signatureTimestamp"].long)
        assertTrue(PlayReport.playBody("abc", null).toString().contains("playbackContext").not())
    }

    @Test
    fun theTrackingUrlsAndTheSchedulesComeFromThePlayerAnswer() {
        val t = assertNotNull(PlayReport.tracking(player, "CPN"))
        assertEquals("https://s.youtube.com/api/stats/playback?docid=abc&ei=E", t.playUrl)
        assertEquals("https://s.youtube.com/api/stats/watchtime?docid=abc&ei=E", t.watchtime.url)
        assertEquals("CPN", t.watchtime.cpn)
        assertEquals(listOf(10L, 20L, 30L), t.watchtime.flushAt)
        assertEquals(40L, t.watchtime.flushEvery)
    }

    @Test
    fun withoutAFlushIntervalItIsFortySeconds() {
        val t = assertNotNull(PlayReport.tracking(parse("""{"playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":"https://x/p"}}}"""), "C"))
        assertEquals(40L, t.watchtime.flushEvery)
        assertNull(t.watchtime.url)
        assertTrue(t.watchtime.flushAt.isEmpty())
    }

    @Test
    fun noStatsUrlMeansNoTracking() {
        val refused = parse("""{"playabilityStatus":{"status":"UNPLAYABLE"}}""")
        assertNull(PlayReport.tracking(refused, "C"))
        assertEquals("UNPLAYABLE", PlayReport.refusal(refused))
    }

    @Test
    fun theQueriesAreInTheWebPlayersOrder() {
        assertEquals(listOf("ver" to "2", "c" to "WEB_REMIX", "cpn" to "CPN"), PlayReport.playQuery("CPN"))
        val w = Watchtime("https://x/w", "CPN", listOf(10), 40)
        assertEquals(
            listOf(
                "ver" to "2", "c" to "WEB_REMIX", "cpn" to "CPN", "cmt" to "30.500", "st" to "10.000", "et" to "30.500", "rt" to "21.250", "state" to "playing",
            ),
            PlayReport.watchtimeQuery(w, 10.0, 30.5, 21.25, last = false),
        )
        assertEquals(
            listOf("state" to "paused", "final" to "1"),
            PlayReport.watchtimeQuery(w, 10.0, 30.5, 21.25, last = true).takeLast(2),
        )
    }

    @Test
    fun aCpnIsSixteenCharactersOfTheWebAlphabet() {
        val cpn = PlayReport.newCpn()
        assertEquals(16, cpn.length)
        assertTrue(cpn.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' })
        assertFalse(cpn == PlayReport.newCpn())
    }

    private fun tracker(flushAt: List<Long> = listOf(10, 20, 30), every: Long = 40, start: Double = 0.0) =
        WatchtimeTracker(Watchtime("https://x/w", "C", flushAt, every), start)

    @Test
    fun reportsGoOutOnTheScheduleThenEveryFlushInterval() {
        val t = tracker()
        // Nothing before the first flush time.
        for (s in 1L..9L) assertNull(t.tick(s, s.toDouble(), false).send)
        assertEquals(HeardRange(0.0, 10.0, false), t.tick(10, 10.0, false).send)
        for (s in 11L..19L) assertNull(t.tick(s, s.toDouble(), false).send)
        assertEquals(HeardRange(10.0, 20.0, false), t.tick(20, 20.0, false).send)
        for (s in 21L..29L) assertNull(t.tick(s, s.toDouble(), false).send)
        assertEquals(HeardRange(20.0, 30.0, false), t.tick(30, 30.0, false).send)
        // Then every 40 seconds from the last scheduled one.
        for (s in 31L..69L) assertNull(t.tick(s, s.toDouble(), false).send)
        assertEquals(HeardRange(30.0, 70.0, false), t.tick(70, 70.0, false).send)
    }

    @Test
    fun aSeekStartsANewStretch() {
        val t = tracker()
        for (s in 1L..5L) t.tick(s, s.toDouble(), false)
        // Jumped on to 100 s.
        t.tick(6, 100.0, false)
        for (s in 7L..9L) t.tick(s, 100.0 + (s - 6), false)
        assertEquals(HeardRange(100.0, 104.0, false), t.tick(10, 104.0, false).send)
        // And back.
        t.tick(11, 20.0, false)
        for (s in 12L..19L) t.tick(s, 20.0 + (s - 11), false)
        assertEquals(HeardRange(20.0, 28.0, false), t.tick(20, 28.0, false).send)
    }

    @Test
    fun timePausedIsNotCounted() {
        val t = tracker()
        for (s in 1L..4L) t.tick(s, s.toDouble(), false)
        // Paused at 4 s until the schedule says report: there is nothing new to say, so nothing goes.
        for (s in 5L..9L) t.tick(s, 4.0, false)
        assertEquals(HeardRange(0.0, 4.0, false), t.tick(10, 4.0, false).send.also { assertNotNull(it) })
        assertNull(t.tick(20, 4.0, false).send)
    }

    @Test
    fun theLastReportCoversWhatWasHeardAndEndsIt() {
        val t = tracker()
        for (s in 1L..6L) t.tick(s, s.toDouble(), false)
        val step = t.tick(7, 6.0, gone = true)
        assertEquals(HeardRange(0.0, 6.0, true), step.send)
        assertTrue(step.done)
    }

    @Test
    fun leavingAtOnceStillSendsTheFinalReport() {
        val t = tracker()
        val step = t.tick(1, 0.0, gone = true)
        assertEquals(HeardRange(0.0, 0.0, true), step.send)
        assertTrue(step.done)
    }
}
