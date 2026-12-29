package io.github.grapedjuice.ytmrs.player

import android.net.Uri
import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.DefaultDashChunkSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.NoStream
import io.github.grapedjuice.ytmrs.innertube.Refused
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Unavailable
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * A song that finds its stream only when the player prepares it: stream URLs expire, so
 * each play (and each prepare after an error) resolves a fresh one. Then it plays the file
 * in ranged chunks, or HLS where files are cut off on this network.
 *
 * The player prepares a queue item lazily, when it is about to load it (the playing song,
 * and the next one shortly before the switch), so a long queue does not resolve every song
 * at once. A song that cannot be resolved still gets a timeline: its period fails to load,
 * so the error belongs to that song and shows up only when the player reaches it.
 */
@OptIn(UnstableApi::class)
class ResolvingMediaSource(
    mediaItem: MediaItem,
    private val services: YtmServices,
    private val scope: CoroutineScope,
    private val loadErrorPolicy: LoadErrorHandlingPolicy,
    /** How far into the song the player is to start it (ms). */
    private val startsAt: suspend (MediaItem) -> Long,
    /** Stands for the player this plays in, to tell it from another one ([StreamHandoff]). */
    private val owner: Any,
) : CompositeMediaSource<Int>() {
    /**
     * What plays: the song asked for, or the song of the music video asked for, once that is found.
     * Without what an earlier prepare of it noted on it ([StaleStreams]).
     */
    @Volatile private var item: MediaItem = mediaItem.untagged()

    /**
     * The stream the player held for this item, when it was put in its own place again
     * ([Replacing]). For the first prepare alone: a later one may follow a refusal of that very stream.
     */
    private var had: Looked? = (mediaItem.localConfiguration?.tag as? Replacing)?.had
    private var child: MediaSource? = null

    /** An audio provider's file, when that is what [child] plays, and how long it says it is. */
    private var external: ExternalStream? = null
    private var externalMs: Long? = null
    private var job: Job? = null
    private var generation = 0

    override fun getMediaItem(): MediaItem = item

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val handler: Handler = Util.createHandlerForCurrentLooper()
        val gen = ++generation
        val videoId = item.mediaId
        val standby = had
        had = null
        // A downloaded song plays from its file: no network, no account.
        services.offline.playable(videoId)?.let { d ->
            if (BuildConfig.DEBUG) Log.d(TAG, "playing $videoId from its download")
            // The child's timeline carries the item, so the queue learns of a change by it.
            item = downloadedAs(item, d)
            val id = item.mediaId
            val db = d.loudnessDb
            if (db != null) services.loudness[id] = db else services.loudness.remove(id)
            services.onLoudness?.invoke(id)
            services.sounds[id] = SoundStart.of(d)
            val c = offlineChild(d)
            child = c
            prepareChildSource(0, c)
            return
        }
        if (BuildConfig.DEBUG) Log.d(TAG, "resolving $videoId")
        job = scope.launch {
            val result = try {
                Result.success(resolve())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                stillHad(standby, e)?.let { Result.success(it) } ?: Result.failure(e)
            }
            handler.post {
                if (gen != generation) return@post
                val c = result.fold(
                    onSuccess = { found ->
                        // The child's timeline carries the item, so the queue learns of a change by it.
                        item = found.item
                        val id = found.item.mediaId
                        val r = found.looked.stream
                        if (BuildConfig.DEBUG) Log.d(TAG, "resolved $videoId${if (id == videoId) "" else " as its song $id"}: ${r.describe()}")
                        val db = when (r) {
                            is Resolved.File -> r.stream.loudnessDb
                            is Resolved.Hls -> r.hls.loudnessDb
                            is Resolved.External -> r.loudnessDb
                        }
                        if (db != null) services.loudness[id] = db else services.loudness.remove(id)
                        services.onLoudness?.invoke(id)
                        services.sounds[id] = SoundStart.of(r, item.toTrack().duration, services.sources::nameOf)
                        childFor(found.looked, found.reading)
                    },
                    onFailure = { e -> failedChild(ResolveFailed(videoId, e)) },
                )
                child = c
                prepareChildSource(0, c)
            }
        }
    }

    /** What plays, and its stream: a music video's song when it has one that can be had, else what was asked for. */
    private suspend fun resolve(): Found {
        val song = services.songInstead(item)
        if (song != null) {
            try {
                return found(song)
            } catch (_: IOException) {
                // The song does not play here: the video does, perhaps.
            }
        }
        return found(item)
    }

    /** What plays [standby], when a new stream was not to be had because of the network; null otherwise. */
    private fun stillHad(standby: Looked?, failure: Exception): Found? {
        if (standby == null || !standby.askedAs(services.api.account?.who) || !networkFailed(failure)) return null
        return try {
            Found(item, standby, reading(item, standby.stream))
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun found(song: MediaItem): Found {
        val looked = streamOf(song)
        return Found(song, looked, reading(song, looked.stream))
    }

    /** What there is to play: [item], its stream, and how that is read. */
    private class Found(val item: MediaItem, val looked: Looked, val reading: FileReading?)

    /** The stream of [song]: as it was [found ahead][findAhead], as the other player of a crossfade found it, or found now, for that one to have too. */
    private suspend fun streamOf(song: MediaItem): Looked {
        val want = services.askedWant()
        val who = services.api.account?.who
        // One found for another quality or account, or before High could be asked for, is looked for anew.
        val ahead = services.ahead.take(song.mediaId, owner)?.takeIf { it.fits(want, who) }
        // An audio provider that may have it was not asked for the song from its start.
        if (ahead != null && (!services.audio.mayHave(song.toTrack()) || startsAt(item) > 0)) return ahead
        if (services.playingPrefs.between.value != Between.Crossfade) return find(song)
        services.handoff.take(song.mediaId, owner)?.takeIf { it.fits(want, who) }?.let { return it }
        return find(song).also { services.handoff.offer(song.mediaId, owner, it) }
    }

    private suspend fun find(song: MediaItem): Looked = services.findStream(song) { startsAt(item) }

    /** What was resolved, for the debug log: no URL in it. */
    private fun Resolved.describe(): String = when (this) {
        is Resolved.File -> "File itag ${stream.itag} from $source (asked ${want.name}, ${if (services.isMetered()) "metered" else "unmetered"} network)"
        is Resolved.Hls -> "Hls"
        is Resolved.External -> toString()
    }

    /** How the file is read, and what is needed to go on doing so: through what is kept of songs played before. */
    private class FileReading(val through: SongCache.Reading, val external: ExternalStream? = null)

    /** Null for HLS, which reads itself. Looks into the cache, so not on the playback thread. */
    private fun reading(song: MediaItem, r: Resolved): FileReading? = when (r) {
        is Resolved.File -> {
            val s = r.stream
            val stream = FileStream(song.mediaId, r.source, s.url, s.size, s.userAgent) {
                runBlocking { services.resolver.refresh(song.mediaId, r.source, s.size, r.want).url }
            }
            FileReading(services.songCache.youtube(song.mediaId, r, ChunkedDataSource.Factory(services.http, stream)))
        }
        is Resolved.Hls -> null
        is Resolved.External -> {
            val stream = ExternalStream(song.toTrack(), r, services.audio[r.provider])
            val through = when (r.kind) {
                Resolved.External.Kind.File -> services.songCache.external(song.mediaId, r, ExternalDataSource.Factory(services.http, stream))
                // In pieces, which are not kept.
                Resolved.External.Kind.Dash -> SongCache.Reading(PieceDataSource.Factory(services.http, stream), song.mediaId)
            }
            FileReading(through, stream)
        }
    }

    /** The source that plays [looked]. YouTube's stream is noted on the item, to tell later whether it still does ([StaleStreams]). */
    private fun childFor(looked: Looked, reading: FileReading?): MediaSource = when (val r = looked.stream) {
        is Resolved.File -> {
            val mime = if (r.stream.opus) MimeTypes.AUDIO_WEBM else MimeTypes.AUDIO_MP4
            ProgressiveMediaSource.Factory(reading!!.through.source, EXTRACTORS)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
                .createMediaSource(item.buildUpon().setUri(ChunkedDataSource.uriFor(item.mediaId)).setMimeType(mime).setCustomCacheKey(reading.through.key).setTag(looked).build())
        }
        is Resolved.Hls -> {
            val network = OkHttpDataSource.Factory(services.http).setUserAgent(r.hls.userAgent)
            HlsMediaSource.Factory(network)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
                .createMediaSource(item.buildUpon().setUri(r.hls.mediaPlaylistUrl).setMimeType(MimeTypes.APPLICATION_M3U8).setTag(looked).build())
        }
        is Resolved.External -> {
            external = reading!!.external
            when (r.kind) {
                Resolved.External.Kind.File ->
                    ProgressiveMediaSource.Factory(reading.through.source, ExternalDataSource.EXTRACTORS)
                        .setLoadErrorHandlingPolicy(loadErrorPolicy)
                        .createMediaSource(item.buildUpon().setUri(ChunkedDataSource.uriFor(item.mediaId)).setCustomCacheKey(reading.through.key).build())
                Resolved.External.Kind.Dash -> piecesChild(r, reading)
            }
        }
    }

    /** A provider's song that comes in pieces: its manifest is read already, so the player only fetches the pieces. */
    private fun piecesChild(r: Resolved.External, reading: FileReading): MediaSource {
        val pieces = services.audio[r.provider]?.pieces(r)
            // Its provider has let go of it since.
            ?: return failedChild(reading.external!!.useless(IOException("its pieces are not known any more")))
        return DashMediaSource.Factory(DefaultDashChunkSource.Factory(reading.through.source), null)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .createMediaSource(pieces, item.buildUpon().setUri(ChunkedDataSource.uriFor(item.mediaId)).build())
    }

    /**
     * The song's downloaded file, read from the downloads cache only: the cache is never
     * written to here, and a part that is missing fails rather than reaching the network.
     */
    private fun offlineChild(d: Downloaded): MediaSource {
        val read = CacheDataSource.Factory().setCache(services.offline.cache).setCacheWriteDataSinkFactory(null)
        return ProgressiveMediaSource.Factory(read, if (d.from == null) EXTRACTORS else ExternalDataSource.EXTRACTORS)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .createMediaSource(downloadedFile(item, d))
    }

    /** A source whose only load fails with [error], so the failure is this song's alone. */
    private fun failedChild(error: IOException): MediaSource =
        ProgressiveMediaSource.Factory({ FailingDataSource(error) }, EXTRACTORS)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .createMediaSource(item.buildUpon().setUri(ChunkedDataSource.uriFor(item.mediaId)).build())

    override fun onChildSourceInfoRefreshed(childSourceId: Int, mediaSource: MediaSource, newTimeline: Timeline) {
        if (external != null) externalMs = newTimeline.getWindow(0, Timeline.Window()).durationMs.takeIf { it != C.TIME_UNSET }
        refreshSourceInfo(newTimeline)
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod {
        val period = child!!.createPeriod(id, allocator, startPositionUs)
        return external?.let { CheckedPeriod(period, it) { externalMs } } ?: period
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        child?.releasePeriod((mediaPeriod as? CheckedPeriod)?.inner ?: mediaPeriod)
    }

    override fun releaseSourceInternal() {
        generation++
        job?.cancel()
        job = null
        child = null
        external = null
        externalMs = null
        super.releaseSourceInternal()
    }

    /** Builds a [ResolvingMediaSource] for every item the player is given. */
    class Factory(
        private val services: YtmServices,
        private val scope: CoroutineScope,
        /** How far into a song the player is to start it (ms); asked for only when audio providers are. */
        private val startsAt: suspend (MediaItem) -> Long = { 0 },
    ) : MediaSource.Factory {
        private var policy: LoadErrorHandlingPolicy = NoRetryOnRefusal(DefaultLoadErrorHandlingPolicy())

        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory = this

        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
            policy = NoRetryOnRefusal(loadErrorHandlingPolicy)
            return this
        }

        override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER, C.CONTENT_TYPE_HLS)

        override fun createMediaSource(mediaItem: MediaItem): MediaSource = ResolvingMediaSource(mediaItem, services, scope, policy, startsAt, owner = this)
    }

    /** Throws [error] on open: the stand-in data source of a song that could not be resolved. */
    private class FailingDataSource(private val error: IOException) : BaseDataSource(false) {
        override fun open(dataSpec: DataSpec): Long = throw error
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = throw error
        override fun getUri(): Uri? = null
        override fun close() {}
    }

    private companion object {
        const val TAG = "YtmStream"

        /** Opus in WebM and AAC in MP4 are all YouTube's audio files come as. */
        val EXTRACTORS = ExtractorsFactory {
            val subtitles = SubtitleParser.Factory.UNSUPPORTED
            arrayOf<Extractor>(MatroskaExtractor(subtitles), FragmentedMp4Extractor(subtitles), Mp4Extractor(subtitles))
        }
    }
}

