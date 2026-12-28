package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.ServerQueue

/**
 * Settings › Playback › Pick up the queue from other devices: the rules for when the queue
 * YouTube Music keeps for the account is asked for and when it is taken in (the desktop app's
 * `sync_server_queue` and `adopt_server_queue`). Pure, so they are tested.
 */
object QueueAdopt {
    /** The queue is asked for again on coming back to the app at most this often, in seconds. */
    const val RECHECK_S = 60.0

    /** A play on another device counts as later than the last one here only by more than this, in seconds: this app's own plays reach that queue too. */
    const val SLACK_S = 60L

    /**
     * Whether to ask now: the first time ([checkedAt] null: at start), and then only when the app
     * comes back into view ([refocused]) more than [RECHECK_S] after the last ask.
     */
    fun due(checkedAt: Double?, refocused: Boolean, now: Double): Boolean =
        checkedAt == null || (refocused && now - checkedAt > RECHECK_S)

    /**
     * Whether to ask at all: the setting is on, someone is signed in, nothing plays or loads
     * here and no jam is going ([idle]), and it is [due].
     */
    fun wantsCheck(enabled: Boolean, signedIn: Boolean, idle: Boolean, due: Boolean): Boolean = enabled && signedIn && idle && due

    /**
     * Whether to take [q] in: the setting is on, nothing plays here, its song is not hidden by
     * Hide explicit, it was played elsewhere more than [SLACK_S] after anything played here
     * ([listenedAt], unix seconds) and it is not the song already queued ([currentId]).
     */
    fun adopts(q: ServerQueue, enabled: Boolean, idle: Boolean, hideExplicit: Boolean, listenedAt: Long, currentId: String?): Boolean {
        val track = q.tracks.getOrNull(q.index) ?: return false
        val hidden = hideExplicit && track.explicit
        return enabled && idle && !hidden && q.watchedAt > listenedAt + SLACK_S && currentId != track.id
    }
}
