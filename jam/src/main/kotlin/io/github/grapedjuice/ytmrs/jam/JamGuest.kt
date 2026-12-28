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
 * the host, no more often than every [JamRules.MIN_SEEK_GAP_MS].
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
    }

    /** The last [GuestStep.Open] was not followed (playback is held here): the song has not started. */
    fun notOpened() {
        loadStarted = null
        opened = null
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
        val here = local.vid == tick.vid && !local.idle
        // Playing already (the queue went on to it by itself, or it played before joining): it
        // is followed as it is. One still loading, or only shown, has yet to be opened.
        if (here && local.playing && !local.buffering) opened = tick.vid
        if (!here || opened != tick.vid) {
            if (tick.playing) {
                // Opened a little ahead: by the time it starts, the host is there.
                loadStarted = now
                opened = tick.vid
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
        val off = local.positionMs - target
        val seek = if (abs(off) > JamRules.MAX_DRIFT_MS && now - lastSeek >= JamRules.MIN_SEEK_GAP_MS) {
            lastSeek = now
            target
        } else {
            null
        }
        return if (play == null && seek == null) GuestStep.None else GuestStep.Follow(play, seek)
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
