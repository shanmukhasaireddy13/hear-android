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
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.Track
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

    private var managerMade: DownloadManager? = null

    /** Media3's manager. Made on the main thread (its listeners run there). */
    val manager: DownloadManager
        @MainThread get() = managerMade ?: makeManager().also { managerMade = it }

    private fun makeManager(): DownloadManager {
        val m = DownloadManager(context, DefaultDownloadIndex(db), DownloaderFactory { request -> ResolvingDownloader(request, this, services) })
        m.maxParallelDownloads = AT_ONCE
        m.minRetryCount = 3
        m.requirements = requirements(services.playbackPrefs.wifiOnly.value)
        _notMet.value = m.notMetRequirements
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
                showWaiting()
            }
        })
        return m
    }

    /**
     * While downloads wait for the network (Wi-Fi only and no Wi-Fi, or a network without
     * internet), a notification says so, unless the download service is up: its own
     * notification says it then, and one is enough.
     */
    @MainThread
    internal fun showWaiting() {
        val nm = NotificationManagerCompat.from(context)
        val waiting = waitingText(_notMet.value)
        val n = _states.value.values.count { it.status == DownloadStatus.Queued || it.status == DownloadStatus.Downloading }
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

    /** Downloads [tracks] (once each, whatever list asks), as part of [listId] when given. */
    @MainThread
    fun download(tracks: List<Track>, listId: String? = null) {
        val format = services.playbackPrefs.downloadFormat.value
        val data = requestData(format, services.playbackPrefs.downloadQuality.value)
        val now = System.currentTimeMillis()
        tracks.distinctBy { it.id }.forEachIndexed { i, t ->
            if (_states.value[t.id]?.status == DownloadStatus.Done) return@forEachIndexed
            // Each a millisecond apart, so the list keeps its order newest first.
            index.add(t, listId, now - i)
            val request = DownloadRequest.Builder(t.id, ChunkedDataSource.uriFor(t.id))
                .setCustomCacheKey(t.id)
                .setData(data.toByteArray())
                .build()
            _states.value = _states.value + (t.id to DownloadState(DownloadStatus.Queued))
            DownloadService.sendAddDownload(context, DownloadsService::class.java, request, false)
        }
        showWaiting()
    }

    /** Takes the songs out of the downloads: their files go. */
    @MainThread
    fun remove(ids: Collection<String>) {
        for (id in ids) {
            _states.value = _states.value - id
            index.remove(id)
            DownloadService.sendRemoveDownload(context, DownloadsService::class.java, id, false)
        }
        showWaiting()
    }

    /** Stops the downloads not finished yet among [ids] (all of them when null); finished ones stay. */
    @MainThread
    fun cancel(ids: Collection<String>? = null) {
        val running = managerMade?.currentDownloads.orEmpty().filter { it.state != Download.STATE_COMPLETED }.map { it.request.id }
        val pending = _states.value.filter { (_, s) -> s.status != DownloadStatus.Done }.keys + running
        remove(if (ids == null) pending else pending.filter { it in ids }.toSet())
    }

    /** Every download goes, and any file left without one. */
    @MainThread
    fun removeAll() {
        _states.value = emptyMap()
        showWaiting()
        index.clear()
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
        try {
            DownloadService.start(context, DownloadsService::class.java)
        } catch (e: IllegalStateException) {
            // Not allowed from the background: they resume when the app is next opened.
            Log.w(TAG, "could not start the downloads service: $e")
        }
    }

    /**
     * The song's complete file, to play with no network: its entry, when the whole file is in
     * the cache. Null for a song not downloaded (or not finished). Any thread.
     */
    fun playable(id: String): Downloaded? {
        val entry = index[id] ?: return null
        val c = cache
        val length = ContentMetadata.getContentLength(c.getContentMetadata(id))
        if (length <= 0 || !c.isCached(id, 0, length)) return null
        return entry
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
 * Downloads one song: resolves its file (never HLS), then reads it in ranged pieces through
 * [ChunkedDataSource], the reader playback uses (403s refresh the URL), into the downloads
 * cache under the video id. A download that resumes gets a fresh URL: the file must be the
 * same size, or what was kept is thrown away and it starts over.
 */
@OptIn(UnstableApi::class)
internal class ResolvingDownloader(
    private val request: DownloadRequest,
    private val offline: Offline,
    private val services: YtmServices,
) : Downloader {
    @Volatile private var writer: CacheWriter? = null
    @Volatile private var cancelled = false

    override fun download(progressListener: Downloader.ProgressListener?) {
        val id = request.id
        val (format, quality) = Offline.parseRequestData(String(request.data))
        if (external(id, quality, progressListener)) return
        val asked = QualityRules.download(quality, format)
        // The account's own upload is asked for as the account.
        val uploaded = offline.index[id]?.track?.uploaded == true
        val resolved = try {
            runBlocking { services.resolver.resolveFile(id, asked, uploaded) }
        } catch (e: NeedsAccount) {
            // Signed out, asking again won't help: not an IOException, so the manager fails it
            // now instead of retrying.
            throw IllegalStateException("$id needs the account", e)
        } catch (e: IOException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw IOException("could not resolve $id", e)
        }
        val s = resolved.stream
        val cache = offline.cache
        // What was kept of another provider's file is no part of this one.
        if (cache.getContentMetadata(id).get(FROM, null as String?) != null) startOver(cache, id, null)
        val known = ContentMetadata.getContentLength(cache.getContentMetadata(id))
        if (known != C.LENGTH_UNSET.toLong() && known != s.size) cache.removeResource(id)
        val stream = FileStream(id, resolved.source, s.url, s.size, s.userAgent) {
            runBlocking { services.resolver.refresh(id, resolved.source, s.size, resolved.want).url }
        }
        keep(id, ChunkedDataSource(services.http, stream), progressListener)
        // A network that cuts files off would leave a short one: it does not count as downloaded.
        if (!cache.isCached(id, 0, s.size)) throw IOException("the file of $id came out short")
        offline.index.finish(id, s.mimeType.substringBefore(';'), s.size, s.loudnessDb)
    }

    /** Reads all of [source] into the cache as [id]'s file, after what is there of it already. */
    private fun keep(id: String, source: DataSource, progressListener: Downloader.ProgressListener?) {
        val spec = DataSpec.Builder().setUri(ChunkedDataSource.uriFor(id)).setKey(id).build()
        val w = CacheWriter(CacheDataSource(offline.cache, source), spec, null) { length, cached, _ ->
            progressListener?.onProgress(length, cached, if (length > 0) cached * 100f / length else C.PERCENTAGE_UNSET.toFloat())
        }
        writer = w
        if (cancelled) throw InterruptedException()
        w.cache()
    }

    /**
     * Downloads the song from an audio provider that has it: another file of it when one fails.
     * False when it is left to YouTube.
     */
    private fun external(id: String, quality: Quality, progressListener: Downloader.ProgressListener?): Boolean {
        if (services.audio.none) return false
        val track = offline.index[id]?.track ?: return false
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
                offline.index.finish(id, "audio/${audio.container ?: audio.codec ?: "*"}", size, audio.loudnessDb, audio.provider)
                services.audio[audio.provider]?.saved(track, audio)
                return true
            } catch (e: ExternalFailed) {
                startOver(cache, id, null)
                services.audio.failed(e)
            }
        }
    }

    /** Empties [id]'s place in the cache, for a file [from] a provider, or YouTube's (null). */
    private fun startOver(cache: SimpleCache, id: String, from: String?) {
        cache.removeResource(id)
        val marks = ContentMetadataMutations().remove(ContentMetadata.KEY_CONTENT_LENGTH)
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
        /** Which provider's file the bytes kept under an id are of; not there for YouTube's. */
        const val FROM = ContentMetadata.KEY_CUSTOM_PREFIX + "from"
    }
}
