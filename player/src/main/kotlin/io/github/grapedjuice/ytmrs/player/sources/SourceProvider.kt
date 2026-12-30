package io.github.grapedjuice.ytmrs.player.sources

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.extractor.Extractor
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.sources.FoundAudio
import io.github.grapedjuice.ytmrs.innertube.sources.Go
import io.github.grapedjuice.ytmrs.innertube.sources.Kept
import io.github.grapedjuice.ytmrs.innertube.sources.Purpose
import io.github.grapedjuice.ytmrs.innertube.sources.SourceFail
import io.github.grapedjuice.ytmrs.innertube.sources.SourceFinder
import io.github.grapedjuice.ytmrs.innertube.sources.SourceSong
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.innertube.sources.Why
import io.github.grapedjuice.ytmrs.innertube.sources.asSourceSong
import io.github.grapedjuice.ytmrs.innertube.sources.head
import io.github.grapedjuice.ytmrs.innertube.sources.mayPass
import io.github.grapedjuice.ytmrs.innertube.sources.open
import io.github.grapedjuice.ytmrs.innertube.sources.rightLength
import io.github.grapedjuice.ytmrs.innertube.sources.stoppable
import io.github.grapedjuice.ytmrs.innertube.sources.unreached
import io.github.grapedjuice.ytmrs.player.AudioProvider
import io.github.grapedjuice.ytmrs.player.AudioRequest
import io.github.grapedjuice.ytmrs.player.ExternalDataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/**
 * The user's sources as somewhere songs' audio comes from: asks them in their order, opens the file
 * of the first that has the song, and passes a source over for a song whose file there was no use.
 *
 * A play waits three seconds, longer only when YouTube wants an account for the song, and the
 * lookup goes on without it: what it finds is there for the next time the song starts, and the
 * next song's is begun early ([prefetch]).
 * A download waits for a source that can't answer just now, since what it takes instead is kept
 * for good.
 */
