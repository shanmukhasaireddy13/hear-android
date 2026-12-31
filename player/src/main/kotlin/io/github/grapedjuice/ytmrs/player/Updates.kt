package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.defaultHttpClient
import io.github.grapedjuice.ytmrs.innertube.update.Checksum
import io.github.grapedjuice.ytmrs.innertube.update.RateLimited
import io.github.grapedjuice.ytmrs.innertube.update.Update
import io.github.grapedjuice.ytmrs.innertube.update.UpdateChannel
import io.github.grapedjuice.ytmrs.innertube.update.UpdateCheck
import io.github.grapedjuice.ytmrs.innertube.update.UpdateDownload
import io.github.grapedjuice.ytmrs.innertube.update.UpdateError
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal fun isUpgrade(previous: String?, current: String, wasReplaced: () -> Boolean): Boolean =
    if (previous == null) wasReplaced() else UpdateCheck.wanted(current, previous)

/**
 * Updates the app from its GitHub releases. With "Automatic updates" on it looks once a day,
 * downloads what it finds (on Wi-Fi only, unless told otherwise) and says so in a quiet
 * notification. Installing always waits for a tap: Android ends the app for it, and the music
 * with it. Kept apart from [YtmServices], so the day's check starts none of the rest.
 */
class Updates private constructor(context: Context, val version: String) {
    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http by lazy { YtmServices.running?.http ?: defaultHttpClient() }
    private val files by lazy { UpdateDownload(http, "Hear/$version") { File(app.cacheDir, "update") } }
    private val installer = UpdateInstaller(app)

    private val _auto = MutableStateFlow(true)
    private val _wifiOnly = MutableStateFlow(true)
    private val _channel = MutableStateFlow(UpdateChannel.Nightly)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private val _previousVersion = MutableStateFlow<String?>(null)
    val previousVersion = _previousVersion.asStateFlow()

    fun acknowledgeUpgrade() {
        _previousVersion.value = null
        prefs.edit { remove(PREVIOUS_VERSION) }
    }

    private val _confirm = MutableStateFlow<Intent?>(null)

    /** Look for new versions, and download them, by itself (on unless switched off). */
    val auto: StateFlow<Boolean> = _auto.asStateFlow()

    /** Download by itself on unmetered networks only (on unless switched off). */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    /** The releases that are offered. Nightly while [STABLE_AVAILABLE] is off. */
    val channel: StateFlow<UpdateChannel> = _channel.asStateFlow()

    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Android's own window to confirm the install, for the activity to open ([confirmOpened]). */
    val confirm: StateFlow<Intent?> = _confirm.asStateFlow()

    private val _downloads = MutableStateFlow<Long?>(null)

    /** How many times the app has been downloaded; null until [countDownloads] has found out. */
    val downloads: StateFlow<Long?> = _downloads.asStateFlow()

    /** The count under way. */
    private var counting: Job? = null

    /** Settings › Updates is on screen: what happens is seen there, so there is no notification. */
    @Volatile var watching = false

    /** The download under way, and whether the app started it by itself. */
    @Volatile private var downloading: Job? = null
    @Volatile private var byItself = false

    /** The settings and what the last run left, read from disk once. */
    private val loaded: Job = scope.launch {
        _auto.value = prefs.getBoolean(AUTO, true)
        _wifiOnly.value = prefs.getBoolean(WIFI_ONLY, true)
        _channel.value = UpdateRules.channel(prefs.getString(CHANNEL, null), STABLE_AVAILABLE)
        // The switch there was before the channels.
        if (prefs.contains(OLD_TEST_BUILDS)) prefs.edit { remove(OLD_TEST_BUILDS) }
        // The installer replaces this process. Only acknowledge a new running version,
        // and keep the transition pending if a worker opens the app before the UI.
        val previous = prefs.getString(LAST_VERSION, null)
        if (previous != version) {
            // Releases through 0.0.3 did not record the running version. An empty
            // source means Android confirmed a replacement but the old number is unknown.
            val upgraded = isUpgrade(previous, version) {
                try {
                    val info = app.packageManager.getPackageInfo(app.packageName, 0)
                    info.lastUpdateTime > info.firstInstallTime
                } catch (_: PackageManager.NameNotFoundException) {
                    false
                }
            }
            prefs.edit {
                putString(LAST_VERSION, version)
                if (upgraded) {
                    putString(PREVIOUS_VERSION, previous.orEmpty())
                } else remove(PREVIOUS_VERSION)
            }
        }
        _previousVersion.value = prefs.getString(PREVIOUS_VERSION, null)
        val kept = kept()
        if (kept != null && UpdateCheck.wanted(kept.version, version)) {
            move(UpdateEvent.Kept(kept, isHere(kept)))
        } else if (kept != null) {
            // This version has caught up with it.
            forget()
        }
        if (_auto.value) UpdateJob.daily(app)
    }

