package io.github.grapedjuice.ytmrs.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.jam.Cmd
import io.github.grapedjuice.ytmrs.jam.GuestPlays
import io.github.grapedjuice.ytmrs.jam.GuestStep
import io.github.grapedjuice.ytmrs.jam.GuestSync
import io.github.grapedjuice.ytmrs.jam.HostRow
import io.github.grapedjuice.ytmrs.jam.HostSend
import io.github.grapedjuice.ytmrs.jam.HostSender
import io.github.grapedjuice.ytmrs.jam.JamCodes
import io.github.grapedjuice.ytmrs.jam.JamConnection
import io.github.grapedjuice.ytmrs.jam.JamEvent
import io.github.grapedjuice.ytmrs.jam.JamOrder
import io.github.grapedjuice.ytmrs.jam.JamReason
import io.github.grapedjuice.ytmrs.jam.JamRules
import io.github.grapedjuice.ytmrs.jam.JamWire
import io.github.grapedjuice.ytmrs.jam.LocalPlayback
import io.github.grapedjuice.ytmrs.jam.Member
import io.github.grapedjuice.ytmrs.jam.QueueEntry
import io.github.grapedjuice.ytmrs.jam.RoomState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/** What the Jam sheet shows. */
data class JamState(
    val active: Boolean = false,
    /** The room's code (shown while connecting too). */
    val code: String? = null,
    /** In the room (the relay let us in). */
    val welcomed: Boolean = false,
    val reconnecting: Boolean = false,
    val host: Boolean = false,
    val you: String = "",
    val hostId: String = "",
    /** Guests may control playback. */
    val control: Boolean = false,
    /** Guests may add songs. */
    val queue: Boolean = true,
    /** The host's choice: songs guests play start right away. See [playsNow]. */
    val playNow: Boolean = false,
    /** Songs one guest may have waiting (the host picks it); null for no limit. */
    val guestWaiting: Int? = JamRules.GUEST_WAITING,
    val members: List<Member> = emptyList(),
    val order: JamOrder = JamOrder.Added,
    /** Why joining failed, shown under the code field; [codeLength] for a code that is not one. */
    val error: JamReason? = null,
    val codeLength: Boolean = false,
) {
    /** In a room someone else hosts: playback follows the host. */
    val guest: Boolean get() = active && !host

    /** Songs guests play start right away: the host allows it, and guests may add songs. */
    val playsNow: Boolean get() = queue && playNow
}

/** Something to say in a toast; the app has the words. */
sealed interface JamNote {
    data class Reason(val reason: JamReason) : JamNote
    data object Started : JamNote
    data object Joined : JamNote
    data object BecameHost : JamNote
    data object Added : JamNote
    data object Next : JamNote
    data object PlayingNow : JamNote
    data object AddOne : JamNote
    data object HostOnlyQueue : JamNote
    data object HostOnlyShuffle : JamNote
    data object UploadNotShared : JamNote

    /** The music plays on a speaker or TV: a room can be started or joined once it is back on the phone. */
    data object Casting : JamNote
    data class QueueLimit(val count: Int) : JamNote
    data class ExplicitSkipped(val name: String) : JamNote
    data class GuestAdded(val name: String, val title: String) : JamNote
    data class GuestQueuedNext(val name: String, val title: String) : JamNote
    data class GuestPlayed(val name: String, val title: String) : JamNote
}

/**
 * Listen together: the room this phone is in, if any. The host sends its queue and playback
 * to the room; a guest follows the host's, and its controls become requests to the host.
 * Lives in [YtmServices] (outliving the screen); the playback service attaches its player.
 * Everything here runs on the main thread.
 */
