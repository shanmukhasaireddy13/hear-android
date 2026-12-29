package io.github.grapedjuice.ytmrs.player

import android.view.KeyEvent
import androidx.media3.common.Player
import kotlin.math.roundToInt

/** What the media card of the picked computer shows. */
internal data class ComputerCard(
    val mediaId: String,
    val title: String?,
    val artist: String?,
    val artworkUri: String?,
    /** 0 when not known. */
    val durationMs: Long,
    val playWhenReady: Boolean,
    val buffering: Boolean,
    val hasNext: Boolean,
    val hasPrevious: Boolean,
    /** 0 to [VOLUME_STEPS], or null when the volume keys are not the computer's. */
    val volume: Int?,
)

/** The steps of the computer's volume as the system's slider has them: 5 % each. */
internal const val VOLUME_STEPS = 20

/**
 * The card for [state], what [RemotePlayer] says of the computer, or null with no song there.
 * A computer that is not connected shows paused: nobody says how it goes on, and a card left
 * loading would hold the service up for good. [volume] is the computer's, 0 to 1. While
 * [othersPlay] (another app's sound on the phone) the volume keys stay with that. Loading shows
 * only once it has [stalled] for a while: the moment between two songs, shown as loading, would
 * put the card ahead of other apps anew at every song.
 */
internal fun computerCard(state: PlayerState, volume: Float?, othersPlay: Boolean, stalled: Boolean): ComputerCard? {
    val id = state.mediaId ?: return null
    val connected = state.computer?.connected == true
    val playWhenReady = connected && state.playWhenReady
    return ComputerCard(
        mediaId = id,
        title = state.title,
        artist = state.artist,
        artworkUri = state.artworkUri,
        durationMs = state.durationMs,
        playWhenReady = playWhenReady,
        buffering = playWhenReady && state.buffering && stalled,
        hasNext = state.hasNext,
        hasPrevious = state.hasPrevious,
        volume = volume?.takeIf { connected && !othersPlay }?.let { (it * VOLUME_STEPS).roundToInt().coerceIn(0, VOLUME_STEPS) },
    )
}

/** Whether the phone's own player plays, or is about to. */
internal fun phonePlays(playWhenReady: Boolean, playbackState: Int): Boolean =
    playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

/**
 * Whether the computer's card is the one shown, in the place of the phone's: one is picked, the
 * phone is in no jam and plays nothing itself, and the card was not put away.
 */
internal fun showsComputer(picked: Boolean, jam: Boolean, phonePlays: Boolean, dismissed: Boolean): Boolean =
    picked && !jam && !phonePlays && !dismissed

/** What a media button that reaches the phone's session does on the computer while its card is shown. */
internal enum class ComputerPress { Toggle, Play, Pause, Stop, Next, Previous }

/** Null for the buttons that go their usual way. */
internal fun computerPress(keyCode: Int): ComputerPress? = when (keyCode) {
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> ComputerPress.Toggle
    KeyEvent.KEYCODE_MEDIA_PLAY -> ComputerPress.Play
    KeyEvent.KEYCODE_MEDIA_PAUSE -> ComputerPress.Pause
    KeyEvent.KEYCODE_MEDIA_STOP -> ComputerPress.Stop
    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> ComputerPress.Next
    KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> ComputerPress.Previous
    else -> null
}
