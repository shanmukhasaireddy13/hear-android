package io.github.grapedjuice.ytmrs.player

import android.view.KeyEvent
import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkRepeat
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.link.LinkView
import io.github.grapedjuice.ytmrs.player.link.Computer
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.RemoteView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComputerCardTest {
    private val song = LinkState(track = Track("aaaaaaaaaaa", "Song"), index = 1, count = 3, playing = true, dur = 200_000, volume = 0.5f)

    private fun card(s: LinkState?, on: Boolean = true, others: Boolean = false, stalled: Boolean = false): ComputerCard? {
        val remote = RemoteView(playing = s?.let { LinkView(it, at = 0) })
        val state = RemotePlayer.stateOf(ComputerState(Computer("id", "Desk", emptyList()), on = on, remote = remote))
        return computerCard(state, s?.volume, others, stalled)
    }

    @Test
    fun `it shows the song as it plays`() {
        val c = card(song)!!
        assertEquals("Song", c.title)
        assertEquals(200_000L, c.durationMs)
        assertTrue(c.playWhenReady)
        assertFalse(c.buffering)
        assertEquals(10, c.volume)
    }

    @Test
    fun `paused is paused`() {
        assertFalse(card(song.copy(playing = false))!!.playWhenReady)
    }

    @Test
    fun `loading is wanted play, and says so only once it has lasted`() {
        val loading = song.copy(playing = false, loading = true)
        assertTrue(card(loading)!!.playWhenReady)
        assertFalse(card(loading)!!.buffering)
        assertTrue(card(loading, stalled = true)!!.buffering)
    }

    @Test
    fun `a computer that is gone shows paused, never loading, and leaves the volume keys`() {
        val c = card(song.copy(playing = false, loading = true), on = false, stalled = true)!!
        assertFalse(c.playWhenReady)
        assertFalse(c.buffering)
        assertNull(c.volume)
    }

    @Test
    fun `no song is no card`() {
        assertNull(card(null))
        assertNull(card(LinkState()))
    }

    @Test
    fun `next and previous follow the queue's ends, and repeat goes round them`() {
        val first = card(song.copy(index = 0))!!
        assertFalse(first.hasPrevious)
        assertTrue(first.hasNext)
        val last = card(song.copy(index = 2))!!
        assertTrue(last.hasPrevious)
        assertFalse(last.hasNext)
        val round = card(song.copy(index = 2, repeat = LinkRepeat.All))!!
        assertTrue(round.hasNext && round.hasPrevious)
    }

    @Test
    fun `the volume goes in twenty steps`() {
        assertEquals(0, card(song.copy(volume = 0f))!!.volume)
        assertEquals(VOLUME_STEPS, card(song.copy(volume = 1f))!!.volume)
        assertEquals(9, card(song.copy(volume = 0.43f))!!.volume)
    }

    @Test
    fun `another app's sound keeps the volume keys`() {
        assertNull(card(song, others = true)!!.volume)
    }

    @Test
    fun `its card is shown only while the phone leaves it the place`() {
        assertTrue(showsComputer(picked = true, jam = false, phonePlays = false, dismissed = false))
        assertFalse(showsComputer(picked = false, jam = false, phonePlays = false, dismissed = false))
        assertFalse(showsComputer(picked = true, jam = true, phonePlays = false, dismissed = false))
        assertFalse(showsComputer(picked = true, jam = false, phonePlays = true, dismissed = false))
        assertFalse(showsComputer(picked = true, jam = false, phonePlays = false, dismissed = true))
    }

    @Test
    fun `the phone plays while it wants to and is loading or ready`() {
        assertTrue(phonePlays(true, Player.STATE_READY))
        assertTrue(phonePlays(true, Player.STATE_BUFFERING))
        assertFalse(phonePlays(false, Player.STATE_READY))
        assertFalse(phonePlays(true, Player.STATE_IDLE))
        assertFalse(phonePlays(true, Player.STATE_ENDED))
    }

    @Test
    fun `media buttons on the phone's session`() {
        assertEquals(ComputerPress.Toggle, computerPress(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(ComputerPress.Toggle, computerPress(KeyEvent.KEYCODE_HEADSETHOOK))
        assertEquals(ComputerPress.Pause, computerPress(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertEquals(ComputerPress.Stop, computerPress(KeyEvent.KEYCODE_MEDIA_STOP))
        assertEquals(ComputerPress.Play, computerPress(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(ComputerPress.Next, computerPress(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(ComputerPress.Previous, computerPress(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        assertNull(computerPress(KeyEvent.KEYCODE_VOLUME_UP))
    }
}
