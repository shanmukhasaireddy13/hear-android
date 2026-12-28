package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.innertube.Who

/** A song picked to upload, as it was found: the [name] to send it under, its [size] in bytes, and the [problem] with it, if there is one. */
data class PickedSong(val uri: String, val name: String, val size: Long, val problem: UploadProblem?)

/** Where a song is on its way to the account. */
sealed interface UploadState {
    data object Waiting : UploadState

    /** [fraction] of it is sent, 0 to 1. */
    data class Sending(val fraction: Float) : UploadState
    data class Failed(val problem: UploadProblem) : UploadState
}

/** A song to upload to the library of [who]. [again] when it is not its first try. */
data class UploadItem(
    val id: Long,
    val uri: String,
    val name: String,
    val size: Long,
    val state: UploadState,
    val who: Who?,
    val again: Boolean = false,
    /** The batch it counts in; [NO_BATCH] when it was never going to be sent. */
    internal val batch: Int = NO_BATCH,
) {
    /** It waits or is being sent. */
    val active: Boolean get() = state !is UploadState.Failed

    val problem: UploadProblem? get() = (state as? UploadState.Failed)?.problem

    internal companion object {
        const val NO_BATCH = 0
    }
}

/**
 * The songs to upload, in their order, with those that failed. One that is done leaves. What is
 * added while others are on their way joins their batch, which "2 of 5" and the progress count in.
 * Nothing in here changes: each function returns the list as it is afterwards.
 */
