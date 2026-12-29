package io.github.grapedjuice.ytmrs.player

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** What the computer's card asks for. */
internal interface ComputerAsks {
    fun play()
    fun pause()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)

    /** 0 to 1. */
    fun volume(value: Float)
}

/**
 * The picked computer as a player, for its media card ([ComputerSession]). It makes no sound and
 * asks for no audio focus, so nothing on the phone ever pauses it. With no [ComputerCard] it is
 * empty and takes no commands. Main thread.
 */
@OptIn(UnstableApi::class)
internal class ComputerPlayer(looper: Looper, private val asks: ComputerAsks) : SimpleBasePlayer(looper) {
    private var card: ComputerCard? = null
    private var position: PositionSupplier = PositionSupplier.ZERO

    private val handler = Handler(looper)

    /**
     * The step asked for a moment ago, or null. The computer's word from before it can still come
     * in, so until then the next step goes from this one and none is lost.
     */
    private var aimed: Int? = null
    private val settle = Runnable {
        aimed = null
        invalidateState()
    }

    fun show(card: ComputerCard?, position: PositionSupplier) {
        this.card = card
        this.position = position
        if (card?.volume == null) {
            aimed = null
            handler.removeCallbacks(settle)
        }
        invalidateState()
    }

    override fun getState(): State {
        val commands = Player.Commands.Builder().addAll(
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_RELEASE,
        )
        val c = card ?: return State.Builder().setAvailableCommands(commands.build()).build()
        // Previous always: on the first song the computer starts it again.
        commands.addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS)
        // The songs before and after stand in the list only so that there is something to skip to.
        val items = ArrayList<MediaItemData>(3)
        if (c.hasPrevious) {
            commands.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            items += beside(PREVIOUS)
        }
        val current = items.size
        items += song(c)
        if (c.hasNext) {
            commands.addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            items += beside(NEXT)
        }
        val state = State.Builder()
            .setPlaylist(items)
            .setCurrentMediaItemIndex(current)
            .setContentPositionMs(position)
            .setPlaybackState(if (c.buffering) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlayWhenReady(c.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setAudioAttributes(MUSIC)
        if (c.volume != null) {
            commands.addAll(
                Player.COMMAND_GET_DEVICE_VOLUME,
                Player.COMMAND_SET_DEVICE_VOLUME,
                Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
                Player.COMMAND_ADJUST_DEVICE_VOLUME,
                Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
            )
            // Remote, so the volume keys and the system's slider are the computer's.
            state.setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(VOLUME_STEPS).build())
                .setDeviceVolume(aimed ?: c.volume)
        }
        return state.setAvailableCommands(commands.build()).build()
    }

    private fun song(c: ComputerCard): MediaItemData {
        val metadata = MediaMetadata.Builder()
            .setTitle(c.title)
            .setArtist(c.artist)
            .setArtworkUri(c.artworkUri?.let(Uri::parse))
            .build()
        return MediaItemData.Builder("song:${c.mediaId}")
            .setMediaItem(MediaItem.Builder().setMediaId(c.mediaId).setMediaMetadata(metadata).build())
            .setDurationUs(if (c.durationMs > 0) c.durationMs * 1000 else C.TIME_UNSET)
            .setIsSeekable(true)
            .build()
    }

    private fun beside(uid: String): MediaItemData = MediaItemData.Builder(uid).setMediaItem(MediaItem.Builder().setMediaId(uid).build()).build()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) asks.play() else asks.pause()
        return done()
    }

    override fun handleStop(): ListenableFuture<*> {
        asks.pause()
        return done()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            // The computer decides whether Previous starts the song again, as its own button does.
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> asks.previous()
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> asks.next()
            else -> if (positionMs != C.TIME_UNSET) asks.seekTo(positionMs)
        }
        return done()
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> = volume(deviceVolume)

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> = volume((aimed ?: card?.volume ?: return done()) + 1)

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> = volume((aimed ?: card?.volume ?: return done()) - 1)

    private fun volume(step: Int): ListenableFuture<*> {
        val to = step.coerceIn(0, VOLUME_STEPS)
        aimed = to
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, AIM_MS)
        asks.volume(to.toFloat() / VOLUME_STEPS)
        return done()
    }

    override fun handleRelease(): ListenableFuture<*> {
        handler.removeCallbacks(settle)
        return done()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()

    private companion object {
        const val PREVIOUS = "previous"
        const val NEXT = "next"
        const val AIM_MS = 1_000L

        val MUSIC = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    }
}
