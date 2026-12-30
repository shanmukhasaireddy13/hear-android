package io.github.grapedjuice.ytmrs.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer.PositionSupplier
import androidx.media3.common.Timeline
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaController
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.link.LinkCmd
import io.github.grapedjuice.ytmrs.player.link.CardHold
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutionException

/**
 * The second media session, for what the picked computer plays: its card in the notification, the
 * quick settings and the lock screen, with the app away too. It is there only while a computer is
 * picked, so that with none the phone's session is the app's only one, and gets its buttons. The
 * service shows one card, this one's while [drawn] and else the phone's. [own] is the phone's
 * player, [phone] the one the phone's session has, [redraw] has the service look at the card
 * again, and [gone] tells it the session is no more.
 *
 * Main thread, as is [scope].
 */
@OptIn(UnstableApi::class)
internal class ComputerSession(
    private val service: MediaSessionService,
    private val services: YtmServices,
    private val outside: OutsideStarts,
    private val own: SwapPlayer,
    private val phone: () -> Player?,
    private val bitmaps: BitmapLoader,
    private val activity: PendingIntent?,
    private val main: Handler,
    private val scope: CoroutineScope,
    private val redraw: () -> Unit,
    private val gone: () -> Unit,
) : ComputerAsks {
    private val link get() = services.link
    private val player = ComputerPlayer(main.looper, this)

    /** Null while no computer is picked. */
    var session: MediaSession? = null
        private set

    /** A controller of the app's own on [session], to hear when what the card shows has gone out. */
    private var follower: ListenableFuture<MediaController>? = null

    /** The notification's controller has a song of this card's: see [tell]. */
    private var told = false

    /** Its card is the one to show. */
    val shown: Boolean get() = card != null

    /**
     * Its card can be put up: Media3 makes the notification from what a controller of its own has
     * been told of the session, and takes the notification away when that is nothing yet.
     */
    val drawn: Boolean get() = shown && told

    /** Its card was put away, and no other one takes its place until there is something new to show. */
    val putAway: Boolean get() = picked != null && blank

    /**
     * The computer played since the phone's own player last did: what Media3 would still keep the
     * service in the foreground for is then none of the phone's.
     */
    var computerPlayed = false
        private set

    /** The service stays in the foreground for it. */
    val holds: Boolean get() = hold.holds

    private var card: ComputerCard? = null
    private var picked: String? = null
    private var front = false

    /** Put away: swiped off, or the app was closed. Back once the app is in view or something is started there. */
    private var dismissed = false

    /** See [putAway]: until the phone's player plays or this card is back. */
    private var blank = false
    private var released = false

    private val hold = CardHold(scope, SystemClock::elapsedRealtime) { held ->
        link.cardUp = held
        if (!released && steady) redraw()
    }

    /** The card was shown before this look and still is: else its own events have the service draw it. */
    private var steady = false

    private var refreshing = false
    private var again = false

    /** Since when the computer has been loading, or null. */
    private var loadingSince: Long? = null
    private val stall = Runnable { refresh() }

    private val pauses = OutsidePauses(SystemClock::elapsedRealtime)

    private val audio: OtherAudio = OtherAudio(service, main, ownPlays = ::ownPlays) { refresh() }
    private var following: Job? = null

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = phoneChanged()

        override fun onPlaybackStateChanged(playbackState: Int) = phoneChanged()
    }

    init {
        // Before the phone's session listens, so this card is up to date when that one says it paused.
        own.addListener(listener)
        following = scope.launch(Dispatchers.Main.immediate) {
            combine(link.now, services.jam.state) { now, jam -> now to jam.active }.collect { refresh() }
        }
    }

    private fun open() {
        if (session != null) return
        val builder = MediaSession.Builder(service, player)
            .setId("computer")
            .setCallback(Callback())
            .setBitmapLoader(CacheBitmapLoader(bitmaps))
        activity?.let(builder::setSessionActivity)
        val made = builder.build()
        session = made
        service.addSession(made)
        val connecting = MediaController.Builder(service, made.token).setApplicationLooper(main.looper).buildAsync()
        follower = connecting
        connecting.addListener({
            if (follower !== connecting) return@addListener
            // Without it the card is not drawn, and the phone's stays.
            val controller = connected(connecting) ?: return@addListener
            controller.addListener(
                object : Player.Listener {
                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        if (timeline.isEmpty) told = false else tell()
                    }
                },
            )
            tell()
        }, main::post)
    }

    private fun connected(to: ListenableFuture<MediaController>): MediaController? {
        if (!to.isDone || to.isCancelled) return null
        return try {
            Futures.getDone(to)
        } catch (_: ExecutionException) {
            null
        }
    }

    /**
     * Has the card drawn once the notification's controller has its song too. Media3 tells the
     * controllers of a change in no set order, each by its own post to the main thread, so what
     * is posted after [follower] has heard runs when all of them have.
     */
    private fun tell() {
        val asked = follower ?: return
        main.post {
            if (follower !== asked || told || !shown || connected(asked)?.currentTimeline?.isEmpty != false) return@post
            told = true
            redraw()
        }
    }

    /** True when there was a session to close. */
    private fun close(): Boolean {
        val made = session ?: return false
        session = null
        follower?.let(MediaController::releaseFuture)
        follower = null
        told = false
        // Media3 removes a session by itself when its own controller loses it.
        if (service.isSessionAdded(made)) service.removeSession(made)
        made.release()
        return true
    }

    private fun ownPlays(): Boolean = phonePlays(own.playWhenReady, own.playbackState)

    private fun phoneChanged() {
        if (ownPlays()) computerPlayed = false
        if (picked == null) return
        audio.check()
        refresh()
    }

    /** Looks at what there is to show. Asked for again by what it sets off, it goes round once more. */
    private fun refresh() {
        if (released) return
        if (refreshing) {
            again = true
            return
        }
        refreshing = true
        val before = card
        do {
            again = false
            look(before)
        } while (again)
        steady = card != null
        refreshing = false
    }

    private fun look(before: ComputerCard?) {
        val now = link.now.value
        if (now.picked != picked) {
            picked = now.picked
            dismissed = false
            blank = false
            if (picked != null) audio.start() else audio.stop()
        }
        if (now.front && !front) {
            dismissed = false
            blank = false
        }
        front = now.front
        if (ownPlays()) blank = false
        val chosen = now.chosen
        // By its own word, not by what a button here has guessed.
        val said = chosen?.remote?.playing?.said
        pauses.tell(picked, chosen?.on == true && said?.playing == true && !said.loading)
        val state = RemotePlayer.stateOf(chosen)
        val stalled = stalled(state.computer?.connected == true && state.buffering)
        val next = if (showsComputer(chosen != null, services.jam.active, ownPlays(), dismissed)) {
            computerCard(state, chosen?.remote?.playing?.state?.volume, audio.plays, stalled)
        } else {
            null
        }
        card = next
        if (next == null) told = false else blank = false
        if (next?.playWhenReady == true) computerPlayed = true
        val view = chosen?.remote?.playing
        player.show(next, PositionSupplier { view?.positionAt(SystemClock.elapsedRealtime()) ?: 0 })
        // After the card is in the player, so the session has it from the start.
        if (picked != null) open()
        // A card back before the follower heard that it was gone gets no word from it.
        if (next != null && !told) tell()
        steady = before != null && next != null
        val connected = state.computer?.connected == true
        hold.tell(picked, next != null, connected, connected && state.playWhenReady)
        if (picked == null && close()) gone()
    }

    /** Whether [loading] has lasted a while, coming back to it when it will have. */
    private fun stalled(loading: Boolean): Boolean {
        main.removeCallbacks(stall)
        if (!loading) {
            loadingSince = null
            return false
        }
        val at = SystemClock.elapsedRealtime()
        val left = (loadingSince ?: at.also { loadingSince = it }) + STALL_MS - at
        if (left > 0) main.postDelayed(stall, left)
        return left <= 0
    }

    /** Takes the card away, and leaves the computer playing. */
    fun dismiss() {
        dismissed = true
        blank = true
        refresh()
        hold.end()
    }

    /**
     * Something was started on the computer ([OutsideStarts]). True when that brought the card
     * back, which its own events then have the service draw.
     */
    fun outsideChanged(): Boolean {
        if (!outside.holds || !dismissed) return false
        dismissed = false
        blank = false
        refresh()
        return shown
    }

    fun release() {
        if (released) return
        released = true
        following?.cancel()
        own.removeListener(listener)
        main.removeCallbacks(toggle)
        main.removeCallbacks(stall)
        hold.end()
        audio.stop()
        close()
        player.release()
    }

    // ------------------------------------------------------------------ what its card asks for

    override fun play() {
        outside.play { phone()?.let(Util::handlePlayButtonAction) }
    }

    override fun pause() {
        outside.pause()
        link.ask(LinkCmd.Pause)
    }

    override fun next() {
        outside.next { phone()?.seekToNext() }
    }

    override fun previous() {
        outside.previous { phone()?.seekToPrevious() }
    }

    override fun seekTo(positionMs: Long) = link.ask(LinkCmd.Seek(positionMs.coerceAtLeast(0)))

    override fun volume(value: Float) = link.volume(value)

    // ------------------------------------------------------------------ media buttons

    /** A first press of the headset's button, for [pressed], waiting to see whether a second one makes it Next. */
    private var pressed: Player? = null
    private val toggle = Runnable {
        pressed?.let(Util::handlePlayPauseButtonAction)
        pressed = null
    }

    /**
     * A media button for the phone's session while this card is shown: it is for the computer.
     * True when it was taken.
     */
    fun phoneButton(intent: Intent): Boolean = shown && button(intent, player)

    /** [intent]'s button, done on [to]: this card's player, or the phone's. */
    private fun button(intent: Intent, to: Player): Boolean {
        if (intent.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false)) return false
        val key = keyOf(intent) ?: return false
        val press = computerPress(key.keyCode) ?: return false
        if (key.action != KeyEvent.ACTION_DOWN || key.repeatCount > 0) return true
        // Dropped, it is still taken, and nothing else changes.
        if (to === player && drops(key)) return true
        val first = pressed
        main.removeCallbacks(toggle)
        when (press) {
            ComputerPress.Toggle -> if (first != null) {
                pressed = null
                first.seekToNext()
            } else {
                pressed = to
                main.postDelayed(toggle, ViewConfiguration.getDoubleTapTimeout().toLong())
            }
            ComputerPress.Pause -> {
                pressed = null
                to.pause()
            }
            ComputerPress.Stop -> {
                pressed = null
                if (to === player) to.pause() else to.stop()
            }
            else -> {
                // The press that was waiting came first.
                toggle.run()
                when (press) {
                    ComputerPress.Play -> Util.handlePlayButtonAction(to)
                    ComputerPress.Next -> to.seekToNext()
                    else -> to.seekToPrevious()
                }
            }
        }
        return true
    }

    private fun keyOf(intent: Intent): KeyEvent? = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)

    /**
     * [key], a button from outside the app that is meant for the computer, is a Pause or Stop that
     * is not to go on there ([OutsidePauses]). The notification's own buttons never send either.
     */
    private fun drops(key: KeyEvent): Boolean {
        if (key.action != KeyEvent.ACTION_DOWN || key.repeatCount > 0) return false
        val press = computerPress(key.keyCode)
        if (press != ComputerPress.Pause && press != ComputerPress.Stop) return false
        val passes = pauses.passes()
        val sounded = pauses.sounded()?.let { "sounding for $it ms" } ?: "not sounding yet"
        Log.i(TAG, "link: ${if (passes) "passed on" else "dropped"} an outside pause, key ${key.keyCode}, $sounded")
        return !passes
    }

    private companion object {
        const val TAG = "aeri"

        /** How long a song loads before the card says so. */
        const val STALL_MS = 1_000L
    }

    /** Who may control it is as for the phone's session ([SessionButtons.onConnect]). */
    private inner class Callback : MediaSession.Callback {
        private val access = SessionButtons(emptyList(), main) { isSystemApp(service, it) }

        override fun onConnectAsync(session: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.ConnectionResult> =
            Futures.immediateFuture(access.onConnect(session, controller))

        /**
         * The card swiped away is only put away: the computer plays on. While the card is not
         * shown this player takes nothing, so a button that comes here does what it would do at
         * the phone's session. While it is shown, a button does what the card does, but for a
         * Pause or Stop that comes too soon ([drops]).
         */
        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            if (intent.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false)) {
                dismiss()
                return true
            }
            if (!shown) return button(intent, phone() ?: return false)
            // Left to Media3, a button goes to [pause] as the card's own do: it is dropped here or not at all.
            return drops(keyOf(intent) ?: return false)
        }
    }
}
