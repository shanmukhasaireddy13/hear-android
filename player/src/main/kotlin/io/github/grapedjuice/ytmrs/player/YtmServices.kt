package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.PlayerScript
import io.github.grapedjuice.ytmrs.innertube.StreamResolver
import io.github.grapedjuice.ytmrs.innertube.WebCache
import io.github.grapedjuice.ytmrs.innertube.YtLocale
import io.github.grapedjuice.ytmrs.innertube.defaultHttpClient
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.player.elsewhere.Elsewhere
import io.github.grapedjuice.ytmrs.player.link.LinkSession
import io.github.grapedjuice.ytmrs.player.link.linkKinds
import io.github.grapedjuice.ytmrs.player.releases.Releases
import io.github.grapedjuice.ytmrs.player.sources.Sources
import io.github.grapedjuice.ytmrs.player.transfer.SpotifySignIn
import io.github.grapedjuice.ytmrs.solver.QuickJsSolver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import io.github.grapedjuice.ytmrs.innertube.evictConnections
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The process-wide API client, stream resolver and HTTP client, shared by the UI and the
 * playback service so both use one connection pool and one visitor ID.
 */
class YtmServices private constructor(context: Context) {
    val http: OkHttpClient = defaultHttpClient()
    val api: InnerTube = InnerTube(http, FileCache { File(context.filesDir, "ytmapi.json") })

    /** The player script's current version, solved with in QuickJS: for the signed-in clients whose URLs need it. */
    val scripts: PlayerScript = PlayerScript(http, QuickJsSolver(context))
    val resolver: StreamResolver = StreamResolver(api, scripts = scripts)

    /** Where songs' audio is looked for before YouTube. Nowhere, until something adds itself. */
    internal val audio: AudioProviders = AudioProviders(log = { android.util.Log.w("aeri", it) })
    val queueSettings: QueueSettings = QueueSettings(context)
    val playbackPrefs: PlaybackPrefs = PlaybackPrefs(context)
    val notificationPrefs: NotificationPrefs by lazy { NotificationPrefs(context) }

    /** Songs and artists hidden from their menus. */
    val hidden: HiddenStore = HiddenStore(context)

    /** What lists leave out or dim. */
    val lists: ListPrefs = ListPrefs(context)

    /** The songs music videos play as. */
    val songVersions: SongVersions = SongVersions(this)

    val soundPrefs: SoundPrefs = SoundPrefs(context, playbackPrefs.eqParams)

    /** Songs remembered with a sound of their own. */
    val soundMemory: SoundMemory by lazy { SoundMemory(playbackPrefs, soundPrefs) { context.filesDir } }

    /** Where the music comes out: each output can keep an equalizer. */
    val outputs: OutputWatch by lazy { OutputWatch(context) { soundMemory.output(it) } }

    /** Equalizer curves for headphones, by model. */
    val headphoneCurves: HeadphoneCurves by lazy { HeadphoneCurves(http) { File(context.cacheDir, "headphones") } }

    /** What played on this phone. */
    val history: History = History { File(context.filesDir, "history.json") }

    /** Every play on this phone: when, how much of it was heard and how it ended. */
    val listening: Listening = Listening(context, history)

    /** Finds what links to other music services name. */
    val elsewhere: Elsewhere by lazy { Elsewhere(http, api) }

    /** Where long songs and episodes were left. */
    val resume: ResumeStore by lazy { ResumeStore { File(context.filesDir, "resume_points.json") } }

    /** New releases from the artists the account follows. */
    val releases: Releases by lazy { Releases(context, this) }

    /** Songs from this phone on their way to the account's uploads. */
    val uploader: Uploader by lazy { Uploader(context, this) }

    /** Songs downloaded for offline play. */
    val offline: Offline = Offline(context, this)

    /** The listener's library, when the app gave one ([libraryOf]). */
    val library: AppLibrary? by lazy { libraryOf?.invoke(context) }

    /** How songs are played: what is kept of them, what is skipped, how one runs into the next. */
    val playingPrefs: PlayingPrefs = PlayingPrefs(context)

    /** What one player found out about the next song's stream, for the one that takes over from it in a crossfade. */
    internal val handoff = StreamHandoff<io.github.grapedjuice.ytmrs.innertube.Resolved>(android.os.SystemClock::elapsedRealtime)

    /** The stream of the song a computer plays, for the player to have should that move here. */
    internal val ahead = StreamHandoff<io.github.grapedjuice.ytmrs.innertube.Resolved>(android.os.SystemClock::elapsedRealtime)

    /** Songs that were played, kept so playing one again doesn't download it again. */
    @androidx.annotation.OptIn(UnstableApi::class)
    val songCache: SongCache = SongCache(context, this) { offline.db }

    /** The queue something else was just played in place of, for Undo. */
    val lastQueue: LastQueue = LastQueue()

