package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.os.Bundle
import android.os.Handler
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge

/** What the notification's buttons ask of the playback service itself. */
internal interface ServiceControls {
    /** The song [seed] is what is left of the queue (with songs the person added): its radio goes on after it. */
    fun radioAfter(seed: String)

    /** Stops playing and takes the notification away. The queue stays, to go on with later. */
    fun close()
}

/** The commands of the session's buttons, for whoever sends one (the widgets do). */
object SessionActions {
    const val LIKE = "aeri.like"

    /** Finds and plays [WORDS], with what the assistant made of them beside it (the extras of a play-from-search). */
    const val PLAY_SPOKEN = "aeri.play"
    const val WORDS = "words"

    /** With [LIKE], when it is to be liked (true) or not (false) whatever it is now. */
    const val LIKED = "liked"
    const val SHUFFLE = "aeri.shuffle"
    const val REPEAT = "aeri.repeat"
    const val RADIO = "aeri.startRadio"
    const val CLOSE = "aeri.close"
}

/**
 * Like, Shuffle, Repeat, Radio and Close, for the notification, the lock screen and the car, in
 * the order picked in Settings › Playback. In someone else's jam the order and the queue are the
 * host's, so only Like shows; Close is not there in any jam, which ends in the app.
 */
@OptIn(UnstableApi::class)
internal fun notificationButtons(context: Context, services: YtmServices, controls: ServiceControls): List<SessionButton> {
    val prefs = services.notificationPrefs
    val library = services.library
    val jam = services.jam

    fun button(
        kind: NotificationButton, action: String, changes: Flow<*> = emptyFlow<Unit>(),
        look: (Player) -> CommandButton.Builder?, press: (Player, Bundle) -> Unit,
    ) = SessionButton(
        action,
        look = { p -> if (kind in prefs.buttons.value.off || p.currentMediaItem == null) null else look(p) },
        changes = combine(prefs.buttons, jam.state) { b, j -> b to j.active }.let { merge(it, changes) },
        place = { prefs.buttons.value.all.indexOf(kind) },
        press = press,
    )

    fun look(@DrawableRes drawn: Int, icon: Int, @StringRes name: Int): CommandButton.Builder =
        CommandButton.Builder(icon).setCustomIconResId(drawn).setDisplayName(context.getString(name))

    return listOf(
        button(
            NotificationButton.Like, SessionActions.LIKE, library?.likeChanges ?: emptyFlow<Unit>(),
            look = { p ->
                val id = p.currentMediaItem?.mediaId
                when {
                    library == null || id == null -> null
                    library.isLiked(id) -> look(R.drawable.ic_ctl_like_on, CommandButton.ICON_HEART_FILLED, R.string.ctl_unlike)
                    else -> look(R.drawable.ic_ctl_like, CommandButton.ICON_HEART_UNFILLED, R.string.ctl_like)
                }
            },
            press = { p, args ->
                val item = p.currentMediaItem
                // A widget says what it showed: right after a start, this side may not know yet.
                if (item != null && library != null) library.setLiked(item.toTrack(), args.getBoolean(SessionActions.LIKED, !library.isLiked(item.mediaId)))
            },
        ),
        button(
            NotificationButton.Shuffle, SessionActions.SHUFFLE,
            look = { p ->
                when {
                    jam.guest -> null
                    p.shuffleModeEnabled -> look(R.drawable.ic_ctl_shuffle_on, CommandButton.ICON_SHUFFLE_ON, R.string.ctl_shuffle_off)
                    else -> look(R.drawable.ic_ctl_shuffle, CommandButton.ICON_SHUFFLE_OFF, R.string.ctl_shuffle_on)
                }
            },
            press = { p, _ ->
                if (!jam.guest) {
                    jam.hostOwnOrder()
                    p.shuffleModeEnabled = !p.shuffleModeEnabled
                }
            },
        ),
        button(
            NotificationButton.Repeat, SessionActions.REPEAT,
            look = { p ->
                when {
                    jam.guest -> null
                    p.repeatMode == Player.REPEAT_MODE_ALL -> look(R.drawable.ic_ctl_repeat_on, CommandButton.ICON_REPEAT_ALL, R.string.ctl_repeat_one)
                    p.repeatMode == Player.REPEAT_MODE_ONE -> look(R.drawable.ic_ctl_repeat_one, CommandButton.ICON_REPEAT_ONE, R.string.ctl_repeat_off)
                    else -> look(R.drawable.ic_ctl_repeat, CommandButton.ICON_REPEAT_OFF, R.string.ctl_repeat_all)
                }
            },
            press = { p, _ -> if (!jam.guest) p.repeatMode = nextRepeatMode(p.repeatMode) },
        ),
        button(
            NotificationButton.Radio, SessionActions.RADIO,
            look = { p -> if (jam.guest || p.currentMediaItem?.uploaded != false) null else look(R.drawable.ic_ctl_radio, CommandButton.ICON_RADIO, R.string.ctl_radio) },
            press = { p, _ -> if (!jam.guest) startRadioInPlace(p, services, controls) },
        ),
        button(
            NotificationButton.Close, SessionActions.CLOSE,
            look = { if (jam.active) null else look(R.drawable.ic_ctl_close, CommandButton.ICON_STOP, R.string.ctl_close) },
            press = { _, _ -> if (!jam.active) controls.close() },
        ),
    )
}

/** Off, then all, then one, then off: as the app's own Repeat. */
internal fun nextRepeatMode(mode: Int): Int = when (mode) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

/**
 * Radio, from the notification: the song plays on without a break, and its radio takes the place
 * of the rest of the queue, after songs the person added. Offline there is no radio to get, so
 * the queue stays as it is.
 */
private fun startRadioInPlace(player: Player, services: YtmServices, controls: ServiceControls) {
    val item = player.currentMediaItem ?: return
    if (item.uploaded || !services.online.value) return
    QueueStarts.next()
    services.jam.queueReplaced()
    services.queueSettings.source.value = PlaySource(SourceKind.Radio, item.toTrack().title)
    val origins = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).origin }
    for (i in leftBehindByRadio(origins, player.currentMediaItemIndex).asReversed()) player.removeMediaItem(i)
    controls.radioAfter(item.mediaId)
}

/** The places in a queue of [origins], playing its [current]-th song, that a radio of that song takes the place of. */
internal fun leftBehindByRadio(origins: List<Origin>, current: Int): List<Int> =
    origins.indices.filter { it < current || (it > current && origins[it] != Origin.User) }

/** Finds out whether the song playing is liked on the account, once it has played for a moment. */
@OptIn(UnstableApi::class)
internal class LikeWatch(private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private val ask = Runnable {
        val id = player.currentMediaItem?.mediaId ?: return@Runnable
        if (player.playWhenReady) services.library?.lookUpLike(id)
    }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
    }

    override fun detach() {
        main.removeCallbacks(ask)
        player.removeListener(this)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = askSoon()

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = askSoon()

    private fun askSoon() {
        main.removeCallbacks(ask)
        if (player.playWhenReady) main.postDelayed(ask, 1500)
    }
}
