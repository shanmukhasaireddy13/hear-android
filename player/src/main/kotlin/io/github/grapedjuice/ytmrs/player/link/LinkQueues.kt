package io.github.grapedjuice.ytmrs.player.link

import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkQueue
import io.github.grapedjuice.ytmrs.link.LinkRepeat
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.QueueShuffleOrder
import io.github.grapedjuice.ytmrs.player.SavedItem
import io.github.grapedjuice.ytmrs.player.SavedQueue
import io.github.grapedjuice.ytmrs.player.SourceKind

/**
 * A queue as it goes across, and as the phone's player has it. Across, the songs are in the
 * order they play in, with their ids in the list's own order beside them when it is shuffled;
 * here they are in the list's order, with the order they play in beside them.
 */
internal object LinkQueues {
    fun repeat(mode: Int): LinkRepeat = when (mode) {
        Player.REPEAT_MODE_ONE -> LinkRepeat.One
        Player.REPEAT_MODE_ALL -> LinkRepeat.All
        else -> LinkRepeat.Off
    }

    fun repeatMode(repeat: LinkRepeat): Int = when (repeat) {
        LinkRepeat.Off -> Player.REPEAT_MODE_OFF
        LinkRepeat.One -> Player.REPEAT_MODE_ONE
        LinkRepeat.All -> Player.REPEAT_MODE_ALL
    }

    /** [q] for a computer; [playing] says whether it is to play or wait. */
    fun toComputer(q: SavedQueue, playing: Boolean): LinkQueue {
        val order = q.order?.takeIf { q.shuffle && QueueShuffleOrder.isPermutation(it.toIntArray(), q.items.size) }
        val plays = order ?: q.items.indices.toList()
        return LinkQueue(
            items = plays.map { q.items[it].track },
            index = plays.indexOf(q.index).coerceAtLeast(0),
            pos = q.positionMs,
            playing = playing,
            repeat = repeat(q.repeatMode),
            order = if (order != null) q.items.map { it.track.id } else null,
            title = q.source?.name,
        )
    }

    /**
     * [q] for this phone, without explicit songs when those are hidden ([hideExplicit]); null
     * when it was playing one.
     */
    fun toPhone(q: LinkQueue, hideExplicit: Boolean): SavedQueue? {
        val current = q.items.getOrNull(q.index) ?: return null
        if (hideExplicit && current.explicit) return null
        fun stays(t: Track) = !(hideExplicit && t.explicit)
        val songs = q.items.filter(::stays)
        val at = q.items.subList(0, q.index).count(::stays)
        // The songs' places in play order, by their places in the list.
        val list = q.order?.let { listed(songs, it) }
        return SavedQueue(
            items = (list?.map { songs[it] } ?: songs).map { SavedItem(it, Origin.Context) },
            index = list?.indexOf(at) ?: at,
            positionMs = q.pos,
            shuffle = list != null,
            repeatMode = repeatMode(q.repeat),
            source = q.title?.let { PlaySource(SourceKind.Songs, it) },
            order = list?.let { l -> IntArray(l.size).also { for ((i, p) in l.withIndex()) it[p] = i }.toList() },
        )
    }

    /** For each place in the list [order] names by ids, which of [songs] is there. One it does not name goes to the end. */
    private fun listed(songs: List<Track>, order: List<String>): List<Int> {
        val left = HashMap<String, ArrayDeque<Int>>()
        songs.forEachIndexed { i, t -> left.getOrPut(t.id) { ArrayDeque() }.addLast(i) }
        val out = LinkedHashSet<Int>()
        for (id in order) left[id]?.removeFirstOrNull()?.let(out::add)
        out.addAll(songs.indices)
        return out.toList()
    }
}
