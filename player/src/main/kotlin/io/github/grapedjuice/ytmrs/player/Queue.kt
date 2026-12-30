package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlin.random.Random

/**
 * The queue as the player holds it: items by list index, the current one, and the order
 * they play in (which differs from the list order when shuffle is on).
 */
interface QueueList {
    val size: Int
    val currentIndex: Int
    fun origin(index: Int): Origin
    /** The index that plays after [index], or -1 at the end. */
    fun nextIndex(index: Int): Int
    /** The index that played before [index], or -1 at the start. */
    fun previousIndex(index: Int): Int
}

/**
 * Where things go in the queue. Songs the person adds ("Added by you") always come right
 * after the current one, in the order added, before the rest of the list and its autoplay.
 * In list order they sit at `current + 1 ..`, and the shuffle order ([QueueShuffleOrder])
 * keeps them right after the current song too, so both orders agree on them.
 */
object QueuePlan {
    /**
     * [tracks] without the explicit ones when [hide] is on, and where the song at [index]
     * lands: it, or the first one after it that stays (else the last one that does).
     */
    fun withoutExplicit(tracks: List<io.github.grapedjuice.ytmrs.innertube.Track>, index: Int, hide: Boolean): Pair<List<io.github.grapedjuice.ytmrs.innertube.Track>, Int> {
        val at = index.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
        if (!hide || tracks.none { it.explicit }) return tracks to at
        val kept = tracks.filter { !it.explicit }
        if (kept.isEmpty()) return kept to 0
        val before = tracks.subList(0, at).count { !it.explicit }
        return kept to before.coerceAtMost(kept.size - 1)
    }

    /**
     * Whether a queue still takes the rest of a list: [started] is the [latest] start, and songs
     * it put in are still there ([marks] has each item's start). Something can replace the queue
     * without a start here (Undo, another device).
     */
    fun takesRest(started: Int, latest: Int, marks: List<Int>): Boolean = started == latest && started in marks

    /**
     * Where the rest of a list goes, in a queue whose songs have [origins] and that plays the one
     * at [current]: after the list's own songs and the person's added ones, before the autoplay
     * songs at the end, and in any case after the added ones that play next.
     */
    fun restAt(origins: List<Origin>, current: Int): Int {
        var next = current + 1
        while (next < origins.size && origins[next] == Origin.User) next++
        val listEnd = origins.indexOfLast { it != Origin.Auto } + 1
        return maxOf(next, listEnd).coerceIn(0, origins.size)
    }

    /** The list indices after the current one, in play order. */
    fun upcoming(q: QueueList): List<Int> {
        if (q.size == 0 || q.currentIndex < 0) return emptyList()
        val out = ArrayList<Int>()
        var i = q.nextIndex(q.currentIndex)
        while (i >= 0 && out.size < q.size) {
            out += i
            i = q.nextIndex(i)
        }
        return out
    }

    /**
     * Every list index in play order (the shuffle order with shuffle on): the songs before the
     * current one, it, then the ones after it.
     */
    fun playOrder(q: QueueList): List<Int> {
        if (q.size == 0 || q.currentIndex < 0) return emptyList()
        val before = ArrayList<Int>()
        var i = q.previousIndex(q.currentIndex)
        while (i >= 0 && before.size < q.size) {
            before += i
            i = q.previousIndex(i)
        }
        return before.asReversed() + q.currentIndex + upcoming(q)
    }

    /** The songs before the current one in play order, oldest first: the last [max] of them. */
    fun played(q: QueueList, max: Int): List<Int> {
        if (q.size == 0 || q.currentIndex < 0) return emptyList()
        val out = ArrayList<Int>()
        var i = q.previousIndex(q.currentIndex)
        while (i >= 0 && out.size < max) {
            out += i
            i = q.previousIndex(i)
        }
        return out.asReversed()
    }

    /** "Added by you": the songs right after the current one that the person added. */
    fun user(q: QueueList): List<Int> = upcoming(q).takeWhile { q.origin(it) == Origin.User }

