package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.time.LocalDateTime

/** Automatic backups, as Settings shows them. */
data class AutoBackup(
    val on: Boolean = false,
    /** The folder's name; null when none is picked. */
    val folder: String? = null,
    /** When the last one was made (0: none yet). */
    val lastMs: Long = 0,
    /** Why the latest try failed, if it did. */
    val problem: BackupProblem? = null,
)

/** How a restore went, said once the app is up again. */
enum class RestoreOutcome {
    Restored,

    /** All but the sign-ins, which the phone's key store would not take. */
    WithoutSignIns,
    Undone,

    /** Something went wrong: everything is as it was before. */
    Failed,

    /** Going back to how things were stopped half way. The copy is still there, to go on with. */
    HalfBack,
}

/** A backup unpacked and checked, waiting for a yes. */
class CheckedBackup internal constructor(val info: BackupInfo, internal val folder: File, internal val signIns: JsonObject?)

/**
 * The backup file: writing one, restoring one, and the weekly one written by itself.
 *
 * Restoring happens in two steps. The file is unpacked, checked and made ready beside the app's
 * own files, with a copy of how things are now; then the app starts again and puts it in place
 * before it reads anything ([finishRestore]). What is in memory therefore never writes over it,
 * and a restore cut off half way is finished at the next start.
 */
