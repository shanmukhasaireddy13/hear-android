package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.TimeSource

/**
 * Where a stream came from. The signed-in ones asked as the account, for a song refused signed
 * out; [External] is not YouTube at all ([Resolved.External]).
 */
enum class Source {
    VisionOs, VisionOsHls, IosProducer, VisionOsSignedIn, IosProducerSignedIn,
    TvSignedIn, WebEmbeddedSignedIn, TvCobaltSignedIn, WebMusicSignedIn,
    External,
}

/** What to play for a song. */
sealed interface Resolved {
    val source: Source

    /** Standard only because High could not be asked for yet: asked again a moment later it may be High. */
    val provisional: Boolean get() = false

    /** [want] is what the stream was picked for (a high one only when the account got it), for fetching it again. */
    data class File(val stream: AudioStream, override val source: Source, val want: Want = Want.Play, override val provisional: Boolean = false) : Resolved
    data class Hls(val hls: HlsAudio, override val provisional: Boolean = false) : Resolved {
        override val source: Source get() = Source.VisionOsHls
    }

    /**
     * Audio from somewhere other than YouTube, found by one of the app's audio providers. What
     * it is said to be ([codec] to [bitrate]) is a hint: the opened file says what it is.
     */
    data class External(
        /** The provider that found it, by its id. */
        val provider: String,
        /**
         * The provider's own name for the file: the same one at another address keeps it, and no
         * other file has it. Kept beside a download, and logged: nothing secret in it.
         */
        val key: String,
        /** An https address, or an http one on the local network. It may be secret: never shown or logged. */
        val url: String,
        val kind: Kind = Kind.File,
        /** Sent with each request for it. */
        val headers: Map<String, String> = emptyMap(),
        val codec: String? = null,
        val container: String? = null,
        /** Bits per sample. */
        val bitDepth: Int? = null,
        /** Hz. */
        val sampleRate: Int? = null,
        /** kbps. */
        val bitrate: Int? = null,
        /** Bytes. */
        val size: Long? = null,
        /** dB above YouTube's target, as in [AudioStream.loudnessDb]; null plays it as loud as it is. */
        val loudnessDb: Float? = null,
        /** When [url] stops working (ms since 1970), if that is known: it is not used from then on. */
        val expiresAt: Long? = null,
    ) : Resolved {
        /** A plain file, or a [Dash] manifest that lists the song in pieces: played, but not downloaded. */
        enum class Kind { File, Dash }

        override val source: Source get() = Source.External

        fun expired(now: Long): Boolean = expiresAt != null && now >= expiresAt

        /** What it is said to be, without its address. */
        override fun toString(): String =
            "External $key from $provider ($kind, codec $codec, container $container, $bitDepth-bit, $sampleRate Hz, $bitrate kbps)"
    }
}

/** A stream that needs an account signed out users cannot have. */
class NeedsAccount(val refused: Refused) : IOException("sign in to play this song", refused)

/**
 * Picks the stream for a song: visionOS's file first, iOS Producer for what visionOS calls
 * not available, and HLS for a while after file URLs were cut off on this network. Signed in, a
 * song refused signed out (Premium-only, age-restricted, or its files cut off part way) is
 * asked for again as the account before giving up, and the account's own uploads are asked
 * for that way from the start:
 * as the Samsung TV and the Cobalt TV (their URLs solved with the player script, with
 * [scripts]), visionOS, iOS Producer, then the embedded web player and YouTube Music's web
 * player. With Premium and high quality on, every song, uploads too, is asked for as
 * YouTube Music's web player before all of these.
 */
