package io.github.grapedjuice.ytmrs.player

/**
 * With crossfade on two players each load the next song: the one playing, to go on without a
 * gap should the fade not come off, and the one that takes over. This passes what the first one
 * found out about the song's stream on to the second, so YouTube is asked once. Each find is
 * passed on once at most, and never back to the player it came from: trying again always asks
 * again. What is [found ahead][findAhead] of a song that may come from a computer goes to the
 * player the same way. Any thread.
 */
internal class StreamHandoff<T : Any>(private val now: () -> Long) {
    private class Find<T>(val by: Any, val stream: T, val until: Long)

    private val finds = HashMap<String, Find<T>>()

    /** [by] found the [stream] of the song [id], which is of use for [keepMs]. */
    @Synchronized
    fun offer(id: String, by: Any, stream: T, keepMs: Long = KEEP_MS) {
        finds.values.removeAll { now() > it.until }
        finds[id] = Find(by, stream, now() + keepMs)
    }

    /** Whether something that [by] found is still there to take. */
    @Synchronized
    fun has(by: Any): Boolean = finds.values.any { it.by === by && now() <= it.until }

    /** Nothing that [by] found is wanted any more. */
    @Synchronized
    fun drop(by: Any) {
        finds.values.removeAll { it.by === by }
    }

    /** What another player than [by] found for the song [id] a moment ago, once. */
    @Synchronized
    fun take(id: String, by: Any): T? {
        val find = finds[id] ?: return null
        if (find.by === by) return null
        finds -= id
        return find.stream.takeIf { now() <= find.until }
    }

    internal companion object {
        /** Far less than the addresses live. */
        const val KEEP_MS = 5 * 60_000L
    }
}
