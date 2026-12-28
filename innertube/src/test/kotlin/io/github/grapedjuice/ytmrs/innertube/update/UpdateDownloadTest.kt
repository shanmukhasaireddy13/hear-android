package io.github.grapedjuice.ytmrs.innertube.update

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A client that never reaches the network: [answer] is what each request gets. */
internal fun fakeHttp(answer: (Request) -> Response): OkHttpClient =
    OkHttpClient.Builder().addInterceptor(Interceptor { answer(it.request()) }).build()

internal fun reply(r: Request, code: Int, body: ByteArray = ByteArray(0), vararg headers: String): Response =
    Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody())
        .apply { for (i in headers.indices step 2) header(headers[i], headers[i + 1]) }.build()

class GitHubFilesTest {
    @Test
    fun onlyGitHubOverHttpsIsAsked() {
        for (ok in listOf("https://github.com/a", "https://objects.githubusercontent.com/a", "https://release-assets.githubusercontent.com/a?b=c", "https://api.github.com/")) {
            assertTrue(GitHubFiles.allowed(ok), ok)
        }
        for (no in listOf(
            "http://github.com/a", "https://github.com:8443/a", "https://github.com.example.com/a", "https://notgithub.com/a",
            "https://example.com/github.com", "https://github.com@example.com/a", "https://githubusercontent.com.example/a", "ftp://github.com/a", "", null,
        )) {
            assertFalse(GitHubFiles.allowed(no), no)
        }
    }

    @Test
    fun redirectsAreFollowedWithinGitHubOnly() = runBlocking {
        val asked = mutableListOf<String>()
        val files = GitHubFiles(
            fakeHttp { r ->
                asked += r.url.toString()
                when (r.url.encodedPath) {
                    "/in" -> reply(r, 302, ByteArray(0), "Location", "https://objects.githubusercontent.com/file")
                    "/near" -> reply(r, 302, ByteArray(0), "Location", "/file")
                    "/out" -> reply(r, 302, ByteArray(0), "Location", "https://example.com/file")
                    "/plain" -> reply(r, 302, ByteArray(0), "Location", "http://github.com/file")
                    "/loop" -> reply(r, 302, ByteArray(0), "Location", "/loop")
                    else -> reply(r, 200, "here".toByteArray())
                }
            },
            "Aeri/test",
        )
        assertEquals("here", files.get("https://github.com/in") { it.body.string() })
        assertEquals("here", files.get("https://github.com/near") { it.body.string() })
        for (away in listOf("out", "plain")) {
            assertEquals(UpdateProblem.Elsewhere, assertFailsWith<UpdateError> { files.get("https://github.com/$away") { it.code } }.problem)
        }
        assertFailsWith<IOException> { files.get("https://github.com/loop") { it.code } }
        assertTrue(asked.none { "example.com" in it || it.startsWith("http:") }, "$asked")
    }
}

class ChecksumTest {
    private val a = "0123456789abcdef".repeat(4)
    private val b = "f".repeat(64)

    @Test
    fun githubsDigest() {
        assertEquals(a, Checksum.fromDigest("sha256:$a"))
        assertEquals(a, Checksum.fromDigest(" SHA256:${a.uppercase()} "))
        assertNull(Checksum.fromDigest("sha512:$a"))
        assertNull(Checksum.fromDigest("sha256:abc"))
        assertNull(Checksum.fromDigest(a))
        assertNull(Checksum.fromDigest(null))
    }

    @Test
    fun checksumFiles() {
        assertEquals(a, Checksum.fromSums("$a  app.apk\n", "app.apk"))
        assertEquals(a, Checksum.fromSums("$a *app.apk\r\n", "app.apk"))
        assertEquals(a, Checksum.fromSums("$a  build/out/app.apk", "app.apk"))
        assertEquals(a, Checksum.fromSums("${a.uppercase()}\n", "app.apk"))
        assertEquals(a, Checksum.fromSums("$b  other.apk\n$a  app.apk\n", "app.apk"))
        assertNull(Checksum.fromSums("$b  other.apk\n", "app.apk"))
        assertNull(Checksum.fromSums("<html>Not found</html>", "app.apk"))
        assertNull(Checksum.fromSums("", "app.apk"))
    }
}