data class UploadList(
    val items: List<UploadItem> = emptyList(),
    /** How many songs the batch has. */
    val total: Int = 0,
    /** How many of them are done or failed. */
    val ended: Int = 0,
    /** How many songs were uploaded since the app started. */
    val finished: Int = 0,
    internal val bytes: Long = 0,
    internal val endedBytes: Long = 0,
    internal val batch: Int = UploadItem.NO_BATCH,
    internal val nextId: Long = 1,
) {
    /** Songs are being sent, or wait for it. */
    val busy: Boolean get() = items.any { it.active }

    /** What is being sent and what waits, in the order it goes. */
    val active: List<UploadItem> get() = items.filter { it.active }.sortedBy { it.state is UploadState.Waiting }

    val failed: List<UploadItem> get() = items.filter { !it.active }

    /** The number of the song being sent, of the batch's [total]. */
    val place: Int get() = (ended + 1).coerceAtMost(total)

    /** How much of the batch is behind it, by size, 0 to 1. */
    val fraction: Float
        get() {
            if (bytes <= 0) return 0f
            val sent = items.sumOf { i -> (i.state as? UploadState.Sending)?.let { (it.fraction * i.size).toLong() } ?: 0L }
            return ((endedBytes + sent).toFloat() / bytes).coerceIn(0f, 1f)
        }

    /** How many songs of the batch could not be uploaded. */
    val failedInBatch: Int get() = items.count { !it.active && it.batch == batch }

    /**
     * Takes in [picked], for the account [who]. Those with a problem have failed already. One that
     * failed before is tried again, as [retry] does: it goes to the end, and its batch counts it once.
     */
    fun add(picked: List<PickedSong>, who: Who?): UploadList {
        val onTheWay = items.filter { it.active }.mapTo(HashSet()) { it.uri }
        val songs = picked.distinctBy { it.uri }.filter { it.uri !in onTheWay }
        if (songs.isEmpty()) return this
        val uris = songs.mapTo(HashSet()) { it.uri }
        val old = items.filter { it.uri in uris }
        val before = old.mapTo(HashSet()) { it.uri }
        val fit = songs.filter { it.problem == null }
        val into = (if (fit.isEmpty()) this else openBatch()).uncount(old)
        var id = nextId
        val new = songs.map { s ->
            val state = s.problem?.let { UploadState.Failed(it) } ?: UploadState.Waiting
            UploadItem(id++, s.uri, s.name, s.size, state, who, again = s.uri in before, batch = if (s.problem == null) into.batch else UploadItem.NO_BATCH)
        }
        return into.copy(
            items = items.filter { it.uri !in uris } + new,
            total = into.total + fit.size,
            bytes = into.bytes + fit.sumOf { it.size },
            nextId = id,
        )
    }

    /** The song to send next. */
    fun next(): UploadItem? = items.firstOrNull { it.state is UploadState.Waiting }

    fun sending(id: Long): UploadList = change(id) { if (it.state is UploadState.Waiting) it.copy(state = UploadState.Sending(0f)) else it }

    fun progress(id: Long, fraction: Float): UploadList = change(id) { if (it.state is UploadState.Sending) it.copy(state = UploadState.Sending(fraction.coerceIn(0f, 1f))) else it }

    /** The song's size turned out to be [size]. */
    fun measured(id: Long, size: Long): UploadList {
        val item = items.firstOrNull { it.id == id && it.active } ?: return this
        return change(id) { it.copy(size = size) }.copy(bytes = bytes - item.size + size)
    }

    fun done(id: Long): UploadList {
        val item = items.firstOrNull { it.id == id && it.active } ?: return this
        return copy(items = items - item, ended = ended + 1, endedBytes = endedBytes + item.size, finished = finished + 1)
    }

    fun fail(id: Long, problem: UploadProblem): UploadList {
        val item = items.firstOrNull { it.id == id && it.active } ?: return this
        return change(id) { it.copy(state = UploadState.Failed(problem)) }.copy(ended = ended + 1, endedBytes = endedBytes + item.size)
    }

    /** Fails everything that isn't done. */
    fun failAll(problem: UploadProblem): UploadList = items.filter { it.active }.fold(this) { list, item -> list.fail(item.id, problem) }

    /** Takes out a song that waits or is being sent, and its batch no longer counts it. */
    fun cancel(id: Long): UploadList {
        val item = items.firstOrNull { it.id == id && it.active } ?: return this
        return copy(items = items - item, total = total - 1, bytes = bytes - item.size)
    }

    fun cancelAll(): UploadList = items.filter { it.active }.fold(this) { list, item -> list.cancel(item.id) }

    /** Puts a song that failed at the end of the line. */
    fun retry(id: Long): UploadList {
        val item = items.firstOrNull { it.id == id && !it.active } ?: return this
        val into = openBatch()
        val waiting = item.copy(state = UploadState.Waiting, again = true, batch = into.batch)
        val rest = items - item + waiting
        return if (item.batch == into.batch) {
            into.copy(items = rest, ended = into.ended - 1, endedBytes = into.endedBytes - item.size)
        } else {
            into.copy(items = rest, total = into.total + 1, bytes = into.bytes + item.size)
        }
    }

    /** Takes out a song that failed. */
    fun dismiss(id: Long): UploadList = copy(items = items.filter { it.id != id || it.active })

    fun clearFailed(): UploadList = copy(items = items.filter { it.active })

    /** Only what is for the account [who]: the rest is taken out. */
    fun only(who: Who?): UploadList {
        val kept = items.filter { it.active && it.who != who }.fold(this) { list, item -> list.cancel(item.id) }
        return kept.copy(items = kept.items.filter { it.who == who })
    }

    /** Without [old], songs that failed, in the counts of the batch. */
    private fun uncount(old: List<UploadItem>): UploadList {
        val counted = old.filter { it.batch == batch && it.batch != UploadItem.NO_BATCH }
        val size = counted.sumOf { it.size }
        return copy(total = total - counted.size, ended = ended - counted.size, bytes = bytes - size, endedBytes = endedBytes - size)
    }

    /** This batch, or a new one when nothing is on its way. */
    private fun openBatch(): UploadList = if (busy) this else copy(total = 0, ended = 0, bytes = 0, endedBytes = 0, batch = batch + 1)

    private fun change(id: Long, to: (UploadItem) -> UploadItem): UploadList = copy(items = items.map { if (it.id == id) to(it) else it })
}

/** Lets through the progress worth showing: another percent, and no more often than every [EVERY_MS]. */
internal class ProgressGate(private val now: () -> Long) {
    private var percent = -1
    private var at = 0L

    @Synchronized
    fun passes(fraction: Float): Boolean {
        val p = (fraction * 100).toInt()
        val t = now()
        if (p == percent || (percent >= 0 && t - at < EVERY_MS)) return false
        percent = p
        at = t
        return true
    }

    companion object {
        const val EVERY_MS = 500L
    }
}