    /** The version the last check found. */
    private fun kept(): Update? = prefs.getString(FOUND, null)?.let(Update::read)

    /** Whether the package of [u], the version kept, is downloaded and was checked. */
    private fun isHere(u: Update): Boolean = prefs.contains(READY_SUM) && files.apk(u).isFile

    private fun move(e: UpdateEvent): Boolean {
        while (true) {
            val now = _state.value
            val next = UpdateRules.next(now, e)
            if (next == now) return false
            if (_state.compareAndSet(now, next)) return true
        }
    }

    internal fun launch(block: suspend () -> Unit): Job = scope.launch {
        loaded.join()
        block()
    }

    fun setAuto(on: Boolean) {
        _auto.value = on
        launch {
            prefs.edit { putBoolean(AUTO, on) }
            if (on) {
                UpdateJob.daily(app)
            } else {
                UpdateJob.cancelAll(app)
                if (byItself) downloading?.cancel()
            }
        }
    }

    fun setWifiOnly(on: Boolean) {
        _wifiOnly.value = on
        launch {
            prefs.edit { putBoolean(WIFI_ONLY, on) }
            if (UpdateJob.downloadPending(app)) UpdateJob.download(app, on)
        }
    }

    /** Takes updates from [to] from here on. Asks at once, as what was found may not count any more. */
    fun setChannel(to: UpdateChannel) {
        launch {
            if (to == _channel.value || UpdateRules.channel(to.name, STABLE_AVAILABLE) != to) return@launch
            _channel.value = to
            prefs.edit { putString(CHANNEL, to.name) }
            // What was found doesn't say which channel offers it.
            if (_state.value.update != null) drop()
            check()
        }
    }

