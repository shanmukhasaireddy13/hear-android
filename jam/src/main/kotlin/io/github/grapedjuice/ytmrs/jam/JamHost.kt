package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.math.abs

/** The numbers both apps keep to, so a room of desktop and phone members behaves as one. */
object JamRules {
    /** Guests further than this from the host jump to where the host is. */
    const val MAX_DRIFT_MS = 350L

    /**
     * Corrective seeks at least this far apart: a seek into a part of the stream not loaded
     * yet takes a moment, and seeking again before it lands would only chase it.
     */
    const val MIN_SEEK_GAP_MS = 3_000L

    /** The host sends its position this often while playing, so drift gets corrected. */
    const val TICK_EVERY_MS = 15_000L

    /** A position this far from where it should be is a seek, sent at once. */
    const val SEEK_JUMP_MS = 1_500L

    /** Songs before and after the current one sent to guests (liked-songs queues are huge). */
    const val BEFORE = 20
    const val AFTER = 100

    /** Songs one guest may have waiting in the queue at once, unless the host picks another number. */
    const val GUEST_WAITING = 5

    /** What the host can pick for it; null for no limit. */
    val GUEST_WAITING_CHOICES: List<Int?> = listOf(5, 10, 20, null)

    /** Where a guest opens a song ahead of the host at first: how long songs take to start. */
    const val LOAD_MS = 800L

    /** How far ahead a guest's seek aims at first, and at most: how long seeks take. */
    const val SEEK_MS = 200L
    const val MAX_SEEK_LEAD_MS = 4_000L

    /** A guest does not seek toward a playing host this close to the song's end. */
    const val END_GUARD_MS = 2_000L

    /** How often a member checks what to send or follow while the room's song plays or is starting. */
    const val CHECK_MS = 250L

    /**
     * How long a member's check waits: [CHECK_MS] while play is wanted here ([playWanted]: the
     * song plays or loads, its queue not at an end) or a song opened for the room has not started yet ([opening]), and
     * while the room is being (re)joined nothing at all needs checking. Paused, nothing changes
     * by itself (whatever does change, here or from the room, asks for a check at once), so
     * the check only comes round as often as a playing host's position does ([TICK_EVERY_MS]).
     */
    fun checkEveryMs(joined: Boolean, playWanted: Boolean, opening: Boolean): Long =
        if (joined && (playWanted || opening)) CHECK_MS else TICK_EVERY_MS

    /**
     * What a guest playing [track] asks the host for: the song playing ([current]) pauses or
     * plays on, another one starts right away if the host lets guests' songs do that
     * ([playsNow]), or else goes in the queue. A song [card] (Home, Explore, search, Related)
     * only ever adds, unless songs play right away; then it plays as a list's row does.
     */
    fun playCmd(playsNow: Boolean, current: String?, track: Track, card: Boolean): Cmd = when {
        card && !playsNow -> Cmd.Add(track)
        current == track.id -> Cmd.Toggle
        playsNow -> Cmd.Next(track, now = true)
        else -> Cmd.Add(track)
    }
}

/**
 * Which of a guest's songs count as plays for the account's history: joining the host's song
 * does, wherever in it the guest comes in; catching up on the same one (a seek to the host, a
 * pause and play) does not count again.
 */
class GuestPlays {
    private var counted: String? = null
    private var joining: String? = null

    /** The guest starts the host's song [vid]: opening it, or playing on from where the host is. */
    fun joins(vid: String) {
        if (counted != vid) joining = vid
    }

    /** [vid] began to play here: true when that is the guest joining the host's song. */
    fun began(vid: String): Boolean {
        val joined = joining == vid
        joining = null
        counted = vid
        return joined
    }

    fun reset() {
        counted = null
        joining = null
    }
}

/** A row of the host's queue, in the order it plays: the song, and who added it (if someone did). */
data class HostRow(val track: Track, val entry: QueueEntry?)

/** The rows of the host's window that guests get: [keep] are indexes into it, [index] the current one in them. */
data class GuestWindow(val keep: List<Int>, val index: Int, val playing: Boolean)

/** How the host keeps the jam's queue in order. */
enum class JamOrder {
    /** People's songs after the current one, in the order they come in, ahead of the list's. */
    Added,

    /** People's songs take turns, and new ones join the turns as they come in. */
    ByListener,
}

