package io.github.grapedjuice.ytmrs.innertube.update

import io.github.grapedjuice.ytmrs.innertube.await
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Why an update did not go through. */
enum class UpdateProblem {
    /** GitHub could not be reached. */
    Offline,

    /** The check did not work. */
    Check,

    /** The download did not finish. */
    Download,

    /** The release's file is gone. */
    Gone,

    /** The download led somewhere that is not GitHub. */
    Elsewhere,

    /** Not enough room on the phone. */
    Space,

    /** The release has no checksum to check the file against. */
    NoChecksum,

    /** The file is not the one the release's checksum is for. */
    Checksum,

    /** Android can't read the package. */
    Damaged,

    /** The package is of another app. */
    OtherApp,

    /** The package is signed with a different key. */
    OtherKey,

    /** The package is no newer than the app. */
    NotNewer,

    /** The package is not for this phone. */
    Incompatible,

    /** The phone does not allow installing it. */
    Blocked,

    /** The install did not work. */
    Install;

    /** The same release would fail the same way again: it is not fetched again by itself. */
    val lasting: Boolean get() = this in setOf(NoChecksum, Damaged, OtherApp, OtherKey, NotNewer, Incompatible)
}

class UpdateError(val problem: UpdateProblem) : Exception(problem.name)

/** Files of a release, read from GitHub and nowhere else: every address, redirects too, is checked before it is asked. */
class GitHubFiles(http: OkHttpClient, private val userAgent: String) {
    // Redirects are followed here, one checked address at a time.
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /**
     * Asks for [url] (only its bytes in [range] when given) and hands the answer to [read],
     * which may block. Cancelling the coroutine drops the connection at once.
     */
    suspend fun <T> get(url: String, range: String? = null, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        var next = url.toHttpUrlOrNull()
        repeat(MAX_HOPS) {
            val at = next?.takeIf(::allowed) ?: throw UpdateError(UpdateProblem.Elsewhere)
            val request = Request.Builder().url(at).header("User-Agent", userAgent)
                // The bytes as they are: their length and place count.
                .header("Accept-Encoding", "identity")
                .apply { if (range != null) header("Range", range) }
                .build()
            val call = http.newCall(request)
            call.await().use { r ->
                val location = if (r.isRedirect) r.header("Location") else null
                if (location == null) {
                    return@withContext coroutineScope {
                        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                awaitCancellation()
                            } finally {
                                call.cancel()
                            }
                        }
                        try {
                            read(r)
                        } catch (e: IOException) {
                            // Told to stop, not broken.
                            ensureActive()
                            throw e
                        } finally {
                            watch.cancel()
                        }
                    }
                }
                next = at.resolve(location)
            }
        }
        throw IOException("too many redirects")
    }

    companion object {
        private const val MAX_HOPS = 6
        private val HOSTS = listOf("github.com", "githubusercontent.com")

        /** Whether [url] is one of GitHub's, over HTTPS. */
        fun allowed(url: HttpUrl): Boolean =
            url.isHttps && url.port == 443 && HOSTS.any { url.host == it || url.host.endsWith(".$it") }

        fun allowed(url: String?): Boolean = url?.toHttpUrlOrNull()?.let(::allowed) ?: false
    }
}

/** SHA-256 checksums, always as 64 lowercase hex digits. */
object Checksum {
    private val HEX = Regex("[0-9a-f]{64}")

    /** GitHub's own `digest` of a file: "sha256:…". */
    fun fromDigest(digest: String?): String? =
        digest?.trim()?.lowercase()?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.takeIf(HEX::matches)

    /**
     * The checksum of [file] in what `sha256sum` writes ("hash  name" a line, "*" before the
     * name for a binary file). A hash alone counts as the file's; one with another name does not.
     */
    fun fromSums(text: String, file: String): String? = text.lineSequence().firstNotNullOfOrNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        val name = parts.getOrNull(1)?.removePrefix("*")?.substringAfterLast('/')
        parts[0].lowercase().takeIf { HEX.matches(it) && (name == null || name.equals(file, ignoreCase = true)) }
    }

    fun of(file: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                sha.update(buffer, 0, n)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }
}
