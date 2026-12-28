package io.github.grapedjuice.ytmrs.innertube.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Fetches an update's package into [dir], where only the newest one is kept. A download that
 * was cut off goes on from where it stopped. What comes out has the release's checksum;
 * whether Android will take it is for the app to say.
 */
class UpdateDownload(
    http: OkHttpClient,
    userAgent: String,
    /** How long to wait before a cut off download goes on (ms). */
    private val retryMs: Long = 2000,
    private val dir: () -> File,
) {
    private val files = GitHubFiles(http, userAgent)

    /** Where the finished package of [u] is, or will be. */
    fun apk(u: Update): File = File(dir(), "aeri-${safe(u.version)}.apk")

    /** Removes every package and unfinished download. */
    fun clear() {
        dir().listFiles()?.forEach { it.deleteRecursively() }
    }

    /**
     * Downloads [u] and returns its checksum, telling [progress] how many bytes are here and how
     * many there are. One already here in full is only checked. Throws [UpdateError], or
     * IOException when the network let it down.
     */
    suspend fun fetch(u: Update, progress: (done: Long, total: Long) -> Unit = { _, _ -> }): String = withContext(Dispatchers.IO) {
        val sum = sum(u)
        val apk = apk(u)
        // Named after its checksum too, so it is never finished with another file's bytes.
        val part = File(dir(), "aeri-${safe(u.version)}-${sum.take(16)}.part")
        if (!dir().isDirectory && !dir().mkdirs()) throw UpdateError(UpdateProblem.Space)
        dir().listFiles()?.forEach { if (it != apk && it != part) it.deleteRecursively() }
        if (apk.isFile) {
            if (Checksum.of(apk) == sum) return@withContext sum
            apk.delete()
        }
        var tries = 1
        while (true) {
            try {
                transfer(u, part, progress)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (tries++ >= TRIES) throw e
                delay(retryMs)
            }
        }
        if (Checksum.of(part) != sum) {
            part.delete()
            throw UpdateError(UpdateProblem.Checksum)
        }
        if (!part.renameTo(apk)) throw UpdateError(UpdateProblem.Space)
        sum
    }

    /** The checksum the release gives: its `.sha256` file's, or GitHub's own when it has no such file. */
    private suspend fun sum(u: Update): String {
        val file = u.sumUrl?.let { url ->
            files.get(url) { r ->
                when {
                    r.code == 404 -> null
                    !r.isSuccessful -> throw IOException("HTTP ${r.code}")
                    else -> r.peekBody(MAX_SUMS).string()
                }
            }
        }
        val name = u.url.substringBefore('?').substringAfterLast('/')
        return (if (file != null) Checksum.fromSums(file, name) else u.digest) ?: throw UpdateError(UpdateProblem.NoChecksum)
    }

    private suspend fun transfer(u: Update, part: File, progress: (Long, Long) -> Unit) {
        if (u.size > 0 && part.length() > u.size) part.delete()
        val have = part.length()
        if (u.size > 0 && have == u.size) return
        files.get(u.url, if (have > 0) "bytes=$have-" else null) { r ->
            // Asked for the rest: it is either that, or the whole file again.
            val goesOn = r.code == 206 && have > 0 && r.header("Content-Range")?.startsWith("bytes $have-") == true
            when {
                r.code == 404 -> throw UpdateError(UpdateProblem.Gone)
                r.code == 416 || (r.code == 206 && !goesOn) -> {
                    part.delete()
                    throw IOException("could not go on from $have")
                }
                !r.isSuccessful -> throw IOException("HTTP ${r.code}")
            }
            write(r, u, part, if (goesOn) have else 0, progress)
        }
    }

    private fun write(r: Response, u: Update, part: File, from: Long, progress: (Long, Long) -> Unit) {
        val left = r.body.contentLength()
        val total = if (left >= 0) from + left else u.size
        if (total > MAX_BYTES || (u.size > 0 && total != u.size)) throw UpdateError(UpdateProblem.Checksum)
        if (part.absoluteFile.parentFile!!.usableSpace < (total - from) + SPARE_BYTES) throw UpdateError(UpdateProblem.Space)
        var done = from
        var told = from
        progress(done, total)
        FileOutputStream(part, from > 0).use { out ->
            r.body.byteStream().use { body ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = body.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > MAX_BYTES || (total > 0 && done > total)) throw UpdateError(UpdateProblem.Checksum)
                    out.write(buffer, 0, n)
                    if (done - told >= STEP_BYTES) {
                        told = done
                        progress(done, total)
                    }
                }
            }
        }
        if (total > 0 && done < total) throw IOException("cut off at $done of $total")
        progress(done, total)
    }

    private companion object {
        const val TRIES = 4
        const val STEP_BYTES = 128 * 1024L

        /** No package of the app is this long. */
        const val MAX_BYTES = 256L * 1024 * 1024

        /** Room left over after the download: Android copies the package to install it, too. */
        const val SPARE_BYTES = 32L * 1024 * 1024
        const val MAX_SUMS = 64L * 1024

        fun safe(version: String) = version.replace(Regex("[^A-Za-z0-9.-]"), "_")
    }
}
