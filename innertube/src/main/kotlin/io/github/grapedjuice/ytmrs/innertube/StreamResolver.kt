package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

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

    /** [want] is what the stream was picked for (a high one only when the account got it), for fetching it again. */
    data class File(val stream: AudioStream, override val source: Source, val want: Want = Want.Play) : Resolved
    data class Hls(val hls: HlsAudio) : Resolved {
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
 * not available, and HLS once file URLs have been cut off on this network. Signed in, a
 * song refused signed out (Premium-only, age-restricted) is asked for again as the account
 * before giving up, and the account's own uploads are asked for that way from the start:
 * as the Samsung TV and the Cobalt TV (their URLs solved with the player script, with
 * [scripts]), visionOS, iOS Producer, then the embedded web player and YouTube Music's web
 * player. With Premium and high quality on, every song, uploads too, is asked for as
 * YouTube Music's web player before all of these.
 */
class StreamResolver(
    private val api: InnerTube,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scripts: PlayerScript? = null,
) {
    val players = PlayerApi(api)

    /**
     * Set once a file URL was refused (HTTP 403) even after fresh URLs: this network cuts
     * visionOS files off, so play HLS first from now on.
     */
    @Volatile var visionosHls: Boolean = false

    /**
     * The format a song is picked in, asked for at each resolve (the quality setting, and the
     * network the phone is on): [Want.Play], [Want.Saver] to save data, or [Want.High].
     */
    @Volatile var wantNow: () -> Want = { Want.Play }

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warming = AtomicBoolean(false)

    @Volatile private var premium: PremiumCheck? = null

    /** The account's Premium answer, kept for the session it was asked for; a failure is asked again after five minutes. */
    private class PremiumCheck(val session: Pair<Int, String?>, val premium: Boolean?, val at: Long)

    private val refusals = ConcurrentHashMap<String, Long>()

    /** Remembers for ten minutes that [source] refused [videoId]'s stream. */
    fun noteRefusal(videoId: String, source: Source) {
        refusals["$videoId|$source"] = clock()
        if (source == Source.VisionOs) visionosHls = true
    }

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
     * file it is.
     */
    suspend fun resolveFile(videoId: String, want: Want, uploaded: Boolean = false): Resolved.File =
        resolve(videoId, want, hls = false, uploaded) as Resolved.File

    private suspend fun resolve(videoId: String, asked: Want, hls: Boolean, uploaded: Boolean): Resolved {
        // High quality is for a Premium account's own player: any other case plays standard
        // quality, quietly (as the desktop app does).
        val want = asked.standard
        // Only the account that uploaded a song may play it: no use asking signed out.
        if (uploaded) {
            if (api.account == null) throw NeedsAccount(Refused("LOGIN_REQUIRED", "an upload plays only for the account it belongs to"))
            // Every client that serves an upload needs the player script: skipping the high one while it isn't ready would save nothing.
            high(videoId, asked, prepare = true)?.let { return it }
            return signedIn(videoId, want, uploaded = true) ?: throw IOException("the account's upload couldn't be resolved")
        }
        high(videoId, asked)?.let { return it }
        if (hls && visionosHls && !refused(videoId, Source.VisionOsHls)) {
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
            if (refused(videoId, Source.IosProducer)) throw IOException("this song's stream was refused")
            return Resolved.File(iosProducer(videoId), Source.IosProducer, Want.Aac)
        }
        return try {
            Resolved.File(visionOs(videoId, want, fresh = false), Source.VisionOs, want)
        } catch (e: Refused) {
            when {
                e.needsAccount -> signedIn(videoId, want) ?: throw NeedsAccount(e)
                // Gone, region-blocked, Made for Kids, or the account's own upload: as the
                // account first, then iOS Producer, which plays Made for Kids songs.
                e.notAvailable -> signedIn(videoId, want) ?: try {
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
     * after about 1 MiB), while the player script is not prepared yet (it is, in the background,
     * so the next song has it; with [prepare], it is waited for instead), for a song that player
     * refused lately, or when it fails.
     */
    private suspend fun high(videoId: String, asked: Want, prepare: Boolean = false): Resolved.File? {
        if (!asked.high) return null
        val session = api.account ?: return null
        val scripts = scripts ?: return null
        if (!prepare && !scripts.ready) {
            if (warming.compareAndSet(false, true)) background.launch { try { scripts.warm() } finally { warming.set(false) } }
            return null
        }
        if (refused(videoId, Source.WebMusicSignedIn) || !isPremium(session)) return null
        val client = SIGNED_IN_ORDER.first { it.source == Source.WebMusicSignedIn }
        return try {
            Resolved.File(signedInStream(videoId, client, asked, session), Source.WebMusicSignedIn, asked)
        } catch (e: Refused) {
            if (e.needsAccount) premium = null
            null
        } catch (_: IOException) {
            null
        }
    }

    /** Whether [session]'s account has Premium (asked once per session, again after a failed ask). */
    suspend fun isPremium(session: Session): Boolean {
        val key = session.sessionIndex to session.pageId
        premium?.let { c -> if (c.session == key && (c.premium != null || clock() - c.at < PREMIUM_RETRY_MS)) return c.premium == true }
        val answer = try {
            api.isPremium(session)
        } catch (_: IOException) {
            null
        }
        premium = PremiumCheck(key, answer, clock())
        return answer == true
    }

    /**
     * The song's file as the signed-in account, each client of [SIGNED_IN_ORDER] in turn: the
     * TVs first, which play whole files without Premium, then visionOS and iOS Producer, and
     * the web players last, whose files stop after about 1 MiB for an account without
     * Premium. The clients whose URLs the player script finishes are skipped without
     * [scripts], and so is any client whose stream was refused (a file cut off part way) in
     * the last ten minutes, so a retry goes on to the next one. An [uploaded] song skips the
     * clients that never serve uploads. Null signed out, or when none plays it.
     */
    private suspend fun signedIn(videoId: String, want: Want, uploaded: Boolean = false): Resolved.File? {
        val session = api.account ?: return null
        for (client in SIGNED_IN_ORDER) {
            if (uploaded && !client.uploads) continue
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
                    } catch (_: IOException) {
                    }
                }
            } catch (_: IOException) {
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
    internal class SignedInClient(val player: PlayerClient, val source: Source, val aacOnly: Boolean = false, val uploads: Boolean = true)

    internal companion object {
        const val REFUSAL_KEPT_MS = 10 * 60 * 1000L
        const val UNPLAYABLE_RETRY_MS = 300L
        const val PREMIUM_RETRY_MS = 5 * 60 * 1000L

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
