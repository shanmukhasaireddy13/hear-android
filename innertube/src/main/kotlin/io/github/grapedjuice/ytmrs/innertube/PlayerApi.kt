package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.io.encoding.Base64

/** A client the `/player` endpoint is asked as. Its stream URLs must be fetched with its [ua]. */
data class PlayerClient(
    val name: String,
    /** `X-YouTube-Client-Name`. */
    val id: String,
    val version: String,
    val ua: String,
    val model: String?,
    val os: String?,
    val osVersion: String?,
    val make: String? = "Apple",
    /**
     * Its stream URLs carry challenges the player script solves (see [PlayerScript]), and it
     * is asked with the script's signature timestamp, a Referer and an X-Origin.
     */
    val js: Boolean = false,
    /** The site its requests come from (for the account's SAPISIDHASH too). */
    val origin: String = PlayerApi.ORIGIN,
) {
    companion object {
        const val VISIONOS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        const val IOS_PRODUCER_UA = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        const val TV_SAMSUNG_UA = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"
        const val TV_COBALT_UA = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        const val WEB_EMBEDDED_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.5 Safari/605.1.15,gzip(gfe)"
        const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /** Plain stream URLs: no signature, no throttle parameter, no PO token. */
        val VISIONOS = PlayerClient("VISIONOS", "101", "1.02", VISIONOS_UA, "RealityDevice17,1", "visionOS", "26.5.23O471")

        /** Plays what the first says is not available (Made for Kids songs): direct AAC files. */
        val IOS_PRODUCER = PlayerClient("IOS_PRODUCER", "92", "0.147.945", IOS_PRODUCER_UA, "iPhone16,2", "iPhone", "18.3.2.22D82")

        /**
         * A Samsung TV. Signed in it plays the account's uploads and what needs an account,
         * whole files without a PO token and without Premium; its URLs need the solver.
         */
        val TV_SAMSUNG = PlayerClient("TVHTML5", "7", "5.20260707", TV_SAMSUNG_UA, "UKS9800", "Tizen", "2.4.0", make = "Samsung", js = true)

        /** The embedded web player: files cut off after about 1 MiB without Premium. */
        val WEB_EMBEDDED = PlayerClient("WEB_EMBEDDED_PLAYER", "56", "2.20260708.00.00", WEB_EMBEDDED_UA, null, null, null, make = null, js = true)

        /** The TV player as a Cobalt device. */
        val TV_COBALT = PlayerClient("TVHTML5", "7", "5.20260707", TV_COBALT_UA, null, null, null, make = null, js = true)

        /** YouTube Music's web player: whole files for Premium accounts; others are cut off after about 1 MiB. */
        val WEB_REMIX = PlayerClient("WEB_REMIX", "67", "1.20260707.12.00", WEB_UA, null, null, null, make = null, js = true, origin = "https://music.youtube.com")
    }
}

/** The audio format a stream is picked in. */
enum class Want {
    /** Whichever sounds best: Opus, else AAC. */
    Play,

    /** AAC only. */
    Aac,

    /** The smallest: low-rate Opus, else HE-AAC (for saving mobile data). */
    Saver,

    /** The smallest AAC: HE-AAC (about 48 kbps), else the usual AAC. */
    AacSaver,

    /** Premium's 256 kbps: Opus (774), else AAC (141), else what [Play] takes. */
    High,

    /** Premium's 256 kbps AAC (141), else what [Aac] takes. */
    HighAac,

    /** Premium's 256 kbps Opus (774), else [Play]'s Opus (251), else AAC. */
    HighOpus;

    /** Asks for the 256 kbps streams only an account with Premium gets. */
    val high: Boolean get() = this == High || this == HighAac || this == HighOpus

    /** What the same choice takes without them: where [high] falls back to. */
    val standard: Want
        get() = when (this) {
            High, HighOpus -> Play
            HighAac -> Aac
            else -> this
        }
}

/** The player will not play this video: [status] is LOGIN_REQUIRED, UNPLAYABLE, ERROR and so on. */
class Refused(val status: String, val reason: String) : IOException("$status: $reason") {
    val needsAccount: Boolean get() = message.orEmpty().let { it.contains("LOGIN_REQUIRED") || it.contains("Premium") }
    val notAvailable: Boolean get() = status == "ERROR" || status == "UNPLAYABLE"