class UpdateDownloadTest {
    private val dir = Files.createTempDirectory("aeri-update").toFile()
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }
    private val url = "https://github.com/grapedjuice/aeri-mobile/releases/download/v1/aeri-mobile-1-arm64-v8a.apk"
    private val cdn = "https://release-assets.githubusercontent.com/1"
    private val sum = hash(bytes)

    @AfterTest
    fun tidy() {
        dir.deleteRecursively()
    }

    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val asked = mutableListOf<Request>()
    private val packages get() = asked.filter { it.url.toString() == cdn }

    /** GitHub: the checksum file ([sums]), and the package behind a redirect ([pkg]). */
    private fun download(sums: String? = "$sum  aeri-mobile-1-arm64-v8a.apk\n", pkg: (Request) -> Response) = UpdateDownload(
        fakeHttp { r ->
            asked += r
            when (r.url.toString()) {
                "$url.sha256" -> if (sums != null) reply(r, 200, sums.toByteArray()) else reply(r, 404)
                url -> reply(r, 302, ByteArray(0), "Location", cdn)
                cdn -> pkg(r)
                else -> error("asked for ${r.url}")
            }
        },
        "Aeri/test", retryMs = 0,
    ) { dir }

    private fun update(digest: String? = null, sumUrl: String? = "$url.sha256", size: Long = bytes.size.toLong()) = Update("1", url, size, sumUrl, digest)

    /** What a server that can go on from a place answers. */
    private fun ranged(r: Request): Response {
        val from = r.header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: return reply(r, 200, bytes)
        return reply(r, 206, bytes.copyOfRange(from, bytes.size), "Content-Range", "bytes $from-${bytes.size - 1}/${bytes.size}")
    }

    private fun fails(d: UpdateDownload, u: Update = update()) = assertFailsWith<UpdateError> { runBlocking { d.fetch(u) } }.problem

    /** An unfinished download with the first [n] bytes of the package. */
    private fun half(n: Int): File = File(dir, "aeri-1-${sum.take(16)}.part").apply { writeBytes(bytes.copyOf(n)) }

    @Test
    fun aPackageIsDownloadedAndChecked() = runBlocking {
        File(dir, "aeri-0.9.apk").writeText("old")
        File(dir, "aeri-0.9-0000.part").writeText("old")
        val d = download(pkg = ::ranged)
        val told = mutableListOf<Pair<Long, Long>>()
        assertEquals(sum, d.fetch(update()) { done, total -> told += done to total })
        assertContentEquals(bytes, d.apk(update()).readBytes())
        // Nothing but the package stays.
        assertEquals(listOf("aeri-1.apk"), dir.list()!!.toList())
        assertEquals(0L to bytes.size.toLong(), told.first())
        assertEquals(bytes.size.toLong() to bytes.size.toLong(), told.last())
        assertEquals(told.map { it.first }.sorted(), told.map { it.first })
        assertTrue(asked.none { it.header("Authorization") != null })
    }

    @Test
    fun aFinishedPackageIsNotDownloadedAgain() = runBlocking {
        val d = download(pkg = ::ranged)
        d.fetch(update())
        assertEquals(sum, d.fetch(update()))
        assertEquals(1, packages.size)
        // Unless it is not what it was.
        d.apk(update()).writeText("changed")
        d.fetch(update())
        assertEquals(2, packages.size)
        assertContentEquals(bytes, d.apk(update()).readBytes())
    }

    @Test
    fun aDownloadGoesOnFromWhereItStopped() = runBlocking {
        half(100_000)
        val d = download(pkg = ::ranged)
        d.fetch(update())
        assertEquals("bytes=100000-", packages.single().header("Range"))
        assertContentEquals(bytes, d.apk(update()).readBytes())
    }

    @Test
    fun aServerThatCantGoOnStartsAgain() = runBlocking {
        half(100_000)
        val d = download { reply(it, 200, bytes) }
        d.fetch(update())
        assertContentEquals(bytes, d.apk(update()).readBytes())
        d.clear()
        half(100_000)
        download { r -> if (r.header("Range") != null) reply(r, 416) else reply(r, 200, bytes) }.fetch(update())
        assertContentEquals(bytes, d.apk(update()).readBytes())
    }

    @Test
    fun anotherPlaceThanAskedForIsNotAdded() = runBlocking {
        half(100_000)
        val d = download { r ->
            if (r.header("Range") != null) reply(r, 206, bytes.copyOfRange(5, bytes.size), "Content-Range", "bytes 5-299999/300000") else reply(r, 200, bytes)
        }
        d.fetch(update())
        assertContentEquals(bytes, d.apk(update()).readBytes())
    }

    @Test
    fun aFailingServerIsTriedAgainButNotForEver() {
        var n = 0
        val d = download { r -> if (n++ < 2) reply(r, 503) else ranged(r) }
        runBlocking { d.fetch(update()) }
        assertTrue(d.apk(update()).isFile)
        d.clear()
        assertFailsWith<IOException> { runBlocking { download { reply(it, 503) }.fetch(update()) } }
        assertFalse(d.apk(update()).exists())
    }

    @Test
    fun aFileThatIsNotTheReleasesIsRefused() {
        val other = bytes.copyOf().also { it[7] = 99 }
        val d = download { reply(it, 200, other) }
        assertEquals(UpdateProblem.Checksum, fails(d))
        assertEquals(emptyList(), dir.list()!!.toList())
        // A length other than the release's is not even read.
        assertEquals(UpdateProblem.Checksum, fails(download { reply(it, 200, bytes + 1) }))
        assertFalse(d.apk(update()).exists())
    }

    @Test
    fun githubsDigestStandsInForAMissingChecksumFile() = runBlocking {
        assertEquals(sum, download(sums = null, pkg = ::ranged).fetch(update(digest = sum)))
        dir.listFiles()!!.forEach { it.delete() }
        assertEquals(sum, download(pkg = ::ranged).fetch(update(digest = sum, sumUrl = null)))
        // The file says something else than GitHub: it is the one that counts.
        assertEquals(sum, download(pkg = ::ranged).fetch(update(digest = "0".repeat(64))))
    }

    @Test
    fun withoutAChecksumNothingIsDownloaded() {
        assertEquals(UpdateProblem.NoChecksum, fails(download(pkg = ::ranged), update(sumUrl = null)))
        assertEquals(UpdateProblem.NoChecksum, fails(download(sums = null, pkg = ::ranged)))
        assertEquals(UpdateProblem.NoChecksum, fails(download(sums = "$sum  another.apk\n", pkg = ::ranged), update(digest = sum)))
        assertTrue(packages.isEmpty())
    }

    @Test
    fun aReleaseThatIsGoneOrLeadsAwayIsRefused() {
        assertEquals(UpdateProblem.Gone, fails(download { reply(it, 404) }))
        assertEquals(UpdateProblem.Elsewhere, fails(download { reply(it, 302, ByteArray(0), "Location", "https://example.com/a.apk") }))
        assertFalse(File(dir, "aeri-1.apk").exists())
    }

    @Test
    fun aVersionCantLeaveTheFolder() {
        val file = download(pkg = ::ranged).apk(Update("../../x/1", url))
        assertEquals(dir.canonicalFile, file.canonicalFile.parentFile)
    }
}
