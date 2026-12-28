package io.github.grapedjuice.ytmrs.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.player.PlaybackService
import io.github.grapedjuice.ytmrs.player.SessionActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume

/** What a press outside the app asks for. */
enum class WidgetCommand { Toggle, Next, Previous, Like, Unlike }

/**
 * A press on a widget or the Quick Settings tile. It reaches playback by connecting to the
 * service and never by starting it, which Android does not let an app do from the background;
 * connecting brings the service up with the last queue, so this works with the app closed. Once
 * the music starts the service holds itself up.
 */
class WidgetCommands : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = WidgetCommand.entries.firstOrNull { it.name == intent.action } ?: return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val connecting = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
            try {
                withTimeoutOrNull(GIVE_UP_MS) {
                    val controller = connecting.await() ?: return@withTimeoutOrNull
                    controller.run(command)
                    // Not let go at once: the service needs a moment to start playing (or to send
                    // the like off) before it can do without this.
                    delay(SETTLE_MS)
                    while (command == WidgetCommand.Toggle && controller.playWhenReady && controller.playbackState == Player.STATE_IDLE) delay(100)
                }
            } finally {
                MediaController.releaseFuture(connecting)
                pending.finish()
            }
        }
    }

    private suspend fun <T> ListenableFuture<T>.await(): T? = suspendCancellableCoroutine { waiting ->
        addListener({
            waiting.resume(
                try {
                    get()
                } catch (e: ExecutionException) {
                    Log.w("aeri", "a widget could not reach the player: ${e.cause?.javaClass?.simpleName}")
                    null
                } catch (_: java.util.concurrent.CancellationException) {
                    null
                },
            )
        }, Runnable::run)
    }

    @OptIn(UnstableApi::class)
    private suspend fun MediaController.run(command: WidgetCommand) {
        // Play with nothing there brings the last queue back by itself; the others wait for it.
        if (command != WidgetCommand.Toggle) withTimeoutOrNull(QUEUE_MS) { while (mediaItemCount == 0) delay(50) } ?: return
        when (command) {
            WidgetCommand.Toggle -> if (!Util.shouldShowPlayButton(this)) {
                pause()
            } else {
                if (mediaItemCount > 0 && playbackState == Player.STATE_IDLE) prepare()
                if (playbackState == Player.STATE_ENDED) seekToDefaultPosition()
                play()
            }
            WidgetCommand.Next -> seekToNextMediaItem()
            WidgetCommand.Previous -> seekToPrevious()
            WidgetCommand.Like, WidgetCommand.Unlike -> sendCustomCommand(
                SessionCommand(SessionActions.LIKE, Bundle.EMPTY),
                Bundle().apply { putBoolean(SessionActions.LIKED, command == WidgetCommand.Like) },
            )
        }
    }

    companion object {
        /** How long the last queue may take to be read back. */
        private const val QUEUE_MS = 3_000L

        /** How long the connection is kept after a press. */
        private const val SETTLE_MS = 2_000L

        /** A broadcast has 10 seconds in all. */
        private const val GIVE_UP_MS = 8_000L

        fun intent(context: Context, command: WidgetCommand): Intent =
            Intent(context, WidgetCommands::class.java).setAction(command.name).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

        internal fun press(context: Context, command: WidgetCommand): PendingIntent =
            PendingIntent.getBroadcast(context, 0, intent(context, command), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