    /** It plays for someone signed in: age-restricted, or YouTube's check for bots. */
    val wantsSignIn: Boolean get() = status == "LOGIN_REQUIRED"

    /** YouTube's check for bots, which is about the phone and its network: any other song would be refused too. */
    val botCheck: Boolean get() = wantsSignIn && reason.contains("not a bot", ignoreCase = true)
}

/**
 * The player answered, but no stream could be made of the answer: there is no format to take,
 * or the player script didn't solve its URL. Asking again a moment later gets the same.
 */
class NoStream(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A progressive audio file. */
data class AudioStream(
    val url: String,
    val itag: Int,
    /** Bytes. */
    val size: Long,
    val durationMs: Long,
    /** dB over -14 LUFS (positive = louder), whichever client answered. */
    val loudnessDb: Float?,
    val mimeType: String,
    /** The User-Agent to fetch [url] with: the one of the client that gave it. */
    val userAgent: String,
) {
    val opus: Boolean get() = itag in PlayerApi.OPUS
}

/** AAC as HLS (itag 234), for networks where the file URLs are cut off. */
data class HlsAudio(
    val masterUrl: String,
    val mediaPlaylistUrl: String,
    val segments: List<Pair<Double, String>>,
    val durationMs: Long,
    val loudnessDb: Float?,
    val userAgent: String,
)

/**
 * The player endpoint: as clients that need no JavaScript and no signatures (signed out, or
 * with the account's [Session] for a song they refused signed out), and as clients whose
 * stream URLs the player script's transforms finish ([solvedStream]).
 */
class PlayerApi(private val api: InnerTube, private val clock: () -> Long = System::currentTimeMillis) {
    private val http get() = api.http

    /** The raw `/player` answer as [client] (as the account when [session] is given), when it plays. */
    suspend fun player(videoId: String, client: PlayerClient, visitorData: String, session: Session? = null, sts: Int? = null): JsonObject {
        val body = requestBody(videoId, client, visitorData, sts)
        val req = Request.Builder()
            .url("${client.origin}/youtubei/v1/player?prettyPrint=false")
            .apply { for ((k, v) in requestHeaders(client, visitorData, session, clock() / 1000)) header(k, v) }
            .post(InnerTube.json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType()))
            .build()
        // The web player's answer is the one a song waits on for 256 kbps: it gets a little longer.
        val timeout = if (client == PlayerClient.WEB_REMIX) 10_000L else 8_000L
        val resp = http.newCall(req).await(timeout).use { r ->
            val text = r.body.wholeText()
            if (!r.isSuccessful) throw ApiError(r.code, "")
            InnerTube.json.parseToJsonElement(text).jsonObject
        }
        val status = resp["playabilityStatus"]
        if (status["status"].str != "OK") {
            throw Refused(status["status"].str ?: "UNPLAYABLE", status["reason"].str ?: "no reason given")
        }
        return resp
    }

    /** The audio file to play as [client] (as the account when [session] is given). */
    suspend fun audioStream(videoId: String, client: PlayerClient, want: Want, visitorData: String, session: Session? = null): AudioStream {
        val resp = player(videoId, client, visitorData, session)
        return pickAudio(resp, want, client.ua) ?: throw NoStream("no audio stream in ${client.name} player response")
    }

    /**
     * The audio file to play as [client], one whose URLs carry challenges: asked with the
     * current player script's signature timestamp, and its `n` value and signature solved
     * with that script.
     */
    suspend fun solvedStream(videoId: String, client: PlayerClient, want: Want, visitorData: String, session: Session?, scripts: PlayerScript): AudioStream {
        val script = scripts.current()
        val resp = player(videoId, client, visitorData, session, script.sts)
        val (format, url) = pickFormat(resp, want) { StreamUrl.of(it) } ?: throw NoStream("no audio stream in ${client.name} player response")
        val solved = try {
            url.finish(scripts.solve(script, url.n, url.s))
        } catch (e: NotPrepared) {
            // A newer player took over meanwhile: asked again, it works.
            throw e
        } catch (e: IOException) {
            throw NoStream(e.message ?: "the stream URL wasn't solved", e)
        }
        return audioStream(resp, format, solved, client.ua)
    }

    /** The AAC HLS rendition (itag 234) of the visionOS answer. */
    suspend fun hlsAudio(videoId: String, visitorData: String): HlsAudio {
        val resp = player(videoId, PlayerClient.VISIONOS, visitorData)
        val master = resp["streamingData"]["hlsManifestUrl"].str ?: throw IOException("no HLS manifest in visionOS player response")
        val aac = audioFormat(formats(resp), 140)
        val track = aac["audioTrack"]["id"].str
        val mediaUrl = hlsAudioPlaylist(getText(master), "234", track) ?: throw IOException("no AAC audio (234) in the HLS manifest")
        val (segments, listed) = hlsSegments(getText(mediaUrl))
        if (segments.isEmpty()) throw IOException("empty HLS audio playlist")
        val duration = aac["approxDurationMs"].str?.toLongOrNull() ?: (listed * 1000).toLong()
        return HlsAudio(master, mediaUrl, segments, duration, loudness(resp, aac), PlayerClient.VISIONOS_UA)
    }

    private suspend fun getText(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", PlayerClient.VISIONOS_UA).build()
        return http.newCall(req).await(8_000).use { r ->
            if (!r.isSuccessful) throw ApiError(r.code, "")
            r.body.wholeText()
        }
    }

    companion object {
        const val ORIGIN = "https://www.youtube.com"

        /**
         * The headers of a `/player` request as [client]: its own, and with [session] the
         * account's cookies and SAPISIDHASH for www.youtube.com. The stream URLs it answers
         * with are fetched with the client's User-Agent alone, never the cookies.
         */
        fun requestHeaders(client: PlayerClient, visitorData: String, session: Session?, nowSec: Long): List<Pair<String, String>> = buildList {
            add("User-Agent" to client.ua)
            add("X-YouTube-Client-Name" to client.id)
            add("X-YouTube-Client-Version" to client.version)
            add("X-Goog-Visitor-Id" to visitorData)
            add("Origin" to client.origin)
            if (client.js) {
                add("Referer" to "${client.origin}/")
                add("X-Origin" to client.origin)
            }
            if (session != null) addAll(session.headers(client.origin, nowSec))
        }

        /**
         * The `/player` request's body as [client]. A client whose URLs carry challenges
         * ([PlayerClient.js]) also sends the player script's signature timestamp [sts].
         */
        fun requestBody(videoId: String, client: PlayerClient, visitorData: String, sts: Int?): JsonObject = buildJsonObject {
            // English: why a song can't play is matched as English text.
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", client.name)
                    put("clientVersion", client.version)
                    client.make?.let { put("deviceMake", it) }
                    client.model?.let { put("deviceModel", it) }
                    put("userAgent", client.ua)
                    client.os?.let { put("osName", it) }
                    client.osVersion?.let { put("osVersion", it) }
                    put("hl", YtLocale.ENGLISH.hl)
                    put("gl", YtLocale.ENGLISH.gl)
                    put("visitorData", visitorData)
                }
            }
            put("videoId", videoId)
            if (sts != null) {
                putJsonObject("playbackContext") {
                    putJsonObject("contentPlaybackContext") {
                        put("html5Preference", "HTML5_PREF_WANTS")
                        put("signatureTimestamp", sts)
                    }
                }
            }
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        /** The Opus (WebM) itags: 249 about 50 kbps, 250 about 70, 251 about 130, 774 about 256 (Premium). */
        val OPUS = setOf(249, 250, 251, 774)

        fun formats(resp: JsonElement?): List<JsonElement> = resp["streamingData"]["adaptiveFormats"].items

        /** Opus in WebM (251) when [want] takes it; AAC-LC in MP4 (140) and HE-AAC (139) as fallbacks. */
        fun pickAudio(resp: JsonElement?, want: Want, userAgent: String): AudioStream? {
            val (f, url) = pickFormat(resp, want) { it["url"].str } ?: return null
            return audioStream(resp, f, url, userAgent)
        }

        /** The itags [want] takes, best first. */
        fun itagsFor(want: Want): List<Int> = when (want) {
            Want.Aac -> listOf(140, 139)
            Want.AacSaver -> listOf(139, 140)
            Want.Saver -> listOf(250, 249, 139, 251, 140)
            Want.Play -> listOf(251, 140, 139)
            Want.High -> listOf(774, 141, 251, 140, 139)
            Want.HighAac -> listOf(141, 140, 139)
            Want.HighOpus -> listOf(774, 251, 141, 140, 139)
        }

        /**
         * The first format in [want]'s order with a known size whose [link] reads, and that
         * link: a plain URL, or one whose challenges are still to be solved.
         */
        fun <T : Any> pickFormat(resp: JsonElement?, want: Want, link: (JsonElement) -> T?): Pair<JsonElement, T>? {
            val itags = itagsFor(want)
            val formats = formats(resp)
            return itags.firstNotNullOfOrNull { itag ->
                val f = audioFormat(formats, itag) ?: return@firstNotNullOfOrNull null
                val l = link(f) ?: return@firstNotNullOfOrNull null
                if (f["contentLength"].str?.toLongOrNull() == null) return@firstNotNullOfOrNull null
                f to l
            }
        }

        /** [format] (one [pickFormat] took) as the file at [url]. */
        fun audioStream(resp: JsonElement?, format: JsonElement, url: String, userAgent: String): AudioStream {
            val itag = format["itag"].long?.toInt() ?: 0
            return AudioStream(
                url = url,
                itag = itag,
                size = format["contentLength"].str?.toLongOrNull() ?: 0,
                durationMs = format["approxDurationMs"].str?.toLongOrNull() ?: 0,
                loudnessDb = loudness(resp, format),
                mimeType = format["mimeType"].str ?: if (itag in OPUS) "audio/webm" else "audio/mp4",
                userAgent = userAgent,
            )
        }

        /**
         * The format with [itag] in the video's own language. Dubbed videos list each itag once
         * per language, the dubs first; the original says so in its `xtags`, else the default.
         */
        fun audioFormat(formats: List<JsonElement>, itag: Int): JsonElement? {
            val same = formats.filter { it["itag"].long == itag.toLong() }
            return same.firstOrNull { f -> f["xtags"].str?.let { isOriginal(it) } == true }
                ?: same.firstOrNull { it["audioTrack"]["audioIsDefault"].bool == true }
                ?: same.firstOrNull()
        }

        private val ORIGINAL = "\u0005acont\u0012\u0008original".encodeToByteArray()
        private val URL_SAFE = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

        /** `xtags` (URL-safe base64 of key/value pairs) holds `acont=original` for the original audio track. */
        fun isOriginal(xtags: String): Boolean {
            val bytes = runCatching { URL_SAFE.decode(xtags.trimEnd('=')) }.getOrNull() ?: return false
            if (bytes.size < ORIGINAL.size) return false
            return (0..bytes.size - ORIGINAL.size).any { i -> ORIGINAL.indices.all { bytes[i + it] == ORIGINAL[it] } }
        }

        /**
         * A format's loudness in dB over -14 LUFS, else the track's from `playerConfig.audioConfig`.
         * A format's `loudnessDb` is against the answering client's own target, -7 for some, so
         * that target is added back.
         */
        fun loudness(resp: JsonElement?, format: JsonElement?): Float? {
            val a = resp["playerConfig"]["audioConfig"]
            val lufs = format["trackAbsoluteLoudnessLkfs"].double
                ?: format["loudnessDb"].double?.let { it + (a["loudnessTargetLkfs"].double ?: -14.0) }
                ?: a["trackAbsoluteLoudnessLkfs"].double
                ?: a["perceptualLoudnessDb"].double
                ?: return null
            return (lufs + 14.0).toFloat()
        }

        /** The URI of a master playlist's audio rendition in [group]; the one of [track] when the video has dubs. */
        fun hlsAudioPlaylist(master: String, group: String, track: String?): String? {
            val groupTag = "GROUP-ID=\"$group\""
            val renditions = master.lines().filter {
                it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") && it.contains(groupTag) && it.contains("URI=\"")
            }
            val wanted = track?.let { t -> renditions.firstOrNull { it.contains("YT-EXT-AUDIO-CONTENT-ID=\"$t\"") } }
            val line = wanted ?: renditions.firstOrNull() ?: return null
            return between(line, "URI=\"", "\"")
        }

        /** A media playlist's segments, each one's start (s) and URL, and their length in all. */
        fun hlsSegments(media: String): Pair<List<Pair<Double, String>>, Double> {
            val out = mutableListOf<Pair<Double, String>>()
            var at = 0.0
            var dur = 0.0
            for (line in media.lines().map { it.trim() }) {
                if (line.startsWith("#EXTINF:")) {
                    dur = line.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    out += at to line
                    at += dur
                    dur = 0.0
                }
            }
            return out to at
        }
    }
}
