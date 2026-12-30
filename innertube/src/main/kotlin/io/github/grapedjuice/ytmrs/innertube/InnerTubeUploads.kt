package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.delay
import okhttp3.ConnectionPool
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A song's file to upload: the [name] it is sent under, its [size] in bytes, and what [open]s it, again for every try. */
class SongFile(val name: String, val size: Long, val open: () -> InputStream)

/** Why a song could not be uploaded. */
enum class UploadProblem {
    /** Nobody is signed in, or YouTube Music says so. */
    SignedOut,

    /** Another account is signed in than the one it was for. */
    OtherAccount,

    /** The account has this very file already. */
    AlreadyThere,
    WrongType,
    TooLarge,

    /** The file is empty, can't be read (any more), or changed while it was sent. */
    Unreadable,
    Offline,

    /** This account, or this channel of it, can't upload songs. */
    NotAllowed,
    Refused,

    /** Android's time limit for work in the background ran out. */
    TimeLimit,
}

/** The file can't be read as it was found: gone, not allowed any more, or not as long as it was. */
internal class FileProblem(message: String, cause: Throwable? = null) : IOException(message, cause)

/** YouTube Music did not say where to send the file, or named a place that isn't Google's. */
internal class UploadRefused : IOException("the upload was not accepted")

/** What went wrong with an upload that ended with [e]. */
fun uploadProblem(e: Throwable): UploadProblem = when (e) {
    is NotSignedIn, is Revoked -> UploadProblem.SignedOut
    is OtherAccount -> UploadProblem.OtherAccount
    is FileProblem -> UploadProblem.Unreadable
    is UploadRefused, is Unavailable -> UploadProblem.Refused
    is ApiError -> when (e.status) {
        // Sent on to another page: that is the one to sign in on.
        401, in 300..399 -> UploadProblem.SignedOut
        403 -> UploadProblem.NotAllowed
        409 -> UploadProblem.AlreadyThere
        413 -> UploadProblem.TooLarge
        415 -> UploadProblem.WrongType
        else -> UploadProblem.Refused
    }
    is IOException -> UploadProblem.Offline
    else -> UploadProblem.Refused
}

/** Which files YouTube Music takes. */
object UploadRules {
    /** The types its help page lists. */
    val EXTENSIONS = setOf("mp3", "m4a", "flac", "ogg", "wma")

    /** The largest file sent, the same as in the desktop app. YouTube Music's help names no limit. */
    const val MAX_BYTES = 300L * 1024 * 1024

    private val TYPES = mapOf(
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/x-m4a" to "m4a",
        "audio/m4a" to "m4a",
        "audio/flac" to "flac",
        "audio/x-flac" to "flac",
        "audio/ogg" to "ogg",
        "application/ogg" to "ogg",
        "audio/x-ms-wma" to "wma",
    )

    /** A file looked at: the [name] to send it under, and the [problem] with it, if there is one. */
    data class Checked(val name: String, val problem: UploadProblem?)

    /** Whether the file called [name], of the type [mime] and [size] bytes long, can be uploaded. */
    fun check(name: String, mime: String?, size: Long): Checked {
        val sent = sentName(name, mime) ?: return Checked(clean(name), UploadProblem.WrongType)
        val problem = when {
            size <= 0 -> UploadProblem.Unreadable
            size > MAX_BYTES -> UploadProblem.TooLarge
            else -> null
        }
        return Checked(sent, problem)
    }

    /**
     * The name to send a file under; null when its type isn't taken. The type goes by the name's
     * ending, and a name without one gets the ending of its [mime] type.
     */
    fun sentName(name: String, mime: String?): String? {
        val plain = clean(name)
        val ending = ending(plain)
        if (ending != null) return plain.takeIf { ending.lowercase(Locale.ROOT) in EXTENSIONS }
        val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.let { TYPES[it] } ?: return null
        return plain.trimEnd('.', ' ').ifEmpty { "song" } + "." + type
    }

    /** [name] without line breaks and other control characters, which have no place in the request. */
    fun clean(name: String): String = name.filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }.trim()

    /** What comes after the last dot of a file's name, when it is a type: "Mr. Blue Sky" and "No. 5" have a dot, but none. */
    private fun ending(name: String): String? =
        name.substringAfterLast('.', "").takeIf { e -> e.length in 1..5 && e.all { it.isLetterOrDigit() } && e.any { it.isLetter() } }
}

/**
 * The client files are sent with, made from [http]. Its connections are its own, and HTTP/1.1: each
 * carries one file and nothing else, so the timeouts are the file's, and one that timed out is
 * closed rather than used again. There are no pings on them either, whose answers would come too late
 * behind a file on a slow uplink. It follows no redirects, which would take the account's cookies to
 * another address.
 */