/** Whether [e] is the network's or a server's passing trouble, and not an answer about the song or the account. */
internal fun networkFailed(e: Exception): Boolean = e is IOException &&
    e !is Refused && e !is NeedsAccount && e !is NoStream && e !is Unavailable &&
    !(e is ApiError && e.status < 500 && e.status != 429)

/** [this] without what was noted on it of a stream found before. */
private fun MediaItem.untagged(): MediaItem = if (localConfiguration?.tag == null) this else buildUpon().setTag(null).build()

/**
 * The song to play in place of [item], when that is a music video ([SongVersions]). Not in a jam:
 * everyone there plays what was added.
 */
internal suspend fun YtmServices.songInstead(item: MediaItem): MediaItem? {
    val track = item.toTrack()
    if (!track.musicVideo || jam.active) return null
    lists.loaded.await()
    playbackPrefs.loaded.await()
    if (!lists.playSongs.on.value) return null
    return songVersions.of(track, clean = playbackPrefs.hideExplicit.value)?.let { item.asSong(it) }
}

/**
 * The quality a stream is asked in, once it can be told: it goes by the account and the
 * settings, so both are read first. Neither wait can go on for good.
 */
private suspend fun YtmServices.askedWant(): Want {
    accountLoaded.await()
    playbackPrefs.loaded.await()
    return resolver.wantNow()
}

