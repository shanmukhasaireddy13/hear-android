package io.github.grapedjuice.ytmrs.ui

/** One change to the order or the songs of a playlist, by the entries' keys. */
sealed interface ListEdit {
    data class Remove(val key: String) : ListEdit

    /** Several entries at once. */
    data class RemoveAll(val keys: Set<String>) : ListEdit

    /** [key] goes just before [before], else (it is gone, or null: the end) just after [after]. */
    data class Move(val key: String, val before: String?, val after: String?) : ListEdit
}

/**
 * The edits of one playlist that YouTube Music has not answered yet. The page shows them all
 * at once; one that is refused is taken out alone, leaving those before and after it, in
 * whatever order the answers come. Pure; used on one thread.
 */
class PlaylistEdits<T>(private val key: (T) -> String) {
    /** The list without the edits still waiting. */
    private var base: List<T> = emptyList()
    private val waiting = ArrayList<ListEdit>()

    /** Makes [edit] on the list [shown]. Returns what to show. */
    fun begin(shown: List<T>, edit: ListEdit): List<T> {
        absorb(shown)
        waiting += edit
        return apply(shown, edit)
    }

    /** [edit] went through. */
    fun done(edit: ListEdit) {
        if (forget(edit)) base = apply(base, edit)
    }

    /** [edit] was refused, with [shown] on the page. Returns what to show without it. */
    fun refused(shown: List<T>, edit: ListEdit): List<T> {
        absorb(shown)
        if (!forget(edit)) return shown
        return waiting.fold(base, ::apply)
    }

    private fun forget(edit: ListEdit): Boolean {
        val i = waiting.indexOfFirst { it === edit }
        if (i >= 0) waiting.removeAt(i)
        return i >= 0
    }

    /** Takes in what the page loaded since (its next songs), or all of it when nothing waits. */
    private fun absorb(shown: List<T>) {
        if (waiting.isEmpty()) {
            base = shown
            return
        }
        val known = base.mapTo(HashSet(), key)
        base = base + shown.filter { key(it) !in known }
    }

    private fun apply(list: List<T>, edit: ListEdit): List<T> {
        if (edit is ListEdit.RemoveAll) return list.filter { key(it) !in edit.keys }
        val id = if (edit is ListEdit.Move) edit.key else (edit as ListEdit.Remove).key
        val from = list.indexOfFirst { key(it) == id }
        if (from < 0) return list
        val out = list.toMutableList()
        val item = out.removeAt(from)
        if (edit is ListEdit.Move) {
            val before = edit.before?.let { b -> out.indexOfFirst { key(it) == b } } ?: -1
            val after = edit.after?.let { a -> out.indexOfFirst { key(it) == a } } ?: -1
            val to = when {
                before >= 0 -> before
                edit.before == null -> out.size
                after >= 0 -> after + 1
                else -> from
            }
            out.add(to, item)
        }
        return out
    }
}
