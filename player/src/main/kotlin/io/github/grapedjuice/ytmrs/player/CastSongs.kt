/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import io.github.grapedjuice.ytmrs.cast.CastFormats
import io.github.grapedjuice.ytmrs.cast.CastMime
import io.github.grapedjuice.ytmrs.cast.CastReader
import io.github.grapedjuice.ytmrs.cast.CastSong
import io.github.grapedjuice.ytmrs.cast.CastSource
import io.github.grapedjuice.ytmrs.cast.CastUnavailableException
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * The songs the cast server hands to a speaker, found the way the player finds them: the
 * downloaded file, the copy kept of a song played before, an audio source's, or YouTube's, read
 * 512 KB a request as everywhere in the app ([ChunkedDataSource]). What is read is kept like any
 * other song played ([SongCache]). Everything here blocks, on the server's own threads.
 */
@OptIn(UnstableApi::class)
internal class CastSongs(private val services: YtmServices) : CastSource {
    /** The songs last sent, which the server asks for by their id alone. */
    private val tracks = object : LinkedHashMap<String, Track>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>?): Boolean = size > KEPT
    }

    /** [track] is about to be sent. */
    fun keep(track: Track) = synchronized(tracks) {
        tracks.remove(track.id)
        tracks[track.id] = track
    }

    /** The song to send in place of [item], when that is a music video that has one. */
    suspend fun instead(item: MediaItem): MediaItem? {
        // A music video kept as its song is sent as that song, as the player plays it.
        val d = services.offline.playable(item.mediaId)
        if (d?.song != null && d.id == item.mediaId) return downloadedAs(item, d)
        return services.songInstead(item)
    }

    private fun track(id: String): Track = synchronized(tracks) { tracks[id] } ?: throw CastUnavailableException("not a song that was sent")

    override fun open(mediaId: String): CastSong {
        val track = track(mediaId)
        services.offline.playable(mediaId)?.let { return offline(it) }
        val found: Resolved = find {
            services.songCache.ready()
            val online = services.online.value
            fun kept(): Resolved? = services.songCache.whole(mediaId, services.resolver.wantNow(), online)
            // Offline nobody else has to be asked first.
            if (!online) kept()?.let { return@find it }
            fun lesser(): Resolved? = services.songCache.whole(mediaId, services.resolver.wantNow(), online = false)
            val youtube: suspend () -> Resolved = { keptOrAsked(::kept, ::lesser) { services.resolver.resolve(mediaId, uploaded = track.uploaded) } }
            if (services.audio.none) {
                youtube()
            } else {
                val quality = services.playbackPrefs.streamQuality(services.isMetered())
                services.audio.play(AudioRequest(track, AudioRequest.Purpose.Cast, quality), youtube)
            }
        }
        return when (found) {
            is Resolved.File -> file(mediaId, found)
            is Resolved.External -> external(track, found)
            is Resolved.Hls -> throw CastUnavailableException("this network only lets the song through in pieces")
        }
    }

    override fun openAac(mediaId: String): CastSong {
        val track = track(mediaId)
        services.offline.playable(mediaId)?.let { d ->
            if (d.mime?.let(CastMime::bare) == CastFormats.AAC_MIME) return offline(d)
        }
        val want = QualityRules.download(services.askedQuality(), DownloadFormat.Aac)
        val found: Resolved.File = find {
            services.songCache.ready()
            fun kept(online: Boolean): Resolved.File? = services.songCache.whole(mediaId, want, online)?.takeIf { !it.stream.opus }
            keptOrAsked({ kept(services.online.value) }, { kept(false) }) { services.resolver.resolveFile(mediaId, want, uploaded = track.uploaded, prepare = false) }
        }
        if (found.stream.opus) throw CastUnavailableException("the song has no AAC file")
        return file(mediaId, found)
    }

    private fun <T> find(look: suspend () -> T): T = try {
        runBlocking { look() }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw CastUnavailableException("the cast ended", e)
    } catch (e: Exception) {
        // No address of a stream in it: this goes back to the speaker.
        throw CastUnavailableException("the song could not be found (${e.javaClass.simpleName})", e)
    }

    /** The song's download, from its cache alone: a part that is missing fails rather than reaching the network. */
    private fun offline(d: Downloaded): CastSong {
        val read = CacheDataSource.Factory().setCache(services.offline.cache).setCacheWriteDataSinkFactory(null)
        return song(d.id, d.mime?.let(CastMime::bare), d.size, SongCache.Reading(read, d.id))
    }

    private fun file(id: String, found: Resolved.File): CastSong {
        val s = found.stream
        val stream = FileStream(id, found.source, s.url, s.size, s.userAgent) {
            runBlocking { services.resolver.refresh(id, found.source, s.size, found.want).url }
        }
        return song(id, if (s.opus) "audio/webm" else CastFormats.AAC_MIME, s.size, services.songCache.youtube(id, found, ChunkedDataSource.Factory(services.http, stream)))
    }

    private fun external(track: Track, found: Resolved.External): CastSong {
        val stream = ExternalStream(track, found, services.audio[found.provider])
        return song(track.id, null, found.size ?: -1, services.songCache.external(track.id, found, ExternalDataSource.Factory(services.http, stream)))
    }

    /** A song of type [mime], or of what its first bytes say it is. */
    private fun song(id: String, mime: String?, size: Long, through: SongCache.Reading): CastSong {
        val open = { from: Long -> Reader(through.source.createDataSource(), id, through.key, from) }
        val type = mime ?: sniff { open(0) } ?: CastMime.UNKNOWN
        return object : CastSong {
            override val mimeType: String = type
            override val length: Long = if (size > 0) size else -1L
            override fun openAt(position: Long): CastReader = open(position)
        }
    }

    private inner class Reader(private val source: DataSource, id: String, key: String, from: Long) : CastReader {
        init {
            try {
                watched { source.open(DataSpec.Builder().setUri(ChunkedDataSource.uriFor(id)).setKey(key).setPosition(from).build()) }
            } catch (e: IOException) {
                close()
                throw e
            }
        }

        // The end is -1 for both.
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = watched { source.read(buffer, offset, length) }

        override fun close() {
            try {
                source.close()
            } catch (_: IOException) {
            }
        }
    }

    /** Runs [read]; a file that is refused for good is noted, so the next try takes another. */
    private inline fun <T> watched(read: () -> T): T = try {
        read()
    } catch (e: StreamRefused) {
        services.resolver.noteRefusal(e.videoId, e.source)
        throw e
    } catch (e: ExternalFailed) {
        services.audio.failed(e)
        throw e
    }

    private fun sniff(open: () -> CastReader): String? = try {
        open().use { reader ->
            val head = ByteArray(HEAD_BYTES)
            var count = 0
            while (count < head.size) {
                val n = reader.read(head, count, head.size - count)
                if (n < 0) break
                count += n
            }
            CastMime.sniff(head.copyOf(count))
        }
    } catch (e: IOException) {
        throw CastUnavailableException("the song could not be read (${e.javaClass.simpleName})", e)
    }

    private companion object {
        const val HEAD_BYTES = 64

        /** As many as the server keeps on offer, and a few to spare. */
        const val KEPT = 16
    }
}