/**
 * The stream of [song], which is to start [startsAt] ms in: from an audio provider when there is
 * one that has it, else from YouTube. Looks into the cache, so not on the main thread.
 * [orLesser]: whether a lesser kept copy will do when YouTube can't be asked. What is returned
 * has the quality and account that were really asked, which may have changed on the way.
 */
private suspend fun YtmServices.findStream(song: MediaItem, orLesser: Boolean = true, startsAt: suspend () -> Long): Looked {
    val track = song.toTrack()
    var asked = askedWant()
    var who = api.account?.who
    fun askNow(): Want {
        asked = resolver.wantNow()
        who = api.account?.who
        return asked
    }
    // One played before may still be here, whole: then YouTube is not asked for anything.
    songCache.ready()
    val connected = online.value
    fun copy(want: Want, online: Boolean) = songCache.whole(song.mediaId, want, online)?.let { standIn(it, want) }
    fun kept() = copy(askNow(), connected)
    // Offline nobody else has to be asked first.
    if (!connected) kept()?.let { return Looked(it, asked, who) }
    fun lesser() = if (orLesser) copy(askNow(), online = false) else null
    val youtube: suspend () -> Resolved = {
        keptOrAsked(::kept, ::lesser) {
            askNow()
            resolver.resolve(song.mediaId, uploaded = track.uploaded)
        }
    }
    // In a jam everyone plays the same audio.
    val found = if (audio.none || jam.active) {
        youtube()
    } else {
        val quality = playbackPrefs.streamQuality(isMetered())
        audio.play(AudioRequest(track, AudioRequest.Purpose.Play, quality, startsAt()), youtube)
    }
    return Looked(found, asked, who)
}

