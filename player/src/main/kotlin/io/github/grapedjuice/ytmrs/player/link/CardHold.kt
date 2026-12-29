package io.github.grapedjuice.ytmrs.player.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Whether the picked computer's media card keeps the connection up with the app away. It costs
 * battery, so only while there is something to control: the card is the one shown, the computer
 * is there or was a minute ago, and it plays or did a short while ago.
 *
 * Main thread, as is [scope]. [changed] is told when [holds] is another.
 */
internal class CardHold(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val changed: (Boolean) -> Unit,
) {
    var holds = false
        private set

    private var picked: String? = null
    private var shown = false
    private var connected = false
    private var playing = false

    /** When the connection went; null while it is there, and before there ever was one. */
    private var lostAt: Long? = null

    /** When it stopped playing, or was picked without playing since. */
    private var stoppedAt = 0L

    private var waiting: Job? = null

    /** [picked]: the picked computer's id, null with none. [shown]: its card is the one shown. */
    fun tell(picked: String?, shown: Boolean, connected: Boolean, playing: Boolean) {
        val at = now()
        if (picked != this.picked) {
            this.picked = picked
            this.connected = false
            this.playing = false
            lostAt = null
            stoppedAt = at
        }
        this.shown = shown
        if (this.connected && !connected) lostAt = at
        if (connected) {
            lostAt = null
            // Only a computer that is there can say it stopped: one lost while playing still counts as playing.
            if (this.playing && !playing) stoppedAt = at
            this.playing = playing
        }
        this.connected = connected
        weigh()
    }

    fun end() {
        picked = null
        shown = false
        connected = false
        playing = false
        lostAt = null
        weigh()
    }

    /** Works out [holds], and comes back to it when the first of the two times runs out. */
    private fun weigh() {
        waiting?.cancel()
        waiting = null
        val at = now()
        val there = if (connected) Long.MAX_VALUE else lostAt?.let { it + GONE_MS - at } ?: 0L
        val lively = if (playing) Long.MAX_VALUE else stoppedAt + QUIET_MS - at
        val left = minOf(there, lively)
        val held = picked != null && shown && left > 0
        if (held && left != Long.MAX_VALUE) {
            waiting = scope.launch {
                delay(left)
                weigh()
            }
        }
        if (held == holds) return
        holds = held
        // Last, as whoever hears it may tell of something new at once.
        changed(held)
    }

    private companion object {
        /** How long a lost connection is waited for. */
        const val GONE_MS = 60_000L

        /** How long a computer that plays nothing is held on to. */
        const val QUIET_MS = 10 * 60_000L
    }
}
