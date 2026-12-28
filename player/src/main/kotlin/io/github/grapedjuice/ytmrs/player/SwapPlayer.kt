package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.BasePlayer
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Clock
import androidx.media3.common.util.ListenerSet
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder

/**
 * The app's player: what the media session, the jam and every [PlaybackPart] hold on to. It
 * hands everything to the [ExoPlayer] that plays now ([active]) and passes on that player's
 * events, so it acts just like it. What it adds is that [swap] can put another player in its
 * place while the music goes on, which is how two songs overlap: whoever listens hears the
 * song change, as at the end of any song, and never learns that there were two players.
 *
 * Two more things are decided here, as they belong to neither player: the volume, which is the
 * one asked for times [gain] (a fade's own), and the short pause between songs with gapless
 * playback off ([gapMs]). Everything runs on the main thread.
 *
 * The music can also play somewhere else than on the phone ([playElsewhere]): the active player
 * then only keeps the queue, silent, and what plays and where in the song is the other's word.
 */
@OptIn(UnstableApi::class)
internal class SwapPlayer(first: ExoPlayer, private val main: Handler) : BasePlayer() {
    /** The player that plays now. It can be another one after a song change: ask again, never keep it. */
    var active: ExoPlayer = first
        private set

    /**
     * What plays instead of the phone, or null while it plays here. The [active] player keeps the
     * queue for it and makes no sound, so nothing should overlap songs or time them by it now.
     */
    var elsewhere: Player? = null
        private set

    /** Whose playback this is: the active player's, or the one's that plays [elsewhere]. */
    private val front: Player get() = elsewhere ?: active

    private val listeners = ListenerSet<Player.Listener>(first.applicationLooper, Clock.DEFAULT) { listener, flags ->
        listener.onEvents(this, Player.Events(flags))
    }

    /**
     * Asked when someone goes to the next song: true when it was seen to (a crossfade into it
     * began), false to go there right away.
     */
    var onSkip: (() -> Boolean)? = null

