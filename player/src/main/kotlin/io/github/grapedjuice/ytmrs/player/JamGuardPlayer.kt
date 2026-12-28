package io.github.grapedjuice.ytmrs.player

import android.util.Log
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.jam.Cmd

/**
 * The player the media session hands out (the app's screens, the notification, the lock
 * screen, headset and Bluetooth buttons, the car). For a jam guest, playback follows the host:
 * Play, Pause, Next, Previous and seeking become requests to the host, and the queue cannot
 * be changed from here. Anyone else gets the player as it is, but for Play, Next and Previous
 * while a computer is picked, which are for that ([OutsideStarts]).
 */
@UnstableApi
class JamGuardPlayer internal constructor(
    player: Player,
    private val jam: JamSession,
    private val fader: PauseFader? = null,
    private val outside: OutsideStarts? = null,
) : ForwardingPlayer(player) {
    private val guest: Boolean get() = jam.guest

    private fun refuse(what: String): Boolean {
        if (guest) Log.i("ytmjam", "a guest's $what goes nowhere")
        return guest
    }

    override fun play() {
        if (guest) {
            if (!playWhenReady) jam.guestToggle()
            return
        }
        if (!playWhenReady && outside?.play { play() } == true) return
        // Turned up from silence when Fade when pausing is on.
        if (fader != null) fader.play { super.play() } else super.play()
    }

    override fun pause() {
        if (guest) {
            if (playWhenReady) jam.guestToggle()
            return
        }
        outside?.pause()
        if (fader != null) fader.pause { super.pause() } else super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (guest) {
            if (playWhenReady != this.playWhenReady) jam.guestToggle()
            return
        }
        if (!playWhenReady) {
            outside?.pause()
        } else if (!this.playWhenReady && outside?.play { setPlayWhenReady(true) } == true) {
            return
        }
        when {
            fader == null -> super.setPlayWhenReady(playWhenReady)
            playWhenReady -> fader.play { super.setPlayWhenReady(true) }
            else -> fader.pause { super.setPlayWhenReady(false) }
        }
    }

    override fun prepare() {
        if (refuse("prepare")) return
        super.prepare()
    }

    override fun stop() {
        if (refuse("stop")) return
        // The notification swiped away, too: nothing that waits to start does so now.
        if (!playWhenReady) pause()
        super.stop()
    }

    override fun seekTo(positionMs: Long) {
        if (guest) {
            jam.request(Cmd.Seek(positionMs.coerceAtLeast(0)))
            return
        }
        super.seekTo(positionMs)
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (guest) {
            if (mediaItemIndex == currentMediaItemIndex) jam.request(Cmd.Seek(positionMs.coerceAtLeast(0))) else jam.guestJump(mediaItemIndex)
            return
        }
        super.seekTo(mediaItemIndex, positionMs)
    }

    override fun seekToDefaultPosition() {
        if (refuse("seek")) return
        super.seekToDefaultPosition()
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (guest) {
            if (mediaItemIndex != currentMediaItemIndex) jam.guestJump(mediaItemIndex)
            return
        }
        super.seekToDefaultPosition(mediaItemIndex)
    }

    override fun seekBack() {
        if (guest) {
            jam.request(Cmd.Seek((currentPosition - seekBackIncrement).coerceAtLeast(0)))
            return
        }
        super.seekBack()
    }

    override fun seekForward() {
        if (guest) {
            jam.request(Cmd.Seek(currentPosition + seekForwardIncrement))
            return
        }
        super.seekForward()
    }

    override fun seekToNext() {
        if (guest) {
            jam.request(Cmd.Skip)
            return
        }
        if (!playWhenReady && outside?.next { seekToNext() } == true) return
        super.seekToNext()
    }

    override fun seekToNextMediaItem() {
        if (guest) {
            jam.request(Cmd.Skip)
            return
        }
        if (!playWhenReady && outside?.next { seekToNextMediaItem() } == true) return
        super.seekToNextMediaItem()
    }

    override fun seekToPrevious() {
        if (guest) {
            jam.request(Cmd.Prev)
            return
        }
        if (!playWhenReady && outside?.previous { seekToPrevious() } == true) return
        super.seekToPrevious()
    }

    override fun seekToPreviousMediaItem() {
        if (guest) {
            jam.request(Cmd.Prev)
            return
        }
        if (!playWhenReady && outside?.previous { seekToPreviousMediaItem() } == true) return
        super.seekToPreviousMediaItem()
    }

    override fun setMediaItems(mediaItems: MutableList<MediaItem>) {
        if (guestPlays(mediaItems, 0)) return
        super.setMediaItems(mediaItems)
    }

    override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) {
        if (guestPlays(mediaItems, 0)) return
        super.setMediaItems(mediaItems, resetPosition)
    }

    override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) {
        if (guestPlays(mediaItems, startIndex)) return
        super.setMediaItems(mediaItems, startIndex, startPositionMs)
    }

    override fun setMediaItem(mediaItem: MediaItem) {
        if (guestPlays(listOf(mediaItem), 0)) return
        super.setMediaItem(mediaItem)
    }

    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) {
        if (guestPlays(listOf(mediaItem), 0)) return
        super.setMediaItem(mediaItem, resetPosition)
    }

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
        if (guestPlays(listOf(mediaItem), 0)) return
        super.setMediaItem(mediaItem, startPositionMs)
    }

    /** Something else played (a voice search, the car): its song is added to the jam instead. */
    private fun guestPlays(items: List<MediaItem>, index: Int): Boolean {
        if (!guest) return false
        items.getOrNull(index)?.let { jam.guestPlay(it.toTrack()) }
        return true
    }

    override fun addMediaItem(mediaItem: MediaItem) {
        if (guest) {
            jam.request(Cmd.Add(mediaItem.toTrack()))
            return
        }
        super.addMediaItem(mediaItem)
    }

    override fun addMediaItem(index: Int, mediaItem: MediaItem) {
        if (guest) {
            jam.request(Cmd.Add(mediaItem.toTrack()))
            return
        }
        super.addMediaItem(index, mediaItem)
    }

    override fun addMediaItems(mediaItems: MutableList<MediaItem>) {
        if (guest) {
            if (mediaItems.size == 1) jam.request(Cmd.Add(mediaItems[0].toTrack())) else jam.addOne()
            return
        }
        super.addMediaItems(mediaItems)
    }

    override fun addMediaItems(index: Int, mediaItems: MutableList<MediaItem>) {
        if (guest) {
            if (mediaItems.size == 1) jam.request(Cmd.Add(mediaItems[0].toTrack())) else jam.addOne()
            return
        }
        super.addMediaItems(index, mediaItems)
    }

    override fun moveMediaItem(currentIndex: Int, newIndex: Int) {
        if (refuse("move")) return
        super.moveMediaItem(currentIndex, newIndex)
    }

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) {
        if (refuse("move")) return
        super.moveMediaItems(fromIndex, toIndex, newIndex)
    }

    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) {
        if (refuse("replace")) return
        super.replaceMediaItem(index, mediaItem)
    }

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>) {
        if (refuse("replace")) return
        super.replaceMediaItems(fromIndex, toIndex, mediaItems)
    }

    override fun removeMediaItem(index: Int) {
        if (refuse("remove")) return
        super.removeMediaItem(index)
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        if (refuse("remove")) return
        super.removeMediaItems(fromIndex, toIndex)
    }

    override fun clearMediaItems() {
        if (refuse("clear")) return
        super.clearMediaItems()
    }

    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        if (refuse("shuffle")) return
        super.setShuffleModeEnabled(shuffleModeEnabled)
    }

    override fun setRepeatMode(repeatMode: Int) {
        if (refuse("repeat")) return
        super.setRepeatMode(repeatMode)
    }

    // The speed and pitch are the app's settings (normal while in a jam, so everyone hears the
    // same moment of the song): nothing outside sets them.
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        Log.i("aeri", "the speed is set in the app's settings")
    }

    override fun setPlaybackSpeed(speed: Float) {
        Log.i("aeri", "the speed is set in the app's settings")
    }
}
