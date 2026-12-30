package io.github.grapedjuice.ytmrs.player.sources

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.link.SavedAs
import io.github.grapedjuice.ytmrs.player.JsonFile
import io.github.grapedjuice.ytmrs.player.READ_AGAIN_MS
import io.github.grapedjuice.ytmrs.player.readUntilKnown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The user's audio sources, in the order they are asked. The app comes with none.
 *
 * Follow [list] to hear of changes, whoever makes them, and make every one with [change], which
 * saves it too. A source's address can hold a token, so the list is only ever written encrypted
 * ([vault]) and nothing outside may show, log or export [UserSource.url].
 */
class SourceList internal constructor(
    private val vault: Credentials,
    private val waits: List<Long> = READ_AGAIN_MS,
    /** Where [waiting] is kept: a restore writes it. */
    private val file: JsonFile? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private val _list = MutableStateFlow<List<UserSource>>(emptyList())

    /** Empty until the saved list is read ([ready]). */
    val list: StateFlow<List<UserSource>> = _list.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /** Whether [list] is what was saved, rather than not read yet. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** Whether [list] was saved once. False when there was none at the start: what is missing from it was not removed by anyone. */
    @Volatile internal var asSaved = false
        private set

    /**
     * Set when it comes from a backup, or was saved over one that couldn't be read, for what syncs:
     * [SavedAs.Restored] until that is about to save what it knows of it ([seen]), and
     * [SavedAs.Newer] until the next time, as it may not get to it.
     */
    @Volatile internal var restored: SavedAs? = null
        private set

    private val _waiting = MutableStateFlow<List<WaitingSource>>(emptyList())

    /** The sources a backup brought back without their address: not in [list] until it is typed in again. */
    val waiting: StateFlow<List<WaitingSource>> = _waiting.asStateFlow()

    init {
        scope.launch {
            lock.withLock {
                _waiting.value = WaitingSource.read(file?.read())
                read()
            }
        }
    }

    /** Reads the saved list, a few times when the Keystore fails. What can't be read by then counts as empty. */
    private suspend fun read() {
        if (_ready.value) return
        restored = when (val mark = vault.get(RESTORED)) {
            Stored.None -> null
            Stored.Unreadable -> SavedAs.Restored
            is Stored.Found -> if (mark.value.firstOrNull() == SEEN) SavedAs.Newer else SavedAs.Restored
        }
        readUntilKnown(waits) {
            when (val saved = vault.get(NAME)) {
                Stored.Unreadable -> false
                Stored.None -> true.also { _ready.value = true }
                is Stored.Found -> {
                    _list.value = UserSource.read(saved.value)
                    asSaved = true
                    _ready.value = true
                    true
                }
            }
        }
    }

    /**
     * Changes the list to what [edit] makes of it, and saves it. False when it couldn't be saved:
     * the list is then as it was. It is seen through even if what asked for it goes away.
     */
    suspend fun change(edit: (List<UserSource>) -> List<UserSource>): Boolean = change(null, edit)

    /**
     * Adds [source]. The one it was in a backup ([back], else one that is waited for and fits it)
     * waits no longer: its settings and its place are this one's.
     */
    suspend fun add(source: UserSource, back: WaitingSource? = null): Boolean {
        val was = back ?: _waiting.value.firstOrNull { it.fits(source) } ?: return change { it.with(source) }
        return change(was) { it.with(source.copy(enabled = was.enabled, allowDownloads = was.allowDownloads, quality = was.quality), was.place) }
    }

    /** Changes which sources are waited for, as [edit] says. */
    suspend fun changeWaiting(edit: (List<WaitingSource>) -> List<WaitingSource>): Unit = scope.async { lock.withLock { keep(edit(_waiting.value)) } }.await()

    private fun keep(waiting: List<WaitingSource>) {
        if (waiting == _waiting.value) return
        _waiting.value = waiting
        if (waiting.isEmpty()) file?.delete() else file?.write(WaitingSource.write(waiting))
    }

    /** [change], after which [back] is waited for no longer, or else those that fit what is new in the list. */
    private suspend fun change(back: WaitingSource?, edit: (List<UserSource>) -> List<UserSource>): Boolean = scope.async {
        lock.withLock {
            // Not read at the start: once more, before anything is written over it.
            read()
            val old = _list.value
            val new = edit(old).distinctBy { it.url }
            if (new == old) return@withLock true
            _list.value = new
            // Over one that is there but can't be read: nobody removed what was in it. Noted before
            // it is saved, so that it can't be there without the note.
            val over = !_ready.value
            val saved = (!over || vault.set(RESTORED, byteArrayOf(1))) && vault.set(NAME, UserSource.write(new).toByteArray())
            if (saved && over) restored = SavedAs.Restored
            if (saved) asSaved = true
            if (saved) _ready.value = true else _list.value = old
            if (saved) {
                val still = _waiting.value.toMutableList()
                if (back != null) still.remove(back) else for (s in new) if (old.none { it.url == s.url }) still.takeOut { it.fits(s) }
                keep(still)
            }
            saved
        }
    }.await()

    /** What syncs saves what it knows of the list. Off the main thread. */
    internal fun seen() {
        when (restored) {
            null -> return
            SavedAs.Restored -> vault.set(RESTORED, byteArrayOf(SEEN)).also { restored = SavedAs.Newer }
            else -> vault.delete(RESTORED).also { restored = null }
        }
    }

    /** Tries to read the saved list again, if that hasn't worked yet: the app came into view. */
    fun retry() {
        if (!_ready.value) scope.launch { lock.withLock { read() } }
    }

    internal companion object {
        /** The secret's name in the vault. */
        private const val NAME = "sources"

        /** What a restore, or a list saved over an unreadable one, leaves beside it for [restored]: a 1. */
        const val RESTORED = "sources-restored"
        private const val SEEN: Byte = 2
    }
}

