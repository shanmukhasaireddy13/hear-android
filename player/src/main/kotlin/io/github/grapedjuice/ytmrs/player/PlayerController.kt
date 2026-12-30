package io.github.grapedjuice.ytmrs.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.cast.CastDevice
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.show
import io.github.grapedjuice.ytmrs.player.link.LinkSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the UI shows about the player. */
data class PlayerState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    /**
     * Play is wanted (the person pressed play and nothing stopped it): what the play button
     * and the seek bar's moving knob show, so a moment of buffering does not flip them.
     */
    val playWhenReady: Boolean = false,
    val title: String? = null,
    val artist: String? = null,
    val artworkUri: String? = null,
    val durationMs: Long = 0,
    /** The song's video id. */
    val mediaId: String? = null,
    /** The id lists have it by, when that is another one: a music video's that plays as its song. */
    val listedId: String? = null,
    /** Waiting for the stream. */
    val buffering: Boolean = false,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    /** Songs in the queue. */
    val queueSize: Int = 0,
    val shuffle: Boolean = false,
    /** [Player.REPEAT_MODE_OFF], [Player.REPEAT_MODE_ONE] or [Player.REPEAT_MODE_ALL]. */
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    /**
     * Counts up when the place in the song jumps (a seek from here, the notification or a
     * headset): the player does not push its position, so what shows it reads it again on this.
     */
    val jumps: Int = 0,
    /** All this is of the player on this computer, and not of the phone's own. */
    val computer: ShownComputer? = null,
)

/**
 * Seeks in the current song. One not loaded yet (the queue put back when the app starts, until
 * Play) counts as not seekable and a plain seek is dropped: its start is moved instead.
 */
internal fun Player.seekInSong(positionMs: Long) {
    if (isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
        seekTo(positionMs)
    } else if (mediaItemCount > 0) {
        seekTo(currentMediaItemIndex, positionMs.coerceAtLeast(0))
    }
}

/** Whether a position change for [reason] is a jump to show. Skipped silences are many and small. */
internal fun isJump(reason: Int): Boolean = reason != Player.DISCONTINUITY_REASON_SILENCE_SKIP

/** An item taken out of the queue, to put back on Undo. */
data class Removed(val index: Int, val item: MediaItem)

/**
 * A song moved from list index [from] to [to], to put back on Undo: [item] as it was, and
 * [after], the list index (before the move) of the song it followed in play order.
 */
data class Moved(val from: Int, val to: Int, val after: Int, val item: MediaItem)

/**
 * Small facade over a [MediaController] connected to [PlaybackService].
 * Call [connect] when the UI becomes visible and [release] when it goes away;
 * playback itself lives in the service and keeps going.
 */
class PlayerController(context: Context) {
    private val appContext = context.applicationContext
    private val services = YtmServices.get(appContext)
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var hiding: Job? = null
    private var following: Job? = null
    private val holds = ReleaseHold(::disconnect)

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _queue = MutableStateFlow(QueueView())
    /** The Up next view; it changes only when the queue or the current song does. */
    val queue: StateFlow<QueueView> = _queue.asStateFlow()

    val sleep: StateFlow<Sleep> get() = services.sleepTimer.state
    val autoplay: StateFlow<Boolean> get() = services.queueSettings.autoplay
    val banned: StateFlow<Set<String>> get() = services.queueSettings.banned
    val source: StateFlow<PlaySource?> get() = services.queueSettings.source

    /**
     * Goes up each time something is started to play in the queue's place (a list, a song, a
     * radio), so an old number never matches a newer queue. Read it once [play] or [playAll]
     * returns, for [addRest].
     */
    val started: Int get() = QueueStarts.last

    /** Songs and artists hidden from their menus. */
    val hidden: HiddenStore get() = services.hidden

    /**
     * True while playback is held up because there is no network (stopped on a network error,
     * or stuck loading offline) and it starts again by itself once the network is back.
     */
    val waitingForNetwork: StateFlow<Boolean> get() = services.waitingForNetwork

    /** Listen together. A guest's controls here become requests to the host. */
    val jam: JamSession get() = services.jam

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Aeri on the computers this phone is paired with. While one is picked, everything here is about its player. */
    val link: LinkSession get() = services.link
    private val away = RemotePlayer(services, scope)