    /** Everything after the person's songs: the rest of the played list, then its autoplay. */
    fun rest(q: QueueList): List<Int> = upcoming(q).dropWhile { q.origin(it) == Origin.User }

    /** Where "Play next" puts a song: right after the current one. */
    fun playNextAt(q: QueueList): Int = if (q.size == 0) 0 else q.currentIndex + 1

    /** Where "Add to queue" puts a song: after the person's other added songs. */
    fun addToQueueAt(q: QueueList): Int {
        if (q.size == 0) return 0
        val last = user(q).lastOrNull() ?: return q.currentIndex + 1
        return last + 1
    }

    /**
     * Moving the added song at position [from] to position [to] (both counted within
     * "Added by you"): the list indices to move between, or null when nothing moves.
     */
    fun move(q: QueueList, from: Int, to: Int): Pair<Int, Int>? {
        val u = user(q)
        if (from !in u.indices || to !in u.indices || from == to) return null
        return u[from] to u[to]
    }

    /**
     * Where the song at list [index] moves to play next (a swipe in Up next): the list index
     * right after the current song once it has moved, as Play next puts a song; null for the
     * current song or one not in the list.
     */
    fun moveToNextAt(q: QueueList, index: Int): Int? {
        if (index !in 0 until q.size || q.currentIndex < 0 || index == q.currentIndex) return null
        return if (index > q.currentIndex) q.currentIndex + 1 else q.currentIndex
    }

    /**
     * The list index of the queued song a menu was opened on, to act on now: [index] while the
     * song [id] is still there. When the list changed meanwhile, the one other place [id] is
     * queued at; null when it is gone, is the current song now, or is queued more than once.
     */
    fun queuedRow(ids: List<String>, current: Int, index: Int, id: String): Int? {
        if (index != current && ids.getOrNull(index) == id) return index
        return ids.indices.singleOrNull { it != current && ids[it] == id }
    }

    /**
     * Undoing that move: the list index the song now at [to] goes back to (it came from
     * [from]), so it plays right after [after] again, the song before it in play order then
     * (its list index before the move; -1 for none). Without shuffle that is just [from].
     */
    fun moveBackAt(from: Int, to: Int, after: Int): Int {
        if (after < 0) return from
        val shifted = if (after > from) after - 1 else after
        val now = if (shifted >= to) shifted + 1 else shifted
        return if (now < to) now + 1 else now
    }
}

/**
 * Numbers what is started to play in the queue's place, and the batches of songs added to it
 * afterwards ([PlayerController.addRest]). One count for the process, on the main thread.
 */
internal object QueueStarts {
    var last = 0
        private set
    private var rests = 0

    fun next(): Int = ++last

    fun nextRest(): Int = ++rests
}

/** A [QueueList] over a Media3 player. */
class PlayerQueue(private val player: Player) : QueueList {
    override val size: Int get() = player.mediaItemCount
    override val currentIndex: Int get() = player.currentMediaItemIndex
    override fun origin(index: Int): Origin = player.getMediaItemAt(index).origin
    override fun nextIndex(index: Int): Int =
        player.currentTimeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled).let { if (it == C.INDEX_UNSET) -1 else it }
    override fun previousIndex(index: Int): Int =
        player.currentTimeline.getPreviousWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled).let { if (it == C.INDEX_UNSET) -1 else it }
}

/**
 * The shuffle order: a fixed permutation of the list. Unlike Media3's default, songs
 * inserted one at a time (Play next, Add to queue, moving one) go right after the item
 * before their insertion point, so "Added by you" plays next with shuffle on too. A batch
 * appended at the end (more autoplay) is shuffled into the end. A new list starts with the
 * song chosen; one put back after a restart gets the order it had ([restoring]).
 */
