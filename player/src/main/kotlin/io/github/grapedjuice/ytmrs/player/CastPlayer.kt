/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ForwardingTimeline
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.cast.AfterSong
import io.github.grapedjuice.ytmrs.cast.CastItem
import io.github.grapedjuice.ytmrs.cast.CastServer
import io.github.grapedjuice.ytmrs.cast.CastUnavailableException
import io.github.grapedjuice.ytmrs.cast.CastVolume
import io.github.grapedjuice.ytmrs.cast.FormatChoice
import io.github.grapedjuice.ytmrs.cast.LinkState
import io.github.grapedjuice.ytmrs.cast.ReceiverLink
import io.github.grapedjuice.ytmrs.cast.ReceiverState
import io.github.grapedjuice.ytmrs.cast.ReceiverStatus
import io.github.grapedjuice.ytmrs.cast.RemoteCommand
import io.github.grapedjuice.ytmrs.cast.RemoteError
import io.github.grapedjuice.ytmrs.cast.RemotePhase
import io.github.grapedjuice.ytmrs.cast.RemotePlayback
import io.github.grapedjuice.ytmrs.cast.ReportAction
import io.github.grapedjuice.ytmrs.cast.SentSong
import io.github.grapedjuice.ytmrs.cast.SongForm
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The player while casting: the queue's songs, played one at a time on a speaker or TV through
 * [link], which fetches each of them from the phone's [server].
 *
 * The queue stays in [queue], the phone's own player, stopped and silent: its songs, the one it
 * stands at, shuffle and repeat. So nothing is carried over and back, and every rule about the
 * queue holds as it does on the phone. What is said of playing (whether, how, where in the song)
 * comes from [RemotePlayback], which has no Android in it and is tested on its own; this is the
 * Media3 side of it. What the app asks for goes to those rules, and the commands they give go to
 * the receiver one after another, off the main thread; what the receiver reports becomes the
 * player's state, which Media3 turns into the usual events.
 *
 * Each song goes in the form the receiver plays ([SongForm]); one it fails is tried once more as
 * AAC. A song that can't be had or played is a player error, for the service to skip or stop at.
 *
 * The device volume is the receiver's, so the volume keys change it.
 */