/** What the host should send now. */
sealed interface HostSend {
    data object Nothing : HostSend
    data object State : HostSend
    data class Tick(val tick: io.github.grapedjuice.ytmrs.jam.Tick) : HostSend
}

/**
 * The host's side of keeping the room in step: a full state whenever what guests see changed
 * (its [signature]), otherwise a tick after a seek or every [JamRules.TICK_EVERY_MS] while playing.
 */
class HostSender {
    /** The signature of the last state sent; 0 sends the state again (after joining, or becoming host). */
    var sentSig = 0L
    private var sent: Tick? = null
    private var sentAt = 0L

    /**
     * [sig] is the signature of the state as it is now, [tick] where playback is, [now] local monotonic ms.
     * While [buffering] (a song still loading has no real position yet) the state still goes
     * out, but ticks wait until it plays.
     */
    fun decide(sig: Long, tick: Tick, now: Long, buffering: Boolean = false): HostSend {
        if (sig != sentSig) {
            sentSig = sig
            sent = tick
            sentAt = now
            return HostSend.State
        }
        if (buffering) return HostSend.Nothing
        val s = sent ?: return HostSend.Nothing
        val expected = s.positionAt(sentAt, now)
        val jumped = abs(expected - tick.pos) > JamRules.SEEK_JUMP_MS
        if (jumped || (tick.playing && now - sentAt >= JamRules.TICK_EVERY_MS)) {
            sent = tick
            sentAt = now
            return HostSend.Tick(tick)
        }
        return HostSend.Nothing
    }