/** This list with [source] at [at] (its end when not given), unless one with its address is there already. */
fun List<UserSource>.with(source: UserSource, at: Int = size): List<UserSource> =
    if (any { it.url == source.url }) this else toMutableList().apply { add(at.coerceIn(0, size), source) }

/** This list without the source at [url]. */
fun List<UserSource>.without(url: String): List<UserSource> = filter { it.url != url }

/** This list with the source at [url] [by] places later (earlier when negative), as far as there are places. */
fun List<UserSource>.moved(url: String, by: Int): List<UserSource> {
    val from = indexOfFirst { it.url == url }
    if (from < 0) return this
    return toMutableList().apply { removeAt(from).let { add((from + by).coerceIn(0, size), it) } }
}

/** This list with the source at [url] as [edit] makes it. */
fun List<UserSource>.edited(url: String, edit: (UserSource) -> UserSource): List<UserSource> = map { if (it.url == url) edit(it) else it }

/** The sources' two switches. Read from disk once, off the main thread; until then both are off, as they are at first. */
class SourcePrefs internal constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("sources", Context.MODE_PRIVATE) }

    private val _downloads = MutableStateFlow(false)

    /** Whether songs that are downloaded come from the sources that allow it. */
    val downloads: StateFlow<Boolean> = _downloads.asStateFlow()

    private val _mobileData = MutableStateFlow(false)

    /** Whether the sources are asked on a metered network: their files can be many times YouTube's size. */
    val mobileData: StateFlow<Boolean> = _mobileData.asStateFlow()

    init {
        scope.launch {
            _downloads.value = prefs.getBoolean(DOWNLOADS, false)
            _mobileData.value = prefs.getBoolean(MOBILE_DATA, false)
        }
    }

    fun setDownloads(on: Boolean) {
        _downloads.value = on
        scope.launch { prefs.edit { putBoolean(DOWNLOADS, on) } }
    }

    fun setMobileData(on: Boolean) {
        _mobileData.value = on
        scope.launch { prefs.edit { putBoolean(MOBILE_DATA, on) } }
    }

    private companion object {
        const val DOWNLOADS = "downloads"
        const val MOBILE_DATA = "mobile_data"
    }
}