@OptIn(UnstableApi::class)
internal class CastPlayer(
    private val queue: ExoPlayer,
    private val link: ReceiverLink,
    private val server: CastServer,
    private val songs: CastSongs,
    /** Where the phone was in the song, and whether it played. */
    startMs: Long,
    play: Boolean,
    /** The sleep timer stops at the end of the song. */
    private val stopsAtEnd: () -> Boolean,
    /** On the main thread, when the receiver is gone: its last word, which says why. */
    private val onLost: (ReceiverStatus) -> Unit,
) : SimpleBasePlayer(queue.applicationLooper) {
    private val playback = RemotePlayback<MediaItem>(now = { clock() })

    // Not immediate: what watches the receiver must not run before this is all set up.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** What is still to be said to the receiver, in order. */
    private val work = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    /** The latest load's number, for other threads: a load overtaken by another is never sent. */
    private val latest = AtomicInteger(0)

    /** The song last sent, and in what form. */
    @Volatile private var sent: SentSong<MediaItem>? = null

    /** Types this receiver failed and then played as AAC: its later songs skip straight to that. */
    private val refused: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private var released = false

    /** The song the queue stands at, by its place in it: the same song twice in a queue is two of them. */
    private var place: Any? = null

    /**
     * Music videos that play as their song here, by their place in the queue. The queue keeps them
     * as they were added: on the phone it is the song's own source that says it plays as another.
     */
    private var instead: Map<Any, MediaItem> = emptyMap()

    /** Set while the next song's coming on by itself is still to be told. */
    private var wentOn = false

    /** Playback stopped because the song ended and the sleep timer said so. */
    private var stoppedAtEnd = false

    private var receiverVolume = CastVolume.MAX
    private var volumeBeforeMute: Int? = null
    private var volumeAskedAt = Long.MIN_VALUE / 2

    /** The volume still to be sent, or -1: only the last of many quick changes is. */
    private val volumeToSend = AtomicInteger(-1)

    private var shownTimeline: SongTimeline? = null
    private var shownError: RemoteError? = null
    private var shownException: PlaybackException? = null

    /** The queue is being changed through here, which tells of it once all of it is done. */
    private var editing = false

    /** The queue can also change under this player: a new shuffle order is set on it directly. */
    private val queueWatch = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (!editing) invalidateState()
        }
    }

    init {
        place = placeNow()
        playback.begin(queue.currentMediaItem, lengthOf(queue.currentMediaItem), startMs, play)
        link.status.value.volume?.let { receiverVolume = CastVolume.toSteps(it) }
        queue.addListener(queueWatch)
        scope.launch(Dispatchers.IO) {
            for (job in work) {
                try {
                    job()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "the receiver did not do as asked: ${redact(e, link.device.name)}")
                }
            }
        }
        scope.launch { link.status.collect { onStatus(it) } }
    }

    /** What it is doing, for ending a cast that nothing plays in. */
    val phase: RemotePhase get() = playback.phase

    /** The receiver is gone: paused, where the song was last heard of. */
    fun lost() {
        playback.lost()
        latest.set(playback.ticket)
        invalidateState()
    }

    // ------------------------------------------------------------------ what it says

    override fun getState(): State {
        val timeline = timelineNow()
        val song = !timeline.isEmpty
        val phase = playback.phase
        val position = playback.positionSnapshot()
        val at = PositionSupplier { position.at(clock()) }
        val builder = State.Builder()
            .setAvailableCommands(commands(song))
            .setPlaylist(timeline, Tracks.EMPTY, place?.let { instead[it] }?.mediaMetadata ?: queue.mediaMetadata)
            .setCurrentMediaItemIndex(if (song) queue.currentMediaItemIndex else C.INDEX_UNSET)
            .setPlayWhenReady(playback.playWhenReady, playReason())
            .setPlaybackState(CastStates.playbackState(phase))
            .setIsLoading(phase == RemotePhase.BUFFERING)
            .setPlayerError(errorNow())
            .setRepeatMode(queue.repeatMode)
            .setShuffleModeEnabled(queue.shuffleModeEnabled)
            .setSeekBackIncrementMs(queue.seekBackIncrement)
            .setSeekForwardIncrementMs(queue.seekForwardIncrement)
            .setMaxSeekToPreviousPositionMs(queue.maxSeekToPreviousPosition)
            .setAudioAttributes(queue.audioAttributes)
            .setContentPositionMs(at)
            .setContentBufferedPositionMs(at)
            .setDeviceInfo(device)
            .setDeviceVolume(if (link.caps.hasVolume) receiverVolume else 0)
            .setIsDeviceMuted(volumeBeforeMute != null)
        if (wentOn) {
            wentOn = false
            builder.setPositionDiscontinuity(Player.DISCONTINUITY_REASON_AUTO_TRANSITION, 0)
        }
        return builder.build()
    }

    private val device: DeviceInfo = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
        .setMinVolume(0)
        .setMaxVolume(if (link.caps.hasVolume) CastVolume.MAX else 0)
        .build()

    private fun playReason(): Int = when {
        stoppedAtEnd && !playback.playWhenReady -> Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
        playback.changedOnReceiver -> Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
        else -> Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
    }

    /** The queue's own, except that a song not loaded on the phone can be seeked in here all the same. */
    private fun commands(song: Boolean): Player.Commands = queue.availableCommands.buildUpon()
        .addIf(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, song)
        .addIf(Player.COMMAND_SEEK_BACK, song)
        .addIf(Player.COMMAND_SEEK_FORWARD, song)
        .addIf(Player.COMMAND_GET_DEVICE_VOLUME, link.caps.hasVolume)
        .addIf(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, link.caps.hasVolume)
        .addIf(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS, link.caps.hasVolume)
        .build()

    /** The same exception for the same failure, or it would be told again with every change. */
    private fun errorNow(): PlaybackException? {
        val error = playback.error ?: return null
        if (error !== shownError) show(error, null)
        return shownException
    }

    private fun show(error: RemoteError, cause: Throwable?) {
        shownError = error
        shownException = PlaybackException(error.message, cause, PlaybackException.ERROR_CODE_REMOTE_ERROR)
    }

    /** The queue with what the phone's player only knows of songs it loaded itself: the length of the one that plays, and which videos play as a song. */
    private fun timelineNow(): Timeline {
        val base = queue.currentTimeline
        if (base.isEmpty) return base
        val index = queue.currentMediaItemIndex
        val length = playback.durationMs
        shownTimeline?.takeIf { it.shows(base, index, length, instead) }?.let { return it }
        return SongTimeline(base, index, length, instead).also { shownTimeline = it }
    }

    private class SongTimeline(
        private val base: Timeline,
        private val index: Int,
        private val lengthMs: Long,
        private val instead: Map<Any, MediaItem>,
    ) : ForwardingTimeline(base) {
        fun shows(base: Timeline, index: Int, lengthMs: Long, instead: Map<Any, MediaItem>) =
            this.base === base && this.index == index && this.lengthMs == lengthMs && this.instead === instead

        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
            super.getWindow(windowIndex, window, defaultPositionProjectionUs)
            instead[window.uid]?.let { window.mediaItem = it }
            if (windowIndex == index) {
                window.durationUs = if (lengthMs > 0) Util.msToUs(lengthMs) else C.TIME_UNSET
                window.isSeekable = true
                window.isDynamic = false
                window.isPlaceholder = false
            }
            return window
        }
    }

    // ------------------------------------------------------------------ what it is asked for

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        stoppedAtEnd = false
        return tell(playback.setPlayWhenReady(playWhenReady))
    }

    override fun handlePrepare(): ListenableFuture<*> = tell(playback.prepare())

    override fun handleStop(): ListenableFuture<*> = tell(playback.stop())

    override fun handleRelease(): ListenableFuture<*> {
        released = true
        queue.removeListener(queueWatch)
        work.close()
        scope.cancel()
        return done()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        queue.repeatMode = repeatMode
        return done()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        queue.shuffleModeEnabled = shuffleModeEnabled
        return done()
    }

    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        edit { if (startIndex == C.INDEX_UNSET) queue.setMediaItems(mediaItems, true) else queue.setMediaItems(mediaItems, startIndex, startPositionMs) }
        return follow()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        edit { queue.addMediaItems(index, mediaItems) }
        return follow()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        edit { queue.moveMediaItems(fromIndex, toIndex, newIndex) }
        return follow()
    }

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        val before = itemNow()?.mediaId
        edit { queue.replaceMediaItems(fromIndex, toIndex, mediaItems) }
        val now = queue.currentMediaItem
        // The same song with something about it changed: it plays on.
        if (now != null && now.mediaId == before && queue.currentMediaItemIndex in fromIndex until fromIndex + mediaItems.size) {
            place = placeNow()
            playback.update(now, lengthOf(now))
            return done()
        }
        return follow()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val nothingAfter = toIndex >= queue.mediaItemCount && queue.currentMediaItemIndex in fromIndex until toIndex
        edit { queue.removeMediaItems(fromIndex, toIndex) }
        // The song that played is gone and none comes after it: playback ends, it does not start over.
        if (nothingAfter && queue.mediaItemCount > 0) tell(playback.stop())
        return follow()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (mediaItemIndex !in 0 until queue.mediaItemCount) return done()
        val at = if (positionMs == C.TIME_UNSET) 0 else positionMs.coerceAtLeast(0)
        val within = mediaItemIndex == queue.currentMediaItemIndex
        queue.seekTo(mediaItemIndex, at)
        return if (within) tell(playback.seek(at)) else follow()
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> = setVolumeTo(deviceVolume)

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> = setVolumeTo((volumeBeforeMute ?: receiverVolume) + CastVolume.KEY_STEP)

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> = setVolumeTo((volumeBeforeMute ?: receiverVolume) - CastVolume.KEY_STEP)

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        if (muted == (volumeBeforeMute != null)) return done()
        val before = receiverVolume
        setVolumeTo(if (muted) 0 else volumeBeforeMute ?: before)
        volumeBeforeMute = before.takeIf { muted }
        return done()
    }

    private fun setVolumeTo(steps: Int): ListenableFuture<*> {
        receiverVolume = steps.coerceIn(0, CastVolume.MAX)
        volumeBeforeMute = null
        volumeAskedAt = clock()
        if (volumeToSend.getAndSet(receiverVolume) < 0) {
            work.trySend {
                val last = volumeToSend.getAndSet(-1)
                if (last >= 0) link.setVolume(CastVolume.toLevel(last))
            }
        }
        return done()
    }

    private inline fun edit(change: () -> Unit) {
        editing = true
        try {
            change()
        } finally {
            editing = false
        }
    }

    /** After the queue changed: when it stands at another song now, that one is sent. */
    private fun follow(): ListenableFuture<*> {
        val now = placeNow()
        if (now == place) return done()
        place = now
        val item = itemNow()
        return tell(playback.change(item, lengthOf(item), queue.currentPosition.coerceAtLeast(0)))
    }

    private fun placeNow(): Any? {
        val timeline = queue.currentTimeline
        return if (timeline.isEmpty) null else timeline.getWindow(queue.currentMediaItemIndex, Timeline.Window()).uid
    }

    /** The song at [place]. */
    private fun itemNow(): MediaItem? = place?.let { instead[it] } ?: queue.currentMediaItem

    private fun lengthOf(item: MediaItem?): Long = item?.mediaMetadata?.durationMs?.takeIf { it > 0 } ?: -1L

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()

    // ------------------------------------------------------------------ to the receiver

    /** Queues [commands] for the receiver, in order. */
    private fun tell(commands: List<RemoteCommand<MediaItem>>): ListenableFuture<*> {
        latest.set(playback.ticket)
        for (command in commands) {
            when (command) {
                is RemoteCommand.Load -> delivering { send(command, retry = null) }
                is RemoteCommand.Seek -> work.trySend { if (command.ticket == latest.get()) link.seek(command.positionMs) }
                RemoteCommand.Play -> delivering { link.play() }
                RemoteCommand.Pause -> delivering { link.pause() }
                RemoteCommand.Stop -> work.trySend { link.stop() }
            }
        }
        return done()
    }

    /** Queues [job], telling the playback rules when it has gone through (RemotePlayback.sending). */
    private fun delivering(job: suspend () -> Unit) {
        playback.sending()
        val queued = work.trySend {
            try {
                job()
            } finally {
                scope.launch { if (!released) playback.delivered() }
            }
        }
        if (queued.isFailure) playback.delivered()
    }

    /**
     * Sends a song, in the form the receiver plays; with [retry], the attempt that failed, once
     * more as AAC. The song may have to be looked up first, which blocks: never on the main thread.
     */
    private suspend fun send(load: RemoteCommand.Load<MediaItem>, retry: SentSong<MediaItem>?) {
        if (load.ticket != latest.get()) return
        var id = load.song.mediaId
        // This attempt's own, once it is on its way: a retry shares its load with the one that failed.
        var attempt: SentSong<MediaItem>? = null
        try {
            val (item, form) = found(load.song, retry)
            id = item.mediaId
            // Looking it up can take seconds: skipped past, or paused, meanwhile.
            if (load.ticket != latest.get()) return
            val play = withContext(Dispatchers.Main) {
                if (item !== load.song) shownAs(load, item)
                playback.playWhenReady
            }
            Log.i(TAG, "sending $id as ${form.offer.mimeType} from ${load.startMs} ms")
            // Noted before the load, as a receiver can refuse a song before that returns. Songs
            // are sent one at a time, so this one is the next number on the link.
            attempt = SentSong(load.copy(song = item), link.status.value.load + 1, form.mimeType, form.choice, local = form.noAac, retry = retry != null)
            sent = attempt
            link.load(itemOf(item, form), load.startMs, play)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not send $id: ${redact(e, link.device.name)}")
            // A speaker that refuses the song is also reported as FAILED, before load throws, and
            // onStatus has taken that already, perhaps to try AAC: failing it here too would stop
            // the player while the retry plays. Only this attempt's own report counts.
            val status = link.status.value
            val reported = attempt != null && status.load == attempt.linkLoad && status.state == ReceiverState.FAILED
            if (!reported) {
                val noAccount = generateSequence<Throwable>(e) { it.cause }.take(20).firstOrNull { it is NeedsAccount }
                failed(load.ticket, e.message ?: "the song could not be sent", noAccount)
            }
        }
    }

    /** What to send for [song], and how: a music video's song when it has one that can be had, else what was asked for. */
    private suspend fun found(song: MediaItem, retry: SentSong<MediaItem>?): Pair<MediaItem, SongForm> {
        val other = songs.instead(song)
        if (other != null) {
            try {
                return other to formOf(other, retry)
            } catch (_: CastUnavailableException) {
                // The song does not play here: the video does, perhaps.
            }
        }
        return song to formOf(song, retry)
    }

    private fun formOf(song: MediaItem, retry: SentSong<MediaItem>?): SongForm {
        val id = song.mediaId
        songs.keep(song.toTrack())
        return if (retry != null) {
            SongForm(server.prepare(id, aac = true), retry.mimeType, FormatChoice.Aac)
        } else {
            SongForm.of(link.caps.formats, refused) { aac -> server.prepare(id, aac) }
        }
    }

    /** The video asked for with [load] plays as [song], which is what the queue shows in its place from here on. */
    private fun shownAs(load: RemoteCommand.Load<MediaItem>, song: MediaItem) {
        val at = place ?: return
        if (released || load.ticket != playback.ticket) return
        instead = instead + (at to song)
        playback.update(song, lengthOf(song))
        invalidateState()
    }

    private fun itemOf(item: MediaItem, form: SongForm): CastItem {
        val m = item.mediaMetadata
        return CastItem(
            mediaId = item.mediaId,
            url = form.offer.url,
            mimeType = form.offer.mimeType,
            length = form.offer.length,
            durationMs = lengthOf(item),
            title = m.title?.toString(),
            artist = m.artist?.toString()?.takeIf { it.isNotEmpty() },
            album = m.albumTitle?.toString(),
            // Fetched by the receiver itself, so only from the web.
            artworkUrl = m.artworkUri?.toString()?.takeIf { it.startsWith("https://") },
        )
    }

    /** The song under [ticket] couldn't be sent. [noAccount]: because YouTube wants an account for it, which the listener is told. */
    private suspend fun failed(ticket: Int, message: String, noAccount: Throwable?) = withContext(Dispatchers.Main) {
        if (released) return@withContext
        val before = playback.error
        playback.onLoadFailed(ticket, message)
        playback.error?.let { if (it !== before) show(it, noAccount) }
        invalidateState()
    }

    // ------------------------------------------------------------------ from the receiver

    private fun onStatus(status: ReceiverStatus) {
        if (released) return
        if (status.link == LinkState.LOST) return onLost(status)
        // A report from just before a volume key was pressed would push the volume back.
        if (volumeBeforeMute == null && clock() - volumeAskedAt > VOLUME_GRACE_MS) status.volume?.let { receiverVolume = CastVolume.toSteps(it) }
        sent?.let { take(it, status) }
        if (playback.playWhenReady) stoppedAtEnd = false
        invalidateState()
    }

    private fun take(sent: SentSong<MediaItem>, status: ReceiverStatus) {
        sent.refusedType(status)?.let { refused += it }
        val id = sent.load.song.mediaId
        when (sent.onReport(status, latest.get(), link.caps.formats)) {
            ReportAction.IGNORE -> Unit
            ReportAction.FOLLOW -> if (playback.onReceiver(sent.load.ticket, status)) songEnded()
            ReportAction.RETRY_AS_AAC -> {
                // Looked up again whatever comes of it: its address may simply have expired.
                server.forget(id)
                Log.i(TAG, "$id failed as it is: once more as AAC")
                work.trySend { send(sent.load, retry = sent) }
            }
            ReportAction.FAILED -> {
                Log.w(TAG, "the receiver could not play $id")
                server.forget(id)
                playback.onReceiver(sent.load.ticket, status)
            }
        }
    }

    /** The song played to its end: the queue goes on by itself, as the phone's player would. */
    private fun songEnded() {
        val timeline = queue.currentTimeline
        val next = if (timeline.isEmpty) C.INDEX_UNSET else timeline.getNextWindowIndex(queue.currentMediaItemIndex, queue.repeatMode, queue.shuffleModeEnabled)
        val after = AfterSong.of(hasNext = next != C.INDEX_UNSET, stopsHere = stopsAtEnd())
        if (stopsAtEnd()) {
            tell(playback.setPlayWhenReady(false))
            stoppedAtEnd = true
        }
        if (after == AfterSong.END) return
        queue.seekTo(next, 0)
        place = placeNow()
        wentOn = true
        val item = itemNow()
        tell(playback.change(item, lengthOf(item)))
    }

    private companion object {
        const val TAG = "aeri"

        /** How long the receiver's word on its volume is left alone after it was asked for another. */
        const val VOLUME_GRACE_MS = 1_500L

        /** The links' own clock, which every reported position is timed by. */
        fun clock(): Long = System.nanoTime() / 1_000_000L

        /** What went wrong, with no address in it, nor the name of the [speaker], which is often a person's. */
        fun redact(e: Exception, speaker: String): String {
            val said = PlaybackServiceLog.redact(e.toString())
            return if (speaker.isBlank()) said else said.replace(speaker, "<speaker>")
        }
    }
}

/** What a cast is doing, in the player's words. */
internal object CastStates {
    fun playbackState(phase: RemotePhase): Int = when (phase) {
        RemotePhase.IDLE -> Player.STATE_IDLE
        RemotePhase.BUFFERING -> Player.STATE_BUFFERING
        RemotePhase.READY -> Player.STATE_READY
        RemotePhase.ENDED -> Player.STATE_ENDED
    }
}