@OptIn(UnstableApi::class)
internal class SourceProvider(
    private val finder: SourceFinder,
    /** The user's list, in its order. */
    private val sources: () -> List<UserSource>,
    /** Whether downloads come from the sources too. */
    private val downloads: () -> Boolean,
    /** Whether the sources may be used on the network the phone is on now. */
    private val allowedHere: () -> Boolean,
    /** Whether the phone can play audio of a type. */
    private val decodes: (mime: String) -> Boolean,
    /** Everything the player reads, to tell what a file is by. */
    private val extractors: () -> Array<Extractor> = { ExternalDataSource.EXTRACTORS.createExtractors() },
    private val now: () -> Long,
    private val wall: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) : AudioProvider {
    override val id: String get() = ID
    private val client = finder.client
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A song's file at a source, found and opened: a manifest is read already ([pieces]). */
    private class Opened(val found: FoundAudio, val audio: Resolved.External, val pieces: DashManifest? = null)

    private class Lookup(val song: SourceSong, val task: Deferred<Opened?>)

    /** The lookups going on, by song id, the last one asked for last: the playing song's and the next one's. */
    private val lookups = LinkedHashMap<String, Lookup>()

    /** What they found, by song id. */
    private val ready = Kept<Opened>(now)

    /** The sources passed over for a song: a song id and a source's mark. */
    private val passedOver = Kept<Unit>(now)

    /** The files given out lately, by [Resolved.External.key]. */
    private val given = object : LinkedHashMap<String, Opened>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Opened>): Boolean = size > GIVEN
    }

    /** Which of the user's lists is in use. Guarded by [lookups]. */
    private var list = 0

    /** One song's download, from its first ask until it's saved or left to YouTube. */
    private class Saving(val go: Go, val started: Long) {
        val tried = HashSet<Long>()

        /** The hosts of the sources that weren't available. */
        val missed = TreeSet<String>()

        /** The file given last, and what went wrong if it couldn't be saved. */
        @Volatile var current: Opened? = null
        @Volatile var failure: Throwable? = null
    }

    private val savings = ConcurrentHashMap<String, Saving>()

    /** The list changed: every lookup going on is void, and nothing remembered of the old one counts. The playing song stays as it is. */
    fun changed() {
        val going = synchronized(lookups) {
            list++
            ready.clear()
            lookups.values.toList().also { lookups.clear() }
        }
        going.forEach { it.task.cancel() }
        passedOver.clear()
        finder.clear()
    }

    /** Looks [track] up ahead of its turn. */
    fun prefetch(track: Track) {
        if (allowedHere()) lookUp(track)
    }

    override suspend fun find(request: AudioRequest): Resolved.External? = when {
        !allowedHere() -> null
        request.purpose == AudioRequest.Purpose.Download -> save(request.track)
        // Picked up partway: another file may be another master of the song.
        request.startMs > 0 -> null
        request.purpose == AudioRequest.Purpose.Cast -> toCast(request.track)
        else -> lookUp(request.track)?.await()?.audio
    }

    /** Whether a source is on, may be used on this network, answers, and wasn't passed over for the song. */
    override fun mayHave(track: Track): Boolean =
        allowedHere() && track.asSourceSong() != null && finder.left(sources()) { (track.id to it) in passedOver } > 0

    /** The song's file for a speaker, held to the song's length here: no player on the phone opens it. */
    private suspend fun toCast(track: Track): Resolved.External? {
        val o = lookUp(track)?.await() ?: return null
        // In pieces, which a speaker can't be sent.
        if (o.pieces != null) return null
        try {
            inspect(track.id, o)
            return o.audio
        } catch (e: SourceFail) {
            ready.remove(track.id)
            finder.forget(o.found)
            if (e.unreached) finder.coolOff(o.found)
            passOver(track.id, o.found, e.mayPass)
            return null
        }
    }

    /** The lookup of [track], joined if it's going on. Null when no source is asked for it. */
    private fun lookUp(track: Track): Deferred<Opened?>? {
        if (sources().none { it.enabled }) return null
        val song = track.asSourceSong() ?: return null
        val moot = ArrayList<Lookup>()
        val task = synchronized(lookups) {
            ready[track.id]?.takeIf { it.found.song == song }?.let { return CompletableDeferred(it) }
            val going = lookups.remove(track.id)
            if (going != null && going.song == song && going.task.isActive) {
                lookups[track.id] = going
                return going.task
            }
            going?.let { moot += it }
            while (lookups.size >= AT_ONCE) lookups.remove(lookups.keys.first())?.let { moot += it }
            val from = list
            val task = scope.async {
                val found = inTurn(track.id, song)
                synchronized(lookups) {
                    if (lookups[track.id]?.song == song) lookups.remove(track.id)
                    // Found by sources that aren't the ones in use any more: not used.
                    found?.takeIf { from == list }?.also { ready.keep(track.id, keptFor(it), it) }
                }
            }
            lookups[track.id] = Lookup(song, task)
            task
        }
        moot.forEach { it.task.cancel() }
        return task
    }

    /** How long a found file's address is good for. */
    private fun keptFor(o: Opened): Long = o.audio.expiresAt?.let { (it - wall()).coerceIn(0, KEPT) } ?: KEPT

    /**
     * The song from the first of the sources that has it and whose file opens. One whose file is no use
     * is passed over for the song for a while, and the next is asked: each once at most, so this ends.
     */
    private suspend fun inTurn(id: String, song: SourceSong): Opened? {
        val until = now() + BUDGET
        val tried = HashSet<Long>()
        while (true) {
            val skip = { mark: Long -> mark in tried || (id to mark) in passedOver }
            val left = until - now()
            if (left <= 0) return null
            val found = withTimeoutOrNull(left) { finder.find(sources(), song, Purpose.Play, skip) } ?: return null
            val others = finder.left(sources()) { skip(it) || it == found.source.mark } > 0
            val within = (until - now()).coerceAtLeast(1).let { if (others) minOf(it, OPEN) else it }
            try {
                return opened(found, within).also { log("$id: ${it.audio.size} bytes from the source ${found.source.host}") }
            } catch (e: SourceFail) {
                log("$id: not played from the source ${found.source.host} (${e.message})")
                finder.forget(found)
                // The next song's file would wait on that server as long.
                if (e.unreached) finder.coolOff(found)
                passOver(id, found, e.mayPass)
                tried += found.source.mark
            }
        }
    }

    /** The file's start, to see that it's served, how large it is and that it can be read from anywhere. */
    private suspend fun opened(found: FoundAudio, within: Long): Opened {
        if (found.audio.dash) return listed(found, within)
        val head = withTimeoutOrNull(within) { client.head(found.audio.url, found.local) } ?: throw SourceFail(Why.Slow)
        val said = found.audio
        val audio = Resolved.External(
            provider = ID,
            key = "${hex(found.source.mark)}/${hex(found.trackMark)}/${head.size}",
            url = head.url,
            codec = said.codec,
            container = said.container,
            bitDepth = said.bitDepth?.toInt(),
            sampleRate = said.sampleRate?.toInt(),
            size = head.size,
            expiresAt = said.expires,
        )
        return Opened(found, audio).also { synchronized(given) { given[audio.key] = it } }
    }

    /** The same for a song in pieces: the manifest that lists them, which says how long it runs. */
    private suspend fun listed(found: FoundAudio, within: Long): Opened {
        val (text, at) = try {
            withTimeoutOrNull(within) { stoppable { stop -> client.read(found.audio.url, found.local, stop) } } ?: throw SourceFail(Why.Slow)
        } catch (e: SourceFail) {
            // Its address ran out: the manifest is a file like any other, and not the source itself.
            throw if (e.why == Why.Declined) SourceFail(Why.Gone) else e
        }
        val pieces = SourcePieces.read(text, at)
        if (wrong(found, pieces.getPeriodDurationMs(0), MimeTypes.AUDIO_FLAC) != null) throw SourceFail(Why.Unusable)
        val best = pieces.getPeriod(0).adaptationSets[0].representations[0].format
        val audio = Resolved.External(
            provider = ID,
            key = "${hex(found.source.mark)}/${hex(found.trackMark)}/pieces",
            url = at,
            kind = Resolved.External.Kind.Dash,
            codec = found.audio.codec,
            container = found.audio.container,
            bitDepth = found.audio.bitDepth?.toInt(),
            sampleRate = best.sampleRate.takeIf { it > 0 } ?: found.audio.sampleRate?.toInt(),
            expiresAt = found.audio.expires,
        )
        return Opened(found, audio, pieces).also { synchronized(given) { given[audio.key] = it } }
    }

    override fun pieces(audio: Resolved.External): DashManifest? = given(audio)?.pieces

    private fun given(audio: Resolved.External): Opened? = synchronized(given) { given[audio.key] }

    /** The name of the source [audio] is from, to show. */
    fun nameOf(audio: Resolved.External): String? = given(audio)?.found?.source?.name

    private fun passOver(id: String, found: FoundAudio, mayPass: Boolean) = passedOver.keep(id to found.source.mark, if (mayPass) RETRY else REFUSED, Unit)

    /** Checked as they're read: each address, each redirect, and where each name leads. Not over mobile data, when the sources aren't to use it. */
    override fun client(audio: Resolved.External): OkHttpClient {
        if (!allowedHere()) throw SourceFail(Why.Refused)
        return client.audio(fromLocal = given(audio)?.found?.local == true)
    }

    override suspend fun refresh(track: Track, audio: Resolved.External): Resolved.External? {
        val old = given(audio)?.found ?: return null
        if (!allowedHere()) return null
        ready.remove(track.id)
        finder.forget(old)
        // That source alone, and in the quality the song began in: any other file isn't this one.
        val same = sources().filter { it.mark == old.source.mark }.map { it.copy(quality = old.source.quality) }
        return withTimeoutOrNull(FOUND_AGAIN) {
            val new = finder.find(same, old.song, Purpose.Play)?.takeIf(old::sameFile) ?: return@withTimeoutOrNull null
            // (Another size gives another key.)
            opened(new, FOUND_AGAIN).audio.takeIf { it.key == audio.key }
        }
    }

    override fun accepts(track: Track, audio: Resolved.External, durationMs: Long?, format: Format?): Boolean {
        val found = given(audio)?.found ?: return true
        val why = wrong(found, durationMs, format?.sampleMimeType) ?: return true
        log("${track.id}: not played from the source ${found.source.host} ($why)")
        passOver(track.id, found, mayPass = false)
        return false
    }

    /** What's wrong with an opened file for the song, if anything is. */
    private fun wrong(found: FoundAudio, durationMs: Long?, mime: String?): String? = when {
        durationMs == null -> "it doesn't say how long it runs"
        !rightLength(found.song.duration, found.duration, durationMs) -> "it runs ${durationMs / 1000} s, not the song's ${found.song.duration ?: found.duration} s"
        mime != null && !decodes(mime) -> "this phone can't play $mime"
        else -> null
    }

    override fun failed(track: Track, audio: Resolved.External, error: Throwable) {
        val o = given(audio) ?: return
        ready.remove(track.id)
        savings[track.id]?.let { s ->
            if (s.current?.audio?.key == audio.key) {
                s.failure = error
                return
            }
        }
        // Cut off because the phone went over to mobile data: not the source's doing.
        if (!allowedHere()) return
        finder.forget(o.found)
        val bad = Failure.of(error)
        if (bad.unreached) finder.coolOff(o.found)
        if ((track.id to o.found.source.mark) !in passedOver) passOver(track.id, o.found, bad.mayPass)
    }

    /** What a failed read or save says of its source. */
    private class Failure(val unreached: Boolean, val mayPass: Boolean, val after: Long? = null) {
        companion object {
            fun of(e: Throwable): Failure {
                val causes = generateSequence(e) { it.cause }.take(10).toList()
                causes.firstNotNullOfOrNull { it as? SourceFail }?.let { return Failure(it.unreached, it.mayPass, it.after) }
                causes.firstNotNullOfOrNull { it as? HttpDataSource.InvalidResponseCodeException }?.let {
                    val busy = it.responseCode == 429 || it.responseCode >= 500
                    return Failure(busy, mayPass = true)
                }
                if (causes.any { it is ParserException }) return Failure(unreached = false, mayPass = false)
                val network = causes.any { it is HttpDataSource.HttpDataSourceException }
                return Failure(network, mayPass = network || causes.any { it is IOException })
            }
        }
    }

    /**
     * The song's file from the first source that lets its files be downloaded and has it: one that is the
     * song. A source that can't answer just now is waited for, a minute at most, and asked once more; one
     * that two downloads running found unavailable isn't waited for for ten minutes. Asked again after the
     * file it gave [failed], the same download goes on.
     */
    private suspend fun save(track: Track): Resolved.External? {
        if (!downloads() || sources().none { it.enabled && it.allowDownloads }) return null
        // What's kept for good is held to the song's length, so that has to be known.
        val song = track.asSourceSong()?.takeIf { it.duration != null } ?: return null
        val s = savings[track.id]?.takeIf { it.failure != null } ?: Saving(finder.go(), now())
        savings[track.id] = s
        s.failure?.let { e -> s.current?.let { notSaved(track.id, s, it.found, Failure.of(e)) } }
        s.failure = null
        s.current = null
        while (true) {
            // One that couldn't answer twice has had its second go.
            val skip = { mark: Long -> mark in s.tried || s.go.times(mark) > 1 || (track.id to mark) in passedOver }
            finder.waitOut(sources(), skip)
            val found = finder.find(sources(), song, Purpose.Download, skip, s.go)
            if (found == null) {
                // One that couldn't say whether it has the song is asked once more too, but not for ever.
                if (now() - s.started < WAITS && finder.dueBack(sources(), skip)) continue
                s.missed += finder.unavailable(sources(), skip)
                if (s.missed.isNotEmpty()) log("download ${track.id}: from YouTube, as the source ${s.missed.joinToString()} wasn't available")
                savings.remove(track.id, s)
                return null
            }
            try {
                val file = opened(found, OPEN)
                inspect(track.id, file)
                s.current = file
                return file.audio
            } catch (e: SourceFail) {
                notSaved(track.id, s, found, Failure(e.unreached, e.mayPass, e.after))
            }
        }
    }

    /** Whether the file is the song, by what its header says, before all of it is fetched. */
    private suspend fun inspect(id: String, o: Opened) {
        val size = o.audio.size ?: throw SourceFail(Why.Unusable)
        val seen = withTimeoutOrNull(OPEN) {
            stoppable { stop ->
                try {
                    look(size, extractors()) { at -> client.open(o.audio.url, o.found.local, at, stop) }
                } catch (e: SourceFail) {
                    throw e
                } catch (_: ParserException) {
                    throw SourceFail(Why.Unusable)
                } catch (_: IOException) {
                    throw SourceFail(Why.Unreachable)
                } catch (_: RuntimeException) {
                    // A damaged file can trip its reader up.
                    throw SourceFail(Why.Unusable)
                }
            }
        } ?: throw SourceFail(Why.Slow)
        val why = wrong(o.found, seen.durationMs, seen.format.sampleMimeType) ?: return
        log("$id: not the song at the source ${o.found.source.host} ($why)")
        throw SourceFail(Why.Unusable)
    }

    private fun notSaved(id: String, s: Saving, found: FoundAudio, bad: Failure) {
        val mark = found.source.mark
        finder.forget(found)
        // Not now, though it may be in a moment: asked once more, when its server says.
        if (bad.mayPass && s.go.times(mark) == 0) {
            log("download $id: the source ${found.source.host} is asked again in a while")
            s.go.add(mark)
            finder.rest(found, bad.after)
            return
        }
        log("download $id: not saved from the source ${found.source.host}")
        if (bad.unreached) {
            finder.failedTwice(found, s.go)
            finder.coolOff(found)
            s.missed += found.source.host
        }
        passOver(id, found, bad.mayPass)
        s.tried += mark
    }

    override fun saved(track: Track, audio: Resolved.External) {
        savings.remove(track.id)
        given(audio)?.let { finder.worked(it.found) }
    }

    internal companion object {
        const val ID = "sources"

        /** Lookups at once: the song that plays, and the next one. */
        private const val AT_ONCE = 2
        private const val GIVEN = 64

        /** All the sources together, for a song to play. */
        private const val BUDGET = 60_000L

        /** How long one source's file has to open in, while another is left to ask. */
        private const val OPEN = 15_000L

        /** How long a source has to say where a file that stopped partway is now. */
        private const val FOUND_AGAIN = 15_000L

        /** How long a found file is taken from here, when its address doesn't run out sooner. */
        private const val KEPT = 5 * 60_000L

        /** How long a source is passed over for a song whose file it couldn't give just now. */
        private const val RETRY = 60_000L

        /** And for one whose file is no use, whenever it's asked for. */
        private const val REFUSED = 10 * 60_000L

        /** The longest a download goes on waiting for sources, all told. */
        private const val WAITS = 120_000L

        private fun hex(n: Long): String = java.lang.Long.toHexString(n)
    }
}