    /** Playback that stopped by itself, to tell the listener why. */
    val stops: PlaybackStops = PlaybackStops()

    /** A part of the playing song on repeat. */
    val abRepeat: AbRepeat = AbRepeat()

    /** Parts of music videos that aren't music, and skipping them. */
    val partSkips: PartSkips = PartSkips(http)

    /** The signed-in session's encrypted file. */
    val vault: SessionVault = SessionVault(context)

    /** Plays sent to Last.fm and ListenBrainz, for whichever is connected. */
    val scrobbler: Scrobbler = Scrobbler(http, { context.filesDir }, SecretVault(context), build.version, build.lastFm)

    /** The user's own audio sources, asked for a song before YouTube is. */
    val sources: Sources = Sources(context, http, build.version, SecretVault(context), audio) { isMetered() }

    /** The sign-in to Spotify, for bringing playlists in from there. */
    val spotify: SpotifySignIn = SpotifySignIn(SecretVault(context))

    /** Updating the app from its releases. */
    val updates: Updates = Updates.get(context)

    /** Done once the saved session (if any) is read and in use: wait for it before the first API call. */
    val accountLoaded = CompletableDeferred<Unit>()

    private val _accountFound = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Counts up when the saved session is read only after [accountLoaded]: the app was signed out until then. */
    val accountFound: kotlinx.coroutines.flow.StateFlow<Int> = _accountFound

    /** The saved session has not been read yet, and nobody signed in or out since. Used in [scope] only. */
    private var accountUnread = true
    private var readingAccount = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Each resolved song's loudness against YouTube's target, in dB (for normalization). */
    val loudness = ConcurrentHashMap<String, Float>()

    /** Where each resolved song's audio is from. */
    internal val sounds = ConcurrentHashMap<String, SoundStart>()

    private val _sound = kotlinx.coroutines.flow.MutableStateFlow<SoundInfo?>(null)

    /** What the playing song's audio is, or null while its file isn't open. */
    val sound: kotlinx.coroutines.flow.StateFlow<SoundInfo?> = _sound

    internal fun setSound(info: SoundInfo?) {
        _sound.value = info
    }

    private val _networkReturns = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Counts up each time a network becomes the default one (at start, and when it comes back): images that failed load again. */
    val networkReturns: kotlinx.coroutines.flow.StateFlow<Int> = _networkReturns

    private val _online = kotlinx.coroutines.flow.MutableStateFlow(true)

    /** Whether there is a default network (songs that are on the phone still play without one). */
    val online: kotlinx.coroutines.flow.StateFlow<Boolean> = _online

    private val _waitingForNetwork = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Playback is held up by the network and goes on by itself once it is back (set by the playback service). */
    val waitingForNetwork: kotlinx.coroutines.flow.StateFlow<Boolean> = _waitingForNetwork

    internal fun setWaitingForNetwork(on: Boolean) {
        _waitingForNetwork.value = on
    }

    /** Called on the playback thread when a song's loudness becomes known. */
    @Volatile var onLoudness: ((String) -> Unit)? = null

    /** Runs on the main thread; the playback service attaches its player. */
    val sleepTimer: SleepTimer = run {
        val main = Handler(Looper.getMainLooper())
        SleepTimer(now = { SystemClock.elapsedRealtime() }, fade = { soundPrefs.sleepFade.value }, finish = { soundPrefs.sleepFinish.value }) { delay, block ->
            val r = Runnable(block)
            main.postDelayed(r, delay)
            ({ main.removeCallbacks(r) })
        }
    }

    /** When the account's queue was last asked for (seconds on the monotonic clock), process-wide: [QueueAdopt.due]. */
    @Volatile var queueCheckedAt: Double? = null

    /** Runs (on the main thread) when a jam starts or ends: the playback service keeps itself up while in one. */
    @Volatile var onJamChanged: (() -> Unit)? = null

    /** Listen together: the room this phone is in, if any. */
    val jam: JamSession = JamSession(http, { playbackPrefs.hideExplicit.value }, { onJamChanged?.invoke() }, { queueSettings.source.value = null }, { casting.active })

    /** Playing on speakers and TVs. */
    val casting: Casting by lazy { Casting(context, this) }

    /** Aeri on the computers this phone is paired with. */
    val link: LinkSession = LinkSession(context, SecretVault(context), build.version) { linkKinds(this, it) }

    // Above the block below: what that block sets up can ask for it from another thread.
    private val connectivity by lazy { context.getSystemService(android.net.ConnectivityManager::class.java) }