internal fun uploadClient(http: OkHttpClient): OkHttpClient = http.newBuilder()
    .connectionPool(ConnectionPool())
    .protocols(listOf(Protocol.HTTP_1_1))
    .writeTimeout(60, TimeUnit.SECONDS)
    .readTimeout(120, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    // Another route is tried when one can't be connected to. A file on its way is not sent again by itself: its body is a one-shot.
    .retryOnConnectionFailure(true)
    .build()

/**
 * Uploads [file] to the library of [who], and of no other account: with another one signed in by
 * then it fails with [OtherAccount]. What breaks off goes on from where it got to, after a [wait] and
 * once [beforeRetry] is done (which may wait for a network, or throw to give up). [onProgress] hears
 * how many bytes were sent, on another thread, and fewer than before when some did not arrive.
 * [uploadProblem] says what the exception this ends with means.
 */
suspend fun InnerTube.uploadSong(
    who: Who,
    file: SongFile,
    beforeRetry: suspend () -> Unit = {},
    wait: suspend (ms: Long) -> Unit = { delay(it) },
    onProgress: (sent: Long) -> Unit = {},
) {
    // Where the file goes, once YouTube Music has said so, and how much of it is there.
    var to: HttpUrl? = null
    var at = 0L
    // Something broke while sending: how much arrived has to be asked first.
    var ask = false
    var startedOver = false
    var gaveUp = false
    var tries = 0
    var last: IOException? = null
    while (true) {
        val failed: IOException = try {
            val url = to ?: startUpload(who, file).also {
                to = it
                at = 0
            }
            if (ask) {
                when (val got = received(who, url, file)) {
                    Received.All -> {
                        onProgress(file.size)
                        return
                    }
                    is Received.Part -> {
                        // It gets somewhere: the tries count from here.
                        if (got.bytes > at) tries = 0
                        at = got.bytes
                        ask = false
                    }
                    is Received.Unknown -> {
                        // From the top, but only once.
                        gaveUp = startedOver
                        if (gaveUp) throw got.why ?: last ?: UploadRefused()
                        startedOver = true
                        to = null
                        ask = false
                        continue
                    }
                }
            }
            sendFile(who, url, file, at, onProgress)
            onProgress(file.size)
            return
        } catch (e: IOException) {
            e
        }
        if (gaveUp || !passes(failed) || tries >= RETRY_WAITS.size) throw failed
        last = failed
        wait(RETRY_WAITS[tries++])
        beforeRetry()
        ask = to != null
    }
}

/** The waits before a file is sent again, and so how often it is. */
private val RETRY_WAITS = listOf(1_000L, 2_000L, 5_000L, 10_000L, 20_000L)

/** How long starting an upload, or asking how far it got, may take. */
private const val ANSWER_MS = 20_000L

private val START = "https://upload.youtube.com/upload/usermusic/http".toHttpUrl()

/** The hosts a file may be sent to, with what is under them. */
private val HOSTS = listOf("youtube.com", "google.com")

/** Whether what failed with [e] may work a moment later. */
private fun passes(e: IOException): Boolean = when (e) {
    is ApiError -> e.status == 429 || e.status >= 500
    is NotSignedIn, is Revoked, is OtherAccount, is Unavailable, is FileProblem, is UploadRefused -> false
    else -> true
}

/** How much of a file has arrived. */
private sealed interface Received {
    data object All : Received
    data class Part(val bytes: Long) : Received

    /** There is no telling, and [why] when it was answered with an error. */
    data class Unknown(val why: IOException?) : Received
}

/** Announces [file]; the address to send it to. */
private suspend fun InnerTube.startUpload(who: Who, file: SongFile): HttpUrl {
    // As it is, not percent-encoded, as the website sends it.
    val body = "filename=${UploadRules.clean(file.name)}".toByteArray().toRequestBody()
    val headers = upload(who, file.size, "start", body, ANSWER_MS) { s -> START.newBuilder().addQueryParameter("authuser", s.sessionIndex.toString()).build() }
    return whereTo(headers)
}

/** The address an announced upload goes to. The cookies go there too: only to Google. */
private fun whereTo(headers: Headers): HttpUrl =
    headers["X-Goog-Upload-URL"]?.toHttpUrlOrNull()?.takeIf { url -> url.isHttps && HOSTS.any { url.host == it || url.host.endsWith(".$it") } }
        ?: throw UploadRefused()

private val COVER_START = "https://music.youtube.com/playlist_image_upload/playlist_custom_thumbnail".toHttpUrl()

/** How long sending a cover may take: it is small. */
private const val COVER_MS = 60_000L

/** Uploads [jpeg], a square picture, for the playlist [playlistId] of [who]; the id to set it by ([PlaylistEdit.coverBody]). */
internal suspend fun InnerTube.uploadPlaylistCover(who: Who, playlistId: String, jpeg: ByteArray): String {
    val size = jpeg.size.toLong()
    val page = "https://music.youtube.com/playlist?list=${playlistId.removePrefix("VL")}"
    val to = whereTo(upload(who, size, "start", ByteArray(0).toRequestBody(), ANSWER_MS, referer = page) { COVER_START })
    var answer = ""
    upload(who, size, "upload, finalize", jpeg.toRequestBody(), COVER_MS, offset = 0, referer = page, read = { answer = it.wholeText() }) { to }
    return runCatching { InnerTube.json.parseToJsonElement(answer)["encryptedBlobId"].str }.getOrNull() ?: throw UploadRefused()
}

/** Asks how much of [file] has arrived at [url]. An error that passes is thrown, to ask again later. */
private suspend fun InnerTube.received(who: Who, url: HttpUrl, file: SongFile): Received {
    val headers = try {
        upload(who, file.size, "query", ByteArray(0).toRequestBody(), ANSWER_MS) { url }
    } catch (e: ApiError) {
        if (passes(e)) throw e
        return Received.Unknown(e)
    }
    val bytes = headers["X-Goog-Upload-Size-Received"]?.trim()?.toLongOrNull()
    return when (headers["X-Goog-Upload-Status"]?.trim()?.lowercase(Locale.ROOT)) {
        "final" -> Received.All
        "active" -> if (bytes != null && bytes in 0..file.size) Received.Part(bytes) else Received.Unknown(null)
        else -> Received.Unknown(null)
    }
}

/** Sends [file] to [url], from the byte [from] on. */
private suspend fun InnerTube.sendFile(who: Who, url: HttpUrl, file: SongFile, from: Long, onProgress: (Long) -> Unit) {
    upload(who, file.size, "upload, finalize", SongBody(file, from, onProgress), timeoutMs = null, offset = from) { url }
}

/** One request of an upload of [size] bytes; its answer's headers. [read] gets the body of one that went well. */
private suspend fun InnerTube.upload(
    who: Who,
    size: Long,
    command: String,
    body: RequestBody,
    timeoutMs: Long?,
    offset: Long? = null,
    referer: String? = null,
    read: (ResponseBody) -> Unit = {},
    url: (Session) -> HttpUrl,
): Headers {
    val (b, session) = requestAsWho(who)
    b.url(url(session))
        .header("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
        .header("X-Goog-Upload-Protocol", "resumable")
        .header("X-Goog-Upload-Header-Content-Length", size.toString())
        .header("X-Goog-Upload-Command", command)
    if (offset != null) b.header("X-Goog-Upload-Offset", offset.toString())
    if (referer != null) b.header("Referer", referer)
    val call = uploadHttp.newCall(b.post(body).build())
    call.await(timeoutMs).use { resp ->
        keep(resp.headers("Set-Cookie"), session)
        if (!resp.isSuccessful) {
            if (resp.code == 401 || resp.code in 300..399) signedOutSeen = true
            throw ApiError(resp.code, "")
        }
        call.reading { read(resp.body) }
        return resp.headers
    }
}

/** What is left of [file] from the byte [from] on, read as it is sent. */
private class SongBody(private val file: SongFile, private val from: Long, private val onProgress: (Long) -> Unit) : RequestBody() {
    /** The type is in the request's own headers. */
    override fun contentType(): MediaType? = null

    override fun contentLength(): Long = file.size - from

    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        val input = reading { file.open() }
        try {
            skip(input)
            val buffer = ByteArray(BUFFER)
            var at = from
            while (at < file.size) {
                val n = reading { input.read(buffer, 0, minOf(buffer.size.toLong(), file.size - at).toInt()) }
                if (n < 0) throw FileProblem("the file ended early")
                at += n
                // Looked at before the last piece goes out: with that, the upload is done.
                if (at == file.size && reading { input.read() } >= 0) throw FileProblem("the file is longer than it was")
                sink.write(buffer, 0, n)
                onProgress(at)
            }
        } finally {
            try {
                input.close()
            } catch (_: Exception) {
            }
        }
    }

    /** Goes past the bytes that have arrived. */
    private fun skip(input: InputStream) {
        var left = from
        while (left > 0) {
            val n = reading { input.skip(left) }
            if (n > 0) {
                left -= n
            } else {
                // It may skip nothing though there is more: reading tells.
                if (reading { input.read() } < 0) throw FileProblem("the file ended early")
                left--
            }
        }
    }

    /** Whatever goes wrong with the file, and not with the network, is a [FileProblem]. */
    private inline fun <T> reading(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw FileProblem("the file can't be read", e)
    }

    private companion object {
        const val BUFFER = 16 * 1024
    }
}
