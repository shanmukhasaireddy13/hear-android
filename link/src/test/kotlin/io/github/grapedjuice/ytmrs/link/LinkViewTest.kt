package io.github.grapedjuice.ytmrs.link

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkViewTest {
    private val song = Track(id = "dQw4w9WgXcQ", title = "Never")
    private val playing = LinkState(track = song, count = 3, playing = true, pos = 10_000, dur = 200_000)

    @Test
    fun thePositionGoesOnByItself() {
        val v = LinkView(playing, at = 1000)
        assertEquals(12_000, v.positionAt(3000))
        assertEquals(200_000, v.positionAt(999_999_999))
        assertEquals(10_000, LinkView(playing.copy(playing = false), at = 1000).positionAt(3000))
        assertEquals(10_000, LinkView(playing.copy(loading = true), at = 1000).positionAt(3000))
        assertEquals(50_000, v.tick(50_000, 5000).positionAt(5000))
    }

    @Test
    fun thePositionGoesOnAsFastAsTheSong() {
        val v = LinkView(playing.copy(speed = 1.5f), at = 1000)
        assertEquals(55_000, v.positionAt(31_000))
        assertEquals(65_000, v.tick(50_000, 31_000).positionAt(41_000))
        assertEquals(13_000, v.ask(4, LinkCmd.Pause, 3000).positionAt(9000))
    }

    @Test
    fun aTapShowsAtOnceAndDoesNotFlickerBack() {
        var v = LinkView(playing, at = 0).ask(4, LinkCmd.Pause, 1000)
        assertFalse(v.state.playing)
        assertEquals(11_000, v.positionAt(2000), "it stops where it was")
        // Sent before the computer had the command.
        v = v.hear(playing.copy(pos = 11_050, cmd = 3), 1050).tick(11_060, 1060)
        assertFalse(v.state.playing)
        v = v.hear(playing.copy(playing = false, pos = 11_080, cmd = 4), 1100)
        assertEquals(11_080, v.positionAt(9000))
        assertEquals(0, v.waiting)
    }

    @Test
    fun aRefusedCommandIsTakenBack() {
        var v = LinkView(playing, at = 0).ask(4, LinkCmd.Repeat(LinkRepeat.One), 100).ask(5, LinkCmd.Like(true), 200)
        assertTrue(v.state.liked)
        assertEquals(LinkRepeat.One, v.refused(4, 300).state.repeat, "a later one is still on its way")
        v = v.refused(5, 300)
        assertFalse(v.state.liked)
    }

    @Test
    fun aComputerThatNeverAnswersIsBelievedAgain() {
        val v = LinkView(playing, at = 0).ask(4, LinkCmd.Pause, 0)
        assertFalse(v.settle(3999).state.playing)
        assertTrue(v.settle(4000).state.playing)
        assertTrue(v.hear(playing, 4001).state.playing)
    }

    @Test
    fun theQueueShowsWhatACommandWillMakeOfIt() {
        val q = LinkQueueView(7, listOf("a", "b", "c", "d", "e").mapIndexed { i, id -> 10 + i to Track(id, id) })
        fun ids(cmd: LinkCmd) = q.after(cmd).items.joinToString(" ") { "${it.first}${it.second.id}" }
        assertEquals("10a 11c 12d 13b 14e", ids(LinkCmd.Move(11, 13, "b")))
        assertEquals("10a 11d 12b 13c 14e", ids(LinkCmd.Move(13, 11, "d")))
        assertEquals("10a 11b 12d 13e", ids(LinkCmd.Remove(12, "c")))
        // Not the song that is there: nothing changes.
        assertEquals(q, q.after(LinkCmd.Remove(12, "d")))
        assertEquals(q, q.after(LinkCmd.Move(99, 11, "b")))
        assertEquals(q, q.after(LinkCmd.Next))
    }

    @Test
    fun likingEndsADislike() {
        val v = LinkView(playing.copy(disliked = true), at = 0).ask(1, LinkCmd.Like(true), 0)
        assertTrue(v.state.liked)
        assertFalse(v.state.disliked)
    }

    @Test
    fun thePhoneStopsOnlyOnceTheComputerPlays() {
        val s = playing.copy(cmd = 7)
        assertTrue(LinkHandover.arrived(s, 7, song.id, playing = true))
        assertFalse(LinkHandover.arrived(s.copy(cmd = 6), 7, song.id, playing = true), "the same song from before")
        assertFalse(LinkHandover.arrived(s.copy(loading = true), 7, song.id, playing = true))
        assertFalse(LinkHandover.arrived(s.copy(playing = false), 7, song.id, playing = true))
        assertTrue(LinkHandover.arrived(s.copy(playing = false), 7, song.id, playing = false))
        assertFalse(LinkHandover.arrived(s, 7, "other", playing = true))
        assertNull(LinkHandover.catchUp(here = 62_000, there = 60_500))
        assertEquals(62_001, LinkHandover.catchUp(here = 62_001, there = 60_500))
        assertNull(LinkHandover.catchUp(here = 60_000, there = 62_000))
    }
}