    init {
        watchNetwork(context)
        val l = context.resources.configuration.locales[0]
        api.locale = YtLocale.fromSystem(l.language, l.country, l.script)
        // Cookies Google replaced go to the vault at once (one write at a time, in order). A save
        // that comes after a sign-out (or a newer session) is dropped, so the file stays gone.
        api.onSessionUpdated = { s -> scope.launch { if (api.account === s) vault.save(s) } }
        scope.launch {
            try {
                readAccount()
            } finally {
                accountLoaded.complete(Unit)
            }
        }
        // The downloads' files are read from disk once, before a song asks whether it is one.
        scope.launch { offline.cache }
        // The download manager lives on the main thread.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch { playbackPrefs.wifiOnly.collect { offline.setWifiOnly(it) } }
        // The quality is picked for each song as it resolves: by the setting, and by whether the
        // phone is on a metered network (mobile data) then.
        resolver.wantNow = { QualityRules.want(playbackPrefs.streamQuality(isMetered())) }
        // A jam plays one song for everyone: no sleep timer in it, however it started (as on the desktop).
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            jam.state.collect { sleepTimer.followJam(it.active) }
        }
    }

    /** Reads the saved session, a few times when the Keystore fails. Runs in [scope], which a wait leaves free. */
    private suspend fun readAccount() {
        if (!accountUnread || readingAccount) return
        readingAccount = true
        try {
            readUntilKnown {
                // Signed in or out while waiting: that stands.
                if (!accountUnread) return@readUntilKnown true
                val s = when (val r = vault.load()) {
                    Stored.Unreadable -> return@readUntilKnown false
                    Stored.None -> null
                    is Stored.Found -> r.value
                }
                accountUnread = false
                api.account = s
                if (s != null && accountLoaded.isCompleted) _accountFound.value++
                true
            }
        } finally {
            readingAccount = false
        }
    }

    /** The app came into view: saved sign-ins, and the list of sources, are tried again if they could not be read. */
    fun retrySignIns() {
        scope.launch { readAccount() }
        scrobbler.retry()
        sources.list.retry()
    }

    /** Whether the network in use is metered (mobile data, or a Wi-Fi marked so). Unknown counts as unmetered. */
    fun isMetered(): Boolean = connectivity?.isActiveNetworkMetered ?: false

    /**
     * Connections opened on a network that went away hang until they time out: drop them
     * whenever the default network comes, goes or changes, so the next request opens a fresh one.
     */
    private fun watchNetwork(context: Context) {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        _online.value = cm.activeNetwork != null
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            private var last: android.net.Network? = null

            override fun onAvailable(network: android.net.Network) {
                if (network != last) http.evictConnections()
                last = network
                _online.value = true
                _networkReturns.value++
                // A jam waiting to join again tries now.
                Handler(Looper.getMainLooper()).post { jam.networkBack() }
            }

            override fun onLost(network: android.net.Network) {
                http.evictConnections()
                // The default network gone with none in its place (another one is announced by onAvailable).
                if (network == last) {
                    last = null
                    _online.value = false
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            // Too many callbacks already: the app goes on without knowing.
        }
    }

    /** Signs in with [s] (saved first); false when it could not be saved. */
    suspend fun signIn(s: Session): Boolean = withContext(scope.coroutineContext) {
        val saved = vault.save(s)
        accountUnread = false
        api.account = s
        api.signedOutSeen = false
        saved
    }

    /** Signs out: the session and its file go. */
    suspend fun signOut() = withContext(scope.coroutineContext) {
        accountUnread = false
        api.account = null
        api.signedOutSeen = false
        vault.clear()
    }

    /** The cache file, found only when first read (off the main thread, from an API call). */
    private class FileCache(path: () -> File) : WebCache {
        private val file by lazy(path)
        override fun load(): String? = runCatching { file.readText() }.getOrNull()
        override fun save(value: String) {
            try {
                file.writeText(value)
            } catch (_: java.io.IOException) {
            }
        }
    }

    /** What the app tells this module about its build. */
    class Build(
        /** The app's version name. */
        val version: String = "",
        /** The Last.fm API key and secret this build was given, if any. */
        val lastFm: Pair<String, String>? = null,
    )

    companion object {
        @Volatile private var instance: YtmServices? = null

        /** The services if the app has them up already. */
        internal val running: YtmServices? get() = instance

        /** Set by the app before anything else starts. */
        @Volatile var build: Build = Build()

        /**
         * Makes the media session's cover loader from the plain network one, when the app has
         * its own (set before any service starts). Null: covers load straight from the network.
         */
        @UnstableApi
        @Volatile var artworkLoader: ((Context, BitmapLoader) -> BitmapLoader)? = null

        /** Gives the library the app keeps, for the notification, the widgets and the car (set before any service starts). */
        @Volatile var libraryOf: ((Context) -> AppLibrary)? = null

        /** Runs (on the main thread) when [PlayingNowStore] has something new: the app draws its widgets again. */
        @Volatile var onPlayingNow: ((Context) -> Unit)? = null

        fun get(context: Context): YtmServices = instance ?: synchronized(this) {
            instance ?: YtmServices(context.applicationContext).also { instance = it }
        }
    }
}
