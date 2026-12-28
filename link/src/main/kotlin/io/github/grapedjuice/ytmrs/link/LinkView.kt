package io.github.grapedjuice.ytmrs.link

import io.github.grapedjuice.ytmrs.innertube.Track

/**
 * The computer's playback as the phone shows it: what the computer last said, with what the
 * phone has asked for since on top, so a button answers at once and does not flicker back when
 * an older word from the computer comes in. Times are local monotonic ms.
 */
data class LinkView(
    /** What the computer last said. */
    val said: LinkState,
    /** The state to show. */
    val state: LinkState = said,
    /** When [state]'s position was right. */
    val at: Long,
    /** The last command sent whose answer is still awaited, and until when; 0 for none. */
    val waiting: Long = 0,
    val until: Long = 0,
) {
    /** Where the song is at [now]. */
    fun positionAt(now: Long): Long = positionOf(state, at, now)

    /** The computer said [s]: it is shown, unless it has not got to the phone's last command yet. */
    fun hear(s: LinkState, now: Long): LinkView =
        if (s.cmd < waiting && now < until) copy(said = s) else LinkView(s, at = now)

    /** The computer said where it is. While a command is on its way that may be from before it. */
    fun tick(pos: Long, now: Long): LinkView =
        if (waiting != 0L && now < until) this else copy(state = state.copy(pos = pos), said = said.copy(pos = pos), at = now)

    /** Command [n] was sent: shows what it will come to. */
    fun ask(n: Long, cmd: LinkCmd, now: Long): LinkView =
        copy(state = after(state.copy(pos = positionAt(now)), cmd), at = now, waiting = n, until = now + PATIENCE_MS)

    /** Command [n] was turned down: what the computer last said shows again. */
    fun refused(n: Long, now: Long): LinkView = if (n < waiting) this else LinkView(said, at = now)

    /** Nothing came of the last command in time: what the computer last said shows again. */
    fun settle(now: Long): LinkView = if (waiting != 0L && now >= until) LinkView(said, at = now) else this

    companion object {
        /** How long the phone goes by its own guess after a command. */
        const val PATIENCE_MS = 4_000L

        private fun positionOf(s: LinkState, at: Long, now: Long): Long {
            val pos = if (s.playing && !s.loading) s.pos + ((now - at).coerceAtLeast(0) * s.speed.toDouble()).toLong() else s.pos
            return if (s.dur > 0) pos.coerceAtMost(s.dur) else pos
        }

        /** What [s] looks like once [cmd] is done. A change of song is only known by the computer: until it says, the old one shows. */
        private fun after(s: LinkState, cmd: LinkCmd): LinkState = when (cmd) {
            LinkCmd.Play -> s.copy(playing = true)
            LinkCmd.Pause, LinkCmd.Moved -> s.copy(playing = false, loading = false)
            is LinkCmd.Seek -> s.copy(pos = cmd.pos.coerceAtLeast(0))
            is LinkCmd.Volume -> s.copy(volume = cmd.value.coerceIn(0f, 1f))
            is LinkCmd.Like -> s.copy(liked = cmd.on, disliked = s.disliked && !cmd.on)
            is LinkCmd.Dislike -> s.copy(disliked = cmd.on, liked = s.liked && !cmd.on)
            is LinkCmd.Repeat -> s.copy(repeat = cmd.mode)
            LinkCmd.Shuffle -> s.copy(shuffle = !s.shuffle)
            LinkCmd.Next, LinkCmd.Prev, is LinkCmd.Jump, is LinkCmd.Remove, is LinkCmd.Move, is LinkCmd.Add -> s
        }
    }
}

/** The part of the computer's queue the phone has: songs with their places in the whole queue. */
data class LinkQueueView(
    /** The number the computer's state had for it. */
    val version: Long,
    val items: List<Pair<Int, Track>>,
) {
    /** The songs before place [index] and after it. */
    fun before(index: Int): Pair<Int, Track>? = items.lastOrNull { it.first < index }
    fun after(index: Int): List<Pair<Int, Track>> = items.filter { it.first > index }

    /** What it comes to once [cmd] is done, until the computer says: the same for one that leaves the songs where they are, or is not about a song that is there. */
    fun after(cmd: LinkCmd): LinkQueueView = when (cmd) {
        is LinkCmd.Remove -> if (has(cmd.index, cmd.id)) {
            copy(items = items.mapNotNull { (i, t) -> if (i == cmd.index) null else (if (i > cmd.index) i - 1 else i) to t })
        } else {
            this
        }
        is LinkCmd.Move -> if (cmd.from != cmd.to && has(cmd.from, cmd.id)) {
            val moved = items.map { (i, t) ->
                when {
                    i == cmd.from -> cmd.to
                    cmd.to > cmd.from && i in cmd.from + 1..cmd.to -> i - 1
                    cmd.to < cmd.from && i in cmd.to until cmd.from -> i + 1
                    else -> i
                } to t
            }
            copy(items = moved.sortedBy { it.first })
        } else {
            this
        }
        else -> this
    }

    private fun has(index: Int, id: String): Boolean = items.any { it.first == index && it.second.id == id }
}

/**
 * Handing a queue over: when the phone may stop. It plays on until the computer shows the same
 * song playing, so the music is never gone on both sides.
 */
object LinkHandover {
    /** How long the computer has to start before the phone gives up on it. */
    const val WAIT_MS = 10_000L

    /** How far behind the phone the computer may start before it is told to catch up. */
    const val BEHIND_MS = 1_500L

    /** Whether [s] shows the song handed over with command [n] playing (or, handed over paused, just there). */
    fun arrived(s: LinkState, n: Long, id: String, playing: Boolean): Boolean =
        s.cmd >= n && s.track?.id == id && (!playing || (s.playing && !s.loading))

    /** Where to seek the computer to, with the phone at [here] and it at [there]; null when it is close enough. */
    fun catchUp(here: Long, there: Long): Long? = here.takeIf { it - there > BEHIND_MS }
}