    /** Counts the downloads, once while the app runs; after a failure the next call tries again. */
    fun countDownloads() {
        if (_downloads.value != null || counting?.isActive == true) return
        counting = scope.launch {
            try {
                _downloads.value = UpdateCheck.downloads(http, version)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "the download count failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun ask(): Update? =
        UpdateCheck.check(http, version, channel = _channel.value, abis = Build.SUPPORTED_ABIS.toList())

    /** Asks now. */
    fun check() {
        if (!move(UpdateEvent.Check)) return
        launch {
            val result = try {
                val found = ask()
                prefs.edit { putLong(CHECKED_AT, System.currentTimeMillis()) }
                keep(found)
                if (found != null) UpdateEvent.Found(found, isHere(found)) else UpdateEvent.NoneFound
            } catch (e: CancellationException) {
                throw e
            } catch (e: RateLimited) {
                UpdateEvent.Limited(e.minutes)
            } catch (e: Exception) {
                Log.w(TAG, "the update check failed: ${e.javaClass.simpleName}")
                UpdateEvent.Broke(if (offline(e)) UpdateProblem.Offline else UpdateProblem.Check)
            }
            // One found before is still there to install, whatever became of this check.
            val before = if (result is UpdateEvent.Found || result == UpdateEvent.NoneFound) null else kept()
            move(if (before != null) UpdateEvent.Found(before, isHere(before)) else result)
            // Whoever asked is looking at it now: the app only gets it by itself if they leave it there.
            if (result is UpdateEvent.Found) downloadSoon(result.update, LOOKING_MS)
        }
    }

    /**
     * The check the app makes by itself, as it opens and once a day: only with "Automatic
     * updates" on. A failure is quiet (the next day asks again). Returns a newer version that
     * was not skipped, whose download then follows by itself.
     */
    internal suspend fun checkByItself(every: Long = UpdateRules.DAY_MS): Update? {
        val now = System.currentTimeMillis()
        if (!_auto.value || !UpdateRules.due(prefs.getLong(CHECKED_AT, 0L), now, every)) return null
        when (_state.value) {
            is UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> return null
            else -> {}
        }
        // Marked first, so a failing check is not repeated at every launch.
        prefs.edit { putLong(CHECKED_AT, now) }
        val found = try {
            UpdateRules.offered(ask(), prefs.getString(SKIPPED, null))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (!_auto.value) return null
        val had = _state.value.update
        if (!move(if (found != null) UpdateEvent.Found(found, isHere(found)) else UpdateEvent.NoneFound)) {
            // Known already; its download may still be to come.
            if (found == null || had?.version != found.version) return null
        }
        keep(found)
        if (found != null) downloadSoon(found)
        return found
    }

    /** [checkByItself] as the app opens; [found] hears of a newer version, on a background thread. */
    fun autoCheck(found: (Update) -> Unit) {
        launch { checkByItself()?.let(found) }
    }

    /** Whether the app may download [u] without being asked. */
    private fun mayFetch(u: Update): Boolean =
        _auto.value && UpdateRules.fetched(u.version, skipped = prefs.getString(SKIPPED, null), refused = prefs.getString(REFUSED, null))

    /** Leaves the download of [u] to the scheduler, when the app gets updates by itself. */
    private fun downloadSoon(u: Update, delayMs: Long = 0) {
        if (_state.value is UpdateState.Available && mayFetch(u)) UpdateJob.download(app, _wifiOnly.value, delayMs)
    }

    /** Downloads the version found (or tries again), for someone who asked for it. */
    fun download() {
        val u = _state.value.update ?: return
        if (!move(UpdateEvent.Start(u))) return
        byItself = false
        downloading = launch {
            // Wanted after all.
            prefs.edit { remove(SKIPPED).remove(REFUSED) }
            fetch(u)
        }
    }

    /** The scheduler's turn to download what a check found. Returns whether to try again later. */
    internal suspend fun downloadByItself(): Boolean {
        val u = _state.value.update ?: return false
        if (!mayFetch(u)) return false
        // It was started with a network that fits; the one in use may be another by now.
        if (_wifiOnly.value && app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false) return true
        if (!move(UpdateEvent.Start(u))) return false
        byItself = true
        downloading = currentCoroutineContext().job
        return fetch(u)
    }

    /** Downloads and checks [u]. Returns whether it was only the network that failed. */
    private suspend fun fetch(u: Update): Boolean {
        try {
            val sum = files.fetch(u) { done, total -> move(UpdateEvent.Progress(done, total)) }
            // The checksum says it is the release's file; this, that Android will take it.
            UpdatePackage.problem(app, files.apk(u))?.let { throw UpdateError(it) }
            prefs.edit { putString(READY_SUM, sum) }
            move(UpdateEvent.Finished)
            if (!watching && (!byItself || prefs.getString(TOLD, null) != u.version)) {
                prefs.edit { putString(TOLD, u.version) }
                UpdateNotice.show(app, u.version)
            }
            return false
        } catch (e: CancellationException) {
            move(UpdateEvent.Stopped)
            throw e
        } catch (e: Exception) {
            return broke(u, e)
        }
    }

    /** Says why [u] did not go through. Returns whether it was only the network. */
    private fun broke(u: Update, e: Exception): Boolean {
        Log.w(TAG, "the update failed: ${(e as? UpdateError)?.problem ?: e.javaClass.simpleName}")
        val problem = when {
            e is UpdateError -> e.problem
            _state.value is UpdateState.Installing -> UpdateProblem.Install
            offline(e) -> UpdateProblem.Offline
            else -> UpdateProblem.Download
        }
        if (problem.lasting) {
            files.clear()
            prefs.edit { remove(READY_SUM).putString(REFUSED, u.version) }
        }
        move(UpdateEvent.Broke(problem))
        return e is IOException
    }

    private fun offline(e: Exception) = e is UnknownHostException || e is SocketException || e is SocketTimeoutException

    /** Stops the download; what is here already is kept, for the next try. */
    fun cancelDownload() {
        downloading?.cancel()
    }

    /** Doesn't offer this version again; the next one is. */
    fun skip() {
        launch {
            val u = _state.value.update ?: return@launch
            prefs.edit { putString(SKIPPED, u.version) }
            drop()
        }
    }

    /** Takes back what was found: its download stops and its files go. */
    private suspend fun drop() {
        UpdateJob.cancelDownload(app)
        downloading?.let {
            it.cancel()
            it.join()
        }
        if (move(UpdateEvent.Dropped)) forget()
    }

    private fun forget() {
        prefs.edit { remove(FOUND).remove(READY_SUM) }
        files.clear()
        UpdateNotice.clear(app)
    }

    /** Remembers what a check found; a package of anything else goes. */
    private fun keep(found: Update?) {
        val had = kept()
        if (had != null && had.version != found?.version) forget()
        if (found != null) prefs.edit { putString(FOUND, found.write()) }
    }

    /** The app has to be allowed to install apps first: [allowPage] is where. */
    fun needsAllowing(): Boolean = UpdateInstaller.needsAllowing(app)

    fun allowPage(): Intent = UpdateInstaller.allowPage(app)

    /** Installs the downloaded version. Android ends the app for it. Only ever after a tap. */
    fun install() {
        launch {
            if (!move(UpdateEvent.Install)) return@launch
            val u = _state.value.update ?: return@launch
            val apk = files.apk(u)
            try {
                // It may have been on the disk for days since it was checked.
                if (!apk.isFile) throw UpdateError(UpdateProblem.Download)
                if (Checksum.of(apk) != prefs.getString(READY_SUM, null)) throw UpdateError(UpdateProblem.Checksum)
                UpdatePackage.problem(app, apk)?.let { throw UpdateError(it) }
                UpdateNotice.clear(app)
                installer.install(apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                broke(u, e)
            }
        }
    }

    /** What Android's installer says about [session]. */
    internal fun onResult(session: Int, status: Int, confirm: Intent?) {
        // About an install given up for a new one, or from before the app was ended.
        if (session != installer.session) return
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) _confirm.value = null
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> if (confirm != null && move(UpdateEvent.Asked)) _confirm.value = confirm
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> move(UpdateEvent.Stopped)
            else -> {
                Log.w(TAG, "Android did not install the update: $status")
                val u = _state.value.update ?: return
                launch { broke(u, UpdateError(UpdateInstaller.problemFor(status))) }
            }
        }
    }

    /** Android's window is open. */
    fun confirmOpened() {
        _confirm.value = null
    }

    companion object {
        /** Whether the Stable channel can be picked yet. */
        const val STABLE_AVAILABLE = false

        private const val TAG = "aeri"
        private const val AUTO = "auto"
        private const val WIFI_ONLY = "wifiOnly"
        private const val CHANNEL = "channel"
        private const val OLD_TEST_BUILDS = "testBuilds"
        private const val CHECKED_AT = "checkedAt"

        /** The newer version the last check found. */
        private const val LAST_VERSION = "runningVersion"
        private const val PREVIOUS_VERSION = "upgradeFrom"
        private const val FOUND = "found"

        /** The checksum of its package, once that is downloaded and checked. */
        private const val READY_SUM = "readySum"
        private const val SKIPPED = "skipped"

        /** The version that can't be installed over this one, whatever is tried. */
        private const val REFUSED = "refused"

        /** The version the notification was last about: it comes once. */
        private const val TOLD = "told"

        /** How long a version found while someone looks waits before the app gets it by itself. */
        private const val LOOKING_MS = 60 * 60 * 1000L

        /** Opens Settings › Updates: the notification's tap. */
        const val ACTION_OPEN = "io.github.grapedjuice.ytmrs.UPDATE"

        @Volatile private var instance: Updates? = null

        fun get(context: Context): Updates = instance ?: synchronized(this) {
            instance ?: Updates(context, YtmServices.build.version).also { instance = it }
        }
    }
}