    companion object {
        /** The rows sent to guests around [index] of a queue of [size]: up to 20 before and the current one with up to 99 after. */
        fun window(index: Int, size: Int): IntRange {
            val from = (index - JamRules.BEFORE).coerceAtLeast(0)
            val to = minOf(index.toLong() + JamRules.AFTER, size.toLong()).toInt().coerceAtLeast(from)
            return from until to
        }

        /**
         * A fingerprint of what guests would be sent: the songs in the window and their entries,
         * where the current one is, the song, whether it plays, and [generation] (bumped when a
         * song starts again), and what guests may do ([playNow], [guestWaiting]). Never 0.
         */
        fun signature(
            ids: List<String>, entries: List<QueueEntry?>, relIndex: Int, vid: String, playing: Boolean, generation: Long,
            playNow: Boolean = false, guestWaiting: Int? = JamRules.GUEST_WAITING,
        ): Long {
            var h = -0x340d631b7bdddcdbL // FNV-1a offset basis
            fun mix(s: String?) {
                if (s == null) {
                    h = (h xor 0xff) * 0x100000001b3L
                    return
                }
                for (c in s) h = (h xor c.code.toLong()) * 0x100000001b3L
                h = (h xor 0x1f) * 0x100000001b3L
            }
            fun mix(n: Long) {
                h = (h xor n) * 0x100000001b3L
            }
            ids.forEachIndexed { i, id ->
                val e = entries.getOrNull(i)
                mix(id)
                mix(e?.id)
                mix(e?.owner)
                mix(e?.by)
            }
            mix(relIndex.toLong())
            mix(vid)
            mix(if (playing) 1L else 2L)
            mix(generation)
            mix(if (playNow) 1L else 2L)
            mix(guestWaiting?.toLong() ?: -1L)
            return h or 1L
        }

        /** The state guests get for the window [rows], the current song at [index] in it. */
        fun roomState(rows: List<HostRow>, index: Int, tick: Tick, playNow: Boolean = false, guestWaiting: Int? = JamRules.GUEST_WAITING): RoomState {
            val by = LinkedHashMap<String, String>()
            val owner = LinkedHashMap<String, String>()
            for (r in rows) {
                val e = r.entry ?: continue
                e.by?.let { by[r.track.id] = it }
                owner[r.track.id] = e.owner
            }
            val entries = if (rows.any { it.entry != null }) rows.map { it.entry } else emptyList()
            return RoomState(rows.map { it.track }, index, by, owner, entries, tick.vid, tick.pos, tick.playing, playNow, guestWaiting)
        }

        /**
         * Where a guest's jump goes: [index] counts from the first song guests were sent
         * ([sentFrom]). Null past the queue's end, including for an index too large to add.
         */
        fun jumpTarget(sentFrom: Int, index: Long, len: Int): Int? {
            if (index < 0 || index > Int.MAX_VALUE) return null
            val i = sentFrom.toLong() + index
            return if (i < len) i.toInt() else null
        }

        /**
         * Where a guest's added song goes among [upcoming] (the rows after the current one, in
         * play order): after the current song and every song that has a jam mark, whoever added
         * it, the host included. Counts the rows to skip.
         */
        fun guestAddAfter(upcoming: List<QueueEntry?>): Int = upcoming.indexOfFirst { it == null }.let { if (it < 0) upcoming.size else it }

        /**
         * The rows of [upcoming] that people queued (have a jam mark) and that have not played
         * yet: when the host plays a new list they are put back right after the song that starts.
         * Indexes into [upcoming], in order.
         */
        fun queuedToCome(upcoming: List<QueueEntry?>): List<Int> = upcoming.indices.filter { upcoming[it] != null }

        /**
         * Which rows of a window guests are sent. [playable] says, for each row, whether a guest
         * can play it (not one of the host's private uploads); [current] is the playing row. A
         * playing row guests cannot play leaves the room showing the next one they can, paused.
         * Gives the kept rows, where the current one is among them, and whether it is the
         * song actually playing.
         */
        fun guestWindow(playable: List<Boolean>, current: Int): GuestWindow {
            val keep = playable.indices.filter { playable[it] && (it >= current || playable[current]) }
            if (current in playable.indices && playable[current]) return GuestWindow(keep, keep.indexOf(current), true)
            val after = keep.filter { it > current }
            return GuestWindow(after, 0, false)
        }

        /** Songs [member] added that are still waiting, among [upcoming] (the rows after the current one). */
        fun waiting(upcoming: List<QueueEntry?>, member: String): Int = upcoming.count { it?.owner == member }

        /** Whether [member] has as many songs waiting as one may ([cap], null for no limit), so no more go in. */
        fun capReached(upcoming: List<QueueEntry?>, member: String, cap: Int?): Boolean = cap != null && waiting(upcoming, member) >= cap

        /**
         * Whether the host ([you]) takes the song [from] sent with [cmd] (null: no), and if so
         * whether it plays right away, only while the host lets guests' songs do that
         * ([playNow]). Their app checks too, but a request can cross the host's latest state:
         * none while adding ([adding]) is off, and none past the [cap] of waiting songs, which a
         * song that plays right away does not wait among.
         */
        fun takes(you: String, adding: Boolean, playNow: Boolean, cap: Int?, from: String, cmd: Cmd, upcoming: List<QueueEntry?>): Boolean? {
            val now = cmd is Cmd.Next && cmd.now && adding && playNow
            if (from == you) return now
            if (!adding || (!now && capReached(upcoming, from, cap))) return null
            return now
        }

        /**
         * By listener's order for songs added by [owners] (member ids; null for the list's and
         * autoplay's): one song from each listener in turn, each one's in the order they were,
         * skipping anyone with none left, then the songs no one added, as they were. The turns
         * go in [listeners]' order from the one after [after] (whose song plays now); people
         * who left keep a turn after them (by id, so the same order each time), [after] too if
         * they left. Indexes into [owners].
         */
        fun byListener(owners: List<String?>, listeners: List<String>, after: String?): List<Int> {
            val left = (owners.filterNotNull() + listOfNotNull(after)).filter { it !in listeners }.distinct().sorted()
            val turns = (listeners + left).toMutableList()
            val p = after?.let { a -> turns.indexOf(a) } ?: -1
            if (p >= 0) {
                val head = turns.subList(0, p + 1).toList()
                repeat(p + 1) { turns.removeAt(0) }
                turns.addAll(head)
            }
            val songs = List(turns.size) { ArrayDeque<Int>() }
            val unowned = ArrayList<Int>()
            owners.forEachIndexed { i, o ->
                val t = if (o == null) -1 else turns.indexOf(o)
                if (t >= 0) songs[t].addLast(i) else unowned += i
            }
            val out = ArrayList<Int>(owners.size)
            while (out.size + unowned.size < owners.size) {
                for (s in songs) s.removeFirstOrNull()?.let { out += it }
            }
            out += unowned
            return out
        }
    }
}
