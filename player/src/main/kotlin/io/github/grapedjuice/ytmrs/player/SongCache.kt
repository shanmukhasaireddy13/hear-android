/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * From AndroidX Media3 (https://github.com/androidx/media), changed for Aeri in December 2026.
 * This covers SongEvictor, after LeastRecentlyUsedCacheEvictor.
 */

package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.WorkerThread
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.PlayerApi
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.Want
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/** How much space played songs may take. */
object SongCacheSize {
    const val DEFAULT_MB = 1024

    /** The sizes offered, in MB; 0 keeps none. */
    val CHOICES = listOf(0, 256, 512, 1024, 2048, 5120, 10240)

    /** The choice closest to [mb], for a value from somewhere else. */
    fun nearest(mb: Int): Int = CHOICES.minBy { kotlin.math.abs(it.toLong() - mb) }

    fun bytes(mb: Int): Long = mb * 1024L * 1024L
}

/**
 * What a cached file is called: the song it is of and exactly which file, so two formats of a
 * song, or two uploads of one, are never read as one file.
 */
internal object SongKey {
    /** A file of YouTube's: its format ([itag]) and size. */
    fun youtube(videoId: String, itag: Int, size: Long): String = "$videoId|$itag|$size"

    /** A file from one of the audio providers, by the provider's own name for it. */
    fun external(videoId: String, audio: Resolved.External): String = "$videoId|${audio.provider}|${audio.key}"

    /** What every key of a song's files begins with. */
    fun prefix(videoId: String): String = "$videoId|"

    /** The song a key is of. */
    fun song(key: String): String = key.substringBefore('|')

    /** The format and size in a key [youtube] made, or null for any other. */
    fun parse(key: String): Pair<Int, Long>? {
        val parts = key.split('|')
        if (parts.size != 3) return null
        val itag = parts[1].toIntOrNull() ?: return null
        val size = parts[2].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return itag to size
    }
}

/** A song's whole file in the cache, as far as choosing between copies goes. */
internal data class SongCopy(val key: String, val itag: Int, val size: Long, val want: Want)

@OptIn(UnstableApi::class)
internal object SongCopies {
    /** What is noted beside a file: what it was picked for. */
    const val WANT = "aeri_want"

    /** And which of YouTube's players gave it. */
    const val SOURCE = "aeri_source"

    /** Its loudness in dB over -14 LUFS. */
    const val LOUDNESS = "aeri_loudness"

    /** Noted with [LOUDNESS] when it is over -14 LUFS; one without it is as the player answered. */
    private const val LOUDNESS_BASE = "aeri_loudness_base"

    /** Notes [db], over -14 LUFS, in [m]. */
    fun noteLoudness(m: ContentMetadataMutations, db: Float?): ContentMetadataMutations =
        m.set(LOUDNESS, db?.toString().orEmpty()).set(LOUDNESS_BASE, "-14")

    /**
     * What is noted of a file's loudness, over -14 LUFS. Without [LOUDNESS_BASE], a figure of
     * YouTube Music's web player is 7 dB short: it measures against -7.
     */
    fun loudness(m: ContentMetadata): Float? {
        val db = m.get(LOUDNESS, "").orEmpty().toFloatOrNull() ?: return null
        return if (m.get(LOUDNESS_BASE, "").orEmpty().isEmpty() && source(m) == Source.WebMusicSignedIn) db + 7 else db
    }

    /** The file under [key], when it is one of YouTube's and every byte of it is there: one cut short has a hole, or no end. */
    fun whole(cache: Cache, key: String): SongCopy? {
        val (itag, size) = SongKey.parse(key) ?: return null
        val m = cache.getContentMetadata(key)
        val want = Want.entries.firstOrNull { it.name == m.get(WANT, "") } ?: return null
        if (ContentMetadata.getContentLength(m) != size || !cache.isCached(key, 0, size)) return null
        return SongCopy(key, itag, size, want)
    }

    /** Which of YouTube's players a file is from, by what is noted beside it. */
    fun source(m: ContentMetadata): Source? = m.get(SOURCE, "").let { name -> Source.entries.firstOrNull { it.name == name } }

    /** Whether the file under [key] plays with nothing looked up: whole, and all that is needed is noted. */
    fun playable(cache: Cache, key: String): Boolean = whole(cache, key) != null && source(cache.getContentMetadata(key)) != null

    /** How good a file picked for [want] sounds: data saver, the usual one, Premium's. */
    fun rank(want: Want): Int = when {
        want.high -> 2
        want == Want.Saver || want == Want.AacSaver -> 0
        else -> 1
    }

    /** Whether [want] takes Opus before AAC. */
    private fun prefersOpus(want: Want): Boolean = when (want) {
        Want.Play, Want.Saver, Want.High, Want.HighOpus -> true
        Want.Aac, Want.AacSaver, Want.HighAac -> false
    }

    /** The standard AAC formats, which don't do where Opus is to be had. */
    private val standardAac = PlayerApi.itagsFor(Want.Aac)

    /**
     * The copy to play when a song is wanted as [want]: the best one, if it is as good as that,
     * and of equally good ones the codec [want] takes first. A lesser one only does when a
     * better one can't be had ([online] false): there is no network, or asking for it failed
     * ([keptOrAsked]).
     *
     * With a network, standard AAC doesn't do for [Want.Play], [Want.High] or [Want.HighOpus],
     * going by its format, since what it was picked for may not say so. A song that has no Opus
     * is then looked up at each play; its bytes still come from here. With [opus] false, there is
     * no Opus to be had just now, and standard AAC does as well.
     */
    fun choose(copies: List<SongCopy>, want: Want, online: Boolean, opus: Boolean = true): SongCopy? {
        val best = copies.maxWithOrNull(compareBy<SongCopy> { rank(it.want) }.thenBy { (it.itag in PlayerApi.OPUS) == prefersOpus(want) })
            ?: return null
        if (!online) return best
        // Data saver takes any copy: a whole one costs no data.
        val wantsOpus = opus && prefersOpus(want) && want != Want.Saver
        return best.takeIf { rank(it.want) >= rank(want) && !(wantsOpus && it.itag in standardAac) }
    }
}

/**
 * A song from what is [kept] of it, when that will do, else from [ask]. Should asking fail for
 * the network's sake (or YouTube turn it down), the [lesser] copy plays instead; with none, the
 * failure stands. A weak signal is "online" too, and a whole copy on the phone beats silence.
 */
internal suspend fun <T : Any> keptOrAsked(kept: () -> T?, lesser: () -> T?, ask: suspend () -> T): T = kept() ?: try {
    ask()
} catch (e: IOException) {
    // Given up on meanwhile: nothing is wanted any more.
    currentCoroutineContext().ensureActive()
    lesser() ?: throw e
}

/**
 * Songs that were played, kept on the phone up to a size the person picks: playing one again
 * doesn't download it again. The ones played longest ago make room for new ones. Downloads are
 * something else, kept in a place of their own ([Offline]), and come first.
 *
 * A file is kept as it is read, piece by piece, under a name that holds its format and size
 * ([SongKey]). It is played without asking YouTube for anything once every byte of it is there,
 * unless a better one may be had ([SongCopies.choose]);
 * until then the song is looked up as ever, and only what is missing of that very file is
 * fetched. A file from the person's own sources is not used once the address it came from has
 * expired. Any thread; opening the cache reads the disk, so never the main one.
 */
@OptIn(UnstableApi::class)
class SongCache internal constructor(context: Context, private val services: YtmServices, private val db: () -> DatabaseProvider) {
    private val prefs = services.playingPrefs
    private val kept = KeptSongs { on }
    private val evictor = SongEvictor(SongCacheSize.bytes(prefs.songCacheMb.value), kept)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Whether the cache was opened: until a song plays it isn't. */
    @Volatile private var opened = false

    /** Songs whose kept files are not to be trusted ([distrust]): they go before the song is read again. */
    private val doubted: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Opened once the size is known ([ready]). */
    private val cache: SimpleCache by lazy {
        evictor.setMax(null, SongCacheSize.bytes(prefs.songCacheMb.value))
        SimpleCache(File(context.cacheDir, "songs"), evictor, db()).also {
            opened = true
            dropExpired(it)
        }
    }

    init {
        // A smaller size makes room at once; none at all clears it.
        scope.launch {
            prefs.loaded.await()
            prefs.songCacheMb.drop(1).collect { mb ->
                if (mb == 0) clear() else if (opened) evictor.setMax(cache, SongCacheSize.bytes(mb))
            }
        }
    }

    private val on: Boolean get() = prefs.songCacheMb.value > 0

    /** The songs that play from here without a network, by id. Empty until the cache is open: a song that plays opens it, and [open] does. */
    val playable: StateFlow<Set<String>> get() = kept.ids

    /** Opens the cache, for [playable] to be known. */
    suspend fun open() = withContext(Dispatchers.IO) {
        ready()
        if (on) runCatching { cache }.onFailure { Log.w(TAG, "could not open the played songs: ${it.javaClass.simpleName}") }
        Unit
    }

    /** Waits for the saved size: opened with another, the cache could throw songs out. */
    internal suspend fun ready() = prefs.loaded.await()

    /**
     * The song's whole file, to play as [want] with nothing looked up: null when there is none,
     * or only a lesser one and a network to do better with. It has no address: should a piece of
     * it go missing meanwhile, one is asked for then.
     */
    @WorkerThread
    internal fun whole(videoId: String, want: Want, online: Boolean): Resolved.File? {
        if (!on) return null
        return try {
            dropDoubted(videoId)
            val copies = keysOf(videoId).mapNotNull { SongCopies.whole(cache, it) }
            val c = SongCopies.choose(copies, want, online, opus = !services.resolver.onHls) ?: return null
            val m = cache.getContentMetadata(c.key)
            val source = SongCopies.source(m) ?: return null
            Resolved.File(
                AudioStream(
                    url = "", itag = c.itag, size = c.size, durationMs = m.get(DURATION, 0L),
                    loudnessDb = SongCopies.loudness(m), mimeType = m.text(MIME), userAgent = m.text(USER_AGENT),
                ),
                source, c.want,
            )
        } catch (e: Exception) {
            Log.w(TAG, "could not look for $videoId among the played songs: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun ContentMetadata.text(name: String): String = get(name, "").orEmpty()

    private fun keysOf(videoId: String): List<String> = SongKey.prefix(videoId).let { p -> cache.keys.filter { it.startsWith(p) } }

    /** Where YouTube's file [r] of the song is read from: what is kept of it, then [network], whose bytes are kept too. */
    @WorkerThread
    internal fun youtube(videoId: String, r: Resolved.File, network: DataSource.Factory): Reading {
        val s = r.stream
        if (!on || s.size <= 0) return Reading(network, videoId)
        val key = SongKey.youtube(videoId, s.itag, s.size)
        return kept(videoId, key, network) {
            if (s.url.isNotEmpty()) {
                val m = ContentMetadataMutations().set(MIME, s.mimeType).set(SongCopies.SOURCE, r.source.name).set(SongCopies.WANT, r.want.name)
                    .set(DURATION, s.durationMs).set(USER_AGENT, s.userAgent)
                SongCopies.noteLoudness(m, s.loudnessDb)
                cache.applyContentMetadataMutations(key, ContentMetadataMutations.setContentLength(m, s.size))
                synchronized(cache) { kept.added(cache, key) }
            }
        }
    }

    /** The same for a provider's file: what is kept of it only counts until the address it came from expires. */
    @WorkerThread
    internal fun external(videoId: String, audio: Resolved.External, network: DataSource.Factory): Reading {
        if (!on || audio.expired(System.currentTimeMillis())) return Reading(network, videoId)
        val key = SongKey.external(videoId, audio)
        return kept(videoId, key, network) {
            val m = cache.getContentMetadata(key)
            val length = ContentMetadata.getContentLength(m)
            if (expired(m) || (audio.size != null && length > 0 && length != audio.size)) cache.removeResource(key)
            cache.applyContentMetadataMutations(key, ContentMetadataMutations().set(EXPIRES, audio.expiresAt ?: NEVER))
        }
    }

    private fun kept(videoId: String, key: String, network: DataSource.Factory, prepare: () -> Unit): Reading = try {
        dropDoubted(videoId)
        prepare()
        // A cache that can't be read or written to (a full disk) must not stop the song.
        val factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(network).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        Reading(factory, key)
    } catch (e: Exception) {
        Log.w(TAG, "$videoId is played without being kept: ${e.javaClass.simpleName}")
        Reading(network, videoId)
    }

    /** What a song's file is read through, and the name it is asked for by. */
    internal class Reading(val source: DataSource.Factory, val key: String)

    /**
     * The song would not play because of [causes]. When what is kept of it may be why, that goes
     * before the song is read again, which fetches it afresh. Any thread, nothing waits.
     */
    internal fun distrust(videoId: String, causes: List<Throwable>) {
        if (!opened || !mayBeTheCopy(causes)) return
        doubted += videoId
        kept.doubted(videoId)
    }

    private fun dropDoubted(videoId: String) {
        if (!doubted.remove(videoId)) return
        Log.w(TAG, "$videoId would not play: what was kept of it goes")
        keysOf(videoId).forEach(cache::removeResource)
    }

    /** Bytes the played songs take. */
    suspend fun bytes(): Long = withContext(Dispatchers.IO) {
        ready()
        // Switched off, whatever is still there is on its way out.
        if (on) runCatching { cache.cacheSpace }.getOrDefault(0L) else 0L
    }

    /** Every played song goes; one playing now plays on from the network. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        ready()
        runCatching { cache.keys.toList().forEach(cache::removeResource) }
        Unit
    }

    private fun dropExpired(c: SimpleCache) {
        c.keys.toList().forEach { if (expired(c.getContentMetadata(it))) c.removeResource(it) }
    }

    private fun expired(m: ContentMetadata): Boolean = m.get(EXPIRES, NEVER) <= System.currentTimeMillis()

    internal companion object {
        private const val TAG = "aeri"

        // What is noted beside a file, to play it with nothing looked up.
        private const val MIME = "aeri_mime"
        private const val DURATION = "aeri_duration"
        private const val USER_AGENT = "aeri_agent"
        private const val EXPIRES = "aeri_expires"
        private const val NEVER = Long.MAX_VALUE

        /**
         * Whether a kept file can be to blame for an error: not when the song had no address to
         * begin with, or was turned down. (Being offline is dealt with before this is asked.)
         */
        fun mayBeTheCopy(causes: List<Throwable>): Boolean = causes.none { it is ResolveFailed || it is StreamRefused }
    }
}

/**
 * Keeps a cache within a size that can change while it is open: past it, what was read longest
 * ago goes first. It passes on to [kept] what comes and goes. Called by the cache with its lock held.
 */
@OptIn(UnstableApi::class)
internal class SongEvictor(@Volatile private var maxBytes: Long, private val kept: KeptSongs? = null) : CacheEvictor {
    private val oldestFirst = TreeSet<CacheSpan> { a, b ->
        if (a.lastTouchTimestamp != b.lastTouchTimestamp) a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp) else a.compareTo(b)
    }
    private var size = 0L

    /** A new size, applied to [cache] at once when it is open. */
    fun setMax(cache: Cache?, bytes: Long) {
        maxBytes = bytes
        if (cache != null) synchronized(cache) { makeRoom(cache, 0) }
    }

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() {
        kept?.opened()
    }

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) makeRoom(cache, length)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        add(cache, span)
        kept?.added(cache, span.key)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        remove(span)
        kept?.removed(span.key)
    }

    // The same piece, read again: nothing came or went.
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        remove(oldSpan)
        add(cache, newSpan)
    }

    private fun add(cache: Cache, span: CacheSpan) {
        oldestFirst.add(span)
        size += span.length
        makeRoom(cache, 0)
    }

    private fun remove(span: CacheSpan) {
        oldestFirst.remove(span)
        size -= span.length
    }

    private fun makeRoom(cache: Cache, bytes: Long) {
        while (size + bytes > maxBytes && oldestFirst.isNotEmpty()) cache.removeSpan(oldestFirst.first())
    }
}