class Backups private constructor(context: Context) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("backup", Context.MODE_PRIVATE) }
    private val store by lazy { storeFor(app) }
    private val places by lazy { placesOf(app) }

    private val _auto = MutableStateFlow(AutoBackup())
    val auto: StateFlow<AutoBackup> = _auto.asStateFlow()
    private val _undoable = MutableStateFlow<Long?>(null)

    /** When the restore that can still be undone was made; null: there is none. */
    val undoable: StateFlow<Long?> = _undoable.asStateFlow()

    init {
        scope.launch {
            show()
            val restored = places.undone()
            _undoable.value = restored
            if (!places.go.exists()) places.release()
            if (restored != null && restored < System.currentTimeMillis() - UNDO_MS) forgetUndo()
            schedule(replace = false)
        }
    }

    /** What to call a backup made now by hand. */
    fun suggestedName(): String = BackupNames.name(LocalDateTime.now(), auto = false)

    /** Writes a backup to [to], a file just made in Android's picker. One that fails is deleted again. */
    suspend fun save(to: Uri, signIns: Boolean) = withContext(disk) {
        try {
            // "wt": a file that was there already is cut to its new length.
            write(signIns) { zip -> (app.contentResolver.openOutputStream(to, "wt") ?: throw IOException("no stream")).use(zip) }
        } catch (e: Exception) {
            try {
                DocumentsContract.deleteDocument(app.contentResolver, to)
            } catch (_: Exception) {
            }
            throw e as? BackupError ?: BackupError(BackupProblem.Unreachable, e)
        }
    }

    /** Gathers a backup, then hands [to] what writes it out. */
    private fun write(signIns: Boolean, to: ((java.io.OutputStream) -> Unit) -> Unit) {
        val dir = places.fresh(places.made)
        try {
            val given = store.collect(dir, signIns)
            to { BackupZip.write(dir, given, it) }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Unpacks and reads the whole of the backup [from]; nothing is changed yet. Throws a [BackupError]. */
    suspend fun open(from: Uri): CheckedBackup = withContext(disk) {
        val dir = places.fresh(places.next)
        try {
            val input = app.contentResolver.openInputStream(from) ?: throw IOException("no stream")
            val signIns = input.use { BackupZip.read(it, dir) }
            CheckedBackup(store.check(dir, signIns), dir, signIns)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e as? BackupError ?: BackupError(BackupProblem.Unreachable, e)
        } catch (e: OutOfMemoryError) {
            dir.deleteRecursively()
            throw BackupError(BackupProblem.TooBig, e)
        }
    }

    /** Not restored after all. */
    fun drop(backup: CheckedBackup) {
        scope.launch { if (!places.go.exists()) backup.folder.deleteRecursively() }
    }

    /** Makes everything ready for [backup] to take over, and a copy to go back to. Then [restart]. Throws a [BackupError]. */
    suspend fun restore(backup: CheckedBackup) = withContext(disk) {
        try {
            val given = store.prepare(backup.folder, backup.signIns)
            val copy = places.fresh(places.undo)
            store.collect(copy, signIns = false, whole = true)
            // The key store is only asked when there is a secret to keep: it may be out of order.
            val vault = SecretVault(app)
            for ((name, secrets) in listOf(UNDO to store.secretsNow(given.keys), NEXT to given)) {
                vault.delete(name)
                if (secrets.isNotEmpty() && !vault.set(name, TrackJson.write(BackupStore.encode(secrets)).toByteArray())) throw BackupError(BackupProblem.SignIns)
            }
            places.ready(RESTORE)
        } catch (e: Exception) {
            backup.folder.deleteRecursively()
            places.undo.deleteRecursively()
            for (name in listOf(UNDO, NEXT)) SecretVault(app).delete(name)
            _undoable.value = null
            throw e as? BackupError ?: BackupError(BackupProblem.Unreachable, e)
        }
    }

    /** Makes the copy from before the last restore ready to take over again. Then [restart]. False, with nothing changed, when there is none or no room for it. */
    suspend fun undo(): Boolean = withContext(disk) {
        try {
            if (places.undone() == null) return@withContext false
            places.ready(GO_BACK)
            true
        } catch (e: IOException) {
            Log.w(TAG, "a restore can't be undone now: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Drops the copy to go back to: nothing of what it holds is left. */
    fun forgetUndo() {
        _undoable.value = null
        scope.launch {
            if (places.go.exists()) return@launch
            places.undo.deleteRecursively()
            SecretVault(app).delete(UNDO)
        }
    }

    /** Starts the app again, which puts what was made ready in place. */
    fun restart() {
        app.stopService(Intent(app, PlaybackService::class.java))
        val start = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component
        if (start != null) app.startActivity(Intent.makeRestartActivityTask(start))
        Runtime.getRuntime().exit(0)
    }

    /** Turns automatic backups on, into the folder [tree] picked in Android's picker, and makes the first one. */
    fun automaticTo(tree: Uri) {
        scope.launch {
            val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val old = prefs.getString(FOLDER, null)
            try {
                app.contentResolver.takePersistableUriPermission(tree, both)
            } catch (_: SecurityException) {
                _auto.value = _auto.value.copy(problem = BackupProblem.Unreachable)
                return@launch
            }
            if (old != null && old != tree.toString()) {
                try {
                    app.contentResolver.releasePersistableUriPermission(Uri.parse(old), both)
                } catch (_: SecurityException) {
                }
            }
            prefs.edit {
                putBoolean(ON, true).putString(FOLDER, tree.toString())
                putString(FOLDER_NAME, BackupFolder(app, tree).name() ?: tree.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':'))
                // A folder that has none yet gets one now.
                if (old != tree.toString()) remove(LAST).remove(TRIED).remove(PROBLEM)
            }
            show()
            makeDue()
        }
    }

    fun setAutomatic(on: Boolean) {
        _auto.value = _auto.value.copy(on = on)
        scope.launch {
            prefs.edit { putBoolean(ON, on) }
            show()
            if (on) makeDue() else BackupJob.cancel(app)
        }
    }

    /** One in the folder now, whenever the last was. */
    fun backUpNow() {
        scope.launch {
            make()
            schedule()
        }
    }

    /** The job's: makes the backup that is due. The next is set up once this job is [done], as they share a number. */
    internal fun due(done: () -> Unit): Job = scope.launch {
        try {
            if (scheduled() && waitMs() <= 0) make()
        } finally {
            done()
            schedule()
        }
    }

    private fun makeDue() {
        if (scheduled() && waitMs() <= 0) make()
        schedule()
    }

    private fun make() {
        val tree = prefs.getString(FOLDER, null) ?: return
        val at = System.currentTimeMillis()
        val problem = try {
            val folder = BackupFolder(app, Uri.parse(tree))
            // Never with the sign-ins: nobody is there to be asked.
            write(signIns = false) { zip -> folder.write(BackupNames.name(LocalDateTime.now(), auto = true), zip) }
            folder.prune(BackupNames.KEEP, LocalDateTime.now())
            null
        } catch (e: Exception) {
            Log.w(TAG, "the automatic backup failed: ${(e.cause ?: e).javaClass.simpleName}")
            (e as? BackupError)?.problem ?: BackupProblem.Unreachable
        }
        prefs.edit {
            putLong(TRIED, at)
            if (problem == null) putLong(LAST, at).remove(PROBLEM) else putString(PROBLEM, problem.name)
        }
        show()
    }

    private fun scheduled() = prefs.getBoolean(ON, false) && prefs.getString(FOLDER, null) != null

    private fun waitMs() = BackupNames.waitMs(prefs.getLong(LAST, 0), prefs.getLong(TRIED, 0), System.currentTimeMillis())

    /** Sets the next one up, or none. With [replace] off, one set up before stands: it may be the very one that runs now. */
    private fun schedule(replace: Boolean = true) {
        if (!scheduled()) BackupJob.cancel(app) else if (replace || !BackupJob.pending(app)) BackupJob.schedule(app, waitMs())
    }

    private fun show() {
        val folder = prefs.getString(FOLDER, null)?.let { prefs.getString(FOLDER_NAME, null).orEmpty() }
        _auto.value = AutoBackup(
            on = prefs.getBoolean(ON, false) && folder != null,
            folder = folder,
            lastMs = prefs.getLong(LAST, 0),
            problem = prefs.getString(PROBLEM, null)?.let { p -> BackupProblem.entries.firstOrNull { it.name == p } },
        )
    }

    companion object {
        private const val TAG = "aeri"
        private const val ON = "auto"
        private const val FOLDER = "folder"
        private const val FOLDER_NAME = "folderName"
        private const val LAST = "last"
        private const val TRIED = "tried"
        private const val PROBLEM = "problem"

        // What the go file says, and the secrets' names while they wait.
        private const val RESTORE = "restore"
        private const val GO_BACK = "undo"
        private const val NEXT = "restore-next"
        private const val UNDO = "restore-undo"
        private const val TRIES = 3

        /** How long a restore can be undone: the copy it needs is as private as the rest. */
        private const val UNDO_MS = 7 * BackupNames.DAY_MS

        /** How the restore this start finished went, if it did one. */
        val outcome = MutableStateFlow<RestoreOutcome?>(null)

        @Volatile private var instance: Backups? = null

        fun get(context: Context): Backups = instance ?: synchronized(this) {
            instance ?: Backups(context.applicationContext).also { instance = it }
        }

        /** Kept out of Android's own backups. */
        private fun placesOf(app: Context) = RestorePlaces(File(app.noBackupFilesDir, "restore"))

        private fun storeFor(app: Context) = BackupStore(
            app.filesDir, PrefsFiles(app), AllSecrets(app),
            YtmServices.build.version.ifEmpty { "?" },
        )

        /**
         * Puts in place what [restore] or [undo] made ready. The very first thing the app does,
         * on the main thread: nothing may read the old state before it. Nearly always it is one
         * look for a file that is not there.
         */
        fun finishRestore(app: Context) {
            val places = placesOf(app)
            if (!places.go.exists()) return
            places.release()
            val vault = SecretVault(app)
            var back = false
            outcome.value = try {
                val words = places.go.readText().split(' ')
                back = words[0] == GO_BACK
                val tried = words.getOrNull(1)?.toIntOrNull() ?: 0
                if (tried >= TRIES) throw IOException("tried $tried times")
                places.note("${words[0]} ${tried + 1}")
                put(app, vault, if (back) places.undo else places.next, if (back) UNDO else NEXT).let { kept ->
                    if (back) RestoreOutcome.Undone else if (kept) RestoreOutcome.Restored else RestoreOutcome.WithoutSignIns
                }
            } catch (e: Exception) {
                Log.w(TAG, "a restore failed: $e")
                // Back to the copy made just before. An undo that fails has nothing behind it: the rest of it can be put back later.
                if (back) {
                    RestoreOutcome.HalfBack
                } else {
                    try {
                        put(app, vault, places.undo, UNDO)
                        RestoreOutcome.Failed
                    } catch (again: Exception) {
                        Log.w(TAG, "and so did going back: $again")
                        RestoreOutcome.HalfBack
                    }
                }
            }
            places.go.delete()
            places.next.deleteRecursively()
            vault.delete(NEXT)
            // The copy stays after a restore that worked, as there is something to undo, and while some of it is not back yet.
            if (outcome.value == RestoreOutcome.Undone || outcome.value == RestoreOutcome.Failed) {
                places.undo.deleteRecursively()
                vault.delete(UNDO)
            }
        }

        private fun put(app: Context, vault: SecretVault, from: File, name: String): Boolean {
            if (!File(from, BackupParts.INFO).isFile) throw IOException("nothing to put in place")
            val secrets = vault.get(name)
            val given = if (secrets is Stored.Found) BackupStore.decode(TrackJson.read(String(secrets.value))) else emptyMap()
            return storeFor(app).apply(from, given) && secrets != Stored.Unreadable
        }
    }
}

/** The app's SharedPreferences files. */
private class PrefsFiles(private val app: Context) : SettingsFiles {
    override fun names(): List<String> = File(app.applicationInfo.dataDir, "shared_prefs").list().orEmpty()
        .filter { it.endsWith(".xml") }.map { it.removeSuffix(".xml") }.sorted()

    override fun read(name: String): Map<String, Any> = buildMap {
        for ((k, v) in app.getSharedPreferences(name, Context.MODE_PRIVATE).all) if (v != null) put(k, v)
    }

    override fun write(name: String, values: Map<String, Any>) {
        val edit = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
        for ((k, v) in values) when (v) {
            is Boolean -> edit.putBoolean(k, v)
            is Int -> edit.putInt(k, v)
            is Long -> edit.putLong(k, v)
            is Float -> edit.putFloat(k, v)
            is String -> edit.putString(k, v)
            is Set<*> -> edit.putStringSet(k, v.filterIsInstance<String>().toSet())
        }
        // On the disk before the restore counts as done.
        if (!edit.commit()) throw IOException("the settings $name could not be saved")
    }
}

/** The account's session, kept in a vault of its own, among the other secrets. */
private class AllSecrets(app: Context) : Credentials {
    private val session = SessionVault(app)
    private val others = SecretVault(app)

    override fun get(name: String): Stored<ByteArray> {
        if (name != BackupStore.SESSION) return others.get(name)
        return when (val s = session.load()) {
            Stored.None -> Stored.None
            Stored.Unreadable -> Stored.Unreadable
            is Stored.Found -> Stored.Found(s.value.toJson().toByteArray())
        }
    }

    override fun set(name: String, secret: ByteArray): Boolean {
        if (name != BackupStore.SESSION) return others.set(name, secret)
        return session.save(Session.fromJson(String(secret)) ?: return false)
    }

    override fun delete(name: String) = if (name == BackupStore.SESSION) session.clear() else others.delete(name)
}
