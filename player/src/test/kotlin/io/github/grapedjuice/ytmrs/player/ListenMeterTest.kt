package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListenMeterTest {
    private val p = Play(Track("a", "A"), 1_000, 0, 0, 200_000, PlayEnd.Quit)

    @Test
    fun onlyWhatPlayedIsHeard() {
        val m = ListenMeter()
        m.begin(p, 0)
        assertEquals(10_000, m.now(10_000)?.heardMs)
        // Paused: the place stays, however long.
        m.playing(false, 12_000)
        assertEquals(12_000, m.now(12_000)?.heardMs)
        m.playing(true, 12_000)
        // A seek ahead: what was passed over is not heard.
        m.jumped(20_000, 150_000)
        // It loads there, then plays.
        m.playing(false, 150_000)
        m.playing(true, 150_000)
        // And one back: heard again is heard twice.
        m.jumped(160_000, 0)
        val end = m.end(PlayEnd.Done, 99_000)
        assertEquals(30_000, end?.heardMs)
        assertEquals(PlayEnd.Done, end?.ended)
        assertEquals(99_000, end?.endedMs)
        assertNull(m.end(PlayEnd.Quit, 100_000))
        assertNull(m.now(5))
    }

    @Test
    fun aSongThatRunsIntoTheNextIsHeardToItsEnd() {
        val m = ListenMeter()
        m.begin(p, 0)
        m.now(30_000)
        // The player says where the old song was before it says there is a new one.
        m.jumped(200_000, 0)
        assertEquals(200_000, m.end(PlayEnd.Done, 0)?.heardMs)
    }

    @Test
    fun aSeekWhilePausedCountsNothing() {
        val m = ListenMeter()
        m.begin(p, 50_000)
        m.playing(false, 60_000)
        m.jumped(60_000, 100_000)
        assertEquals(10_000, m.now(100_000)?.heardMs)
        m.playing(true, 100_000)
        assertEquals(15_000, m.now(105_000)?.heardMs)
    }

    @Test
    fun whereAPlayCameFrom() {
        val album = PlaySource(SourceKind.Album, "Discovery", "MPRE1")
        fun of(origin: Origin = Origin.Context, mixed: Boolean = false, alone: Boolean = false, source: PlaySource? = album, guest: Boolean = false) =
            ListenPart.contextOf(origin, mixed, alone, source, guest)
        assertEquals(PlayContext("album", "MPRE1", "Discovery"), of())
        assertEquals(PlayContext("queue"), of(Origin.User))
        assertEquals(PlayContext("radio"), of(Origin.Auto))
        assertEquals(PlayContext("radio"), of(mixed = true))
        assertEquals(PlayContext("song"), of(alone = true, source = PlaySource(SourceKind.Radio, "One More Time")))
        assertEquals(PlayContext("songs", null, "Downloaded"), of(source = PlaySource(SourceKind.Songs, "Downloaded")))
        assertEquals(PlayContext("jam"), of(guest = true))
        assertNull(of(source = null))
    }
}
