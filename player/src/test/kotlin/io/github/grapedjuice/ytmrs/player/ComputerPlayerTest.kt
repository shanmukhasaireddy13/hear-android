package io.github.grapedjuice.ytmrs.player

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer.PositionSupplier
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.link.LinkView
import io.github.grapedjuice.ytmrs.player.link.Computer
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.RemoteView
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [ComputerPlayer] as Media3 runs it: every state it gives is checked by the library itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ComputerPlayerTest {
    private val asked = ArrayList<String>()
    private val player = ComputerPlayer(Looper.getMainLooper(), object : ComputerAsks {
        override fun play() { asked += "play" }
        override fun pause() { asked += "pause" }
        override fun next() { asked += "next" }
        override fun previous() { asked += "previous" }
        override fun seekTo(positionMs: Long) { asked += "seek $positionMs" }
        override fun volume(value: Float) { asked += "volume $value" }
    })
    private val song = LinkState(track = Track("aaaaaaaaaaa", "Song"), index = 1, count = 3, playing = true, dur = 200_000, volume = 0.5f)

    @After
    fun release() {
        player.release()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun card(s: LinkState, on: Boolean = true, others: Boolean = false, stalled: Boolean = false): ComputerCard? {
        val remote = RemoteView(playing = LinkView(s, at = 0))
        val state = RemotePlayer.stateOf(ComputerState(Computer("id", "Desk", emptyList()), on = on, remote = remote))
        return computerCard(state, s.volume, others, stalled)
    }

    private fun show(c: ComputerCard?, at: Long = 0) {
        player.show(c, PositionSupplier { at })
        idle()
    }

    private fun offers(command: Int) = player.isCommandAvailable(command)

    @Test
    fun `with nothing to show it is empty and takes nothing`() {
        show(null)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertEquals(0, player.mediaItemCount)
        assertFalse(offers(Player.COMMAND_PLAY_PAUSE))
        player.play()
        player.pause()
        player.seekToNext()
        player.seekToPrevious()
        player.increaseDeviceVolume(0)
        idle()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `playing, paused, loading and gone each make a state`() {
        show(card(song), at = 5_000)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertTrue(player.playWhenReady)
        assertEquals("aaaaaaaaaaa", player.currentMediaItem?.mediaId)
        assertEquals("Song", player.mediaMetadata.title.toString())
        assertEquals(200_000L, player.duration)
        assertEquals(5_000L, player.currentPosition)
        assertEquals(DeviceInfo.PLAYBACK_TYPE_REMOTE, player.deviceInfo.playbackType)
        assertEquals(10, player.deviceVolume)

        show(card(song.copy(playing = false)), at = 5_000)
        assertFalse(player.playWhenReady)

        show(card(song.copy(playing = false, loading = true), stalled = true))
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertTrue(player.playWhenReady)

        show(card(song, on = false))
        assertEquals(Player.STATE_READY, player.playbackState)
        assertFalse(player.playWhenReady)
        assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, player.deviceInfo.playbackType)
        assertFalse(offers(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS))

        show(null)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertEquals(0, player.mediaItemCount)
        show(card(song))
        assertEquals(3, player.mediaItemCount)
    }

    @Test
    fun `an unknown duration and either end of the volume make a state`() {
        show(card(song.copy(dur = 0, volume = 0f)), at = 3_000)
        assertEquals(C.TIME_UNSET, player.duration)
        assertEquals(3_000L, player.currentPosition)
        assertEquals(0, player.deviceVolume)
        show(card(song.copy(volume = 1f)))
        assertEquals(VOLUME_STEPS, player.deviceVolume)
    }

    @Test
    fun `listeners hear what changes on the computer`() {
        val heard = ArrayList<String>()
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { heard += "playWhenReady $playWhenReady" }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { heard += "item ${mediaItem?.mediaId}" }
            override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) { heard += "volume $volume" }
            override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) { heard += "device ${deviceInfo.playbackType}" }
            override fun onPlaybackStateChanged(playbackState: Int) { heard += "state $playbackState" }
        })
        show(card(song))
        heard.clear()
        show(card(song.copy(playing = false)))
        assertEquals(listOf("playWhenReady false"), heard)
        heard.clear()
        show(card(song.copy(playing = false, track = Track("bbbbbbbbbbb", "Next"), index = 2)))
        assertEquals(listOf("item bbbbbbbbbbb"), heard)
        heard.clear()
        show(card(song.copy(playing = false, track = Track("bbbbbbbbbbb", "Next"), index = 2, volume = 0.8f)))
        assertEquals(listOf("volume 16"), heard)
        heard.clear()
        show(card(song.copy(playing = false, track = Track("bbbbbbbbbbb", "Next"), index = 2, volume = 0.8f), others = true))
        assertTrue("device ${DeviceInfo.PLAYBACK_TYPE_LOCAL}" in heard, "$heard")
        heard.clear()
        show(card(song.copy(playing = false, track = Track("bbbbbbbbbbb", "Next"), index = 2, volume = 0.8f)))
        assertTrue("device ${DeviceInfo.PLAYBACK_TYPE_REMOTE}" in heard, "$heard")
        assertEquals(16, player.deviceVolume)
        heard.clear()
        show(null)
        assertTrue("state ${Player.STATE_IDLE}" in heard, "$heard")
    }

    @Test
    fun `each button asks the computer once`() {
        fun press(what: () -> Unit): List<String> {
            show(card(song), at = 50_000)
            asked.clear()
            what()
            idle()
            return asked.toList()
        }
        assertEquals(listOf("pause"), press { player.pause() })
        assertEquals(listOf("pause"), press { player.stop() })
        assertEquals(listOf("next"), press { player.seekToNext() })
        assertEquals(listOf("next"), press { player.seekToNextMediaItem() })
        // Well into the song too: the computer decides whether that starts it again.
        assertEquals(listOf("previous"), press { player.seekToPrevious() })
        assertEquals(listOf("previous"), press { player.seekToPreviousMediaItem() })
        assertEquals(listOf("seek 70000"), press { player.seekTo(70_000) })
        assertEquals(listOf("volume 0.35"), press { player.setDeviceVolume(7, 0) })
        show(card(song.copy(playing = false)))
        asked.clear()
        player.play()
        idle()
        assertEquals(listOf("play"), asked)
    }

    @Test
    fun `the last song has nothing after it, and a lone one only starts again`() {
        show(card(song.copy(index = 2)))
        assertEquals(2, player.mediaItemCount)
        assertFalse(player.hasNextMediaItem())
        assertFalse(offers(Player.COMMAND_SEEK_TO_NEXT))
        player.seekToNext()
        player.seekToNextMediaItem()
        idle()
        assertEquals(emptyList<String>(), asked)

        show(card(song.copy(index = 0, count = 1)), at = 50_000)
        assertEquals(1, player.mediaItemCount)
        player.seekToNext()
        player.seekToNextMediaItem()
        player.seekToPreviousMediaItem()
        idle()
        assertEquals(emptyList<String>(), asked)
        player.seekToPrevious()
        idle()
        assertEquals(listOf("previous"), asked)
    }

    @Test
    fun `steps of the volume go on from the one just asked for, until the computer has had its time`() {
        show(card(song))
        player.increaseDeviceVolume(0)
        player.increaseDeviceVolume(0)
        // The computer's word from before the first step.
        show(card(song.copy(volume = 0.55f)))
        assertEquals(12, player.deviceVolume)
        player.increaseDeviceVolume(0)
        player.decreaseDeviceVolume(0)
        idle()
        assertEquals(listOf("volume 0.55", "volume 0.6", "volume 0.65", "volume 0.6"), asked)
        assertEquals(12, player.deviceVolume)
        pass(1_100)
        assertEquals(11, player.deviceVolume)
    }

    @Test
    fun `the volume stays within its ends`() {
        show(card(song.copy(volume = 1f)))
        player.increaseDeviceVolume(0)
        idle()
        assertEquals(VOLUME_STEPS, player.deviceVolume)
        show(card(song.copy(volume = 0f)))
        pass(1_100)
        player.decreaseDeviceVolume(0)
        idle()
        assertEquals(0, player.deviceVolume)
        assertEquals("volume 0.0", asked.last())
    }

    @Test
    fun `releasing it twice does nothing the second time`() {
        show(card(song))
        player.increaseDeviceVolume(0)
        idle()
        player.release()
        player.release()
        pass(2_000)
        assertNull(player.playerError)
    }
}
