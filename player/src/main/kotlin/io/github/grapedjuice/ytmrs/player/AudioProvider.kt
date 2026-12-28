package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.DashManifest
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/** A song's audio is wanted: what an [AudioProvider] is asked with. */
internal data class AudioRequest(
    val track: Track,
    val purpose: Purpose,
    /** The quality the person picked for it (on the network the phone is on, for a play). */
    val quality: Quality,
    /** Where in the song it starts (ms): past 0 for a queue picked up again, or a song whose audio failed part way. */
    val startMs: Long = 0,
) {
    enum class Purpose {
        /** The player opens it, and asks whether it is the song ([AudioProvider.accepts]). */
        Play,

        /** For a speaker, which is sent the file as it is. */
        Cast,
        Download,
    }
}

/**
 * Somewhere songs' audio can come from besides YouTube. It is asked first, for songs played and
 * downloaded, except in a jam (everyone hears the same audio there) and for the account's own
 * uploads. Its calls come on any thread, several at once.
 */
internal interface AudioProvider {
    /** Its own name, never shown: what its audio carries as [Resolved.External.provider]. */
    val id: String

    /**
     * The audio of the song, or null (or a failure) to leave it to the next provider and to
     * YouTube. A play waits [AudioProviders.HEAD_START_MS], and [AudioProviders.LAST_CHANCE_MS]
     * more only when YouTube wants an account for the song, then this is cancelled: a
     * search worth finishing, or sharing with the next ask, runs in the provider's own scope.
     * A download waits as long as it takes. [accepts] is not asked about the file of a download or
     * a cast: check it here.
     */
    suspend fun find(request: AudioRequest): Resolved.External?

    /**
     * Whether it may have [track] to play just now, by what it knows without asking anyone: not when it is
     * switched off, may not be used on this network or doesn't answer. Quick: it runs on the main thread.
     */
    fun mayHave(track: Track): Boolean = true

    /**
     * [audio] at a fresh address, its old one having expired or stopped working: the same file,
     * byte for byte (the same [Resolved.External.key] and size), or null when it can't be had.
     */
    suspend fun refresh(track: Track, audio: Resolved.External): Resolved.External? = null

    /**
     * Whether [audio], now opened to be played, is the song: it is [durationMs] long (null when
     * the file doesn't say) in [format]. False, and not a moment of it is heard. Quick: it runs
     * on the playback thread.
     */
    @OptIn(UnstableApi::class)
    fun accepts(track: Track, audio: Resolved.External, durationMs: Long?, format: Format?): Boolean = true

    /**
     * [audio] would not open, broke off for good or was not [accepted][accepts]. The song is
     * asked for again right away: [find] gives another file, or null. Quick: it may run on the
     * main thread.
     */
    fun failed(track: Track, audio: Resolved.External, error: Throwable) {}

    /** [audio], which was asked for as a download, is saved whole. */
    fun saved(track: Track, audio: Resolved.External) {}

    /** What [audio] is fetched with, when not with the app's own client: one that checks each address, say. */
    fun client(audio: Resolved.External): OkHttpClient? = null

    /**
     * The pieces of [audio], when it is a [DASH][Resolved.External.Kind.Dash] one: its manifest, read
     * and checked. Each piece is fetched with [client], at whatever address the manifest gives it.
     */
    @OptIn(UnstableApi::class)
    fun pieces(audio: Resolved.External): DashManifest? = null
}

/**
 * The [AudioProvider]s there are, asked in order. With none, every song is YouTube's and
 * nothing here runs.
 */
