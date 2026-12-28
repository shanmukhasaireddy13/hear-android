package io.github.grapedjuice.ytmrs.player

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import io.github.grapedjuice.ytmrs.innertube.NotSignedIn
import io.github.grapedjuice.ytmrs.innertube.SongFile
import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.innertube.UploadRules
import io.github.grapedjuice.ytmrs.innertube.uploadProblem
import io.github.grapedjuice.ytmrs.innertube.uploadSong
import io.github.grapedjuice.ytmrs.innertube.who
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Uploads songs from this phone to the account's library, one after the other. What waits is kept
 * only while the app runs. [UploadsService] keeps it going in the background.
 */
class Uploader internal constructor(private val context: Context, private val services: YtmServices) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Takes and gives back the permissions to read files, in the order asked. */
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _state = MutableStateFlow(UploadList())
    val state: StateFlow<UploadList> = _state.asStateFlow()

    /** Goes through the list while something is in it. */
    private var work: Job? = null

    /** The song being sent, by its ID. For the main thread only. */
    private var sending: Pair<Long, Job>? = null
    private val awake = StayAwake(context)

    /** What an earlier run was still allowed to read. */
    private val tidied = scope.launch(disk) {
        try {
            // A folder is the backups'. Nothing else keeps a single file.
            for (p in context.contentResolver.persistedUriPermissions) if (!DocumentsContract.isTreeUri(p.uri)) giveBack(p.uri)
        } catch (_: RuntimeException) {
        }
    }

    /** Whether songs can be uploaded as who is signed in. The channels of a brand account can't have any. */
    val canUpload: Boolean get() = services.api.account?.pageId == null

    /** Whether to ask before uploading now: this is not Wi-Fi, and Wi-Fi only is on for downloads. */
    val asksFirst: Boolean get() = services.playbackPrefs.wifiOnly.value && services.isMetered()

    /**
     * Finds out what was picked: names, sizes, and which can't be uploaded. Leaves out what is on
     * its way already. The answer goes to [add] or [drop].
     */
    suspend fun look(uris: List<Uri>): List<PickedSong> {
        tidied.join()
        // What is added is for who is signed in then.
        services.accountLoaded.await()
        val onTheWay = _state.value.active.mapTo(HashSet()) { it.uri }
        val new = uris.distinct().filter { it.toString() !in onTheWay }
        return withContext(disk) {
            keepReadable(new)
            new.map { lookAt(it) }
        }
    }

    /** Uploads [picked] to the library of who is signed in. */
    @MainThread
    fun add(picked: List<PickedSong>) {
        val session = services.api.account
        val problem = when {
            session == null -> UploadProblem.SignedOut
            session.pageId != null -> UploadProblem.NotAllowed
            else -> null
        }
        change { it.add(if (problem == null) picked else picked.map { p -> p.copy(problem = p.problem ?: problem) }, session?.who) }
        start()
    }

    /** [picked] won't be uploaded after all. */
    @MainThread
    fun drop(picked: List<PickedSong>) = letGo(picked.map { it.uri })

    @MainThread
    fun cancel(id: Long) = change { it.cancel(id) }

    @MainThread
    fun cancelAll() = change { it.cancelAll() }

    @MainThread
    fun retry(id: Long) {
        change { it.retry(id) }
        start()
    }

    @MainThread
    fun dismiss(id: Long) = change { it.dismiss(id) }

    @MainThread
    fun clearFailed() = change { it.clearFailed() }

    /** Someone else may be signed in, or another channel: what was for the one before stops and goes. */
    @MainThread
    fun accountChanged() = change { it.only(services.api.who) }

    /** Android's time limit for uploading in the background ran out. */
    @MainThread
    internal fun timeUp() = change { it.failAll(UploadProblem.TimeLimit) }

    /** Changes the list, then stops sending what is no longer in it and gives back what isn't read any more. */
    @MainThread
    private fun change(to: (UploadList) -> UploadList) {
        val before = _state.value.items
        _state.update(to)
        val now = _state.value
        sending?.let { (id, job) -> if (now.items.none { it.id == id && it.active }) job.cancel() }
        letGo(before.map { it.uri })
        if (now.failed.isEmpty()) UploadNotice.clear(context)
    }

    private fun start() {
        if (!_state.value.busy) return
        UploadNotice.clear(context)
        if (work?.isActive != true) work = scope.launch { sendAll() }
        try {
            ContextCompat.startForegroundService(context, Intent(context, UploadsService::class.java))
        } catch (_: IllegalStateException) {
            // Not from the background: it goes on for as long as Android lets the app run.
        } catch (_: SecurityException) {
        }
    }

    private suspend fun sendAll() {
        services.accountLoaded.await()
        while (true) {
            val item = _state.value.next() ?: break
            // A job of its own: canceling one song leaves the others.
            val job = scope.launch(start = CoroutineStart.LAZY) { send(item) }
            sending = item.id to job
            _state.update { it.sending(item.id) }
            job.join()
            sending = null
        }
        val failed = _state.value.failedInBatch
        if (failed > 0 && !inView()) UploadNotice.show(context, failed)
    }

    private suspend fun send(item: UploadItem) {
        awake.hold()
        try {
            val problem = try {
                upload(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uploadProblem(e)
            }
            sending = null
            change { if (problem == null) it.done(item.id) else it.fail(item.id, problem) }
        } finally {
            awake.release()
        }
    }

    /** Sends [item]; what is wrong with its file, if anything. */
    private suspend fun upload(item: UploadItem): UploadProblem? {
        val who = item.who ?: throw NotSignedIn()
        val uri = Uri.parse(item.uri)
        var name = item.name
        var size = item.size
        if (item.again) {
            // It may have changed since.
            val now = withContext(disk) { lookAt(uri, again = true) }
            if (now.problem != null) return now.problem
            name = now.name
            size = now.size
            _state.update { it.measured(item.id, size) }
        }
        val file = SongFile(name, size) { context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException() }
        val gate = ProgressGate(SystemClock::elapsedRealtime)
        waitForNetwork()
        // Reading and closing answers takes the network too, which the main thread may not use.
        withContext(Dispatchers.IO) {
            services.api.uploadSong(who, file, beforeRetry = { waitForNetwork() }) { sent ->
                val fraction = sent.toFloat() / size
                if (gate.passes(fraction)) _state.update { it.progress(item.id, fraction) }
            }
        }
        return null
    }

    /** Goes on once there is a network. When none comes, everything fails: the others would each wait as long, and for nothing. */
    private suspend fun waitForNetwork() {
        if (withTimeoutOrNull(NETWORK_MS) { services.online.first { it } } != null) return
        // This stops the song being sent as well, so it may end right here, canceled. It has failed by then.
        withContext(Dispatchers.Main.immediate) { change { it.failAll(UploadProblem.Offline) } }
        throw IOException("no network")
    }

    /** Reads what [uri] is, and how large. [again]: it failed before, so the size is measured, as the app it is from may remember an old one. */
    private fun lookAt(uri: Uri, again: Boolean = false): PickedSong {
        val resolver = context.contentResolver
        var name: String? = null
        var size: Long? = null
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                }
            }
        } catch (_: Exception) {
            // Another app answers here, and it may fail in any way.
        }
        val type = try { resolver.getType(uri) } catch (_: Exception) { null }
        val called = name ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        if (name == null && type == null) return PickedSong(uri.toString(), UploadRules.clean(called), 0L, UploadProblem.Unreadable)
        // Of what isn't taken anyway the size doesn't matter.
        val bytes = if (UploadRules.sentName(called, type) == null) 0L else size?.takeIf { it > 0 && !again } ?: measure(uri)
        val checked = UploadRules.check(called, type, bytes)
        return PickedSong(uri.toString(), checked.name, bytes, checked.problem)
    }

    /** How large the file is, not going by what the app it is from says: 0 when it can't be read, and no more than one byte over the limit. */
    private fun measure(uri: Uri): Long {
        val resolver = context.contentResolver
        try {
            val stat = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            if (stat > 0) return stat
        } catch (_: Exception) {
        }
        return try {
            resolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                var read = 0L
                while (read <= UploadRules.MAX_BYTES) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    read += n
                }
                read.coerceAtMost(UploadRules.MAX_BYTES + 1)
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Has [uris] stay readable once the page they were picked on is gone. Android keeps a number of
     * these per app and drops the oldest over it, which could be the backup folder: some are left free.
     */
    private fun keepReadable(uris: List<Uri>) {
        val resolver = context.contentResolver
        val most = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) 400 else 100
        var free = most - resolver.persistedUriPermissions.size
        for (uri in uris) {
            if (free <= 0) return
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                free--
            } catch (_: SecurityException) {
                // Not offered for this one: it is readable for as long as the app is open.
            }
        }
    }

    /** Gives back those of [uris] that no song in the list is from. */
    private fun letGo(uris: List<String>) {
        val used = _state.value.items.mapTo(HashSet()) { it.uri }
        val gone = uris.filter { it !in used }
        if (gone.isNotEmpty()) scope.launch(disk) { gone.forEach { giveBack(Uri.parse(it)) } }
    }

    private fun giveBack(uri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // It wasn't kept.
        }
    }

    private fun inView(): Boolean {
        val app = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        return app.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** Keeps the phone's processor on while a song is sent. */
    private class StayAwake(context: Context) {
        private val wake = context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aeri:upload")
            ?.apply { setReferenceCounted(false) }

        /** It lets go by itself after [HOLD_MS]. A phone may refuse it; the upload goes on. */
        fun hold() {
            runCatching { wake?.acquire(HOLD_MS) }
        }

        fun release() {
            runCatching { wake?.takeIf { it.isHeld }?.release() }
        }

        companion object {
            const val HOLD_MS = 2 * 60 * 60 * 1000L
        }
    }

    private companion object {
        /** How long a song waits for a network. */
        const val NETWORK_MS = 2 * 60 * 1000L
    }
}