/**
 * Finds the stream of [item] before it plays, if it does, so that it starts sooner: the player
 * that opens it partway has it from [by] ([YtmServices.ahead]). Nothing of the song itself is fetched.
 */
internal suspend fun YtmServices.findAhead(item: MediaItem, by: Any) {
    if (offline.playable(item.mediaId) != null) return
    try {
        accountLoaded.await()
        val song = songInstead(item) ?: item
        // It will go on partway, and some audio providers leave a song to YouTube then.
        // No lesser copy: it would be held on to long after the network is good again.
        val found = findStream(song, orLesser = false) { 1 }
        ahead.offer(song.mediaId, by, found, if (found.stream is Resolved.External) StreamHandoff.KEEP_MS else AHEAD_MS)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // It is looked for once more when it plays.
    }
}

/** How long YouTube's address of a song that was [found ahead][findAhead] is used: it lives for hours. */
private const val AHEAD_MS = 60 * 60_000L

/**
 * [base], except that a refused or unresolvable stream is never retried in place: retrying
 * the same URL cannot help, so the error goes straight to the player's recovery, which
 * resolves the song again. The same for an audio provider's file, already tried again.
 */
@OptIn(UnstableApi::class)
class NoRetryOnRefusal(private val base: LoadErrorHandlingPolicy) : LoadErrorHandlingPolicy by base {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (isFinal(loadErrorInfo.exception)) C.TIME_UNSET else base.getRetryDelayMsFor(loadErrorInfo)

    companion object {
        /** Whether [e] (or a cause of it) is a refusal, a failed resolve or an audio provider's file that failed. */
        fun isFinal(e: Throwable): Boolean =
            generateSequence(e) { it.cause }.take(10).any { it is StreamRefused || it is ResolveFailed || it is ExternalFailed }
    }
}
