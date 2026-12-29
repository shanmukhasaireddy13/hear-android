package io.github.grapedjuice.ytmrs.player

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.session.MediaSession as PlatformSession
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaSession
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** The one notification of [PlaybackService] with a computer picked, the computer as [LinkedPhone] has it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PlaybackServiceCardTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var phone: LinkedPhone
    private lateinit var controller: ServiceController<PlaybackService>
    private lateinit var service: PlaybackService
    private var destroyed = false

    @Before
    fun start() {
        phone = LinkedPhone(context)
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        service = controller.get()
        // As the app's own connection does: a session is the service's once something connects to it.
        service.addSession(own)
        settle()
    }

    @After
    fun stop() {
        destroy()
        phone.close()
    }

    private fun destroy() {
        if (destroyed) return
        destroyed = true
        controller.destroy()
        phone.idle()
    }

    /** Media3 connects to each session and posts on later turns of the main thread. */
    private fun settle() {
        repeat(20) {
            phone.pass(50)
            Thread.sleep(5)
        }
    }

    /** Settles until [done], however slow the machine, or fails saying [what] never came. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            phone.pass(50)
            Thread.sleep(5)
            if (done()) return
        } while (System.nanoTime() < end)
        fail("$what: $notifications")
    }

    /** Whether the one notification is up with the controls of [whose]. */
    private fun showing(whose: MediaSession?): Boolean {
        if (whose == null || notifications.size != 1) return false
        @Suppress("DEPRECATION")
        val token = notifications.single().extras.getParcelable<PlatformSession.Token>(Notification.EXTRA_MEDIA_SESSION)
        return token == whose.platformToken
    }

    /** The computer plays and its card is up. */
    private fun cardUp() {
        phone.playsThere()
        until("the computer's card") { showing(computer?.session) && inForeground }
    }

    private val computer get() = LinkedPhone.field(service, "computer").get(service) as ComputerSession?
    private val own get() = LinkedPhone.field(service, "session").get(service) as MediaSession

    private val notifications: List<Notification> get() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    /** Whose controls the one notification has. */
    private fun cardOf(): MediaSession {
        assertEquals(1, notifications.size, "$notifications")
        @Suppress("DEPRECATION")
        val token = notifications.single().extras.getParcelable<PlatformSession.Token>(Notification.EXTRA_MEDIA_SESSION)
        return listOfNotNull(own, computer!!.session).single { it.platformToken == token }
    }

    /** Swipes the notification away, by the intent it carries for that. */
    private fun swipeAway() {
        val delete = notifications.single().deleteIntent
        service.onStartCommand(shadowOf(delete).savedIntent, 0, 1)
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @Test
    fun `with no computer picked there is only the phone's session`() {
        assertEquals(listOf(own), service.sessions)
        settle()
        assertEquals(listOf(own), service.sessions)
    }

    @Test
    fun `a picked computer adds one session, and unpicked it is gone and released`() {
        cardUp()
        val theirs = computer!!.session!!
        assertEquals(setOf(own, theirs), service.sessions.toSet())
        phone.pick(null)
        until("the session to go") { service.sessions == listOf(own) }
        assertTrue(MediaSession::class.java.getDeclaredMethod("isReleased").apply { isAccessible = true }.invoke(theirs) as Boolean)
    }

    @Test
    fun `unpicked, the phone's card is back and not held up for the computer's playing`() {
        phonePlaysSilence()
        own.player.pause()
        phone.pass(11 * 60_000L)
        cardUp()
        phone.pick(null)
        until("the phone's card, out of the foreground") { showing(own) && !inForeground }
        settle()
        assertTrue(showing(own))
        assertFalse(inForeground)
    }

    @Test
    fun `swiped away, no card comes in its place until the phone plays`() {
        phonePlaysSilence()
        own.player.pause()
        cardUp()
        val queued = own.player.mediaItemCount
        swipeAway()
        until("no notification and no foreground") { !computer!!.shown && notifications.isEmpty() && !inForeground }
        phone.says()
        settle()
        assertTrue(notifications.isEmpty(), "$notifications")
        assertFalse(inForeground)
        assertFalse(own.player.playWhenReady)
        assertEquals(queued, own.player.mediaItemCount)
        assertEquals(emptyList<String>(), phone.sent)
        phonePlaysSilence()
        until("the phone's card") { showing(own) }
    }

    @Test
    fun `a second start within the hold brings a swiped card back`() {
        // With a song of the phone's own, so there is a card that could come in its place.
        phonePlaysSilence()
        own.player.pause()
        cardUp()
        own.player.play()
        phone.idle()
        until("the first start") { computer!!.shown }
        swipeAway()
        // A second on, well within the fifteen of the hold.
        settle()
        assertFalse(computer!!.shown)
        assertTrue(notifications.isEmpty(), "$notifications")
        assertFalse(inForeground)
        own.player.play()
        until("the card again") { showing(computer?.session) && inForeground }
    }

    @Test
    fun `Next for the phone's session with nothing queued asks the computer once`() {
        cardUp()
        own.player.clearMediaItems()
        phone.forgetSent()
        val key = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT)
        val press = Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, key)
            .setData(LinkedPhone.uri(own)).setClass(context, PlaybackService::class.java)
        service.onStartCommand(press, 0, 1)
        until("Next") { phone.sent.isNotEmpty() }
        settle()
        assertEquals(listOf("next"), phone.sent)
    }

    private fun phonePlaysSilence() {
        val swap = (own.player as JamGuardPlayer).wrappedPlayer as SwapPlayer
        swap.active.setMediaSource(SilenceMediaSource(60_000_000))
        swap.prepare()
        swap.play()
        settle()
    }

    private val inForeground get() = !shadowOf(service).isForegroundStopped && shadowOf(service).lastForegroundNotification != null

    @Test
    fun `picking a computer that plays puts its card up in the foreground`() {
        phone.playsThere()
        settle()
        assertTrue(cardOf() === computer!!.session)
        assertEquals("Song", notifications.single().extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(inForeground)
        phone.pick(null)
        settle()
        assertTrue(notifications.none { it.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "Song" }, "$notifications")
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `the phone's own music takes the notification, and gives it back when paused`() {
        phone.playsThere()
        settle()
        phonePlaysSilence()
        assertTrue(cardOf() === own)
        own.player.pause()
        settle()
        assertTrue(cardOf() === computer!!.session)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `swiped away in recents while the computer plays, the card stays`() {
        phone.playsThere()
        settle()
        service.onTaskRemoved(null)
        settle()
        assertTrue(cardOf() === computer!!.session)
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `swiped away in recents while the computer is paused, the held card stays`() {
        phone.playsThere(LinkedPhone.SONG.copy(playing = false))
        until("the computer's card") { showing(computer?.session) && inForeground }
        assertTrue(computer!!.holds)
        service.onTaskRemoved(null)
        settle()
        assertTrue(computer!!.shown)
        assertTrue(cardOf() === computer!!.session)
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `swiped away with a card that no longer holds, it goes and the computer is not paused`() {
        phone.playsThere(LinkedPhone.SONG.copy(playing = false))
        phone.pass(11 * 60_000L)
        settle()
        assertTrue(computer!!.shown)
        assertFalse(computer!!.holds)
        service.onTaskRemoved(null)
        settle()
        assertFalse(computer!!.shown)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(notifications.isEmpty(), "$notifications")
        assertEquals(emptyList<String>(), phone.sent)
        destroy()
        assertEquals(emptyList<String>(), phone.sent)
    }

    @Test
    fun `with stop when closed on, closing the app takes the card and leaves the computer playing`() {
        // Read first, or the first load could write the old value over the new one.
        runBlocking { phone.services.playbackPrefs.loaded.await() }
        phone.services.playbackPrefs.setStopWhenClosed(true)
        phone.playsThere()
        settle()
        service.onTaskRemoved(null)
        settle()
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(notifications.isEmpty(), "$notifications")
        assertEquals(emptyList<String>(), phone.sent)
        destroy()
        assertTrue(notifications.isEmpty(), "$notifications")
        assertEquals(emptyList<String>(), phone.sent)
    }
}