@OptIn(UnstableApi::class)
class QueueShuffleOrder(
    private val order: IntArray,
    private val random: Random = Random.Default,
    /**
     * While empty: the order for the next list set of exactly this many items (a saved one).
     * The first set or insert drops it, used or not, so it never reaches a later, unrelated list.
     */
    private val pending: IntArray? = null,
) : ShuffleOrder {
    private val position = IntArray(order.size).also { pos -> order.forEachIndexed { p, i -> pos[i] = p } }

    /** The pending order, kept only while there are no items. */
    private fun emptyKeepingPending(): QueueShuffleOrder = QueueShuffleOrder(IntArray(0), random, pending)

    /**
     * The pending order when it fits [count] new items. Callers return either this or an order
     * built without [pending], so a set or insert always drops it.
     */
    private fun pendingFor(count: Int): QueueShuffleOrder? =
        pending?.takeIf { order.isEmpty() && it.size == count }?.let { QueueShuffleOrder(it, random) }

    override fun cloneAndSet(insertionCount: Int, startIndex: Int): ShuffleOrder {
        pendingFor(insertionCount)?.let { return it }
        // A new list plays the song chosen first, so every other song still comes after it.
        if (startIndex in 0 until insertionCount) return startingWith(insertionCount, startIndex, emptyList(), random)
        return QueueShuffleOrder(IntArray(0), random).cloneAndInsert(0, insertionCount)
    }

    override fun getLength(): Int = order.size
    override fun getNextIndex(index: Int): Int = position[index].let { if (it + 1 < order.size) order[it + 1] else C.INDEX_UNSET }
    override fun getPreviousIndex(index: Int): Int = position[index].let { if (it > 0) order[it - 1] else C.INDEX_UNSET }
    override fun getLastIndex(): Int = if (order.isEmpty()) C.INDEX_UNSET else order.last()
    override fun getFirstIndex(): Int = if (order.isEmpty()) C.INDEX_UNSET else order.first()

    override fun cloneAndInsert(insertionIndex: Int, insertionCount: Int): ShuffleOrder {
        pendingFor(insertionCount)?.let { return it }
        val shifted = order.map { if (it >= insertionIndex) it + insertionCount else it }
        val added = (insertionIndex until insertionIndex + insertionCount).toList()
        val out = when {
            shifted.isEmpty() -> added.shuffled(random)
            insertionIndex >= order.size && insertionCount > 1 -> shifted + added.shuffled(random)
            insertionIndex == 0 -> added + shifted
            else -> {
                // Right after the item that now sits just before the inserted ones.
                val at = shifted.indexOf(insertionIndex - 1) + 1
                shifted.subList(0, at) + added + shifted.subList(at, shifted.size)
            }
        }
        return QueueShuffleOrder(out.toIntArray(), random)
    }

    /**
     * Items moved in the list keep their order among themselves and go right after the item
     * that now sits just before them, as inserted ones do (the player's default would leave
     * the play order as it was, by the old places).
     */
    override fun cloneAndMove(indexFrom: Int, indexToExclusive: Int, newIndexFrom: Int): ShuffleOrder {
        val n = indexToExclusive - indexFrom
        if (n <= 0 || indexFrom == newIndexFrom || order.isEmpty()) return this
        val range = indexFrom until indexToExclusive
        fun moved(i: Int): Int {
            if (i in range) return newIndexFrom + (i - indexFrom)
            val j = if (i >= indexToExclusive) i - n else i
            return if (j >= newIndexFrom) j + n else j
        }
        val block = order.filter { it in range }.map(::moved)
        val others = order.filter { it !in range }.map(::moved)
        val at = if (newIndexFrom == 0) 0 else others.indexOf(newIndexFrom - 1) + 1
        return QueueShuffleOrder((others.subList(0, at) + block + others.subList(at, others.size)).toIntArray(), random)
    }

    override fun cloneAndRemove(indexFrom: Int, indexToExclusive: Int): ShuffleOrder {
        val n = indexToExclusive - indexFrom
        val out = order.filter { it < indexFrom || it >= indexToExclusive }.map { if (it >= indexToExclusive) it - n else it }
        if (out.isEmpty()) return emptyKeepingPending()
        return QueueShuffleOrder(out.toIntArray(), random)
    }

    override fun cloneAndClear(): ShuffleOrder = emptyKeepingPending()

    companion object {
        /**
         * An empty order for a player about to get a saved queue back: when exactly
         * `order.size` items are set, they play in [order] (list indices in play order).
         */
        fun restoring(order: IntArray, random: Random = Random.Default): QueueShuffleOrder =
            QueueShuffleOrder(IntArray(0), random, order.takeIf { isPermutation(it, it.size) }?.copyOf())

        /** Whether [order] holds each of 0 until [size] exactly once. */
        fun isPermutation(order: IntArray, size: Int): Boolean {
            if (order.size != size) return false
            val seen = BooleanArray(size)
            for (i in order) {
                if (i !in 0 until size || seen[i]) return false
                seen[i] = true
            }
            return true
        }

        /** The play order [startingWith] makes. */
        fun startOrder(size: Int, first: Int, keep: List<Int>, random: Random = Random.Default): IntArray {
            if (size == 0) return IntArray(0)
            val head = listOf(first) + keep.filter { it != first }
            // A set: a whole long list can be among the added songs.
            val taken = head.toHashSet()
            val rest = (0 until size).filter { it !in taken }.shuffled(random)
            return (head + rest).toIntArray()
        }

        /**
         * A fresh shuffle of [size] items that starts with [first], then [keep] in their
         * order (the person's added songs), then everything else at random.
         */
        fun startingWith(size: Int, first: Int, keep: List<Int>, random: Random = Random.Default): QueueShuffleOrder =
            QueueShuffleOrder(startOrder(size, first, keep, random), random)
    }
}

