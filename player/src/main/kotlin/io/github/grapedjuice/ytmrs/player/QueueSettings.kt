package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Link
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What kind of list is playing, for "Playing from ...". */
enum class SourceKind { Playlist, Album, Radio, Songs, Artist }

/**
 * What the queue was started from; [browseId] opens its page (an album's or playlist's), when it
 * has one. [by] is an album's artists, while the app stays open.
 */
data class PlaySource(val kind: SourceKind, val name: String, val browseId: String? = null, val by: List<Link> = emptyList())

/**
 * The queue's settings, shared by the UI and the playback service (one process): whether
 * autoplay goes on after the list, and the artists not to recommend. Read from disk once,
 * off the main thread; until then autoplay is on and nothing is banned.
 */
class QueueSettings(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("queue", Context.MODE_PRIVATE) }

    private val _autoplay = MutableStateFlow(true)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()

    /** Banned artists: channel ids, and `name:` keys for names ([banKeys]). */
    private val _banned = MutableStateFlow<Set<String>>(emptySet())
    val banned: StateFlow<Set<String>> = _banned.asStateFlow()

    /** What the current queue was started from; for this process only. */
    val source = MutableStateFlow<PlaySource?>(null)

    /** Done once the saved settings are read. */
    val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            _autoplay.value = prefs.getBoolean(AUTOPLAY, true)
            _banned.value = _banned.value + prefs.getStringSet(BANNED, emptySet()).orEmpty()
            loaded.complete(Unit)
        }
    }

    fun setAutoplay(on: Boolean) {
        _autoplay.value = on
        scope.launch { prefs.edit { putBoolean(AUTOPLAY, on) } }
    }

    /** Has what was changed on the disk before it returns. False when it could not be saved. */
    internal suspend fun flush(): Boolean = withContext(disk) { prefs.edit().commit() }

    fun ban(keys: Collection<String>) = saveBanned(_banned.value + keys)

    fun unban(keys: Collection<String>) = saveBanned(_banned.value - keys.toSet())

    private fun saveBanned(set: Set<String>) {
        _banned.value = set
        scope.launch { prefs.edit { putStringSet(BANNED, set) } }
    }

    private companion object {
        const val AUTOPLAY = "autoplay"
        const val BANNED = "banned"
    }
}
