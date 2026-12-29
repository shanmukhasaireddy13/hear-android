package io.github.grapedjuice.ytmrs.jam

import kotlin.math.abs

/** What the guest's player is doing, as [GuestSync] needs it. */
data class LocalPlayback(
    /** The song the player is on, or null. */
    val vid: String?,
    /** Not loaded (never prepared, stopped on an error) or at its end: playing needs a fresh start. */
    val idle: Boolean,
    val buffering: Boolean,
    /** Play is wanted. */
    val playing: Boolean,
    val positionMs: Long,
    /** The song's length, or null while it is not known. */
    val durationMs: Long? = null,
)

/** What a guest should do to be where the host is. */
sealed interface GuestStep {
    /** Nothing to do (or the song is not in the queue yet: its state is on the way). */
    data object None : GuestStep

    /** Start the song at [index] of the queue from [positionMs], and play. */
    data class Open(val index: Int, val positionMs: Long) : GuestStep

    /** The host is paused on another song: show it at [positionMs], paused, without starting it. */
    data class ShowPaused(val index: Int, val positionMs: Long) : GuestStep

    /** Already on the host's song: play or pause when [play] is set, and seek when [seekTo] is. */
    data class Follow(val play: Boolean?, val seekTo: Long?) : GuestStep
}

/**
 * The guest's side: follow the host's latest position. A song the host plays is opened a
 * little ahead ([loadMs], learned from how long songs take to start here), so by the time
 * it starts the host is there; after that, more than [JamRules.MAX_DRIFT_MS] away seeks to
 * the host, no more often than every [JamRules.MIN_SEEK_GAP_MS]. A seek toward a playing
 * host aims ahead too, by how long seeks take here ([seekMs]).
 */
class GuestSync {
    /** How long songs take to start here (ms), so they are opened that far ahead. */
    var loadMs = JamRules.LOAD_MS
        private set

    /** When (local monotonic ms) the song being opened was asked for; null once it plays. */
    var loadStarted: Long? = null
        private set
    private var lastSeek = Long.MIN_VALUE / 2
    private var shownAt: Long? = null

    /** The song sought toward the playing host, and when, until it plays again. */
    private var seeking: Pair<String, Long>? = null

    /** How long the last two seeks took. */
    private var seekTook = JamRules.SEEK_MS
    private var seekTookBefore = JamRules.SEEK_MS

    /**
     * How far ahead of a playing host a seek aims: the quicker of the last two, so one slow
     * seek does not make the next quick one overshoot.
     */
    val seekMs: Long get() = minOf(seekTook, seekTookBefore)

    /** How long [check] waits between seeks: longer each time its last one did not help. */
    private var checkGap = JamRules.MIN_SEEK_GAP_MS
    private var checkSought = false

    /** The host's song as it was started here; null while one is only shown, paused. */
    private var opened: String? = null

    /** The host's position came in while the song here was buffering: line up once it is not. */
    var waiting = false
        private set

    /** The host's latest position: [tick], as it was at local time [at]. */
    var last: Pair<Tick, Long>? = null

    fun reset() {
        loadStarted = null
        lastSeek = Long.MIN_VALUE / 2
        shownAt = null
        opened = null
        waiting = false
        last = null
        seeking = null
        inStep()
    }

    /** The last [GuestStep.Open] was not followed (playback is held here): the song has not started. */
    fun notOpened() {
        loadStarted = null
        opened = null
        seeking = null
    }