internal class AudioProviders(
    private val headStartMs: Long = HEAD_START_MS,
    private val youtubeAfterMs: Long = YOUTUBE_AFTER_MS,
    private val lastChanceMs: Long = LAST_CHANCE_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    /** The lookups run here rather than in what asked, so one that is slow to stop holds nothing up. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var providers: List<AudioProvider> = emptyList()

    /** How often a song's audio from a provider failed, and when last. */
    private class Failures(val count: Int, val at: Long)

    private val failures = ConcurrentHashMap<String, Failures>()

    val none: Boolean get() = providers.isEmpty()

    /** Asks [provider] too, after those already there (in place of one with its id). For the songs from now on. */
    @Synchronized
    fun add(provider: AudioProvider) {
        providers = providers.filter { it.id != provider.id } + provider
    }

    @Synchronized
    fun remove(id: String) {
        providers = providers.filter { it.id != id }
    }

    operator fun get(id: String): AudioProvider? = providers.firstOrNull { it.id == id }

    /**
     * What to play: a provider's audio when it is found within the head start, else
     * [youtube]'s, which is looked up beside it once the providers have had a moment, so a
     * song they don't have starts nearly as fast as ever. When YouTube wants an account for the
     * song, the providers get longer: nothing else has it.
     */
    suspend fun play(request: AudioRequest, youtube: suspend () -> Resolved): Resolved {
        if (!asked(request.track)) return youtube()
        var found = scope.async { find(request) }
        val own = scope.async(start = CoroutineStart.LAZY) { youtube() }
        try {
            withTimeoutOrNull(youtubeAfterMs) { found.await() }?.let { return it }
            own.start()
            withTimeoutOrNull(headStartMs - youtubeAfterMs) { found.await() }?.let { return it }
            return try {
                own.await()
            } catch (e: NeedsAccount) {
                // Picked up partway they may have passed on it, to leave it to YouTube.
                if (request.startMs > 0) {
                    found.cancel()
                    found = scope.async { find(request.copy(startMs = 0)) }
                }
                withTimeoutOrNull(lastChanceMs) { found.await() } ?: throw e
            }
        } finally {
            found.cancel()
            own.cancel()
        }
    }

    /** What to download instead of YouTube's file, if a provider has it. */
    suspend fun download(request: AudioRequest): Resolved.External? = if (asked(request.track)) find(request) else null

    private suspend fun find(request: AudioRequest): Resolved.External? {
        for (p in providers) {
            val audio = try {
                p.find(request)
            } catch (e: CancellationException) {
                // Cancelled itself, or only something the provider waited for.
                currentCoroutineContext().ensureActive()
                null
            } catch (e: Exception) {
                log("${p.id} failed on ${request.track.id}: ${e.javaClass.simpleName}")
                null
            }
            if (audio == null) continue
            if (usable(audio, clock()) && (audio.kind == Resolved.External.Kind.File || inPieces(p, audio, request))) return audio
            log("${p.id} gave ${request.track.id} an address that can't be used")
        }
        return null
    }

    /** Whether [audio], a manifest, is of use: to play, when its pieces are known. A download or a cast is of one file. */
    @OptIn(UnstableApi::class)
    private fun inPieces(p: AudioProvider, audio: Resolved.External, request: AudioRequest): Boolean =
        request.purpose == AudioRequest.Purpose.Play && p.pieces(audio) != null

    /** [e]: its provider hears of it, and one song failing over and over is left to YouTube for a while. */
    fun failed(e: ExternalFailed) {
        failures.compute(e.videoId) { _, f -> Failures((f?.takeIf(::fresh)?.count ?: 0) + 1, clock()) }
        get(e.audio.provider)?.failed(e.track, e.audio, e.cause ?: e)
    }

    private fun fresh(f: Failures): Boolean = clock() - f.at < LEFT_ALONE_MS

    /** Whether one of the providers may have [track] to play just now ([AudioProvider.mayHave]). That there are any ([none]) says little: one stays once it was in use. */
    fun mayHave(track: Track): Boolean = asked(track) && providers.any { it.mayHave(track) }

    private fun asked(track: Track): Boolean =
        providers.isNotEmpty() && !track.uploaded && failures[track.id].let { it == null || it.count < MAX_FAILURES || !fresh(it) }

    companion object {
        /** How long a play waits for the providers before it starts from YouTube. */
        const val HEAD_START_MS = 3_000L

        /** How long they are waited for before YouTube is asked as well. */
        const val YOUTUBE_AFTER_MS = 1_000L

        /** How long they are waited for once YouTube has turned the song down. */
        const val LAST_CHANCE_MS = 12_000L

        /** Files of one song that may fail before it is YouTube's for [LEFT_ALONE_MS]. */
        const val MAX_FAILURES = 3
        const val LEFT_ALONE_MS = 10 * 60 * 1000L

        /** Whether [audio] can be read at [now]: its address still works, and is over https or from the local network. */
        fun usable(audio: Resolved.External, now: Long): Boolean = !audio.expired(now) && addressAllowed(audio.url)

        /** https anywhere; plain http only to this phone or the local network. */
        fun addressAllowed(url: String): Boolean {
            val u = url.toHttpUrlOrNull() ?: return false
            return u.isHttps || localHost(u.host)
        }

        /** Whether [host] says itself that it is this phone or on the local network (no name is looked up). */
        private fun localHost(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".localhost") || host == "local" || host.endsWith(".local")) return true
            // An address in numbers: this reads it without asking the DNS.
            if (':' !in host && !host.all { it.isDigit() || it == '.' }) return false
            val a = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
            val b = a.address.map { it.toInt() and 0xff }
            return a.isLoopbackAddress || (b.size == 4 && a.isSiteLocalAddress) ||
                (b.size == 4 && b[0] == 100 && b[1] in 64..127) || (b.size == 16 && b[0] and 0xfe == 0xfc)
        }
    }
}
