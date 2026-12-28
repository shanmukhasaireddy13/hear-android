package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkWire
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.QueueList
import io.github.grapedjuice.ytmrs.player.QueuePlan

/**
 * The queue's songs by their places in the order they play, which a computer goes by, and in the
 * player's list, whose order is another one with shuffle on.
 */
internal object LinkPlaces {
    /**
     * A song on its way to another place: it is taken out at list index [from] and put in again
     * at [to]. [added]: among the songs added by the person now, which come right after the current one.
     */
    data class Landing(val from: Int, val to: Int, val added: Boolean)

    /**
     * Moving the song at place [from] so that it is at place [to] then; null when there is no such
     * place, or it is the current song. Put in at an index, a song plays right after the one before
     * that in the list ([io.github.grapedjuice.ytmrs.player.QueueShuffleOrder]).
     */
    fun move(q: QueueList, from: Int, to: Int): Landing? {
        val order = QueuePlan.playOrder(q)
        val song = order.getOrNull(from) ?: return null
        if (to !in order.indices || song == q.currentIndex) return null
        val others = order - song
        val before = if (to == 0) -1 else others[to - 1]
        val later = others.subList(others.indexOf(q.currentIndex) + 1, others.size)
        val added = later.takeWhile { q.origin(it) == Origin.User }.size
        val ahead = to - (others.size - later.size)
        return Landing(song, (if (before > song) before - 1 else before) + 1, ahead == 0 || ahead in 0 until added)
    }

    /**
     * A number for the queue of [ids], another one whenever that is. The computer asks for a long
     * queue in parts, so it is another one too when the current song ([index]) has come some way on.
     */
    fun number(ids: List<String>, index: Int): Long {
        var h = -3750763034362895579L
        for (id in ids) {
            for (c in id) h = (h xor c.code.toLong()) * PRIME
            h = (h xor 0x100) * PRIME
        }
        if (ids.size > LinkWire.BEFORE + LinkWire.AFTER) h = (h xor (index / PART).toLong()) * PRIME
        // The computer's numbers are exact only so far, and never below 0.
        return h ushr 11
    }

    private const val PRIME = 1099511628211L
    private const val PART = 100
}