    /** Passes the front player's events on. The volume's are left out: it is this player's own. */
    private val relay = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = send(Player.EVENT_TIMELINE_CHANGED) { it.onTimelineChanged(timeline, reason) }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = send(Player.EVENT_MEDIA_ITEM_TRANSITION) { it.onMediaItemTransition(mediaItem, reason) }
        override fun onTracksChanged(tracks: Tracks) = send(Player.EVENT_TRACKS_CHANGED) { it.onTracksChanged(tracks) }
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = send(Player.EVENT_MEDIA_METADATA_CHANGED) { it.onMediaMetadataChanged(mediaMetadata) }
        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = send(Player.EVENT_PLAYLIST_METADATA_CHANGED) { it.onPlaylistMetadataChanged(mediaMetadata) }
        override fun onIsLoadingChanged(isLoading: Boolean) = send(Player.EVENT_IS_LOADING_CHANGED) { it.onIsLoadingChanged(isLoading) }
        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = send(Player.EVENT_AVAILABLE_COMMANDS_CHANGED) { it.onAvailableCommandsChanged(availableCommands) }
        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = send(Player.EVENT_TRACK_SELECTION_PARAMETERS_CHANGED) { it.onTrackSelectionParametersChanged(parameters) }
        override fun onPlaybackStateChanged(playbackState: Int) = send(Player.EVENT_PLAYBACK_STATE_CHANGED) { it.onPlaybackStateChanged(playbackState) }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // The stop at the end of a song that is only the pause before the next one stays between us.
            if (isGap(playWhenReady, reason)) return beginGap()
            // Stopped for good while it stood still between songs (the headphones came out).
            val stoodStill = !playWhenReady && dropGap()
            if (playWhenReady && toldToPlay) return
            toldToPlay = playWhenReady
            send(Player.EVENT_PLAY_WHEN_READY_CHANGED) { it.onPlayWhenReadyChanged(playWhenReady, reason) }
            if (stoodStill && toldPlaying) tellPlaying(false)
        }
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = send(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED) { it.onPlaybackSuppressionReasonChanged(playbackSuppressionReason) }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!gap && isPlaying != toldPlaying) tellPlaying(isPlaying)
        }
        override fun onRepeatModeChanged(repeatMode: Int) = send(Player.EVENT_REPEAT_MODE_CHANGED) { it.onRepeatModeChanged(repeatMode) }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = send(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) { it.onShuffleModeEnabledChanged(shuffleModeEnabled) }
        override fun onPlayerError(error: PlaybackException) = send(Player.EVENT_PLAYER_ERROR) { it.onPlayerError(error) }
        override fun onPlayerErrorChanged(error: PlaybackException?) = send(Player.EVENT_PLAYER_ERROR) { it.onPlayerErrorChanged(error) }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = send(Player.EVENT_POSITION_DISCONTINUITY) { it.onPositionDiscontinuity(oldPosition, newPosition, reason) }
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = send(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED) { it.onPlaybackParametersChanged(playbackParameters) }
        override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) = send(Player.EVENT_SEEK_BACK_INCREMENT_CHANGED) { it.onSeekBackIncrementChanged(seekBackIncrementMs) }
        override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) = send(Player.EVENT_SEEK_FORWARD_INCREMENT_CHANGED) { it.onSeekForwardIncrementChanged(seekForwardIncrementMs) }
        override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) = send(Player.EVENT_MAX_SEEK_TO_PREVIOUS_POSITION_CHANGED) { it.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs) }
        override fun onAudioSessionIdChanged(audioSessionId: Int) = send(Player.EVENT_AUDIO_SESSION_ID) { it.onAudioSessionIdChanged(audioSessionId) }
        override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) = send(Player.EVENT_AUDIO_ATTRIBUTES_CHANGED) { it.onAudioAttributesChanged(audioAttributes) }
        override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = send(Player.EVENT_SKIP_SILENCE_ENABLED_CHANGED) { it.onSkipSilenceEnabledChanged(skipSilenceEnabled) }
        override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = send(Player.EVENT_DEVICE_INFO_CHANGED) { it.onDeviceInfoChanged(deviceInfo) }
        override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = send(Player.EVENT_DEVICE_VOLUME_CHANGED) { it.onDeviceVolumeChanged(volume, muted) }
        override fun onVideoSizeChanged(videoSize: VideoSize) = send(Player.EVENT_VIDEO_SIZE_CHANGED) { it.onVideoSizeChanged(videoSize) }
        override fun onSurfaceSizeChanged(width: Int, height: Int) = send(Player.EVENT_SURFACE_SIZE_CHANGED) { it.onSurfaceSizeChanged(width, height) }
        override fun onRenderedFirstFrame() = send(Player.EVENT_RENDERED_FIRST_FRAME) { it.onRenderedFirstFrame() }
        override fun onCues(cueGroup: CueGroup) = send(Player.EVENT_CUES) { it.onCues(cueGroup) }
        override fun onMetadata(metadata: Metadata) = send(Player.EVENT_METADATA) { it.onMetadata(metadata) }
    }

    // What was last said of these two: a pause between songs is kept quiet, so they can differ from the player's.
    private var toldToPlay = first.playWhenReady
    private var toldPlaying = first.isPlaying

    init {
        first.addListener(relay)
    }

    private fun tellPlaying(playing: Boolean) {
        toldPlaying = playing
        send(Player.EVENT_IS_PLAYING_CHANGED) { it.onIsPlayingChanged(playing) }
    }

    private fun send(event: Int, call: (Player.Listener) -> Unit) = listeners.sendEvent(event) { call(it) }

    private fun queue(event: Int, call: (Player.Listener) -> Unit) = listeners.queueEvent(event) { call(it) }

    // ------------------------------------------------------------------ one player for another

    /** What the listeners were last told, to tell them only what a swap changes. */
    private class Shown(p: SwapPlayer) {
        val timeline: Timeline = p.currentTimeline
        val place = placeOf(p.front)
        val error = p.playerError
        val tracks: Tracks = p.currentTracks
        val metadata: MediaMetadata = p.mediaMetadata
        val loading = p.isLoading
        val state = p.playbackState
        val playWhenReady = p.playWhenReady
        val suppression = p.playbackSuppressionReason
        val playing = p.isPlaying
        val parameters: PlaybackParameters = p.playbackParameters
        val commands: Player.Commands = p.availableCommands
        val session = p.audioSessionId
        val device: DeviceInfo = p.deviceInfo
        val deviceVolume = p.deviceVolume
        val deviceMuted = p.isDeviceMuted
    }

    /**
     * Puts [next] in the active player's place and returns the one that was. [next] holds the
     * same queue already, at the song to go on with; it takes over the modes, whether to play,
     * and the audio focus. The player returned keeps playing, unheard of from here on and
     * without the focus: whoever swapped them turns it down and stops it. To the listeners the
     * song went over by itself, or was [skipped]. [next] starts out with [gain] for a fade's factor.
     */
    fun swap(next: ExoPlayer, skipped: Boolean, gain: Float = 1f): ExoPlayer {
        check(elsewhere == null) { "the music plays elsewhere" }
        val old = active
        val before = Shown(this)
        dropGap()
        old.removeListener(relay)
        // The focus goes over: let go of first, or the old player would hear it being taken and pause.
        old.setAudioAttributes(old.audioAttributes, false)
        old.pauseAtEndOfMediaItems = true
        next.repeatMode = old.repeatMode
        next.shuffleModeEnabled = old.shuffleModeEnabled
        next.playbackParameters = old.playbackParameters
        next.skipSilenceEnabled = old.skipSilenceEnabled
        next.setHandleAudioBecomingNoisy(pausesUnplugged)
        next.pauseAtEndOfMediaItems = stopsAtEnd || gapMs > 0
        next.volume = volumes.asked * gain
        next.setAudioAttributes(old.audioAttributes, true)
        next.playWhenReady = before.playWhenReady
        active = next
        this.gain = gain
        next.addListener(relay)
        tell(before, Shown(this), skipped)
        return old
    }

    /**
     * The song goes on with [other] instead of on the phone, which falls silent and lets go of the
     * audio focus. [other] stands at the same song and place already, plays or not as the phone
     * did, and keeps its queue in the [active] player. To the listeners nothing but the device changed.
     */
    fun playElsewhere(other: Player) {
        check(elsewhere == null) { "the music plays elsewhere already" }
        val before = Shown(this)
        dropGap()
        active.removeListener(relay)
        active.playWhenReady = false
        active.stop()
        elsewhere = other
        volumes.elsewhere = true
        other.addListener(relay)
        tellMoved(before)
    }

    /**
     * Back to the phone, at the song and place the music got to elsewhere, going on playing or
     * paused ([CastEnd] says which). Without [load] it only stands there, as when the service is about to end.
     */
    fun playHere(play: Boolean, load: Boolean = true) {
        val other = elsewhere ?: return
        val before = Shown(this)
        other.removeListener(relay)
        elsewhere = null
        volumes.elsewhere = false
        if (active.mediaItemCount > 0) active.seekTo(active.currentMediaItemIndex, before.place.positionMs.coerceAtLeast(0))
        active.playWhenReady = play
        // A song that stopped for an error elsewhere and is paused waits for Play here too.
        if (load && (play || before.state != Player.STATE_IDLE)) active.prepare()
        active.addListener(relay)
        tellMoved(before)
    }

    private fun tellMoved(before: Shown) {
        val now = Shown(this)
        if (before.timeline != now.timeline) queue(Player.EVENT_TIMELINE_CHANGED) { it.onTimelineChanged(now.timeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) }
        tellRest(before, now, newSong = false)
    }

    /** Tells the listeners what a swap changed, in the order a player tells of a song change. */
    private fun tell(a: Shown, b: Shown, skipped: Boolean) {
        if (a.timeline != b.timeline) queue(Player.EVENT_TIMELINE_CHANGED) { it.onTimelineChanged(b.timeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) }
        queue(Player.EVENT_POSITION_DISCONTINUITY) { it.onPositionDiscontinuity(a.place, b.place, if (skipped) Player.DISCONTINUITY_REASON_SEEK else Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
        queue(Player.EVENT_MEDIA_ITEM_TRANSITION) { it.onMediaItemTransition(b.place.mediaItem, if (skipped) Player.MEDIA_ITEM_TRANSITION_REASON_SEEK else Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
        tellRest(a, b, newSong = true)
    }

    /** What else differs between [a] and [b], then the listeners hear all that is queued. */
    private fun tellRest(a: Shown, b: Shown, newSong: Boolean) {
        if (a.error != b.error) queue(Player.EVENT_PLAYER_ERROR) { it.onPlayerErrorChanged(b.error) }
        if (tellsTracks(newSong, a.tracks, b.tracks)) queue(Player.EVENT_TRACKS_CHANGED) { it.onTracksChanged(b.tracks) }
        if (a.metadata != b.metadata) queue(Player.EVENT_MEDIA_METADATA_CHANGED) { it.onMediaMetadataChanged(b.metadata) }
        if (a.loading != b.loading) queue(Player.EVENT_IS_LOADING_CHANGED) { it.onIsLoadingChanged(b.loading) }
        if (a.state != b.state) queue(Player.EVENT_PLAYBACK_STATE_CHANGED) { it.onPlaybackStateChanged(b.state) }
        if (a.playWhenReady != b.playWhenReady) queue(Player.EVENT_PLAY_WHEN_READY_CHANGED) { it.onPlayWhenReadyChanged(b.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
        if (a.suppression != b.suppression) queue(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED) { it.onPlaybackSuppressionReasonChanged(b.suppression) }
        if (a.playing != b.playing) queue(Player.EVENT_IS_PLAYING_CHANGED) { it.onIsPlayingChanged(b.playing) }
        if (a.parameters != b.parameters) queue(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED) { it.onPlaybackParametersChanged(b.parameters) }
        if (a.commands != b.commands) queue(Player.EVENT_AVAILABLE_COMMANDS_CHANGED) { it.onAvailableCommandsChanged(b.commands) }
        if (a.session != b.session) queue(Player.EVENT_AUDIO_SESSION_ID) { it.onAudioSessionIdChanged(b.session) }
        if (a.device != b.device) queue(Player.EVENT_DEVICE_INFO_CHANGED) { it.onDeviceInfoChanged(b.device) }
        if (a.deviceVolume != b.deviceVolume || a.deviceMuted != b.deviceMuted) queue(Player.EVENT_DEVICE_VOLUME_CHANGED) { it.onDeviceVolumeChanged(b.deviceVolume, b.deviceMuted) }
        toldToPlay = b.playWhenReady
        toldPlaying = b.playing
        listeners.flushEvents()
    }

    // ------------------------------------------------------------------ the volume

    /** The phone's own, wherever the music plays: a speaker's or TV's is its device volume, further down. */
    private val volumes = PartVolume { if (active.volume != it) active.volume = it }
    private var unmuted = 1f

    /** A fade's own factor on the volume of the active player, 1 with none. No one is told of it. */
    var gain: Float
        get() = volumes.gain
        set(value) {
            volumes.gain = value
        }

    override fun setVolume(volume: Float) {
        if (volumes.ask(volume)) send(Player.EVENT_VOLUME_CHANGED) { it.onVolumeChanged(volumes.asked) }
    }

    override fun getVolume(): Float = volumes.asked

    override fun mute() {
        if (volumes.asked == 0f) return
        unmuted = volumes.asked
        setVolume(0f)
    }

    override fun unmute() {
        if (volumes.asked == 0f) setVolume(unmuted)
    }

    // ------------------------------------------------------------------ gapless playback off

    /** The sleep timer asked to stop where the song ends. */
    private var stopsAtEnd = false

    /** How long to pause between songs, 0 to play them without a gap. */
    var gapMs = 0L
        set(value) {
            field = value
            active.pauseAtEndOfMediaItems = stopsAtEnd || value > 0
        }

    /** Between two songs: the player stands still at the end of one, but as far as anyone is told it plays. */
    private var gap = false

    private val endOfGap = Runnable { endGap() }

    /** Whether the player stopped at a song's end only because it was told to for [gapMs], not for the sleep timer. */
    private fun isGap(playWhenReady: Boolean, reason: Int): Boolean =
        elsewhere == null && !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && gapMs > 0 && !stopsAtEnd

    private fun beginGap() {
        // Nothing comes after the last song: it just ends.
        if (active.playbackState == Player.STATE_ENDED) {
            active.playWhenReady = true
            return
        }
        gap = true
        main.postDelayed(endOfGap, gapMs)
    }

    /** Goes on into the next song, when a gap is on. */
    private fun endGap() {
        if (dropGap()) active.playWhenReady = true
    }

    /** Forgets the gap, when one is on, leaving the player as it stands. */
    private fun dropGap(): Boolean {
        if (!gap) return false
        main.removeCallbacks(endOfGap)
        gap = false
        return true
    }

    // ------------------------------------------------------------------ what the app uses of ExoPlayer

    /** Pause when the song playing ends, instead of going on (the sleep timer's). */
    var pauseAtEndOfMediaItems: Boolean
        get() = stopsAtEnd
        set(value) {
            stopsAtEnd = value
            active.pauseAtEndOfMediaItems = value || gapMs > 0
        }

    var skipSilenceEnabled: Boolean
        get() = active.skipSilenceEnabled
        set(value) {
            active.skipSilenceEnabled = value
        }

    /** Pause when the headphones come out, instead of going on out loud. */
    var pausesUnplugged = true
        set(value) {
            field = value
            active.setHandleAudioBecomingNoisy(value)
        }

    val shuffleOrder: ShuffleOrder get() = active.shuffleOrder

    fun setShuffleOrder(order: ShuffleOrder) = active.setShuffleOrder(order)

    // ------------------------------------------------------------------ Player

    override fun getApplicationLooper(): Looper = active.applicationLooper
    override fun addListener(listener: Player.Listener) = listeners.add(listener)
    override fun removeListener(listener: Player.Listener) = listeners.remove(listener)

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) = front.setMediaItems(mediaItems, resetPosition)
    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) = front.setMediaItems(mediaItems, startIndex, startPositionMs)
    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) = front.addMediaItems(index, mediaItems)
    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) = front.moveMediaItems(fromIndex, toIndex, newIndex)
    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>) = front.replaceMediaItems(fromIndex, toIndex, mediaItems)
    override fun removeMediaItems(fromIndex: Int, toIndex: Int) = front.removeMediaItems(fromIndex, toIndex)

    override fun getAvailableCommands(): Player.Commands = front.availableCommands
    override fun prepare() = front.prepare()
    override fun getPlaybackState(): Int = front.playbackState
    override fun getPlaybackSuppressionReason(): Int = front.playbackSuppressionReason
    override fun getPlayerError(): PlaybackException? = front.playerError

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (!gap) {
            front.playWhenReady = playWhenReady
            return
        }
        // It stands still already, as if playing: a play changes nothing, a pause only has to be told.
        if (playWhenReady) return
        dropGap()
        toldToPlay = false
        queue(Player.EVENT_PLAY_WHEN_READY_CHANGED) { it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
        if (toldPlaying) queue(Player.EVENT_IS_PLAYING_CHANGED) { it.onIsPlayingChanged(false) }
        toldPlaying = false
        listeners.flushEvents()
    }

    override fun getPlayWhenReady(): Boolean = gap || front.playWhenReady
    override fun setRepeatMode(repeatMode: Int) {
        front.repeatMode = repeatMode
    }
    override fun getRepeatMode(): Int = front.repeatMode
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        front.shuffleModeEnabled = shuffleModeEnabled
    }
    override fun getShuffleModeEnabled(): Boolean = front.shuffleModeEnabled
    override fun isLoading(): Boolean = front.isLoading

    override fun seekTo(mediaItemIndex: Int, positionMs: Long, seekCommand: Int, isRepeatingCurrentItem: Boolean) {
        val next = seekCommand == Player.COMMAND_SEEK_TO_NEXT || seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
        if (next && elsewhere == null && mediaItemIndex != C.INDEX_UNSET && mediaItemIndex != currentMediaItemIndex && onSkip?.invoke() == true) return
        // The player works these out itself, from the same queue: called by name, they do all they do on their own.
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT -> front.seekToNext()
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> front.seekToNextMediaItem()
            Player.COMMAND_SEEK_TO_PREVIOUS -> front.seekToPrevious()
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> front.seekToPreviousMediaItem()
            else -> if (mediaItemIndex != C.INDEX_UNSET) front.seekTo(mediaItemIndex, positionMs)
        }
        endGap()
    }

    override fun getSeekBackIncrement(): Long = front.seekBackIncrement
    override fun getSeekForwardIncrement(): Long = front.seekForwardIncrement
    override fun getMaxSeekToPreviousPosition(): Long = front.maxSeekToPreviousPosition
    // The phone's own: songs play at their usual speed elsewhere, and at this one again back here.
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        active.playbackParameters = playbackParameters
    }
    override fun getPlaybackParameters(): PlaybackParameters = front.playbackParameters
    override fun stop() {
        front.stop()
        endGap()
    }

    /** Lets go of the active player; one waiting for its turn is its owner's to release. */
    override fun release() {
        dropGap()
        active.release()
        front.removeListener(relay)
        listeners.release()
    }

    override fun getCurrentTracks(): Tracks = front.currentTracks
    override fun getTrackSelectionParameters(): TrackSelectionParameters = active.trackSelectionParameters
    override fun setTrackSelectionParameters(parameters: TrackSelectionParameters) {
        active.trackSelectionParameters = parameters
    }
    override fun getMediaMetadata(): MediaMetadata = front.mediaMetadata
    override fun getPlaylistMetadata(): MediaMetadata = active.playlistMetadata
    override fun setPlaylistMetadata(mediaMetadata: MediaMetadata) {
        active.playlistMetadata = mediaMetadata
    }
    override fun getCurrentTimeline(): Timeline = front.currentTimeline
    override fun getCurrentPeriodIndex(): Int = front.currentPeriodIndex
    override fun getCurrentMediaItemIndex(): Int = front.currentMediaItemIndex
    override fun getDuration(): Long = front.duration
    override fun getCurrentPosition(): Long = front.currentPosition
    override fun getBufferedPosition(): Long = front.bufferedPosition
    override fun getTotalBufferedDuration(): Long = front.totalBufferedDuration
    override fun isPlayingAd(): Boolean = front.isPlayingAd
    override fun getCurrentAdGroupIndex(): Int = front.currentAdGroupIndex
    override fun getCurrentAdIndexInAdGroup(): Int = front.currentAdIndexInAdGroup
    override fun getContentPosition(): Long = front.contentPosition
    override fun getContentBufferedPosition(): Long = front.contentBufferedPosition
    override fun getAudioAttributes(): AudioAttributes = active.audioAttributes

    /** The same for every player that takes a turn, so a system equalizer stays on. */
    override fun getAudioSessionId(): Int = active.audioSessionId
    override fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean) = active.setAudioAttributes(audioAttributes, handleAudioFocus)

    // The app plays sound alone: video goes straight through.
    override fun clearVideoSurface() = active.clearVideoSurface()
    override fun clearVideoSurface(surface: Surface?) = active.clearVideoSurface(surface)
    override fun setVideoSurface(surface: Surface?) = active.setVideoSurface(surface)
    override fun setVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) = active.setVideoSurfaceHolder(surfaceHolder)
    override fun clearVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) = active.clearVideoSurfaceHolder(surfaceHolder)
    override fun setVideoSurfaceView(surfaceView: SurfaceView?) = active.setVideoSurfaceView(surfaceView)
    override fun clearVideoSurfaceView(surfaceView: SurfaceView?) = active.clearVideoSurfaceView(surfaceView)
    override fun setVideoTextureView(textureView: TextureView?) = active.setVideoTextureView(textureView)
    override fun clearVideoTextureView(textureView: TextureView?) = active.clearVideoTextureView(textureView)
    override fun getVideoSize(): VideoSize = active.videoSize
    override fun getSurfaceSize(): Size = active.surfaceSize
    override fun getCurrentCues(): CueGroup = front.currentCues

    override fun getDeviceInfo(): DeviceInfo = front.deviceInfo
    override fun getDeviceVolume(): Int = front.deviceVolume
    override fun isDeviceMuted(): Boolean = front.isDeviceMuted
    override fun setDeviceVolume(volume: Int, flags: Int) = front.setDeviceVolume(volume, flags)
    override fun increaseDeviceVolume(flags: Int) = front.increaseDeviceVolume(flags)
    override fun decreaseDeviceVolume(flags: Int) = front.decreaseDeviceVolume(flags)
    override fun setDeviceMuted(muted: Boolean, flags: Int) = front.setDeviceMuted(muted, flags)

    @Deprecated("Media3 keeps it for older callers.")
    override fun setDeviceVolume(volume: Int) = front.setDeviceVolume(volume, 0)

    @Deprecated("Media3 keeps it for older callers.")
    override fun increaseDeviceVolume() = front.increaseDeviceVolume(0)

    @Deprecated("Media3 keeps it for older callers.")
    override fun decreaseDeviceVolume() = front.decreaseDeviceVolume(0)

    @Deprecated("Media3 keeps it for older callers.")
    override fun setDeviceMuted(muted: Boolean) = front.setDeviceMuted(muted, 0)

    internal companion object {
        /**
         * Whether a swap tells of the tracks. A player does for each [newSong], also when its file
         * looks just like the last one's (two songs in the same format): what is read from the open
         * file is another song's from then on.
         */
        fun tellsTracks(newSong: Boolean, before: Tracks, after: Tracks): Boolean = newSong || before != after

        /** Where [p] is, as a position change tells it. */
        private fun placeOf(p: Player): Player.PositionInfo {
            val timeline = p.currentTimeline
            val index = p.currentMediaItemIndex
            val period = p.currentPeriodIndex
            val at = p.currentPosition
            if (timeline.isEmpty) return Player.PositionInfo(null, index, null, null, period, at, at, C.INDEX_UNSET, C.INDEX_UNSET)
            val window = timeline.getWindow(index, Timeline.Window()).uid
            val uid = if (period in 0 until timeline.periodCount) timeline.getUidOfPeriod(period) else null
            return Player.PositionInfo(window, index, p.currentMediaItem, uid, period, at, at, C.INDEX_UNSET, C.INDEX_UNSET)
        }
    }
}
