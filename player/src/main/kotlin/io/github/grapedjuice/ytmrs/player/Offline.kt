package io.github.grapedjuice.ytmrs.player

import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.C
import androidx.media3.common.util.NotificationUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.RequirementsWatcher
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/** Where a song's download is. */
enum class DownloadStatus { Queued, Downloading, Done, Failed }

/** A song's download as the UI shows it; [fraction] is 0 to 1 while downloading. */
data class DownloadState(val status: DownloadStatus, val fraction: Float = 0f)

/**
 * Songs downloaded for offline play. The files are kept in a cache of their own in the app's
 * private storage, keyed by video id, that nothing ever evicts; normal playback does not
 * write to it. Media3's download manager fetches them (two at a time, resuming after a
 * restart) through [ResolvingDownloader], and `downloads.json` ([index]) remembers what
 * each song is, so they list and play with no network.
 *
 * The cache can be read from any thread; the manager and [states] belong to the main thread.
 */
@OptIn(UnstableApi::class)
class Offline internal constructor(private val context: Context, private val services: YtmServices) {
    // Found on first use, off the main thread (the folder's lookup touches the disk).
    private val dir by lazy { File(context.filesDir, "downloads") }

    /** Media3's own database, one for every cache the app has: two on the same file would lock each other out. */
    internal val db by lazy { StandaloneDatabaseProvider(context) }

    /** The downloaded files. Opening it reads the disk: first touched off the main thread. */
    val cache: SimpleCache by lazy { SimpleCache(File(dir, "cache"), NoOpCacheEvictor(), db) }

    val index = DownloadIndex { File(dir, "downloads.json") }

    /** The albums, playlists and shows that were downloaded. */
    val lists = DownloadedLists { File(dir, "lists.json") }

    /** The account's liked songs, as last read. */
    val likedIds = LikedIds { File(dir, "liked.json") }

    /** Songs disliked on the account from this phone: YouTube Music has no list of them to read. */
    val dislikedIds = LikedIds { File(dir, "disliked.json") }

    /**
     * Songs the listener took off the phone while Smart downloads was on, and music videos that are
     * here as their song already, or whose song is not to be here: it doesn't bring them back.
     */
    val leftOut = LikedIds { File(dir, "smart_left_out.json") }

    /** Lists as loaded from the account: their records follow ([DownloadedListsJson.seen]). */
    fun seenLists(seen: List<DownloadedList>) {
        if (seen.isNotEmpty()) index.whenLoaded { lists.seen(seen, it) }
    }

    private fun pruneLists() = index.whenLoaded { lists.prune { index.entries.value.mapTo(HashSet()) { it.id } } }

