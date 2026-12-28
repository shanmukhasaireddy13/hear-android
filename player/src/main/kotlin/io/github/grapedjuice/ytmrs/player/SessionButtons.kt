package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.os.Bundle
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * One thing the media session can be told to do besides playing: a button next to Play and Next
 * in the notification, on the lock screen and in the system's media controls, or (with no
 * [look]) a command only. Everything here runs on the main thread, with the session's player:
 * what is done through it keeps a jam guest's rules ([JamGuardPlayer]), and anything else that
 * changes playback has to ask `services.jam.guest` itself.
 */
@OptIn(UnstableApi::class)
internal class SessionButton(
    /** The command's name, sent when it is pressed: its own, such as `aeri.like`. */
    val action: String,
    /** The button as it is now (icon and name; the command is filled in), or null for none. */
    val look: (Player) -> CommandButton.Builder? = { null },
    /** Ticks when [look] may answer differently. The song, shuffle and repeat changing are looked at already. */
    val changes: Flow<*> = emptyFlow<Unit>(),
    /** Where it goes among the others: lower comes first, and the list's own order decides between equals. */
    val place: () -> Int = { 0 },
    /** Pressed, with what the sender put along (nothing from a button). */
    val press: (Player, Bundle) -> Unit,
) {
    val command: SessionCommand get() = SessionCommand(action, Bundle.EMPTY)
}

/** The session's buttons and commands, most wanted first: where there is no room, the last ones are left out. */
internal fun sessionButtons(context: Context, services: YtmServices, controls: ServiceControls): List<SessionButton> =
    notificationButtons(context, services, controls)

/** Shows [buttons] on the media session, keeps them up to date and hands out their presses. */
@OptIn(UnstableApi::class)
internal class SessionButtons(
    private val buttons: List<SessionButton>,
    private val main: Handler,
    private val isSystemApp: (String) -> Boolean,
) {
    private var session: MediaSession? = null
    private val repaint = Runnable {
        val s = session ?: return@Runnable
        val now = shown(s.player)
        if (now != s.mediaButtonPreferences) s.setMediaButtonPreferences(now)
    }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) repaintSoon()
        }
    }

    private fun shown(player: Player): List<CommandButton> = buttons.sortedBy { it.place() }.mapNotNull { b -> b.look(player)?.setSessionCommand(b.command)?.build() }

    private fun repaintSoon() {
        main.removeCallbacks(repaint)
        main.post(repaint)
    }

    /** Puts the buttons on [session] and follows what they show, until [detach]. */
    fun attach(session: MediaSession, scope: CoroutineScope) {
        if (buttons.isEmpty()) return
        this.session = session
        repaint.run()
        session.player.addListener(listener)
        scope.launch { buttons.map { it.changes }.merge().collect { repaintSoon() } }
    }

    fun detach() {
        main.removeCallbacks(repaint)
        session?.player?.removeListener(listener)
        session = null
    }

    /** What [controller] may do: everything, with the buttons' commands, or only look ([hasFullAccess]). */
    fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val full = hasFullAccess(
            controller.isTrusted, controller.packageName, controller.isPackageNameVerified,
            isSystemApp = { isSystemApp(controller.packageName) },
        )
        val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
        if (!full) {
            // Set here and not left as it comes: an app that may only look would else read the library too.
            return result.setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS)
                .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_PLAYER_COMMANDS)
                .build()
        }
        val all = if (session is MediaLibraryService.MediaLibrarySession) {
            MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
        } else {
            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
        }
        val commands = all.buildUpon()
        buttons.forEach { commands.add(it.command) }
        return result.setAvailableSessionCommands(commands.build())
            .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
            .build()
    }

    /** A press: the button whose command it is. */
    fun onCustomCommand(session: MediaSession, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
        val button = buttons.firstOrNull { it.action == command.customAction }
            ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        button.press(session.player, args)
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }
}