/** A song in the Up next view. [index] is its place in the player's list. */
data class QueueItem(
    val index: Int,
    val id: String,
    val title: String,
    val artist: String,
    val artwork: String?,
    val origin: Origin,
    val explicit: Boolean,
    val item: MediaItem,
    /** In a jam: the name of who added it, when someone did (not the playlist or autoplay). */
    val addedBy: String? = null,
    /** Playback goes past it (Hide song, Hide artist). */
    val hidden: Boolean = false,
)

/** What the Up next sheet and the cover swipe show. */
data class QueueView(
    val current: QueueItem? = null,
    val previous: QueueItem? = null,
    /** "Added by you". */
    val user: List<QueueItem> = emptyList(),
    /** The rest of the played list, then autoplay. */
    val rest: List<QueueItem> = emptyList(),
    /** The songs before the current one, oldest first, at most [MAX_PLAYED]. */
    val played: List<QueueItem> = emptyList(),
) {
    val next: QueueItem? get() = user.firstOrNull { !it.hidden } ?: rest.firstOrNull { !it.hidden }

    companion object {
        const val MAX_PLAYED = 100
    }
}

internal fun queueItem(index: Int, item: MediaItem, room: String? = null, hidden: Boolean = false): QueueItem {
    val t = item.toTrack()
    return QueueItem(index, item.mediaId, t.title, t.artistLine, item.mediaMetadata.artworkUri?.toString(), item.origin, t.explicit, item, item.jamEntry(room)?.by, hidden)
}

/**
 * The Up next view of [player]'s queue; [room] is the jam's code while in one (for "Added by").
 * [skips] says which songs playback goes past.
 */
fun queueView(player: Player, room: String? = null, skips: (MediaItem) -> Boolean = { false }): QueueView {
    val q = PlayerQueue(player)
    if (q.size == 0 || q.currentIndex < 0) return QueueView()
    fun at(i: Int) = player.getMediaItemAt(i).let { queueItem(i, it, room, skips(it)) }
    val user = QueuePlan.user(q)
    val rest = QueuePlan.rest(q)
    val prev = SkipRules.past(q.currentIndex, q.size, q::previousIndex) { skips(player.getMediaItemAt(it)) }
    return QueueView(
        current = at(q.currentIndex),
        previous = if (prev >= 0) at(prev) else null,
        user = user.map(::at),
        rest = rest.map(::at),
        // One playback went past was not played.
        played = QueuePlan.played(q, QueueView.MAX_PLAYED).map(::at).filter { !it.hidden },
    )
}