    /**
     * Plays on the computer [id]: what plays here, or on a speaker, moves there. With nothing
     * playing here, what the computer has is shown and controlled as it is. Not in a jam, where
     * every phone follows the room: false then.
     */
    fun playOnComputer(id: String): Boolean {
        if (services.jam.active) return false
        val casting = services.casting
        // One still being connected to would only take the music away again.
        if (casting.state.value is CastState.Connecting) casting.stop()
        val c = link.now.value.of(id) ?: return true
        // One that shows this phone's song gets it, paused too: it has none of its own to show.
        if (ownPlaying || (c.on && (c.watches || c.remote.playing?.state?.track == null) && ownTrack != null)) {
            link.playThere(id)
        } else {
            // Paused, it comes back from a speaker without a sound.
            casting.stop()
            link.pick(id)
        }
        return true
    }

    /** Leaves the picked computer for this phone. What it plays comes along. */
    fun bringBack() {
        link.bringBack(services.playbackPrefs.hideExplicit.value)
    }

    /** Leaves the picked computer as it is, playing or not: this phone's own player is shown again. */
    fun leaveComputer() = link.pick(null)

    /** Plays on the speaker or TV [device]: what plays here, or on the picked computer, which stops once the speaker has it. */
    fun castTo(device: CastDevice) {
        val casting = services.casting
        val moves = link.bringBack(services.playbackPrefs.hideExplicit.value) { play ->
            casting.castTo(device, play)
            casting.state.first { it !is CastState.Connecting } is CastState.On
        }
        if (!moves) casting.castTo(device)
    }

    /** Likes the song playing on the picked computer, there, or takes the like back. */
    fun toggleLikeThere() = away.toggleLike()

    /** Moves the music from this phone to the computer [id]. False in a jam. */
    fun playThere(id: String): Boolean {
        if (services.jam.active) return false
        link.playThere(id)
        return true
    }

    /** Moves the music from the computer [id] to this phone. False in a jam. */
    fun playHere(id: String): Boolean {
        if (services.jam.active) return false
        link.playHere(id, services.playbackPrefs.hideExplicit.value)
        return true
    }

    /** Play is on in the phone's own player (or on the speaker it casts to), whichever is shown. */
    val ownPlaying: Boolean
        @OptIn(UnstableApi::class)
        get() = controller?.let { !Util.shouldShowPlayButton(it) } ?: false

    /** What the phone's own player has, whichever is shown. */
    val ownTrack: Track? get() = controller?.takeIf { it.mediaItemCount > 0 }?.currentMediaItem?.toTrack()

    /** Shows the picked computer, and the phone's player once none is. */
    private suspend fun followComputer() {
        var was = false
        link.now.collect {
            if (away.on) {
                was = true
                _state.value = away.state()
                _queue.value = away.queue()
            } else if (was) {
                was = false
                val c = controller
                if (c != null) {
                    publish(c)
                    publishQueue(c)
                } else {
                    _state.value = PlayerState()
                    _queue.value = QueueView()
                }
            }
        }
    }

    private val _pickedUp = MutableSharedFlow<Track>(extraBufferCapacity = 4)

    /** A song taken in from another device's queue (its title goes in a toast). */
    val pickedUp: SharedFlow<Track> = _pickedUp.asSharedFlow()

    /** In a room someone else hosts. */
    private val guest: Boolean get() = services.jam.guest

    /** Starts a jam as its host (the sleep timer is off in a jam: everyone hears the same song). */
    fun startJam(name: String) {
        services.sleepTimer.off()
        link.pick(null)
        services.jam.start(name)
    }

    /** Joins the jam [code]; false when it is not a code. */
    fun joinJam(code: String, name: String): Boolean {
        val ok = services.jam.join(code, name)
        if (ok) {
            services.sleepTimer.off()
            link.pick(null)
        }
        return ok
    }

    /** Nothing plays or loads here and no jam is going: what the queue from another device waits for. */
    private fun idle(): Boolean {
        val c = controller ?: return false
        return !c.playWhenReady && !services.jam.active
    }

