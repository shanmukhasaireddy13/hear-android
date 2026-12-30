package io.github.grapedjuice.ytmrs.player

import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [ComputerSession] with its real session, player and services, the computer as [LinkedPhone] has it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ComputerSessionTest {
    class Service : MediaSessionService() {
        override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = null
    }

    private object NoCovers : BitmapLoader {
        override fun supportsMimeType(mimeType: String) = false
        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = Futures.immediateFailedFuture(UnsupportedOperationException())
        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = Futures.immediateFailedFuture(UnsupportedOperationException())
    }

    private val service = Robolectric.buildService(Service::class.java).create()
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phone = LinkedPhone(service.get())
    private val exo = ExoPlayer.Builder(service.get()).build()
    private val own = SwapPlayer(exo, main)
    private lateinit var computer: ComputerSession
    private val player: Player get() = computer.session!!.player
    private var gone = 0
    private val sessions get() = service.get().sessions

    /** While set, reaching the computer waits for it. */
    private var reaching: CompletableDeferred<Boolean>? = null

    @Before
    fun attach() {
        val there = PickedComputer(phone.services, scope)
        val slow = object : PlaysInstead by there {
            override suspend fun reach(): Boolean = reaching?.await() ?: there.reach()
        }
        val outside = OutsideStarts(slow, scope) {}
        computer = ComputerSession(service.get(), phone.services, outside, own, { own }, NoCovers, null, main, scope, {}) { gone++ }
        phone.idle()
    }

    private var released = false

    private fun release(session: ComputerSession) {
        released = true
        session.release()
        phone.idle()
    }

    @After
    fun tearDown() {
        if (!released) release(computer)
        exo.release()
        scope.cancel()
        phone.idle()
        phone.close()
        service.destroy()
    }

    private fun phonePlaysSilence() {
        exo.setMediaSource(SilenceMediaSource(60_000_000))
        own.prepare()
        own.play()
        phone.idle()
    }

    private fun intent(key: Int) = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, key))

    private fun press(key: Int): Boolean = computer.phoneButton(intent(key))

    /** A button that reaches the computer's session, the way Media3 gets one the system sends the service. */
    private fun pressAtCard(key: Int) {
        service.get().onStartCommand(intent(key).setData(LinkedPhone.uri(computer.session!!)).setClass(service.get(), Service::class.java), 0, 1)
        phone.idle()
    }

    @Test
    fun `with no computer picked the service has no session of it`() {
        assertNull(computer.session)
        assertTrue(sessions.isEmpty())
        assertFalse(computer.shown)
        assertFalse(computer.holds)
        assertFalse(press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        phone.connect()
        phone.says()
        assertTrue(sessions.isEmpty())
    }

    @Test
    fun `its session comes with a picked computer, stays while the card hides, and goes with it`() {
        phone.playsThere()
        val made = computer.session!!
        assertEquals(listOf(made), sessions)
        computer.dismiss()
        phone.idle()
        phonePlaysSilence()
        assertTrue(computer.session === made)
        phone.pick(null)
        assertNull(computer.session)
        assertTrue(sessions.isEmpty())
        assertEquals(1, gone)
        phone.pick()
        assertEquals(listOf(computer.session!!), sessions)
    }

    @Test
    fun `buttons at its session while the card is not shown do what they do at the phone's`() {
        phone.playsThere()
        phonePlaysSilence()
        assertFalse(computer.shown)
        val tap = ViewConfiguration.getDoubleTapTimeout().toLong() + 50
        pressAtCard(KeyEvent.KEYCODE_MEDIA_PAUSE)
        assertFalse(own.playWhenReady)
        // Paused, the card is back, and its buttons are the computer's again.
        assertTrue(computer.shown)
        computer.dismiss()
        phone.idle()
        pressAtCard(KeyEvent.KEYCODE_HEADSETHOOK)
        phone.pass(tap)
        assertTrue(own.playWhenReady)
        pressAtCard(KeyEvent.KEYCODE_HEADSETHOOK)
        phone.pass(tap)
        assertFalse(own.playWhenReady)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `Play, Next and Previous meant for the phone's session ask the computer once`() {
        phone.playsThere()
        for ((key, asked) in listOf(KeyEvent.KEYCODE_MEDIA_PLAY to "play", KeyEvent.KEYCODE_MEDIA_NEXT to "next", KeyEvent.KEYCODE_MEDIA_PREVIOUS to "prev")) {
            phone.says()
            phone.pass(5_000)
            phone.forgetSent()
            assertTrue(press(key))
            phone.idle()
            assertEquals(listOf(asked), phone.sent)
        }
        phone.says(LinkedPhone.SONG.copy(index = 2))
        phone.pass(5_000)
        phone.forgetSent()
        assertTrue(press(KeyEvent.KEYCODE_MEDIA_NEXT))
        phone.idle()
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `picking a computer shows what it plays, and picking the phone takes it away`() {
        phone.playsThere()
        assertTrue(computer.shown)
        assertTrue(computer.holds)
        assertTrue(player.playWhenReady)
        assertEquals("aaaaaaaaaaa", player.currentMediaItem?.mediaId)

        phone.pick(null)
        assertFalse(computer.shown)
        assertFalse(computer.holds)
        assertNull(computer.session)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `what the computer does shows, song by song and as it goes`() {
        phone.playsThere()
        val from = player.currentPosition
        phone.pass(5_000)
        assertTrue(player.currentPosition in from + 4_900..from + 5_200, "from $from to ${player.currentPosition}")

        phone.says(LinkedPhone.SONG.copy(playing = false, pos = 9_000))
        val still = player.currentPosition
        phone.pass(5_000)
        assertFalse(player.playWhenReady)
        assertEquals(still, player.currentPosition)

        phone.says(LinkedPhone.SONG.copy(track = Track("bbbbbbbbbbb", "Next"), index = 2, pos = 0))
        assertEquals("bbbbbbbbbbb", player.currentMediaItem?.mediaId)
        assertFalse(player.hasNextMediaItem())

        phone.says(LinkedPhone.SONG.copy(track = null, count = 0, playing = false))
        assertFalse(computer.shown)
        assertEquals(Player.STATE_IDLE, player.playbackState)
    }

    @Test
    fun `loading shows once it has lasted`() {
        phone.playsThere()
        phone.says(LinkedPhone.SONG.copy(playing = false, loading = true))
        assertEquals(Player.STATE_READY, player.playbackState)
        phone.pass(1_200)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        phone.says()
        assertEquals(Player.STATE_READY, player.playbackState)
    }

    @Test
    fun `a lost connection shows paused, and is let go of after a minute`() {
        phone.playsThere()
        phone.connect(false)
        assertTrue(computer.shown)
        assertFalse(player.playWhenReady)
        assertTrue(computer.holds)
        phone.pass(61_000)
        assertFalse(computer.holds)
    }

    @Test
    fun `its card's buttons reach the computer, and the card answers at once`() {
        phone.playsThere()
        player.pause()
        phone.idle()
        assertEquals(listOf("pause"), phone.sent)
        assertFalse(player.playWhenReady)

        phone.forgetSent()
        player.play()
        phone.idle()
        assertEquals(listOf("play"), phone.sent)
        assertTrue(player.playWhenReady)

        phone.forgetSent()
        player.seekToNext()
        player.seekToPrevious()
        player.seekTo(20_000)
        player.increaseDeviceVolume(0)
        phone.idle()
        assertEquals(listOf("next", "prev", "seek", "volume"), phone.sent)
        assertEquals(20_000L, player.currentPosition / 1_000 * 1_000)
    }

    @Test
    fun `media buttons meant for the phone's session go to the computer`() {
        phone.playsThere()
        val tap = ViewConfiguration.getDoubleTapTimeout().toLong() + 50
        assertTrue(press(KeyEvent.KEYCODE_HEADSETHOOK))
        phone.pass(tap)
        assertEquals(listOf("pause"), phone.sent)

        phone.forgetSent()
        press(KeyEvent.KEYCODE_HEADSETHOOK)
        press(KeyEvent.KEYCODE_HEADSETHOOK)
        phone.pass(tap)
        assertEquals(listOf("next"), phone.sent)

        phone.says()
        phone.pass(5_000)
        phone.forgetSent()
        assertTrue(press(KeyEvent.KEYCODE_MEDIA_PAUSE))
        phone.idle()
        assertEquals(listOf("pause"), phone.sent)
    }

    @Test
    fun `Previous on the first song asks the computer for it once`() {
        phone.playsThere(LinkedPhone.SONG.copy(index = 0, pos = 50_000))
        player.seekToPrevious()
        phone.idle()
        assertEquals(listOf("prev"), phone.sent)
    }

    private val pauses = listOf(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP)

    @Test
    fun `Pause and Stop right after the computer starts are dropped`() {
        phone.playsThere()
        for (key in pauses) {
            assertTrue(press(key))
            phone.idle()
            pressAtCard(key)
        }
        assertEquals(emptyList<String>(), phone.sent)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `they are dropped while the computer is asked to play or is loading`() {
        phone.playsThere(LinkedPhone.SONG.copy(playing = false))
        phone.pass(5_000)
        player.play()
        phone.pass(3_500)
        phone.forgetSent()
        for (key in pauses) {
            assertTrue(press(key))
            pressAtCard(key)
        }
        assertEquals(emptyList<String>(), phone.sent)
        assertTrue(player.playWhenReady)

        phone.says(LinkedPhone.SONG.copy(playing = true, loading = true, cmd = 100))
        phone.pass(3_500)
        for (key in pauses) assertTrue(press(key))
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `they go on once the computer has sounded for 3 seconds`() {
        for (key in pauses) {
            phone.playsThere(LinkedPhone.SONG.copy(playing = false, cmd = 100))
            phone.says(LinkedPhone.SONG.copy(cmd = 100))
            phone.pass(2_999)
            phone.forgetSent()
            assertTrue(press(key))
            phone.idle()
            assertEquals(emptyList<String>(), phone.sent)
            phone.pass(1)
            assertTrue(press(key))
            phone.idle()
            assertEquals(listOf("pause"), phone.sent)
        }
    }

    @Test
    fun `a computer that looks paused gets none, as its own word of a start may still be on its way`() {
        phone.playsThere(LinkedPhone.SONG.copy(playing = false))
        phone.pass(5_000)
        for (key in pauses) {
            assertTrue(press(key))
            phone.idle()
            pressAtCard(key)
        }
        assertEquals(emptyList<String>(), phone.sent)
        phone.says()
        assertTrue(player.playWhenReady)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `at its own session too they go on after 3 seconds, and once`() {
        for (key in pauses) {
            phone.playsThere(LinkedPhone.SONG.copy(playing = false, cmd = 100))
            phone.says(LinkedPhone.SONG.copy(cmd = 100))
            phone.pass(2_999)
            phone.forgetSent()
            pressAtCard(key)
            assertEquals(emptyList<String>(), phone.sent)
            phone.pass(1)
            pressAtCard(key)
            assertEquals(listOf("pause"), phone.sent)
        }
    }

    @Test
    fun `a new start counts anew, and a song following another does not`() {
        phone.playsThere()
        phone.pass(5_000)
        phone.says(LinkedPhone.SONG.copy(track = Track("bbbbbbbbbbb", "Next"), index = 2, pos = 0))
        assertTrue(press(KeyEvent.KEYCODE_MEDIA_PAUSE))
        phone.idle()
        assertEquals(listOf("pause"), phone.sent)

        phone.says(LinkedPhone.SONG.copy(playing = false, cmd = 100))
        phone.says(LinkedPhone.SONG.copy(cmd = 100))
        phone.forgetSent()
        assertTrue(press(KeyEvent.KEYCODE_MEDIA_PAUSE))
        phone.idle()
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `a computer that comes back playing counts from then`() {
        phone.playsThere()
        phone.pass(5_000)
        phone.connect(false)
        phone.connect()
        phone.says()
        phone.forgetSent()
        assertTrue(press(KeyEvent.KEYCODE_MEDIA_PAUSE))
        phone.idle()
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `the toggle, Next and the card's own Pause are not held back`() {
        phone.playsThere()
        assertTrue(press(KeyEvent.KEYCODE_MEDIA_NEXT))
        phone.idle()
        assertEquals(listOf("next"), phone.sent)

        phone.forgetSent()
        press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        phone.pass(ViewConfiguration.getDoubleTapTimeout().toLong() + 50)
        assertEquals(listOf("pause"), phone.sent)

        phone.says(LinkedPhone.SONG.copy(playing = false, cmd = 100))
        phone.says(LinkedPhone.SONG.copy(cmd = 100))
        phone.forgetSent()
        player.pause()
        phone.idle()
        assertEquals(listOf("pause"), phone.sent)
    }

    @Test
    fun `a dropped Pause leaves a start that is on its way`() {
        phone.playsThere(LinkedPhone.SONG.copy(playing = false))
        val reached = CompletableDeferred<Boolean>()
        reaching = reached
        player.play()
        phone.idle()
        for (key in pauses) {
            assertTrue(press(key))
            pressAtCard(key)
        }
        assertFalse(player.playWhenReady)
        assertEquals(emptyList<String>(), phone.sent)
        reached.complete(true)
        phone.idle()
        assertEquals(listOf("play"), phone.sent)
    }

    private val watching get() = LinkedPhone.field(phone.link, "watching").get(phone.link) as Boolean

    @Test
    fun `with the app away the card keeps the connection, until it is let go of`() {
        phone.link.inFront(true)
        phone.playsThere()
        phone.link.inFront(false)
        // Past the minute the app's own connection lingers for.
        phone.pass(61_000)
        assertTrue(computer.holds)
        assertTrue(watching)
        phone.says(LinkedPhone.SONG.copy(playing = false))
        phone.pass(11 * 60_000L)
        assertFalse(computer.holds)
        assertFalse(watching)
    }

    @Test
    fun `the card gives way to the phone's own music and comes back`() {
        phone.playsThere()
        phonePlaysSilence()
        assertTrue(phonePlays(own.playWhenReady, own.playbackState))
        assertFalse(computer.shown)
        assertEquals(0, player.mediaItemCount)
        own.pause()
        phone.idle()
        assertTrue(computer.shown)
        assertEquals(3, player.mediaItemCount)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `another app's music takes the volume keys, and gives them back`() {
        phone.playsThere()
        val audio = shadowOf(service.get().getSystemService(AudioManager::class.java))
        val music = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        audio.setActivePlaybackConfigurationsFor(listOf(music), true)
        phone.idle()
        assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, player.deviceInfo.playbackType)
        assertTrue(computer.shown)
        audio.setActivePlaybackConfigurationsFor(emptyList(), true)
        phone.pass(OtherAudioRules.QUIET_MS + 100)
        assertEquals(DeviceInfo.PLAYBACK_TYPE_REMOTE, player.deviceInfo.playbackType)
    }

    @Test
    fun `put away, it leaves the computer playing and is back once the app is in view`() {
        phone.playsThere()
        computer.dismiss()
        phone.idle()
        assertFalse(computer.shown)
        assertFalse(computer.holds)
        phone.says()
        assertFalse(computer.shown)
        phone.link.inFront(true)
        phone.idle()
        assertTrue(computer.shown)
        assertEquals(emptyList<String>(), phone.sent)
        phone.link.inFront(false)
    }

    @Test
    fun `released, it leaves the service and follows nothing`() {
        phone.playsThere()
        release(computer)
        assertTrue(sessions.isEmpty())
        assertNull(computer.session)
        phone.says(LinkedPhone.SONG.copy(playing = false))
        phone.pick(null)
        phone.pick()
        phonePlaysSilence()
        phone.pass(11 * 60_000L)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `released twice, the second time does nothing`() {
        phone.playsThere()
        release(computer)
        computer.release()
    }
}
