package io.github.grapedjuice.ytmrs.ui

/**
 * Uploaded songs the account's list doesn't have yet: YouTube Music takes minutes to process them.
 * [waiting] of them are still to come. What is new in the list is told by the songs it had before,
 * [known]; when it wasn't loaded then, there is no telling ([sure] is false). The first [hidden] of
 * them are no longer talked about: the listener put the note away. [fresh]: some were uploaded
 * since the list was last set to be read again.
 */
internal data class Arrivals(
    val waiting: Int = 0,
    private val known: Set<String>? = null,
    private val sure: Boolean = false,
    private val hidden: Int = 0,
    val fresh: Boolean = false,
) {
    /** How many the note tells of. */
    val shown: Int get() = waiting - hidden

    /** [count] more songs were uploaded, with the songs [ids] in the list as it is (null: it isn't loaded). */
    fun uploaded(count: Int, ids: Set<String>?): Arrivals =
        if (waiting == 0) Arrivals(count, ids, sure = ids != null, fresh = true) else copy(waiting = waiting + count, fresh = true)

    /** The list is going to be read again for all of them. */
    fun followed(): Arrivals = copy(fresh = false)

    /** The list was read again, and has [ids] now. */
    fun listed(ids: Set<String>): Arrivals {
        if (waiting == 0) return this
        // The first look at it: any of these may be from before.
        val before = known ?: return copy(known = ids)
        val new = ids.count { it !in before }
        // Each counts once, also when it is gone again by the next time. Those uploaded first are taken to come first.
        return if (new < waiting) copy(waiting = waiting - new, known = before + ids, hidden = (hidden - new).coerceAtLeast(0)) else Arrivals()
    }

    /** The note is put away. They are waited for all the same, and only what is uploaded later brings it back. */
    fun hide(): Arrivals = copy(hidden = waiting)

    /**
     * The list won't be read again by itself: what can't be told, or isn't talked about, is no longer
     * waited for. Not while there are [fresh] ones, as it will be for those.
     */
    fun lastLook(): Arrivals = when {
        fresh -> this
        !sure || shown == 0 -> Arrivals()
        else -> copy(waiting = shown, hidden = 0)
    }
}
