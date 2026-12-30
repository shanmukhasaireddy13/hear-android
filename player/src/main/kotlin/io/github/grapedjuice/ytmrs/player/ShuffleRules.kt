package io.github.grapedjuice.ytmrs.player

import kotlin.random.Random

/**
 * Settings › Playback's two shuffle options, with the desktop app's rules (`ui/queue.rs`):
 * "Shuffle only unplayed album tracks" and "Smart shuffle". Pure, so the rules are tested.
 */
object ShuffleRules {
    /** Smart shuffle mixes one song in after every this many of the queue's own. */
    const val MIX_EVERY = 3

    /**
     * The play order when shuffle goes on in a list of [size] songs with the one at [current]
     * playing: it first, then [added] (the person's added songs, in their order), then the rest
     * at random. With [unplayedOnly], the songs of [played] (list indices that already started
     * playing in this queue) stay behind it in their list order, so Previous goes back through
     * them and only songs not heard yet are shuffled next.
     */
    fun order(size: Int, current: Int, added: List<Int>, played: Set<Int>, unplayedOnly: Boolean, random: Random = Random.Default): IntArray {
        if (size == 0) return IntArray(0)
        if (current !in 0 until size) return (0 until size).shuffled(random).toIntArray()
        if (!unplayedOnly) return QueueShuffleOrder.startOrder(size, current, added, random)
        val history = (0 until size).filter { it != current && it in played }
        val head = listOf(current) + added.filter { it != current && it !in played }
        val taken = (history + head).toSet()
        val rest = (0 until size).filter { it !in taken }.shuffled(random)
        return (history + head + rest).toIntArray()
    }

    /**
     * The play order once the rest of a list has come in while shuffling, [size] songs now:
     * those [before] the one at [current] stay as they were, it and [added] (the person's added
     * songs) come next, then every other one at random, old and new together. Songs of [heard]
     * (with "Shuffle only unplayed album tracks") that are still to come go behind it too.
     * Autoplay's songs still to come ([autoplay], in play order) stay last, after the random ones.
     */
    fun withRest(size: Int, current: Int, before: List<Int>, added: List<Int>, heard: Set<Int>, autoplay: List<Int>, random: Random = Random.Default): IntArray {
        val head = listOf(current) + added
        val placed = (before + head).toHashSet()
        val last = autoplay.filter { it !in placed }
        placed += last
        val behind = (0 until size).filter { it in heard && it !in placed } + before
        placed += behind
        return (behind + head + (0 until size).filter { it !in placed }.shuffled(random) + last).toIntArray()
    }

    /**
     * Where Smart shuffle's songs go among the [upcoming] songs still to come: for each one
     * mixed in (at most [candidates]), how many of the queue's own songs play before it. One
     * after every [MIX_EVERY], none past the end.
     */
    fun mixSlots(upcoming: Int, candidates: Int): List<Int> =
        (1..candidates).map { it * MIX_EVERY }.takeWhile { it <= upcoming }

    /**
     * The songs to mix in, from a radio's [radio] ids in its order: without the ones already
     * in the queue ([queued]), each once, and without those [skip] turns down (explicit ones
     * with Hide explicit on).
     */
    fun <T> mixable(radio: List<T>, id: (T) -> String, queued: Set<String>, skip: (T) -> Boolean): List<T> {
        val have = queued.toMutableSet()
        return radio.filter { !skip(it) && have.add(id(it)) }
    }
}