class JamSession(
    private val http: OkHttpClient,
    private val hideExplicit: () -> Boolean,
    private val onActive: () -> Unit,
    /** A guest starts following the host: what it was playing from (a playlist, say) is no longer what plays. */
    private val onFollow: () -> Unit = {},
    /** The music plays on a speaker or TV, which can't keep time with a room: no jam then. */
    private val casting: () -> Boolean = { false },
    /** The relay's address. */
    private val server: String = JamCodes.SERVER,
) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var conn: JamConnection? = null
    private var created = false

    private val _state = MutableStateFlow(JamState())
    val state: StateFlow<JamState> = _state.asStateFlow()
    private val _notes = MutableSharedFlow<JamNote>(extraBufferCapacity = 16)
    val notes: SharedFlow<JamNote> = _notes.asSharedFlow()

    /** The playback service's player, while it runs. */
    private var player: Player? = null

    // host
    private val sender = HostSender()
    /** The list indexes, in play order, of the window last sent: guests' jump indexes count in it. */
    private var sentOrder: List<Int> = emptyList()
    /** Bumped when a song starts (again), so a replay is sent. */
    private var generation = 0L
    /** The latest Play next, which By listener leaves next. */
    private var next: String? = null

    // guest
    private val sync = GuestSync()
    /** Where the host's current song is in our queue (the state's index). */
    private var roomIndex = 0
    /** Paused here by the system (headphones out, another app's audio): stays paused until the host changes something, or Play is pressed here. */
    private var held = false
    /** The room's queue has come in at least once since joining. */
    private var followed = false
    /** Which of the host's songs this guest joined count as plays. */
    private val plays = GuestPlays()
    /** How long the check waits between passes now ([JamRules.checkEveryMs]). */
    private var checkEvery = 0L

    val active: Boolean get() = _state.value.active
    val guest: Boolean get() = _state.value.guest
    val host: Boolean get() = _state.value.active && _state.value.host
    private val room: String? get() = _state.value.code

    private fun note(n: JamNote) {
        _notes.tryEmit(n)
    }

    private fun now() = SystemClock.elapsedRealtime()

    // ------------------------------------------------------------------ player

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!active) return
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) generation++
            // By listener keeps the turns whenever the queue changes (a song added, a list put in).
            if (host && events.contains(Player.EVENT_TIMELINE_CHANGED)) reorder()
            // The host sends what changed at once, not at the next check.
            if (host) main.post { if (host) hostSend() }
            if (guest && events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) main.post { guestFollow() }
            // Something changed here: the check comes round at the pace that fits it now.
            checkSoon()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!guest || playWhenReady) return
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                held = true
            }
        }
    }

    /** The service's player (the real one, not the guarded one it gives the media session). */
    fun attach(p: Player) {
        player?.removeListener(listener)
        player = p
        p.addListener(listener)
    }

    /** The service ends: the room is left (it goes on for the others; a host's goes to the next member). */
    fun detach(p: Player) {
        if (player !== p) return
        p.removeListener(listener)
        player = null
        if (active) {
            conn?.leave()
            conn = null
            reset()
        }
    }

    // ------------------------------------------------------------------ start, join, leave

    /** Starts a room with a new code as its host. */
    fun start(name: String) {
        if (casting()) return note(JamNote.Casting)
        leave()
        created = true
        connect(JamCodes.new(), true, name)
    }

    /** Joins the room [code] (as typed); false when it is not a code. */
    fun join(code: String, name: String): Boolean {
        val c = JamCodes.normalize(code)
        if (c == null) {
            _state.value = _state.value.copy(error = null, codeLength = true)
            return false
        }
        if (conn?.code == c) return true
        if (casting()) {
            note(JamNote.Casting)
            return false
        }
        leave()
        created = false
        connect(c, false, name)
        return true
    }

    private fun connect(code: String, create: Boolean, name: String) {
        sync.reset()
        held = false
        followed = false
        sender.sentSig = 0
        next = null
        plays.reset()
        _state.value = JamState(active = true, code = code, host = create)
        lateinit var c: JamConnection
        c = JamConnection(http, code, create, name, scope, now = ::now, base = server, log = { Log.i(TAG, it) }) { e -> main.post { if (conn === c) onEvent(e) } }
        conn = c
        checkSoon()
        onActive()
    }

    /** Leaves the room; a host ends it for everyone. Playback carries on here. */
    fun leave() {
        val was = _state.value
        conn?.let { c ->
            if (was.host) c.send(JamWire.END)
            c.leave()
        }
        conn = null
        if (!was.active) {
            if (was.error != null || was.codeLength) _state.value = JamState()
            return
        }
        reset()
        // A guest's queue was the host's: hidden explicit songs leave it.
        dropExplicit()
    }

    private fun reset() {
        main.removeCallbacks(loop)
        checkEvery = 0L
        sync.reset()
        plays.reset()
        sentOrder = emptyList()
        next = null
        _state.value = JamState()
        onActive()
    }

    /** The code field changed: its error goes. */
    fun clearError() {
        if (_state.value.error != null || _state.value.codeLength) _state.value = _state.value.copy(error = null, codeLength = false)
    }

    /** The network came back: a wait before joining again ends now. */
    fun networkBack() {
        conn?.retryNow()
    }

    // ------------------------------------------------------------------ events

    private fun onEvent(e: JamEvent) {
        // Whatever the room said, the check runs now rather than at its next turn.
        checkSoon()
        val s = _state.value
        when (e) {
            is JamEvent.Welcome -> {
                val rejoin = s.welcomed
                _state.value = s.copy(
                    welcomed = true, reconnecting = false, error = null, codeLength = false,
                    you = e.you, hostId = e.host, host = e.you == e.host, control = e.control, queue = e.queue, members = e.members,
                )
                // Our state goes out straight away when hosting.
                sender.sentSig = 0
                if (!rejoin) note(if (created) JamNote.Started else JamNote.Joined)
            }
            is JamEvent.Members -> {
                val promoted = s.you != s.hostId && e.host == s.you
                _state.value = s.copy(hostId = e.host, host = e.host == s.you, members = e.members)
                if (promoted) {
                    sender.sentSig = 0
                    sync.reset()
                    // The queue is ours now: hidden explicit songs leave it.
                    dropExplicit()
                    note(JamNote.BecameHost)
                }
            }
            is JamEvent.Control -> _state.value = s.copy(control = e.on, queue = e.queue)
            is JamEvent.State -> if (!s.host) {
                // Kept if we become host, so the room's rules stay as they were.
                _state.value = s.copy(playNow = e.state.playNow, guestWaiting = e.state.guestWaiting)
                applyState(e.state, e.at)
            }
            is JamEvent.Tick -> if (!s.host) {
                val before = sync.last?.first
                if (before == null || before.vid != e.tick.vid || before.playing != e.tick.playing) held = false
                sync.last = e.tick to e.at
                guestSync()
                drift()?.let { Log.i(TAG, "$it ms from the host") }
            }
            is JamEvent.Req -> hostRequest(e.from, e.name, e.cmd)
            is JamEvent.Notice -> note(JamNote.Reason(e.reason))
            JamEvent.Reconnecting -> _state.value = s.copy(reconnecting = true)
            is JamEvent.Closed -> {
                val first = !s.welcomed
                conn = null
                reset()
                dropExplicit()
                if (first) _state.value = JamState(error = e.reason) else note(JamNote.Reason(e.reason))
            }
        }
    }

    /**
     * The check: a host sends what changed and its position, a guest lines up once its song
     * starts. Four times a second while the song plays or starts; paused (or joining) nothing
     * changes by itself, so it comes round only now and then, and [checkSoon] runs it at once
     * when something happens.
     */
    private val loop = object : Runnable {
        override fun run() {
            if (!active) return
            val s = _state.value
            val joined = s.welcomed && !s.reconnecting
            if (joined) {
                if (s.host) hostSend() else guestFollow()
            }
            val p = player
            // Play stays wanted at the queue's end and after an error, where nothing plays.
            val wanted = p != null && p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
            val every = JamRules.checkEveryMs(joined, wanted, sync.loadStarted != null)
            if (every != checkEvery) {
                checkEvery = every
                Log.i(TAG, "checking every $every ms")
            }
            main.postDelayed(this, every)
        }
    }

    /** Runs the check now (on the main thread, after what is going on), whatever its pace was. */
    private fun checkSoon() {
        if (!active) return
        main.removeCallbacks(loop)
        main.post(loop)
    }

    // ------------------------------------------------------------------ host

    /** The list indexes around the current one in the order they play: up to 20 before, then up to 100 from it. */
    private fun playWindow(p: Player): Pair<List<Int>, Int> {
        if (p.mediaItemCount == 0) return emptyList<Int>() to 0
        val t = p.currentTimeline
        val shuffle = p.shuffleModeEnabled
        val cur = p.currentMediaItemIndex.coerceAtLeast(0)
        val before = ArrayList<Int>()
        var i = cur
        while (before.size < JamRules.BEFORE) {
            i = t.getPreviousWindowIndex(i, Player.REPEAT_MODE_OFF, shuffle)
            if (i == C.INDEX_UNSET) break
            before += i
        }
        before.reverse()
        val out = ArrayList(before)
        out += cur
        i = cur
        while (out.size - before.size < JamRules.AFTER) {
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffle)
            if (i == C.INDEX_UNSET) break
            out += i
        }
        return out to before.size
    }

    private fun hostSend() {
        val p = player ?: return
        val c = conn ?: return
        val (order, rel) = playWindow(p)
        val all = order.map { p.getMediaItemAt(it) }
        // Songs guests cannot play (the host's private uploads) are not sent. A playing one
        // leaves the room showing the next song they can play, paused.
        val win = HostSender.guestWindow(all.map { !it.uploaded && JamWire.isVideoId(it.mediaId) }, rel)
        val items = win.keep.map { all[it] }
        val entries = items.map { it.jamEntry(room) }
        val vid = if (win.playing) p.currentMediaItem?.mediaId.orEmpty() else items.firstOrNull()?.mediaId.orEmpty()
        val playing = win.playing && p.isPlaying
        val tick = io.github.grapedjuice.ytmrs.jam.Tick(vid, if (win.playing) p.currentPosition.coerceAtLeast(0) else 0, playing)
        val s = _state.value
        val sig = HostSender.signature(items.map { it.mediaId }, entries, win.index, vid, playing, generation, s.playsNow, s.guestWaiting)
        // A song still loading has no real position yet: its ticks wait until it plays (the state does not).
        when (val d = sender.decide(sig, tick, now(), p.playbackState == Player.STATE_BUFFERING)) {
            HostSend.State -> {
                val rows = items.mapIndexed { i, it -> HostRow(it.toTrack(), entries[i]) }
                val state = HostSender.roomState(rows, win.index, tick, s.playsNow, s.guestWaiting)
                val text = JamWire.state(state)
                Log.i(TAG, "sending state (${state.queue.size} songs, ${text.length / 1024} KB, at ${state.pos} ms, playing ${state.playing})")
                c.send(text)
                sentOrder = win.keep.map { order[it] }
            }
            is HostSend.Tick -> c.send(JamWire.tick(d.tick))
            HostSend.Nothing -> {}
        }
    }

    /** The rows after the current one, in play order. */
    private fun upcoming(p: Player): List<Int> = QueuePlan.upcoming(PlayerQueue(p))

    private fun upcomingEntries(p: Player): List<QueueEntry?> = upcoming(p).map { p.getMediaItemAt(it).jamEntry(room) }

    private fun hostRequest(from: String, name: String, cmd: Cmd) {
        if (!host) return
        val p = player ?: return
        val s = _state.value
        val track = (cmd as? Cmd.Add)?.track ?: (cmd as? Cmd.Next)?.track
        var now = false
        if (track != null) {
            if (track.id.isEmpty() || track.uploaded) return
            // The host's setting decides what the jam plays.
            if (hideExplicit() && track.explicit) {
                note(JamNote.ExplicitSkipped(name))
                return
            }
            now = HostSender.takes(s.you, s.queue, s.playNow, s.guestWaiting, from, cmd, upcomingEntries(p)) ?: return
        }
        when (cmd) {
            is Cmd.Add -> {
                note(JamNote.GuestAdded(name, cmd.track.title))
                val item = cmd.track.toMediaItem(origin = Origin.User).withJam(QueueEntry.new(from, name), room!!)
                if (p.mediaItemCount == 0) {
                    playOnly(p, item)
                    return
                }
                // After the current song and the other songs people added, ahead of the list. In
                // By listener at the end, for the turns to place it.
                val at = if (s.order == JamOrder.ByListener) {
                    p.mediaItemCount
                } else {
                    // Every song with a jam mark counts, the host's own adds too.
                    val up = upcoming(p)
                    val skip = HostSender.guestAddAfter(up.map { p.getMediaItemAt(it).jamEntry(room) })
                    (if (skip == 0) p.currentMediaItemIndex else up[skip - 1]) + 1
                }
                p.addMediaItem(at, item)
                reorder()
            }
            is Cmd.Next -> {
                note(if (now) JamNote.GuestPlayed(name, cmd.track.title) else JamNote.GuestQueuedNext(name, cmd.track.title))
                val entry = QueueEntry.new(from, name)
                // Playing at once, it is not a Play next, and an earlier one stays next.
                if (!now) next = entry.id
                val item = cmd.track.toMediaItem(origin = Origin.User).withJam(entry, room!!)
                if (p.mediaItemCount == 0) {
                    playOnly(p, item)
                    return
                }
                val at = p.currentMediaItemIndex + 1
                p.addMediaItem(at, item)
                if (now) {
                    // It starts, as any song played does: the one it cut off stays behind it, for Previous.
                    p.seekTo(at, 0)
                    if (p.playbackState == Player.STATE_IDLE) p.prepare()
                    p.play()
                }
                reorder()
            }
            // The relay only passes these on while guests may control playback.
            Cmd.Toggle -> if (p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING)) {
                p.pause()
            } else {
                if (p.playbackState == Player.STATE_IDLE) p.prepare()
                if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
                p.play()
            }
            Cmd.Skip -> if (p.hasNextMediaItem()) p.seekToNextMediaItem()
            Cmd.Prev -> p.seekToPrevious()
            is Cmd.Seek -> p.seekTo(cmd.pos)
            is Cmd.Jump -> {
                val i = HostSender.jumpTarget(0, cmd.index, sentOrder.size) ?: return
                val target = sentOrder[i]
                if (target >= p.mediaItemCount) return
                p.seekTo(target, 0)
                if (p.playbackState == Player.STATE_IDLE) p.prepare()
                p.play()
            }
        }
    }

    private fun playOnly(p: Player, item: MediaItem) {
        p.setMediaItem(item)
        p.prepare()
        p.play()
    }

    /** Host, as the playback service takes in songs added here: they are the host's own turn in the jam. */
    fun stampHostAdd(item: MediaItem): MediaItem {
        val s = _state.value
        if (!host || s.you.isEmpty() || item.origin != Origin.User || item.jamEntry(room) != null) return item
        main.post { reorder() }
        return item.withJam(QueueEntry.new(s.you, null), room!!)
    }

    /**
     * Host: the songs people queued (the host too) that have not played yet, in order, for
     * [requeue]. Read before the queue is replaced by a new list.
     */
    fun toCome(p: Player): List<MediaItem> {
        if (!host) return emptyList()
        val up = upcoming(p).map { p.getMediaItemAt(it) }
        return HostSender.queuedToCome(up.map { it.jamEntry(room) }).map { up[it] }
    }

    /** Host: a new queue replaced all or part of the old one, so what Play next left next is forgotten. */
    fun queueReplaced() {
        if (host) next = null
    }

    /**
     * Host, as the app adds songs: the host's own turn in the jam, as songs added through the
     * playback service are. [next]: it plays next, which By listener leaves first.
     */
    fun hostEntry(item: MediaItem, next: Boolean): MediaItem {
        val s = _state.value
        if (!host || s.you.isEmpty()) return item
        val entry = QueueEntry.new(s.you, null)
        if (next) this.next = entry.id
        return item.withJam(entry, room ?: return item)
    }

    /** Host: an order of the host's own (Shuffle, a song moved), which By listener would undo. */
    fun hostOwnOrder() {
        if (host && _state.value.order != JamOrder.Added) _state.value = _state.value.copy(order = JamOrder.Added)
    }

    /** Host: keep the queue in [order] from now on. By listener turns Shuffle off (keeping the order as it plays). */
    fun setOrder(order: JamOrder) {
        if (!host) return
        _state.value = _state.value.copy(order = order)
        if (order == JamOrder.ByListener) unshuffle()
        reorder()
    }

    /** Host: the songs after the current one shuffled, once; Shuffle off, and new songs go in as added. */
    fun shuffleOnce() {
        val p = player ?: return
        if (!host) return
        unshuffle()
        val from = (p.currentMediaItemIndex + 1).coerceAtMost(p.mediaItemCount)
        val rest = (from until p.mediaItemCount).map { p.getMediaItemAt(it) }
        if (rest.size > 1) {
            p.removeMediaItems(from, p.mediaItemCount)
            p.addMediaItems(from, rest.shuffled())
        }
        next = null
        _state.value = _state.value.copy(order = JamOrder.Added)
    }

    /** Shuffle off, with the songs put in the order they were playing in. */
    private fun unshuffle() {
        val p = player ?: return
        if (!p.shuffleModeEnabled || p.mediaItemCount < 2) {
            p.shuffleModeEnabled = false
            return
        }
        val cur = p.currentMediaItemIndex
        val after = upcoming(p)
        // The songs before the current one keep their place; the current one and what follows it go in play order.
        val keep = (0 until p.mediaItemCount).filter { it != cur && it !in after.toSet() }
        val items = keep.map { p.getMediaItemAt(it) }
        val upcomingItems = after.map { p.getMediaItemAt(it) }
        p.shuffleModeEnabled = false
        // Remove everything but the current song, then put back: those before it, then those after it.
        if (cur + 1 < p.mediaItemCount) p.removeMediaItems(cur + 1, p.mediaItemCount)
        if (cur > 0) p.removeMediaItems(0, cur)
        if (items.isNotEmpty()) p.addMediaItems(0, items)
        if (upcomingItems.isNotEmpty()) p.addMediaItems(upcomingItems)
    }

    /** By listener: the songs after the current one (and after the latest Play next) put in turns. */
    private fun reorder() {
        val p = player ?: return
        val s = _state.value
        if (s.order != JamOrder.ByListener || !host || p.mediaItemCount == 0) return
        var from = p.currentMediaItemIndex + 1
        val after = p.currentMediaItem?.jamEntry(room)?.owner
        if (next != null && from < p.mediaItemCount && p.getMediaItemAt(from).jamEntry(room)?.id == next) from++ else next = null
        if (from >= p.mediaItemCount) return
        val rest = (from until p.mediaItemCount).map { p.getMediaItemAt(it) }
        val order = HostSender.byListener(rest.map { it.jamEntry(room)?.owner }, s.members.map { it.id }, after)
        if (order.withIndex().all { (i, j) -> i == j }) return
        p.removeMediaItems(from, p.mediaItemCount)
        p.addMediaItems(from, order.map { rest[it] })
    }

    /** Host: what guests may do. */
    fun setControl(on: Boolean, queue: Boolean) {
        if (!host) return
        val s = _state.value
        // Without adding, guests have no songs to play right away; turned back on, that starts off.
        _state.value = s.copy(control = on, queue = queue, playNow = s.playNow && queue)
        conn?.send(JamWire.control(on, queue))
        checkSoon()
    }

    /** Host: whether songs guests play start right away. Goes out with the next state. */
    fun setPlayNow(on: Boolean) {
        if (!host) return
        _state.value = _state.value.copy(playNow = on)
        checkSoon()
    }

    /** Host: how many songs each guest may have waiting (null for no limit). Goes out with the next state. */
    fun setGuestWaiting(cap: Int?) {
        if (!host) return
        _state.value = _state.value.copy(guestWaiting = cap)
        checkSoon()
    }

    /** With Hide explicit on, explicit songs leave the queue (not the one playing). */
    private fun dropExplicit() {
        val p = player ?: return
        if (!hideExplicit()) return
        for (i in p.mediaItemCount - 1 downTo 0) {
            if (i != p.currentMediaItemIndex && p.getMediaItemAt(i).toTrack().explicit) p.removeMediaItem(i)
        }
    }

    // ------------------------------------------------------------------ guest

    private fun applyState(state: RoomState, at: Long) {
        val p = player ?: return
        val before = sync.last?.first
        if (before == null || before.vid != state.vid || before.playing != state.playing) held = false
        if (state.queue.isEmpty()) {
            p.stop()
            p.clearMediaItems()
            sync.reset()
            return
        }
        val index = state.index.coerceAtMost(state.queue.size - 1)
        roomIndex = index
        val entries: List<QueueEntry?> = if (state.entries.size == state.queue.size) {
            state.entries
        } else {
            // Older hosts only said who added each song once.
            state.queue.map { t ->
                val by = state.by[t.id]
                val owner = state.owner[t.id]
                if (by != null || owner != null) QueueEntry.new(owner.orEmpty(), by) else null
            }
        }
        val code = room ?: return
        val items = state.queue.mapIndexed { i, t -> t.toMediaItem().withJam(entries[i], code) }
        if (!followed) {
            // Following the host: what was playing from a playlist or album no longer is.
            followed = true
            onFollow()
        }
        setQueue(p, items, index, entries)
        // The host's queue, in the host's order.
        if (p.shuffleModeEnabled) p.shuffleModeEnabled = false
        if (p.repeatMode != Player.REPEAT_MODE_OFF) p.repeatMode = Player.REPEAT_MODE_OFF
        sync.last = state.tick to at
        guestSync()
    }

    /** Puts [items] in the player with as little change as can be: the song playing stays loaded when it is still in them. */
    private fun setQueue(p: Player, items: List<MediaItem>, index: Int, entries: List<QueueEntry?>) {
        val same = p.mediaItemCount == items.size && items.indices.all { i ->
            val have = p.getMediaItemAt(i)
            have.mediaId == items[i].mediaId && have.jamEntry(room) == entries[i]
        }
        if (same) return
        val cur = p.currentMediaItem?.mediaId
        val k = when {
            cur == null || p.mediaItemCount == 0 -> -1
            items[index].mediaId == cur -> index
            else -> items.indices.filter { items[it].mediaId == cur }.minByOrNull { kotlin.math.abs(it - index) } ?: -1
        }
        if (k < 0) {
            // Not prepared here: following the host starts it.
            p.setMediaItems(items, index, 0)
            return
        }
        val c = p.currentMediaItemIndex
        if (c + 1 < p.mediaItemCount) p.removeMediaItems(c + 1, p.mediaItemCount)
        if (c > 0) p.removeMediaItems(0, c)
        if (k > 0) p.addMediaItems(0, items.subList(0, k))
        if (k + 1 < items.size) p.addMediaItems(items.subList(k + 1, items.size))
    }

    private fun local(p: Player) = LocalPlayback(
        vid = p.currentMediaItem?.mediaId,
        idle = p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED,
        buffering = p.playbackState == Player.STATE_BUFFERING,
        playing = p.playWhenReady,
        positionMs = p.currentPosition,
        durationMs = p.duration.takeIf { it != C.TIME_UNSET },
    )

    /** Gets playback to where the host is. */
    private fun guestSync() {
        val p = player ?: return
        val step = sync.step(now(), local(p)) { vid ->
            if (roomIndex < p.mediaItemCount && p.getMediaItemAt(roomIndex).mediaId == vid) {
                roomIndex
            } else {
                (0 until p.mediaItemCount).firstOrNull { p.getMediaItemAt(it).mediaId == vid }
            }
        }
        when (step) {
            GuestStep.None -> {}
            is GuestStep.Open -> {
                if (held) {
                    sync.notOpened()
                    return
                }
                // Joining the host's song counts as a play, wherever in it.
                plays.joins(p.getMediaItemAt(step.index).mediaId)
                p.seekTo(step.index, step.positionMs)
                p.prepare()
                p.play()
            }
            is GuestStep.ShowPaused -> {
                p.pause()
                p.seekTo(step.index, step.positionMs)
            }
            is GuestStep.Follow -> {
                when (step.play) {
                    true -> if (!held) {
                        p.currentMediaItem?.let { plays.joins(it.mediaId) }
                        p.play()
                    }
                    false -> p.pause()
                    null -> {}
                }
                step.seekTo?.let { seekToHost(p, it) }
            }
        }
    }

    private fun seekToHost(p: Player, positionMs: Long) {
        Log.i(TAG, "${p.currentPosition - positionMs} ms from the host, seeking")
        p.seekTo(positionMs)
    }

    /**
     * A song we started for the room just began: learn how long that took, and line up with the
     * host. The same goes for one that buffered as the host's latest position came in; one
     * that just plays is checked against the host's, moved on to now.
     */
    private fun guestFollow() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_BUFFERING) return
        // Held or suppressed (a call, another app's sound), the wait is no seek time: that is forgotten.
        sync.landed(now(), local(p).copy(playing = p.isPlaying))
        if (sync.loadStarted == null) {
            if (sync.waiting) {
                guestSync()
            } else if (p.isPlaying && !_state.value.reconnecting) {
                // While reconnecting the host's last word is old: nothing is sought from it.
                (sync.check(now(), local(p)) as? GuestStep.Follow)?.seekTo?.let { seekToHost(p, it) }
            }
            return
        }
        if (!p.isPlaying) return
        val took = sync.started(now())
        Log.i(TAG, "song started after $took ms, ${sync.offset(now(), local(p))} ms from the host")
        guestSync()
    }

    /**
     * The song [videoId] began to play here: true when that is this guest joining the host's
     * song, which is a play to report wherever in the song it comes in (catching up on the same
     * one is not another).
     */
    fun playBegan(videoId: String): Boolean {
        val joined = plays.began(videoId)
        return joined && guest
    }

    /** How far (ms) this guest is from the host now; null when not following a song. */
    fun drift(): Long? {
        val p = player ?: return null
        if (!guest || p.playbackState != Player.STATE_READY) return null
        return sync.offset(now(), local(p))
    }

    /**
     * A guest asks the host for [cmd]: checked here first against what the host allows, so the
     * answer comes at once. Songs go with a toast.
     */
    fun request(cmd: Cmd) {
        val s = _state.value
        if (!s.guest) return
        // Paused here by the system while the room plays: Play goes on here, and asks nothing.
        if (cmd == Cmd.Toggle && held && sync.last?.first?.playing == true) {
            held = false
            guestSync()
            // Refused (another app keeps the audio): still held, so the next Play tries here again.
            if (player?.playWhenReady == false) held = true
            return
        }
        if (cmd.isControl && !s.control) {
            note(JamNote.Reason(JamReason.HostOnlyPlayback))
            return
        }
        if (!cmd.isControl && !s.queue) {
            note(JamNote.Reason(JamReason.AddingOff))
            return
        }
        val track = (cmd as? Cmd.Add)?.track ?: (cmd as? Cmd.Next)?.track
        if (track != null && hideExplicit() && track.explicit) return
        // An upload is the account's own: the others in the room could not play it.
        if (track != null && track.uploaded) {
            note(JamNote.UploadNotShared)
            return
        }
        val p = player
        val cap = s.guestWaiting
        val now = cmd is Cmd.Next && cmd.now
        // A song played right away does not wait: the cap is for songs waiting their turn.
        if (!cmd.isControl && !now && p != null && cap != null && HostSender.capReached(upcomingEntries(p), s.you, cap)) {
            note(JamNote.QueueLimit(cap))
            return
        }
        when (cmd) {
            is Cmd.Add -> note(JamNote.Added)
            is Cmd.Next -> note(if (cmd.now) JamNote.PlayingNow else JamNote.Next)
            else -> {}
        }
        conn?.send(JamWire.request(cmd))
    }

    /** A guest's Play of [track], from a list or as a [card] on its own: what it asks for is [JamRules.playCmd]. */
    fun guestPlay(track: Track, card: Boolean = false) =
        request(JamRules.playCmd(_state.value.playsNow, player?.currentMediaItem?.mediaId, track, card))

    /** A guest jumping to the song at list [index] (the room's window). */
    fun guestJump(index: Int) = request(Cmd.Jump(index.toLong()))

    /** A guest pressing Play or Pause. */
    fun guestToggle() = request(Cmd.Toggle)

    /** Things a guest cannot do to the jam's queue. */
    fun hostOnlyQueue() = note(JamNote.HostOnlyQueue)

    /** An upload is the account's own: it is not put in a jam. */
    fun uploadNotShared() = note(JamNote.UploadNotShared)

    /** A guest pressing Shuffle: the host's order is not theirs to change. */
    fun hostOnlyShuffle() = note(JamNote.HostOnlyShuffle)

    /** A whole list played or queued by a guest: one song at a time. */
    fun addOne() = note(JamNote.AddOne)

    private companion object {
        const val TAG = "ytmjam"
    }
}