    /**
     * The next step toward the host, at local monotonic time [now]. [indexOf] finds a song in
     * the queue; [local] is the player now.
     */
    fun step(now: Long, local: LocalPlayback, indexOf: (String) -> Int?): GuestStep {
        val (tick, at) = last ?: return GuestStep.None
        if (tick.vid.isEmpty()) return GuestStep.None
        // A tick can name a song before its state arrives: wait for the state then.
        val index = indexOf(tick.vid) ?: return GuestStep.None
        val target = tick.positionAt(at, now)
        waiting = false
        if (!tick.playing) {
            // A pause on the way is not time the song took to start, or a seek to land.
            loadStarted = null
            seeking = null
        }
        val here = local.vid == tick.vid && !local.idle
        // Playing already (the queue went on to it by itself, or it played before joining): it
        // is followed as it is. One still loading, or only shown, has yet to be opened.
        if (here && local.playing && !local.buffering) nowOn(tick.vid)
        if (!here || opened != tick.vid) {
            seeking = null
            if (tick.playing) {
                // Opened a little ahead: by the time it starts, the host is there.
                loadStarted = now
                nowOn(tick.vid)
                shownAt = null
                lastSeek = now
                return GuestStep.Open(index, target + loadMs)
            }
            opened = null
            loadStarted = null
            if (local.vid != tick.vid || shownAt != target) {
                shownAt = target
                return GuestStep.ShowPaused(index, target)
            }
            return GuestStep.None
        }
        shownAt = null
        val play = if (tick.playing != local.playing) tick.playing else null
        if (local.buffering) {
            // Its position is not real yet, so only play and pause are followed now.
            waiting = true
            return if (play == null) GuestStep.None else GuestStep.Follow(play, null)
        }
        landed(now, local)
        val off = local.positionMs - target
        if (abs(off) <= JamRules.MAX_DRIFT_MS) inStep()
        val seek = if (abs(off) > JamRules.MAX_DRIFT_MS && now - lastSeek >= JamRules.MIN_SEEK_GAP_MS) {
            seekTarget(tick, target, local)?.also { sought(now, tick) }
        } else {
            null
        }
        return if (play == null && seek == null) GuestStep.None else GuestStep.Follow(play, seek)
    }

    /**
     * Between the host's words: a seek when the song playing here has fallen away from the
     * playing host's. It never opens, plays or pauses: the queue here may go on to the next
     * song before the host's word of it arrives.
     */
    fun check(now: Long, local: LocalPlayback): GuestStep {
        val (tick, at) = last ?: return GuestStep.None
        if (!tick.playing || tick.vid != opened || local.vid != tick.vid) return GuestStep.None
        if (local.idle || local.buffering || !local.playing) return GuestStep.None
        landed(now, local)
        val target = tick.positionAt(at, now)
        if (abs(local.positionMs - target) <= JamRules.MAX_DRIFT_MS) {
            inStep()
            return GuestStep.None
        }
        if (now - lastSeek < checkGap) return GuestStep.None
        val seek = seekTarget(tick, target, local) ?: return GuestStep.None
        // The one before did not help: on a poor network, seeking on and on would only stutter.
        if (checkSought) checkGap = minOf(checkGap * 2, JamRules.TICK_EVERY_MS)
        checkSought = true
        sought(now, tick)
        return GuestStep.Follow(null, seek)
    }

    /**
     * A seek toward the playing host has landed once its song plays again: learn how long it
     * took. A pause here, or another song, forgets it.
     */
    fun landed(now: Long, local: LocalPlayback) {
        val (vid, since) = seeking ?: return
        if (!local.playing || local.vid != vid) {
            seeking = null
            return
        }
        if (local.buffering || local.idle) return
        seeking = null
        seekTookBefore = seekTook
        seekTook = (now - since).coerceIn(0, JamRules.MAX_SEEK_LEAD_MS)
    }

    /** Where to seek for the host at [target]; null when a playing host is too near the song's end. */
    private fun seekTarget(tick: Tick, target: Long, local: LocalPlayback): Long? {
        if (!tick.playing) return target
        val ahead = target + seekMs
        val end = local.durationMs ?: return ahead
        return ahead.takeIf { it <= end - JamRules.END_GUARD_MS }
    }

    private fun sought(now: Long, tick: Tick) {
        lastSeek = now
        seeking = if (tick.playing) tick.vid to now else null
    }

    private fun nowOn(vid: String) {
        if (opened != vid) inStep()
        opened = vid
    }

    private fun inStep() {
        checkGap = JamRules.MIN_SEEK_GAP_MS
        checkSought = false
    }

    /**
     * The song opened for the room began playing at [now]: learn how long that took. The
     * next [step] may correct the position at once.
     */
    fun started(now: Long): Long? {
        val t = loadStarted ?: return null
        loadStarted = null
        val took = now - t
        loadMs = maxOf(200L, (loadMs + took.coerceIn(0, 8000)) / 2)
        lastSeek = Long.MIN_VALUE / 2
        return took
    }

    /** How far (ms) [local] is from the host at [now]; null when there is nothing to compare. */
    fun offset(now: Long, local: LocalPlayback): Long? {
        val (tick, at) = last ?: return null
        if (local.vid != tick.vid) return null
        return local.positionMs - tick.positionAt(at, now)
    }
}