    private val main = Handler(Looper.getMainLooper())
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())

    /** Each song's download, by video id. Updated on the main thread. */
    val states: StateFlow<Map<String, DownloadState>> = _states.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /** Whether [states] holds the downloads kept from before (read once, after the manager starts). */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _notMet = MutableStateFlow(0)

    /**
     * The download requirements the network does not meet now (Media3's `Requirements` flags),
     * 0 when downloads may run: on a network without internet, or off Wi-Fi with Wi-Fi only on,
     * they wait. See [waitingText].
     */
    val notMet: StateFlow<Int> = _notMet.asStateFlow()

    private val _removed = MutableStateFlow(0)

    /** Counts up each time a download's files are gone from the disk (sizes shown are stale until then). */
    val removed: StateFlow<Int> = _removed.asStateFlow()

    /** Whether there is a network: without one, only what is on the phone plays, downloaded or [played] before. */
    val online: StateFlow<Boolean> get() = services.online

    /** The songs kept whole from being played, by id ([SongCache.playable]). */
    val played: StateFlow<Set<String>> get() = services.songCache.playable

    /** The songs that played, or were made ready to, since the app started: one of them may be playing now. */
    val inUse: Set<String> get() = services.sounds.keys.toSet()

    private var managerMade: DownloadManager? = null

    private val _smartHeld = MutableStateFlow(false)

    /** There is no unmetered network: what Smart downloads fetches waits, whatever Wi-Fi only is set to. */
    val smartHeld: StateFlow<Boolean> = _smartHeld.asStateFlow()
    private var watcher: RequirementsWatcher? = null

    /** Media3's manager. Made on the main thread (its listeners run there). */
    val manager: DownloadManager
        @MainThread get() = managerMade ?: makeManager().also { managerMade = it }

    private fun makeManager(): DownloadManager {
        val m = DownloadManager(context, DefaultDownloadIndex(db), DownloaderFactory { request -> FailsAlone(ResolvingDownloader(request, this, services)) })
        m.maxParallelDownloads = AT_ONCE
        m.minRetryCount = 3
        m.requirements = requirements(services.playbackPrefs.wifiOnly.value)
        _notMet.value = m.notMetRequirements
        watcher = RequirementsWatcher(context, { _, notMet ->
            _smartHeld.value = notMet != 0
            holdSmart()
        }, requirements(wifiOnly = true)).also { _smartHeld.value = it.start() != 0 }
        m.addListener(object : DownloadManager.Listener {
            override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements, notMetRequirements: Int) {
                _notMet.value = notMetRequirements
                showWaiting()
            }

            override fun onInitialized(downloadManager: DownloadManager) {
                // Everything there is, finished ones too (the manager's own list has only the unfinished).
                Thread {
                    val all = HashMap<String, DownloadState>()
                    try {
                        downloadManager.downloadIndex.getDownloads().use { c ->
                            while (c.moveToNext()) stateOf(c.download)?.let { all[c.download.request.id] = it }
                        }
                    } catch (e: IOException) {
                        Log.w(TAG, "could not read the downloads: $e")
                    }
                    main.post {
                        _states.value = all + _states.value
                        _ready.value = true
                        pollSoon()
                    }
                }.start()
            }

            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                val id = download.request.id
                val s = stateOf(download)
                _states.value = if (s == null) _states.value - id else _states.value + (id to s)
                showWaiting()
                if (finalException != null) Log.w(TAG, "download of $id failed: ${finalException.toString().replace(URL, "<url>")}")
                pollSoon()
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                val id = download.request.id
                // Asked for again since it was removed (the removal lands later): it stays.
                _removed.value++
                if (_states.value[id]?.status == DownloadStatus.Queued) return
                _states.value = _states.value - id
                index.remove(id)
                pruneLists()
                showWaiting()
            }
        })
        // Android can start the download service by itself, on another network than last time.
        index.whenLoaded { main.post(::holdSmart) }
        return m
    }

    /** Stops what Smart downloads has not finished while [smartHeld], and lets it go on once not. */
    @MainThread
    private fun holdSmart() {
        val m = managerMade ?: return
        for (d in index.entries.value) if (d.auto && d.size == 0L) m.setStopReason(d.id, stopReason(auto = true))
    }

    private fun stopReason(auto: Boolean): Int = if (auto && _smartHeld.value) HELD else Download.STOP_REASON_NONE

    /**
     * While downloads wait for the network (Wi-Fi only and no Wi-Fi, or a network without
     * internet), a notification says so, unless the download service is up: its own
     * notification says it then, and one is enough. Those of Smart downloads wait in silence:
     * nobody asked for them just now.
     */
    @MainThread
    internal fun showWaiting() {
        val nm = NotificationManagerCompat.from(context)
        val waiting = waitingText(_notMet.value)
        val n = _states.value.count { (id, s) -> (s.status == DownloadStatus.Queued || s.status == DownloadStatus.Downloading) && index[id]?.auto != true }
        if (waiting == null || n == 0 || DownloadsService.up) {
            nm.cancel(WAITING_ID)
            return
        }
        if (!nm.areNotificationsEnabled()) return
        NotificationUtil.createNotificationChannel(context, DownloadsService.CHANNEL, R.string.downloads_channel, 0, NotificationUtil.IMPORTANCE_LOW)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notice = NotificationCompat.Builder(context, DownloadsService.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(waiting))
            .setContentText(context.resources.getQuantityString(R.plurals.songs_to_download, n, n))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .build()
        try {
            nm.notify(WAITING_ID, notice)
        } catch (_: SecurityException) {
        }
    }

    /** Progress is not pushed: read it every so often while something downloads. */
    private val poll = object : Runnable {
        override fun run() {
            val m = managerMade ?: return
            val now = m.currentDownloads
            if (now.isEmpty()) return
            val next = _states.value.toMutableMap()
            for (d in now) stateOf(d)?.let { next[d.request.id] = it }
            _states.value = next
            if (now.any { it.state == Download.STATE_DOWNLOADING }) main.postDelayed(this, POLL_MS)
        }
    }

    private fun pollSoon() {
        main.removeCallbacks(poll)
        main.postDelayed(poll, POLL_MS)
    }

    /**
     * Downloads [tracks] (once each, whatever list asks), as part of [listId] when given. [auto]:
     * Smart downloads asks, not the listener, and only an unmetered network will do.
     */
    @MainThread
    fun download(tracks: List<Track>, listId: String? = null, auto: Boolean = false) {
        if (!auto) own(tracks)
        val format = services.playbackPrefs.downloadFormat.value
        val data = requestData(format, services.playbackPrefs.downloadQuality.value)
        val now = System.currentTimeMillis()
        tracks.distinctBy { it.id }.forEachIndexed { i, t ->
            if (_states.value[t.id]?.status == DownloadStatus.Done) return@forEachIndexed
            // Each a millisecond apart, so the list keeps its order newest first.
            index.add(t, listId, now - i, auto)
            val request = DownloadRequest.Builder(t.id, ChunkedDataSource.uriFor(t.id))
                .setCustomCacheKey(t.id)
                .setData(data.toByteArray())
                .build()
            _states.value = _states.value + (t.id to DownloadState(DownloadStatus.Queued))
            DownloadService.sendAddDownload(context, DownloadsService::class.java, request, stopReason(index[t.id]?.auto == true), false)
        }
        showWaiting()
    }

    /** The listener wants [tracks] downloaded: those here already are theirs from now on, not Smart downloads'. */
    @MainThread
    fun own(tracks: List<Track>) {
        val ids = tracks.mapTo(HashSet()) { it.id }
        index.own(ids)
        leftOut.remove(ids)
    }

    /** The listener takes the songs out of the downloads: their files go, and Smart downloads doesn't fetch them again. */
    @MainThread
    fun remove(ids: Collection<String>) {
        if (services.playbackPrefs.smartDownloads.value) leftOut.add(ids.flatMap { index[it]?.names ?: listOf(it) })
        drop(ids)
    }

    /** Does what [plan] says, but for songs that became the listener's own since it was made. */
    @MainThread
    fun smart(plan: SmartDownloads.Plan) {
        val gone = plan.drop.mapNotNull { index[it] }.filter { it.auto }
        val own = index.entries.value.filter { !it.auto }.flatMapTo(HashSet()) { it.names }
        // Which song a video is kept as is forgotten with it, so it would be fetched again.
        leftOut.add(gone.filter { d -> d.id in plan.leaveOut || d.names.any { it in own } }.map { it.id })
        drop(gone.map { it.id })
        if (plan.fetch.isNotEmpty()) download(plan.fetch, auto = true)
    }

    /**
     * Smart downloads was turned off: the songs it fetched go, or are the listener's own from now on
     * ([keep]). Those not complete yet go either way.
     */
    @MainThread
    fun endSmart(keep: Boolean) {
        val (stay, go) = index.entries.value.filter { it.auto }.partition { keep && it.size > 0 }
        index.own(stay.mapTo(HashSet()) { it.id })
        drop(go.map { it.id })
        leftOut.clear()
    }

    /** Takes the songs out of the downloads: their files go. */
    @MainThread
    private fun drop(ids: Collection<String>) {
        for (id in ids) {
            _states.value = _states.value - id
            index.remove(id)
            try {
                DownloadService.sendRemoveDownload(context, DownloadsService::class.java, id, false)
            } catch (_: IllegalStateException) {
                // Not from the background, where uploads may still be going one by one: it goes without the service.
                manager.removeDownload(id)
            }
        }
        pruneLists()
        showWaiting()
    }

    /** Stops the downloads not finished yet among [ids] (all of them when null); finished ones stay. */
    @MainThread
    fun cancel(ids: Collection<String>? = null) {
        val running = managerMade?.currentDownloads.orEmpty().filter { it.state != Download.STATE_COMPLETED }.map { it.request.id }
        val pending = _states.value.filter { (_, s) -> s.status != DownloadStatus.Done }.keys + running
        drop(if (ids == null) pending else pending.filter { it in ids }.toSet())
    }

    /** Every download goes, and any file left without one. */
    @MainThread
    fun removeAll() {
        _states.value = emptyMap()
        showWaiting()
        index.clear()
        lists.clear()
        DownloadService.sendRemoveAllDownloads(context, DownloadsService::class.java, false)
    }

    @MainThread
    fun setWifiOnly(on: Boolean) {
        val m = managerMade ?: return
        m.requirements = requirements(on)
        _notMet.value = m.notMetRequirements
        showWaiting()
    }

    /** Starts the downloads left from last time (the manager picks them up from its database). */
    @MainThread
    fun resume() {
        manager
        // The network may be another than last time: what has to wait for Wi-Fi is told so before anything runs.
        index.whenLoaded {
            main.post {
                holdSmart()
                try {
                    DownloadService.start(context, DownloadsService::class.java)
                } catch (e: IllegalStateException) {
                    // Not allowed from the background: they resume when the app is next opened.
                    Log.w(TAG, "could not start the downloads service: $e")
                }
            }
        }
    }

    /**
     * The song's complete file, to play with no network: its entry, when the whole file is in
     * the cache. Null for a song not downloaded (or not finished). A music video kept as its song
     * is that song's download too ([DownloadIndex.playing]), and left out where the song is not
     * to play ([keptSongPlays]). Any thread.
     */
    fun playable(id: String): Downloaded? = index.playing(id, ::whole)

    private fun whole(entry: Downloaded): Boolean {
        if (!keptSongPlays(entry.song, services.jam.active, services.playbackPrefs.hideExplicit.value)) return false
        val c = cache
        val length = ContentMetadata.getContentLength(c.getContentMetadata(entry.id))
        return length > 0 && c.isCached(entry.id, 0, length)
    }

    /** Bytes the downloads take. Off the main thread. */
    fun bytes(): Long = cache.cacheSpace

    private fun stateOf(d: Download): DownloadState? = when (d.state) {
        Download.STATE_QUEUED, Download.STATE_RESTARTING, Download.STATE_STOPPED -> DownloadState(DownloadStatus.Queued)
        Download.STATE_DOWNLOADING -> DownloadState(DownloadStatus.Downloading, (d.percentDownloaded / 100f).takeIf { it in 0f..1f } ?: 0f)
        Download.STATE_COMPLETED -> DownloadState(DownloadStatus.Done, 1f)
        Download.STATE_FAILED -> DownloadState(DownloadStatus.Failed)
        else -> null
    }

    companion object {
        private const val TAG = "aeri"

        /** Songs downloaded at once, as the desktop app does. */
        const val AT_ONCE = 2
        private const val POLL_MS = 700L

        /** Why Media3 holds a download of Smart downloads: no unmetered network. */
        private const val HELD = 1

        /** The "waiting for Wi-Fi" notification's id (the service's own is [DownloadsService.NOTIFICATION_ID]). */
        private const val WAITING_ID = 2002

        /** URLs left out of logs: stream URLs are personal (and expire anyway). */
        private val URL = Regex("""https?://\S+""")

        /** What downloads wait for, given [notMet]: Wi-Fi, a working network, or nothing (null). */
        @StringRes
        fun waitingText(notMet: Int): Int? = when {
            notMet == 0 -> null
            notMet and Requirements.NETWORK_UNMETERED != 0 -> R.string.download_waiting_wifi
            else -> R.string.download_waiting_network
        }

        /**
         * What the network must be for downloads to run: Wi-Fi (an unmetered network) with Wi-Fi only
         * on, else any network with internet. The manager holds the downloads back while it is not
         * so (those in flight too: they stop and start again once it is) and runs them when it is.
         */
        fun requirements(wifiOnly: Boolean) = Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

        /** A download request's data: the format it is kept as and the quality it is fetched in (older ones hold the format alone). */
        fun requestData(format: DownloadFormat, quality: Quality): String = "${format.name}:${quality.name}"

        /** The format and quality of a request's [data]. */
        fun parseRequestData(data: String): Pair<DownloadFormat, Quality> {
            val format = DownloadFormat.entries.firstOrNull { it.name == data.substringBefore(':') } ?: DownloadFormat.Aac
            val quality = Quality.entries.firstOrNull { it.name == data.substringAfter(':', "") } ?: Quality.Standard
            return format to quality
        }
    }
}