    /**
     * Asks for the queue YouTube Music keeps across devices when the app starts and whenever it
     * comes back into view ([refocused]) more than a minute after the last ask, with nothing
     * playing, and takes it in paused at its start when it was played elsewhere after anything
     * played here (the desktop app's `sync_server_queue`). Signed in, Premium, and the setting
     * (Pick up the queue from other devices) on; a failure is ignored.
     */
    fun pickUpQueue(refocused: Boolean) {
        scope.launch {
            val prefs = services.playbackPrefs
            services.accountLoaded.await()
            prefs.loaded.await()
            val signedIn = services.api.account != null
            if (!prefs.pickUpQueue.value || !signedIn) {
                if (BuildConfig.DEBUG && prefs.pickUpQueue.value) android.util.Log.d(TAG, "queue from other devices not asked for: signed out")
                return@launch
            }
            withTimeoutOrNull(CONNECT_WAIT_MS) { state.first { it.connected } } ?: return@launch
            val now = android.os.SystemClock.elapsedRealtime() / 1000.0
            val due = QueueAdopt.due(services.queueCheckedAt, refocused, now)
            if (!QueueAdopt.wantsCheck(prefs.pickUpQueue.value, signedIn, idle(), due)) return@launch
            services.queueCheckedAt = now
            val q = try {
                withContext(Dispatchers.IO) { services.api.serverQueue() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "no queue from other devices: ${e.javaClass.simpleName}")
                return@launch
            } ?: return@launch
            // What is up now decides, as the answer may have come late.
            val c = controller ?: return@launch
            val currentId = if (c.mediaItemCount > 0) c.currentMediaItem?.mediaId else null
            val hide = services.playbackPrefs.hideExplicit.value
            if (!QueueAdopt.adopts(q, prefs.pickUpQueue.value, idle(), hide, prefs.listenedAt, currentId)) return@launch
            val (list, start) = QueuePlan.withoutExplicit(q.tracks, q.index, hide)
            val track = list.getOrNull(start) ?: return@launch
            android.util.Log.i(TAG, "picking up ${track.id} from another device (${q.tracks.size} in its queue)")
            services.queueSettings.source.value = null
            services.hidden.playing(list, null)
            QueueStarts.next()
            // Paused at its start, not prepared: nothing loads until Play, as a queue put back at launch.
            c.setMediaItems(list.map { it.toMediaItem() }, start, 0)
            if (c.shuffleModeEnabled) {
                c.shuffleModeEnabled = false
                c.shuffleModeEnabled = true
            }
            prefs.noteListened(q.watchedAt)
            _pickedUp.tryEmit(track)
        }
    }

    /**
     * Settings › Playback › Resume playback on open: the song left off at plays on once the app
     * opens (not from a link, not in a jam, not when something plays already or a computer has
     * the music). Call once per start.
     */
    fun resumeOnOpen() {
        scope.launch {
            services.playbackPrefs.loaded.await()
            if (!services.playbackPrefs.resumeOnOpen.value) return@launch
            withTimeoutOrNull(CONNECT_WAIT_MS) { state.first { it.connected } } ?: return@launch
            // The service puts the saved queue back a moment after it starts.
            withTimeoutOrNull(RESTORE_WAIT_MS) { state.first { it.queueSize > 0 } } ?: return@launch
            val c = controller ?: return@launch
            if (away.on || services.jam.active || c.playWhenReady) return@launch
            android.util.Log.i(TAG, "resuming last session's song on open")
            togglePlayPause()
        }
    }

    /** "Play [words]", said to the phone's assistant, with what it made of them in [extras]: the service finds it. */
    fun playFromSearch(words: String, extras: Bundle?) {
        val request = Bundle().apply {
            putString(SessionActions.WORDS, words)
            for (key in VoiceRequest.EXTRAS) extras?.getString(key)?.let { putString(key, it) }
        }
        scope.launch {
            withTimeoutOrNull(CONNECT_WAIT_MS) { state.first { it.connected } } ?: return@launch
            controller?.sendCustomCommand(SessionCommand(SessionActions.PLAY_SPOKEN, Bundle.EMPTY), request)
        }
    }

    /** Asks the host for the song at list [index] (a guest's queue is the host's window). */
    private fun guestJump(index: Int) = services.jam.guestJump(index)

    private var jumps = 0

    private val listener = object : Player.Listener {
        // Comes before the onEvents that publishes it.
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (isJump(reason)) jumps++
        }