class StreamResolver(
    private val api: InnerTube,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scripts: PlayerScript? = null,
    /** Told why a song wanted in High got standard quality. Never an address, a cookie or a name. */
    private val log: (String) -> Unit = {},
    /** How long a song about to play waits for the Premium check and the player script together. */
    private val scriptWaitMs: Long = SCRIPT_WAIT_MS,
    /** What [scriptWaitMs] is measured with. */
    private val timer: TimeSource = TimeSource.Monotonic,
) {
    val players = PlayerApi(api)

    /**
     * When a visionOS file URL was last refused (HTTP 403) even after fresh URLs, null if never:
     * for ten minutes from then this network is taken to cut those files off, and HLS is played first.
     */
    @Volatile private var visionosRefusedAt: Long? = null

    /**
     * The format a song is picked in, asked for at each resolve (the quality setting, and the
     * network the phone is on): [Want.Play], [Want.Saver] to save data, or [Want.High].
     */
    @Volatile var wantNow: () -> Want = { Want.Play }

    /**
     * Whether the person said the account has YouTube Music Premium, for when the check misses
     * it: it is not asked then.
     */
    @Volatile var premiumByHand: () -> Boolean = { false }

    /**
     * Whether an earlier check said the account has Premium: then its songs wait for this one even
     * after a failure. It is not a yes by itself.
     */
    @Volatile var premiumKnown: () -> Boolean = { false }

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The one warm-up of the player script there is at a time. */
    private var warming: Job? = null

    @Volatile private var premium: PremiumCheck? = null

    /** The Premium check under way, and the account it is about: two that want to know at once ask once. */
    private var asking: Pair<Who, Deferred<Boolean?>>? = null

    /** How many times [forgetPremium] ran: a check begun before the last one is not filed. */
    private var forgotten = 0

    /** The account's Premium answer, kept for the account and channel it was asked for; a failure is asked again after [PREMIUM_RETRY_MS]. */
    private class PremiumCheck(val who: Who, val premium: Boolean?, val at: Long)

    /** The songs that ended without an answer to the Premium check, or went ahead without one as it had failed lately: asked again, they wait. */
    private val letGo = ConcurrentHashMap.newKeySet<String>()

    private val refusals = ConcurrentHashMap<String, Long>()

    /**
     * Remembers for ten minutes that [source] refused [videoId]'s stream. A refusal from
     * [Source.VisionOs] also puts every song on HLS first, for ten minutes from the latest one.
     * True when it is news, so the next try is of another stream; false when it was remembered already.
     */
    fun noteRefusal(videoId: String, source: Source): Boolean {
        val news = !refused(videoId, source)
        refusals["$videoId|$source"] = clock()
        if (source == Source.VisionOs) visionosRefusedAt = clock()
        return news
    }

    /** Whether songs are played over HLS first just now, where there is no Opus to be had. */
    val onHls: Boolean get() = visionosRefusedAt?.let { clock() - it < REFUSAL_KEPT_MS } == true

    private fun refused(videoId: String, source: Source): Boolean {
        val at = refusals["$videoId|$source"] ?: return false
        if (clock() - at < REFUSAL_KEPT_MS) return true
        refusals.remove("$videoId|$source")
        return false
    }

    /** The stream for [videoId]; an [uploaded] song (the account's own) is asked for as the account only. */
    suspend fun resolve(videoId: String, uploaded: Boolean = false): Resolved = resolve(videoId, wantNow(), hls = true, uploaded)

    /**
     * The song's file in [want]'s format, never HLS: for a download, which is kept as the
     * file it is. With [prepare], as a download needs, high quality waits for the player
     * script however long that takes; without it, only as long as a song about to play does.
     */
    suspend fun resolveFile(videoId: String, want: Want, uploaded: Boolean = false, prepare: Boolean = true): Resolved.File =
        resolve(videoId, want, hls = false, uploaded, prepare) as Resolved.File

    private suspend fun resolve(videoId: String, asked: Want, hls: Boolean, uploaded: Boolean, prepare: Boolean = false): Resolved {
        // High quality is for a Premium account's own player: any other case plays standard
        // quality, quietly (as the desktop app does).
        val want = asked.standard
        // Only the account that uploaded a song may play it: no use asking signed out.
        if (uploaded && api.account == null) throw NeedsAccount(Refused("LOGIN_REQUIRED", "an upload plays only for the account it belongs to"))
        var early = false
        var unready = false
        fun passing(waiting: Boolean) {
            early = true
            if (waiting) unready = true
        }
        val wait = Wait(full = prepare)
        // For a song only the account plays: High once more, waited for in full, if it was
        // only not ready. The signed-in clients would wait for the player script anyway.
        val highAgain: suspend () -> Resolved.File? = {
            if (!unready) {
                null
            } else {
                early = false
                high(videoId, asked, uploaded, Wait(full = true), ::passing)
            }
        }
        val found = try {
            high(videoId, asked, uploaded, wait, ::passing)?.let { return it }
            if (uploaded) {
                signedIn(videoId, want, uploaded = true) ?: throw IOException("the account's upload couldn't be resolved")
            } else {
                standardStream(videoId, want, hls, wait, highAgain)
            }
        } finally {
            // After the song's own solving, which a newer player would not fit.
            scripts?.takeIf { it.stale }?.let { warmUp(it) }
        }
        return when {
            !early -> found
            found is Resolved.File -> found.copy(provisional = true)
            found is Resolved.Hls -> found.copy(provisional = true)
            else -> found
        }
    }

    /**
     * How long a song still waits for what is being fetched for it: [scriptWaitMs] in all, or
     * with [full] as long as it takes. Giving up on a wait does not stop what was waited for.
     */
    private inner class Wait(val full: Boolean) {
        private var leftMs = scriptWaitMs

        suspend fun on(job: Job, inFull: Boolean = full) {
            if (inFull) return job.join()
            val from = timer.markNow()
            withTimeoutOrNull(leftMs) { job.join() }
            leftMs = (leftMs - from.elapsedNow().inWholeMilliseconds).coerceAtLeast(0)
        }
    }

    /** The stream of a song that is not an upload, in the standard quality [want]. */
    private suspend fun standardStream(videoId: String, want: Want, hls: Boolean, wait: Wait, highAgain: suspend () -> Resolved.File?): Resolved {
        if (hls && onHls && !refused(videoId, Source.VisionOsHls)) {
            try {
                return Resolved.Hls(players.hlsAudio(videoId, api.visitorData()))
            } catch (e: Refused) {
                // Signed in, the file path below asks again as the account.
                if (e.needsAccount && api.account == null) throw NeedsAccount(e)
            } catch (_: IOException) {
                // Fall through to the file.
            }
        }
        if (refused(videoId, Source.VisionOs)) {
            // Files cut off for someone signed out can still be whole for the account: the TVs'
            // are, and they have Opus. iOS Producer, which is AAC only, comes after them. The
            // clients that need the player script are left for last when it is not ready in time.
            var noScript = false
            val scripts = scripts
            if (!wait.full && api.account != null && scripts != null && !scripts.ready) {
                wait.on(warmUp(scripts))
                noScript = !scripts.ready
            }
            // A song about to play doesn't sit through one slow client after another.
            var slow = false
            val timedOut: (() -> Unit)? = if (wait.full) null else ({ slow = true })
            // Without Premium the web players' files stop after about 1 MiB: iOS Producer's don't.
            val webLast = !premiumConfirmed()
            signedIn(videoId, want, timedOut = timedOut) { (!noScript || !it.player.js) && !(webLast && it.web) }?.let { return it }
            val failed = if (refused(videoId, Source.IosProducer)) {
                IOException("this song's stream was refused")
            } else {
                try {
                    return Resolved.File(iosProducer(videoId), Source.IosProducer, Want.Aac)
                } catch (e: IOException) {
                    e
                }
            }
            // Nothing else plays it: then the script is worth waiting for after all, and so
            // are the web players.
            if (!slow && (noScript || webLast)) {
                signedIn(videoId, want, timedOut = timedOut) { if (noScript) it.player.js else it.web }?.let { return it }
            }
            throw failed
        }
        return try {
            Resolved.File(visionOs(videoId, want, fresh = false), Source.VisionOs, want)
        } catch (e: Refused) {
            when {
                e.needsAccount -> highAgain() ?: signedIn(videoId, want) ?: throw NeedsAccount(e)
                // Gone, region-blocked, Made for Kids, or the account's own upload: as the
                // account first, then iOS Producer, which plays Made for Kids songs.
                e.notAvailable -> highAgain() ?: signedIn(videoId, want) ?: try {
                    if (refused(videoId, Source.IosProducer)) throw e
                    Resolved.File(iosProducer(videoId), Source.IosProducer, Want.Aac)
                } catch (_: IOException) {
                    throw e
                }
                else -> throw e
            }
        } catch (e: IOException) {
            // Network, 403, 5xx, a missing URL: once more with a fresh visitor ID.
            Resolved.File(visionOs(videoId, want, fresh = true), Source.VisionOs, want)
        }
    }

    /**
     * The 256 kbps stream of YouTube Music's web player for a Premium account, when [asked] wants
     * it: null (standard quality) signed out, without Premium (a plain account's web files stop
     * after about 1 MiB), for a song that player refused lately, when the Premium check or the
     * player script is not ready in time ([wait]; both go on, so a later song has them), when
     * there is nothing at 256 kbps, or when it fails. [passing] is told when asking again a
     * moment later may well do better, and whether it was only not ready.
     */
    private suspend fun high(videoId: String, asked: Want, uploaded: Boolean, wait: Wait, passing: (waiting: Boolean) -> Unit): Resolved.File? {
        if (!asked.high) return null
        fun lower(why: String): Resolved.File? {
            log("$videoId: standard quality instead of High: $why")
            return null
        }
        val session = api.account ?: return lower("signed out, so not Premium")
        val scripts = scripts ?: return lower("no script solver")
        if (refused(videoId, Source.WebMusicSignedIn)) {
            passing(false)
            return lower("refused lately")
        }
        // Asked before the script is waited for: without Premium there is nothing to wait for.
        // A check that failed lately is likely to be slow to fail again: songs skipped through
        // don't each wait for that. The one asked for again does, and has the answer, and so does
        // any song of an account that had Premium before.
        val failed = failedLately(session.who)
        val check = premiumCheck(session)
        if (wait.full || !failed || premiumKnown() || !letGo.add(videoId)) wait.on(check)
        if (!check.isCompleted) {
            letGo.add(videoId)
            // A song that didn't wait because the check keeps failing doesn't wait for it in full
            // later on either ([highAgain]).
            passing(premiumKnown() || !failed)
            return lower("Premium check not answered yet")
        }
        when (check.await()) {
            false -> return lower("not Premium")
            null -> {
                letGo.add(videoId)
                passing(false)
                return lower("Premium check failed")
            }
            true -> Unit
        }
        if (!scripts.ready) {
            // Every client that serves an upload needs the script: skipping this one would save nothing.
            wait.on(warmUp(scripts), inFull = wait.full || uploaded)
            if (!scripts.ready) {
                passing(true)
                return lower("script not ready")
            }
        }
        val client = SIGNED_IN_ORDER.first { it.source == Source.WebMusicSignedIn }
        return try {
            val stream = signedInStream(videoId, client, asked, session)
            if (stream.itag in PREMIUM_ITAGS) return Resolved.File(stream, Source.WebMusicSignedIn, asked)
            // Less than 256 kbps: visionOS has the same Opus. Where its files are out, this
            // player's Opus is better than the AAC left after it.
            // An upload is never asked of visionOS: its other clients come next. Premium only
            // said by hand may be none, and then this file stops after about 1 MiB.
            val elsewhereAac = !uploaded && !premiumByHand() && stream.opus && (refused(videoId, Source.VisionOs) || onHls)
            lower("no 256 kbps format, itag ${stream.itag}")
            // Kept as the standard file it is, never as a 256 kbps one.
            if (elsewhereAac) Resolved.File(stream, Source.WebMusicSignedIn, asked.standard) else null
        } catch (e: Refused) {
            if (e.needsAccount) premium = null
            lower("${e.javaClass.simpleName} ${e.status}")
        } catch (e: IOException) {
            // The network or a server's error passes: a moment later it may well be High. A request
            // turned down, or an answer with no stream in it, would only come again.
            if (e !is NoStream && !(e is ApiError && e.status < 500 && e.status != 429)) passing(false)
            lower(e.javaClass.simpleName + if (e is ApiError) " ${e.status}" else "")
        }
    }

    /** Starts preparing the player script, or gives the warm-up that is under way. */
    @Synchronized
    private fun warmUp(scripts: PlayerScript): Job =
        warming?.takeIf { it.isActive } ?: background.launch { scripts.warm() }.also { warming = it }

    /**
     * Prepares the player script ahead of the first song in high quality, unless the account is
     * known not to have Premium: without it the script is not wanted.
     */
    suspend fun warmHigh() {
        val session = api.account ?: return
        val scripts = scripts ?: return
        if (premiumCheck(session).await() != false) warmUp(scripts)
    }

    /**
     * Whether the signed-in account may have Premium: false signed out, and once it was said not
     * to. Never asks or waits.
     */
    fun mayHavePremium(): Boolean {
        val session = api.account ?: return false
        if (premiumByHand()) return true
        val check = premium ?: return true
        return check.who != session.who || check.premium != false
    }

    /** Whether the account's Premium check has said yes: [premiumByHand] is not one. */
    private fun premiumConfirmed(): Boolean {
        val who = api.account?.who ?: return false
        return premium?.let { it.who == who && it.premium == true } == true
    }

    /** Whether [session]'s account has Premium (asked once per account and channel, again after a failed ask). */
    suspend fun isPremium(session: Session): Boolean = premiumCheck(session).await() == true

    @Synchronized
    private fun failedLately(who: Who): Boolean =
        premium?.let { it.who == who && it.premium == null && clock() - it.at < PREMIUM_FAILED_MS } == true

    /** Forgets what was said of Premium, also by a check still under way: for a sign-in or sign-out. */
    @Synchronized
    fun forgetPremium() {
        forgotten++
        premium = null
        asking = null
        letGo.clear()
    }

    /**
     * What [isPremium] goes by, null for a check that failed, now or a moment ago: the answer
     * kept, else the one check under way for the account. It runs on its own, so it is finished
     * and kept when whoever asked stops waiting.
     */
    @Synchronized
    private fun premiumCheck(session: Session): Deferred<Boolean?> {
        if (premiumByHand()) return CompletableDeferred<Boolean?>(true)
        val key = session.who
        val kept = premium
        if (kept != null && kept.who == key && (kept.premium != null || clock() - kept.at < PREMIUM_RETRY_MS)) return CompletableDeferred(kept.premium)
        asking?.let { (who, check) -> if (who == key && check.isActive) return check }
        val begun = forgotten
        return background.async {
            val answer = try {
                api.isPremium(session)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The network, or an answer that can't be read.
                null
            }
            // An answer that comes after a switch of account does not take the new one's place.
            synchronized(this@StreamResolver) {
                val now = api.account?.who
                if (begun == forgotten && (now == null || now == key)) premium = PremiumCheck(key, answer, clock())
                if (answer != null) letGo.clear()
            }
            answer
        }.also { asking = key to it }
    }

    /**
     * The song's file as the signed-in account, each client of [SIGNED_IN_ORDER] in turn: the
     * TVs first, which play whole files without Premium, then visionOS and iOS Producer, and
     * the web players last, whose files stop after about 1 MiB for an account without
     * Premium. The clients whose URLs the player script finishes are skipped without
     * [scripts], and so is any client whose stream was refused (a file cut off part way) in
     * the last ten minutes, so a retry goes on to the next one. An [uploaded] song skips the
     * clients that never serve uploads. With [timedOut], the first request that times out ends
     * the asking and is told. Null signed out, or when none plays it.
     */
    private suspend fun signedIn(
        videoId: String,
        want: Want,
        uploaded: Boolean = false,
        timedOut: (() -> Unit)? = null,
        which: (SignedInClient) -> Boolean = { true },
    ): Resolved.File? {
        val session = api.account ?: return null
        for (client in SIGNED_IN_ORDER) {
            if (uploaded && !client.uploads || !which(client)) continue
            if (refused(videoId, client.source)) continue
            if (client.player.js && scripts == null) continue
            try {
                return Resolved.File(signedInStream(videoId, client, want, session), client.source, want)
            } catch (e: Refused) {
                // The TV sometimes calls a song unplayable once and plays it when asked again.
                if (client.player == PlayerClient.TV_SAMSUNG && e.status == "UNPLAYABLE") {
                    delay(UNPLAYABLE_RETRY_MS)
                    try {
                        return Resolved.File(signedInStream(videoId, client, want, session), client.source, want)
                    } catch (again: IOException) {
                        if (timedOut != null && again is InterruptedIOException) {
                            timedOut()
                            return null
                        }
                    }
                }
            } catch (e: IOException) {
                if (timedOut != null && e is InterruptedIOException) {
                    timedOut()
                    return null
                }
            }
        }
        return null
    }

    /** [client]'s file for [videoId], asked as the account. */
    private suspend fun signedInStream(videoId: String, client: SignedInClient, want: Want, session: Session): AudioStream {
        val p = client.player
        if (!p.js) return players.audioStream(videoId, p, if (client.aacOnly) Want.Aac else want, visitor(session), session)
        val scripts = scripts ?: throw IOException("no player script solver")
        return solved(videoId, p, want, session, scripts)
    }

    private suspend fun solved(videoId: String, client: PlayerClient, want: Want, session: Session, scripts: PlayerScript): AudioStream =
        players.solvedStream(videoId, client, want, visitor(session), session, scripts)

    private suspend fun visitor(session: Session): String = session.visitorData ?: api.visitorData()

    /**
     * A fresh URL for the same file after a 403: same source, and the same size, or the
     * bytes already played would not line up.
     */
    suspend fun refresh(videoId: String, source: Source, size: Long, want: Want = Want.Play): AudioStream {
        val stream = when (source) {
            Source.IosProducer -> iosProducer(videoId)
            Source.VisionOsSignedIn, Source.IosProducerSignedIn, Source.TvSignedIn,
            Source.WebEmbeddedSignedIn, Source.TvCobaltSignedIn, Source.WebMusicSignedIn -> {
                // The same client again: another one would give another file.
                val session = api.account ?: throw IOException("signed out")
                signedInStream(videoId, SIGNED_IN_ORDER.first { it.source == source }, want, session)
            }
            else -> visionOs(videoId, want, fresh = false)
        }
        if (stream.size != size) throw IOException("the stream changed size")
        return stream
    }

    private suspend fun visionOs(videoId: String, want: Want, fresh: Boolean): AudioStream =
        players.audioStream(videoId, PlayerClient.VISIONOS, want, api.visitorData(fresh))

    private suspend fun iosProducer(videoId: String): AudioStream =
        players.audioStream(videoId, PlayerClient.IOS_PRODUCER, Want.Aac, api.visitorData())

    /**
     * A client asked as the account, the [source] its streams count as, whether it is asked
     * for AAC only, and whether it serves the account's [uploads] (the iOS clients give only
     * a short preview of one).
     */
    internal class SignedInClient(val player: PlayerClient, val source: Source, val aacOnly: Boolean = false, val uploads: Boolean = true) {
        val web: Boolean get() = player == PlayerClient.WEB_EMBEDDED || player == PlayerClient.WEB_REMIX
    }

    internal companion object {
        const val REFUSAL_KEPT_MS = 10 * 60 * 1000L
        const val UNPLAYABLE_RETRY_MS = 300L
        /** Less than a prepared song waits before it is asked for again, so that this asks anew. */
        const val PREMIUM_RETRY_MS = 4 * 1000L
        /** How long after a failed check a song's first ask doesn't wait for the next one. */
        const val PREMIUM_FAILED_MS = 30 * 1000L
        const val SCRIPT_WAIT_MS = 4_000L

        /** Premium's 256 kbps formats: Opus and AAC. */
        private val PREMIUM_ITAGS = setOf(774, 141)

        /**
         * The clients asked as the account, in order. The web players come last: without
         * Premium (and without a PO token) their files stop after about 1 MiB, so a song would
         * play a few seconds and fail.
         */
        val SIGNED_IN_ORDER = listOf(
            SignedInClient(PlayerClient.TV_SAMSUNG, Source.TvSignedIn),
            SignedInClient(PlayerClient.TV_COBALT, Source.TvCobaltSignedIn),
            SignedInClient(PlayerClient.VISIONOS, Source.VisionOsSignedIn, uploads = false),
            SignedInClient(PlayerClient.IOS_PRODUCER, Source.IosProducerSignedIn, aacOnly = true, uploads = false),
            SignedInClient(PlayerClient.WEB_EMBEDDED, Source.WebEmbeddedSignedIn),
            SignedInClient(PlayerClient.WEB_REMIX, Source.WebMusicSignedIn),
        )
    }
}