/**
 * Downloads a song through [song] so that one that breaks fails alone: Media3 catches exceptions
 * only, and an [Error] (out of memory, a stack too deep) would end the app, and again at every
 * start, with the song still unfinished.
 */
@OptIn(UnstableApi::class)
internal class FailsAlone(private val song: Downloader) : Downloader by song {
    override fun download(progressListener: Downloader.ProgressListener?) {
        try {
            song.download(progressListener)
        } catch (e: Error) {
            // Not an IOException, so the manager fails it now instead of retrying. The message names
            // what broke: our own log line has only that.
            throw IllegalStateException("the download broke: $e", e)
        }
    }
}

/**
 * Downloads one song: resolves its file (never HLS), then reads it in ranged pieces through
 * [ChunkedDataSource], the reader playback uses (403s refresh the URL), into the downloads
 * cache under the video id. A download that resumes gets a fresh URL: the file must be the
 * same size and itag, or what was kept is thrown away and it starts over. A music video with a song
 * version keeps that song's audio, under the video's own id ([downloadSong]).
 */
@OptIn(UnstableApi::class)
internal class ResolvingDownloader(
    private val request: DownloadRequest,
    private val offline: Offline,
    private val services: YtmServices,
) : Downloader {
    @Volatile private var writer: CacheWriter? = null
    @Volatile private var cancelled = false

    /** Times High was asked for again ([holdsBack]): the manager's retries are of this same downloader. */
    private var askedAgain = 0

    override fun download(progressListener: Downloader.ProgressListener?) {
        val id = request.id
        val (format, quality) = Offline.parseRequestData(String(request.data))
        // The list may still be being read, after a restart.
        runBlocking { offline.index.loaded() }
        val listed = offline.index[id]?.track
        val song = listed?.let { runBlocking { songFor(it) } }
        // What the audio is asked for by; it is still kept under [id].
        val track = song ?: listed
        val audioId = song?.id ?: id
        if (external(id, track, song, quality, progressListener)) return
        val asked = QualityRules.download(quality, format)
        // The account's own upload is asked for as the account.
        val uploaded = track?.uploaded == true
        var resolved = resolve(audioId, asked, uploaded)
        // Before the cache is touched: what is there of a High file stays for the next answer.
        while (holdsBack(asked, resolved.provisional, askedAgain)) {
            askedAgain++
            // On the manager's thread for this download, which it interrupts when it cancels: that ends the wait.
            runBlocking { delay(HIGH_WAIT_MS) }
            resolved = resolve(audioId, asked, uploaded)
        }
        val s = resolved.stream
        val cache = offline.cache
        // What was kept of another file (a provider's, or the video's own for its song's) is no part of this one.
        val from = songMark(song)
        val kept = cache.getContentMetadata(id)
        if (otherFile(kept.get(FROM, null as String?), from, ContentMetadata.getContentLength(kept), s.size, kept.get(ITAG, -1L), s.itag)) {
            startOver(cache, id, from)
        }
        cache.applyContentMetadataMutations(id, ContentMetadataMutations().set(ITAG, s.itag.toLong()))
        val stream = FileStream(audioId, resolved.source, s.url, s.size, s.userAgent) {
            runBlocking { services.resolver.refresh(audioId, resolved.source, s.size, resolved.want).url }
        }
        try {
            keep(id, ChunkedDataSource(services.http, stream), progressListener)
        } catch (e: StreamRefused) {
            // As playback does: the next try asks another client.
            services.resolver.noteRefusal(e.videoId, e.source)
            throw e
        }
        // A network that cuts files off would leave a short one: it does not count as downloaded.
        if (!cache.isCached(id, 0, s.size)) throw IOException("the file of $id came out short")
        offline.index.finish(id, s.mimeType.substringBefore(';'), s.size, s.loudnessDb, song = song)
    }

    private fun resolve(audioId: String, asked: Want, uploaded: Boolean): Resolved.File = try {
        runBlocking { services.resolver.resolveFile(audioId, asked, uploaded) }
    } catch (e: NeedsAccount) {
        // Signed out, asking again won't help: not an IOException, so the manager fails it
        // now instead of retrying.
        throw IllegalStateException("${request.id} needs the account", e)
    } catch (e: IOException) {
        throw e
    } catch (e: InterruptedException) {
        throw e
    } catch (e: Exception) {
        throw IOException("could not resolve ${request.id}", e)
    }

    /** The song [track] is downloaded as ([downloadSong]), once what that goes by is read. */
    private suspend fun songFor(track: Track): Track? {
        if (!track.musicVideo) return null
        // Premium, asked of the account, decides how the song is looked up.
        services.accountLoaded.await()
        services.lists.loaded.await()
        services.playbackPrefs.loaded.await()
        return downloadSong(track, services.lists.playSongs.on.value, services.playbackPrefs.hideExplicit.value, services.songVersions)
    }

    /** Reads all of [source] into the cache as [id]'s file, after what is there of it already. */
    private fun keep(id: String, source: DataSource, progressListener: Downloader.ProgressListener?) {
        val spec = DataSpec.Builder().setUri(ChunkedDataSource.uriFor(id)).setKey(id).build()
        val into = CacheDataSource(offline.cache, source)
        val w = CacheWriter(into, spec, null) { length, cached, _ ->
            progressListener?.onProgress(length, cached, if (length > 0) cached * 100f / length else C.PERCENTAGE_UNSET.toFloat())
        }
        writer = w
        if (cancelled) throw InterruptedException()
        try {
            w.cache()
        } catch (e: Error) {
            // The writer closes it after exceptions only: left open, the song's place in the cache stays locked.
            DataSourceUtil.closeQuietly(into)
            throw e
        }
    }

    /**
     * Downloads the song from an audio provider that has it: another file of it when one fails.
     * False when it is left to YouTube. [track] is what is asked for, [song] when that is the
     * song of the music video [id].
     */
    private fun external(id: String, track: Track?, song: Track?, quality: Quality, progressListener: Downloader.ProgressListener?): Boolean {
        if (services.audio.none || track == null) return false
        val cache = offline.cache
        while (true) {
            val audio = runBlocking { services.audio.download(AudioRequest(track, AudioRequest.Purpose.Download, quality)) } ?: return false
            // Only the very same file goes on where it stopped.
            val from = "${audio.provider}:${audio.key}"
            if (cache.getContentMetadata(id).get(FROM, null as String?) != from) startOver(cache, id, from)
            try {
                keep(id, ExternalDataSource(services.http, ExternalStream(track, audio, services.audio[audio.provider])), progressListener)
                val size = ContentMetadata.getContentLength(cache.getContentMetadata(id))
                if (size <= 0 || !cache.isCached(id, 0, size)) throw ExternalFailed(track, audio, IOException("the file came out short"))
                offline.index.finish(id, "audio/${audio.container ?: audio.codec ?: "*"}", size, audio.loudnessDb, audio.provider, song)
                services.audio[audio.provider]?.saved(track, audio)
                return true
            } catch (e: ExternalFailed) {
                startOver(cache, id, null)
                services.audio.failed(e)
            }
        }
    }

    /** Empties [id]'s place in the cache, for a file [from] a provider or of its song ([songMark]), or YouTube's own (null). */
    private fun startOver(cache: SimpleCache, id: String, from: String?) {
        cache.removeResource(id)
        val marks = ContentMetadataMutations().remove(ContentMetadata.KEY_CONTENT_LENGTH).remove(ITAG)
        cache.applyContentMetadataMutations(id, if (from == null) marks.remove(FROM) else marks.set(FROM, from))
    }

    override fun cancel() {
        cancelled = true
        writer?.cancel()
    }

    override fun remove() {
        offline.cache.removeResource(request.customCacheKey ?: request.id)
    }

    private companion object {
        /** Whose file the bytes kept under an id are: a provider's or its song's; not there for YouTube's own. */
        const val FROM = ContentMetadata.KEY_CUSTOM_PREFIX + "from"

        /** The itag of YouTube's file the bytes are of. */
        const val ITAG = ContentMetadata.KEY_CUSTOM_PREFIX + "itag"
    }
}