        override fun onEvents(player: Player, events: Player.Events) {
            publish(player)
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                )
            ) {
                publishQueue(player)
            }
        }
    }

    fun connect() {
        holds.keep()
        if (future != null) return
        if (following?.isActive != true) following = scope.launch { followComputer() }
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val pending = MediaController.Builder(appContext, token).buildAsync()
        future = pending
        pending.addListener({
            if (future !== pending) return@addListener
            val connected = runCatching { pending.get() }.getOrNull()
            if (connected == null) {
                // The connection failed: forget it, so the next connect() tries again.
                future = null
                return@addListener
            }
            controller = connected
            connected.addListener(listener)
            publish(connected)
            publishQueue(connected)
            // Up next shows what was just hidden, or shown again.
            hiding = scope.launch { services.hidden.state.drop(1).collect { publishQueue(connected) } }
        }, ContextCompat.getMainExecutor(appContext))
    }

    /** Lets go of the controller, once nothing is [holding] it. */
    fun release() = holds.release()

    /**
     * Runs [block] with the controller kept: a [release] asked for meanwhile (the screen locked,
     * the app left) waits for its end, or for [ReleaseHold.LIMIT_MS]. For what was pressed and
     * still has songs to load.
     */
    suspend fun <T> holding(block: suspend () -> T): T = holds.holding(block)

    private fun disconnect() {
        controller?.removeListener(listener)
        controller = null
        hiding?.cancel()
        following?.cancel()
        future?.let { MediaController.releaseFuture(it) }
        future = null
        _state.value = _state.value.copy(connected = false)
    }

    /**
     * Replaces the queue with [item] and starts playing it, from [startMs] in it. The start is
     * part of putting the song in: a seek sent after it is dropped while the song is not
     * loaded far enough to be seekable (always so when the app has only just started).
     */
    fun play(item: MediaItem, startMs: Long = 0) {
        if (away.on) return away.play(item.toTrack(), startMs)
        if (guest) return services.jam.guestPlay(item.toTrack())
        val number = QueueStarts.next()
        val c = controller ?: return
        services.jam.queueReplaced()
        c.setMediaItem(item.withStart(number), startMs.coerceAtLeast(0))
        c.prepare()
        c.play()
    }

    /**
     * Plays [track] now, and its radio after it. Hosting a jam, it plays now and what people
     * queued stays after it, with no radio in the queue's place (Start radio still does that).
     * It starts [startMs] in (a link's start time); a jam guest only asks the host for the song.
     */
    fun play(track: Track, startMs: Long = 0) {
        if (away.on) return away.play(track, startMs)
        if (guest) return services.jam.guestPlay(track, card = true)
        val c = controller
        if (services.jam.host && c != null && c.mediaItemCount > 0) {
            if (c.currentMediaItem?.mediaId == track.id || track.uploaded) return
            val at = c.currentMediaItemIndex + 1
            services.hidden.picked = track.id
            c.addMediaItem(at, services.jam.hostEntry(track.toMediaItem(origin = Origin.User), false))
            c.seekTo(at, startMs.coerceAtLeast(0))
            c.prepare()
            c.play()
            return
        }
        startRadio(track, startMs)
    }

    /** Plays [track] now (from [startMs] in it) with its radio after it, in the queue's place (Start radio). */
    fun startRadio(track: Track, startMs: Long = 0) {
        if (away.on) return away.play(track, startMs)
        if (guest) return services.jam.request(io.github.grapedjuice.ytmrs.jam.Cmd.Add(track))
        // An episode has no radio after it: it plays from its show.
        services.queueSettings.source.value = track.show?.let { PlaySource(SourceKind.Playlist, it.name, it.id) } ?: PlaySource(SourceKind.Radio, track.title)
        services.hidden.playing(emptyList(), null)
        services.hidden.picked = track.id
        play(track.toMediaItem(radio = true), startMs)
    }

    /**
     * A list's own Play or Shuffle button: plays [tracks] from the first (that is not hidden); a
     * guest adds one song at a time instead.
     */
    fun playAll(tracks: List<Track>, source: PlaySource?) {
        if (refuseList()) return
        if (away.on) return away.play(tracks, tracks.indexOfFirst { !services.hidden.state.value.hides(it) }.coerceAtLeast(0), source, 0)
        services.hidden.playing(tracks, source)
        play(tracks, tracks.indexOfFirst { !services.hidden.skips(it, Origin.Context) }.coerceAtLeast(0), source)
    }

    /** A whole list played (or shuffled) by a guest: one song at a time. True then, and nothing should play. */
    fun refuseList(): Boolean {
        if (!guest) return false
        services.jam.addOne()
        return true
    }

    /**
     * Replaces the queue with [tracks] and plays from [index]. With Hide explicit on, explicit
     * songs are left out here, for every list the app plays from; the song at [index] (or the
     * first one after it that stays) starts, [startMs] in when it is the song asked for.
     */
    fun play(tracks: List<Track>, index: Int = 0, source: PlaySource? = null, startMs: Long = 0) {
        if (away.on) return away.play(tracks, index, source, startMs)
        if (guest) {
            tracks.getOrNull(index)?.let { services.jam.guestPlay(it) }
            return
        }
        // Counted before anything can end this early: a list that puts nothing in must not leave the last one's number to add to.
        val number = QueueStarts.next()
        val c = controller ?: return
        val (list, start) = QueuePlan.withoutExplicit(tracks, index, services.playbackPrefs.hideExplicit.value)
        if (list.isEmpty()) return
        // Hosting a jam, the songs people queued that have not played yet stay next, after the
        // song that starts; a radio replaces them.
        val queued = if (source?.kind == SourceKind.Radio) emptyList() else services.jam.toCome(c)
        services.jam.queueReplaced()
        services.queueSettings.source.value = source
        services.hidden.playing(tracks, source)
        services.hidden.picked = list[start].id
        // Another song starting in the chosen one's place (that one is hidden) starts at its beginning.
        val from = if (list[start].id == tracks.getOrNull(index)?.id) startMs.coerceAtLeast(0) else 0
        c.setMediaItems(list.map { it.toMediaItem().withStart(number) }, start, from)
        if (c.shuffleModeEnabled) {
            // A new list gets a fresh shuffle that starts with the song chosen, so every other
            // song still plays after it (a plain shuffle could put some before it).
            c.shuffleModeEnabled = false
            c.shuffleModeEnabled = true
        }
        if (queued.isNotEmpty()) c.addMediaItems(start + 1, queued)
        c.prepare()
        c.play()
    }

    /**
     * Adds the [rest] of a list that started playing before all of it had loaded, if the queue
     * is still the one [started] numbers; false when nothing was added. The song playing goes on.
     * In list order the rest follows the list's own songs; with shuffle on the service mixes it
     * in with what is still to come ([QueueRules]). Not for a jam guest, nor on a computer.
     */
    fun addRest(started: Int, rest: List<Track>): Boolean {
        if (away.on || guest) return false
        val c = controller ?: return false
        val queued = List(c.mediaItemCount) { c.getMediaItemAt(it) }
        if (!QueuePlan.takesRest(started, this.started, queued.map { it.startedBy })) return false
        val more = QueuePlan.withoutExplicit(rest, 0, services.playbackPrefs.hideExplicit.value).first
        if (more.isEmpty()) return false
        // Whether it is a hidden artist's own list takes all of it to tell.
        val own = queued.filter { it.origin == Origin.Context && !it.mixed }.map { it.toTrack() }
        services.hidden.playing(own + rest, services.queueSettings.source.value)
        val batch = QueueStarts.nextRest()
        val at = QueuePlan.restAt(queued.map { it.origin }, c.currentMediaItemIndex)
        c.addMediaItems(at, more.map { it.toMediaItem().withStart(started, batch) })
        return true
    }

    fun next() {
        if (away.on) return away.next()
        if (guest) return services.jam.request(io.github.grapedjuice.ytmrs.jam.Cmd.Skip)
        val c = controller ?: return
        if (services.hidden.state.value.isEmpty) return c.seekToNextMediaItem()
        // With only hidden songs to come it stays on this one.
        when (val to = services.shown(c, c.currentMediaItemIndex, forward = true)) {
            C.INDEX_UNSET -> {}
            c.nextMediaItemIndex -> c.seekToNextMediaItem()
            else -> c.seekTo(to, 0)
        }
    }

    /** The song before, whatever the position (a swipe always goes back a song). */
    fun previousSong() {
        if (away.on) return away.previousSong()
        if (guest) return services.jam.request(io.github.grapedjuice.ytmrs.jam.Cmd.Prev)
        val c = controller ?: return
        if (services.hidden.state.value.isEmpty) return c.seekToPreviousMediaItem()
        val to = services.shown(c, c.currentMediaItemIndex, forward = false)
        if (to != C.INDEX_UNSET) c.seekTo(to, 0)
    }

    /**
     * Skips [n] songs (back when negative), as several quick taps on Next or Previous do.
     * Going back restarts the song first when it is more than 3 s in.
     */
    fun jumpBy(n: Int) {
        if (away.on) return away.jumpBy(n)
        if (guest) {
            if (n != 0) services.jam.request(if (n > 0) io.github.grapedjuice.ytmrs.jam.Cmd.Skip else io.github.grapedjuice.ytmrs.jam.Cmd.Prev)
            return
        }
        services.jumpBy(controller ?: return, n)
    }

    /** Plays the queue item at list [index]. */
    fun skipTo(index: Int) {
        if (away.on) return away.skipTo(index)
        if (guest) return guestJump(index)
        services.skipTo(controller ?: return, index)
    }

    fun seekTo(positionMs: Long) {
        if (away.on) return away.seekTo(positionMs)
        if (guest) return services.jam.request(io.github.grapedjuice.ytmrs.jam.Cmd.Seek(positionMs.coerceAtLeast(0)))
        controller?.seekInSong(positionMs)
    }

    @OptIn(UnstableApi::class)
    fun togglePlayPause() {
        if (away.on) return away.togglePlayPause()
        if (guest) return services.jam.guestToggle()
        val c = controller ?: return
        if (!Util.shouldShowPlayButton(c)) c.pause() else c.playOn()
    }

    fun toggleShuffle() {
        if (away.on) return away.toggleShuffle()
        if (guest) return services.jam.hostOnlyShuffle()
        val c = controller ?: return
        services.jam.hostOwnOrder()
        c.shuffleModeEnabled = !c.shuffleModeEnabled
    }

    /** Off, then all, then one, then off. */
    fun cycleRepeat() {
        if (away.on) return away.cycleRepeat()
        if (guest) return services.jam.hostOnlyQueue()
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** Puts [track] right after the current song, in "Added by you"; or plays it when nothing is queued. */
    fun playNext(track: Track): Removed? = if (guest) {
        services.jam.request(io.github.grapedjuice.ytmrs.jam.Cmd.Next(track))
        null
    } else insertAdded(track, true) { QueuePlan.playNextAt(it) }

    /** Puts [track] after the other songs the person added. */
    fun addToQueue(track: Track): Removed? = if (guest) {
        services.jam.request(io.github.grapedjuice.ytmrs.jam.Cmd.Add(track))
        null
    } else insertAdded(track, false) { QueuePlan.addToQueueAt(it) }

    private fun insertAdded(track: Track, next: Boolean, at: (QueueList) -> Int): Removed? {
        if (guest) return null
        if (away.on) {
            away.add(listOf(track), null, next)
            return null
        }
        val c = controller ?: return null
        // An upload is the account's own: a jam would send it to people who cannot play it.
        if (track.uploaded && services.jam.host) {
            services.jam.uploadNotShared()
            return null
        }
        val item = services.jam.hostEntry(track.toMediaItem(origin = Origin.User), next)
        if (c.mediaItemCount == 0) {
            play(track)
            return null
        }
        val index = at(PlayerQueue(c))
        c.addMediaItem(index, item)
        return Removed(index, item)
    }

    /**
     * Puts [tracks] (an album's, a playlist's) right after the current song, in their order,
     * in "Added by you"; or plays them as [source] when nothing is queued. Explicit songs stay
     * out with Hide explicit on. The inserted items come back for Undo.
     */
    fun playNext(tracks: List<Track>, source: PlaySource?): List<Removed> = insertAddedAll(tracks, source, true) { QueuePlan.playNextAt(it) }

    /** Puts [tracks] after the other songs the person added (or plays them, as [playNext]). */
    fun addToQueue(tracks: List<Track>, source: PlaySource?): List<Removed> = insertAddedAll(tracks, source, false) { QueuePlan.addToQueueAt(it) }

    private fun insertAddedAll(tracks: List<Track>, source: PlaySource?, next: Boolean, at: (QueueList) -> Int): List<Removed> {
        if (guest) {
            services.jam.addOne()
            return emptyList()
        }
        var list = QueuePlan.withoutExplicit(tracks, 0, services.playbackPrefs.hideExplicit.value).first
        if (away.on) {
            away.add(list, source, next)
            return emptyList()
        }
        val c = controller ?: return emptyList()
        // A jam's songs are ones everyone can play: not the account's private uploads.
        if (services.jam.host) list = list.filter { !it.uploaded }
        if (list.isEmpty()) return emptyList()
        if (c.mediaItemCount == 0) {
            play(list, 0, source)
            return emptyList()
        }
        val index = at(PlayerQueue(c))
        val items = list.mapIndexed { i, t -> services.jam.hostEntry(t.toMediaItem(origin = Origin.User), next && i == 0) }
        c.addMediaItems(index, items)
        return items.mapIndexed { i, item -> Removed(index + i, item) }
    }

    /** Takes just-inserted items back out (the last first, so the others keep their places). */
    fun undoInsertAll(inserted: List<Removed>) {
        if (guest) return
        inserted.sortedByDescending { it.index }.forEach(::undoInsert)
    }

    /** Moves an added song from position [from] to [to] within "Added by you". */
    fun moveAdded(from: Int, to: Int) {
        if (away.on) return away.moveUpcoming(from, to)
        if (guest) return services.jam.hostOnlyQueue()
        val c = controller ?: return
        val (a, b) = QueuePlan.move(PlayerQueue(c), from, to) ?: return
        services.jam.hostOwnOrder()
        c.moveMediaItem(a, b)
    }

    /**
     * Moves the queued song at list [index] to play right after the current one, into
     * "Added by you", as Play next does (with shuffle on too). Null for the current song;
     * [undoMoveToNext] puts it back where it was, as it was.
     */
    fun moveToNext(index: Int): Moved? {
        if (away.on) return away.moveToNext(index)
        if (guest) {
            services.jam.hostOnlyQueue()
            return null
        }
        val c = controller ?: return null
        services.jam.hostOwnOrder()
        val q = PlayerQueue(c)
        val to = QueuePlan.moveToNextAt(q, index) ?: return null
        val after = q.previousIndex(index)
        val item = c.getMediaItemAt(index)
        if (item.origin != Origin.User) c.replaceMediaItem(index, item.withOrigin(Origin.User))
        if (to != index) c.moveMediaItem(index, to)
        return Moved(index, to, after, item)
    }

    /** Where the queued song [mediaId], seen at list [index] when its menu opened, is now ([QueuePlan.queuedRow]). */
    fun queuedRow(index: Int, mediaId: String): Int? {
        if (away.on) return away.queuedRow(index, mediaId)
        val c = controller ?: return null
        return QueuePlan.queuedRow(List(c.mediaItemCount) { c.getMediaItemAt(it).mediaId }, c.currentMediaItemIndex, index, mediaId)
    }

    /**
     * Undoes [moveToNext], if the song is still where it was moved to: it goes back after the
     * song it followed (its old place in the list, or in the shuffle), as it was.
     */
    fun undoMoveToNext(moved: Moved) {
        if (away.on) return away.undoMoveToNext(moved)
        if (guest) return
        val c = controller ?: return
        val i = moved.to
        if (i !in 0 until c.mediaItemCount || i == c.currentMediaItemIndex || c.getMediaItemAt(i).mediaId != moved.item.mediaId) return
        val back = QueuePlan.moveBackAt(moved.from, moved.to, moved.after).coerceIn(0, c.mediaItemCount - 1)
        if (back != i) c.moveMediaItem(i, back)
        if (c.getMediaItemAt(back).origin != moved.item.origin) c.replaceMediaItem(back, moved.item)
    }

    /** Takes the item at list [index] out of the queue; [restore] puts it back. */
    fun remove(index: Int): Removed? {
        if (away.on) return away.remove(index)
        if (guest) {
            services.jam.hostOnlyQueue()
            return null
        }
        val c = controller ?: return null
        if (index !in 0 until c.mediaItemCount || index == c.currentMediaItemIndex) return null
        val item = c.getMediaItemAt(index)
        c.removeMediaItem(index)
        return Removed(index, item)
    }

    fun restore(removed: Removed) {
        if (away.on) return away.restore(removed)
        if (guest) return
        val c = controller ?: return
        c.addMediaItem(removed.index.coerceIn(0, c.mediaItemCount), removed.item)
    }

    /** Takes a just-inserted item back out, if it is still where it was put. */
    fun undoInsert(inserted: Removed) {
        if (guest || away.on) return
        val c = controller ?: return
        val i = inserted.index
        if (i in 0 until c.mediaItemCount && c.getMediaItemAt(i).mediaId == inserted.item.mediaId && i != c.currentMediaItemIndex) {
            c.removeMediaItem(i)
        }
    }

    /** Empties "Added by you"; the returned items put it back, in order. */
    fun clearAdded(): List<Removed> {
        if (away.on) return emptyList()
        if (guest) {
            services.jam.hostOnlyQueue()
            return emptyList()
        }
        val c = controller ?: return emptyList()
        val user = QueuePlan.user(PlayerQueue(c)).sorted()
        if (user.isEmpty()) return emptyList()
        val out = user.map { Removed(it, c.getMediaItemAt(it)) }
        // Added songs sit next to each other in the list.
        c.removeMediaItems(user.first(), user.last() + 1)
        return out
    }

    fun restoreAll(items: List<Removed>) = items.sortedBy { it.index }.forEach(::restore)

    fun setAutoplay(on: Boolean) = services.queueSettings.setAutoplay(on)

    /** Stops recommending [keys]' artist: banned from autoplay, and its autoplay songs leave the queue. */
    fun ban(keys: List<String>) {
        services.queueSettings.ban(keys)
        if (guest) return
        val c = controller ?: return
        val banned = services.queueSettings.banned.value
        for (i in c.mediaItemCount - 1 downTo 0) {
            val item = c.getMediaItemAt(i)
            if (i != c.currentMediaItemIndex && item.origin == Origin.Auto && item.isBannedBy(banned)) c.removeMediaItem(i)
        }
    }

    fun unban(keys: List<String>) = services.queueSettings.unban(keys)

    // Not in a jam: pausing would pause everyone in it.
    fun sleepAfter(minutes: Int) {
        if (!services.jam.active) services.sleepTimer.set(minutes)
    }

    fun sleepAtEndOfSong() {
        if (!services.jam.active) services.sleepTimer.endOfSong()
    }

    fun sleepOff() = services.sleepTimer.off()

    /** Current position; read it on a timer and on [PlayerState.jumps], the player does not push it. */
    fun positionMs(): Long = if (away.on) away.positionMs() else controller?.currentPosition ?: 0

    /** How far into the song it has loaded; read it on a timer too. 0 for a computer's, which doesn't say. */
    fun bufferedMs(): Long = if (away.on) 0 else controller?.bufferedPosition ?: 0

    @OptIn(UnstableApi::class)
    private fun publish(player: Player) {
        if (away.on) return
        val meta: MediaMetadata = player.mediaMetadata
        _state.value = PlayerState(
            connected = true,
            isPlaying = player.isPlaying,
            playWhenReady = !Util.shouldShowPlayButton(player),
            title = meta.title?.toString(),
            artist = meta.artist?.toString(),
            artworkUri = meta.artworkUri?.toString(),
            // A queue put back after a restart is not loaded until Play: the song's own length
            // shows until the player knows it.
            durationMs = player.duration.takeIf { it > 0 } ?: meta.durationMs?.takeIf { it > 0 } ?: 0,
            mediaId = player.currentMediaItem?.mediaId,
            listedId = player.currentMediaItem?.let { item -> item.listedId.takeIf { it != item.mediaId } },
            buffering = player.playbackState == Player.STATE_BUFFERING,
            hasNext = player.hasNextMediaItem(),
            hasPrevious = player.hasPreviousMediaItem(),
            queueSize = player.mediaItemCount,
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            jumps = jumps,
        )
    }

    private fun publishQueue(player: Player) {
        if (away.on) return
        val room = services.jam.state.value.code
        _queue.value = queueView(player, room) { !guest && services.hidden.skips(it, room) }
    }

    private companion object {
        const val TAG = "aeri"
        const val CONNECT_WAIT_MS = 10_000L
        const val RESTORE_WAIT_MS = 4_000L
    }
}
