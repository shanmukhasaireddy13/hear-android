package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.SoftReference
import java.util.concurrent.atomic.AtomicInteger

/**
 * The listening history kept on this phone, for the History page and the statistics: the
 * setting that keeps it, and the plays themselves ([ListenLog]). Nothing in it goes anywhere
 * but over Aeri Link, to the computers the history is shared with.
 */
class Listening(context: Context, private val recent: History) {
    private val app = context.applicationContext

    /** One thing at a time, in the order asked: the log is one file. */
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("history", Context.MODE_PRIVATE) }
    private val log = ListenLog({ app.filesDir })

    /** The plays as last read or added to, given up when memory runs short. On [disk] only. */
    private var cache: SoftReference<List<Play>>? = null

    private val _keep = MutableStateFlow(true)

    /** Keep listening history: off, nothing new is noted. */
    val keep: StateFlow<Boolean> = _keep.asStateFlow()

    private val _changes = MutableStateFlow(0)

    /** Counts up whenever [plays] would answer differently. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Counts up when what is noted from now on must not include the play going on (history
     * turned off, or cleared): one that began under another number is not kept.
     */
    val era: Int get() = eras.get()
    private val eras = AtomicInteger()

    init {
        scope.launch {
            _keep.value = prefs.getBoolean(KEEP, true)
            // A play that began before this was read is not kept either.
            if (!_keep.value) eras.incrementAndGet()
        }
    }

    fun setKeep(on: Boolean) {
        _keep.value = on
        if (!on) eras.incrementAndGet()
        scope.launch {
            prefs.edit { putBoolean(KEEP, on) }
            if (!on) log.dropOpen()
        }
    }

    /** Every play kept, oldest first. */
    suspend fun plays(): List<Play> = withContext(disk) {
        cache?.get() ?: log.read().plays.also { cache = SoftReference(it) }
    }

    /** The room the log takes on the phone. */
    suspend fun bytes(): Long = withContext(disk) { log.bytes() }

    /** The play going on, as it is now: kept so that it is not lost if the app is killed. */
    internal fun going(p: Play, era: Int) {
        scope.launch { if (era == this@Listening.era) log.saveOpen(p) }
    }

    /** The play going on is over; [keep] false when it was too short to note. */
    internal fun over(p: Play, era: Int, keep: Boolean) {
        scope.launch {
            if (era != this@Listening.era) return@launch
            if (!keep) return@launch log.dropOpen()
            if (log.finish(p)) {
                cache = cache?.get()?.let { SoftReference(it + p) }
                _changes.value++
            }
        }
    }

    /** Takes [plays] out of the history. A song with no play left goes from Recently played too. */
    fun remove(plays: List<Play>) {
        scope.launch {
            log.remove(plays.mapTo(HashSet()) { it.key })
            changed()
            val left = log.read().plays.mapTo(HashSet()) { it.song.id }
            recent.remove(plays.mapTo(HashSet()) { it.song.id } - left)
        }
    }

    /** Puts [plays] back (Undo). */
    fun restore(plays: List<Play>) {
        scope.launch {
            plays.forEach(log::restore)
            changed()
            val last = log.read().plays.associate { it.song.id to it.startedMs }
            for (p in plays) recent.putBack(p.song) { t -> (last[t.id] ?: 0) < p.startedMs }
        }
    }

    /** Adds plays from elsewhere: how many were new. */
    suspend fun merge(plays: List<Play>): Int = withContext(disk) { log.merge(plays).also { if (it > 0) changed() } }

    /**
     * As [merge], for plays from a computer: of the older ones only what there is room for
     * ([ListenLog.mergeWithin]). Null when they could not be written.
     */
    suspend fun mergeLinked(plays: List<Play>): Int? = withContext(disk) {
        // A write that failed may have left some of them in: what was read before is no longer it.
        log.mergeWithin(plays).also { if (it != 0) changed() }
    }

    /** Forgets everything played here: the log, Recently played and the counts. */
    fun clear() {
        eras.incrementAndGet()
        recent.clear()
        scope.launch {
            log.clear()
            changed()
        }
    }

    private fun changed() {
        cache = null
        _changes.value++
    }

    private companion object {
        const val KEEP = "keep"
    }
}
