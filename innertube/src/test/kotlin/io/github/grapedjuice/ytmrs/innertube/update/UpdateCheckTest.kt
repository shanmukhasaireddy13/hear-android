package io.github.grapedjuice.ytmrs.innertube.update

import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.innertube.update.UpdateCheck.newer
import io.github.grapedjuice.ytmrs.innertube.update.UpdateCheck.wanted
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCheckTest {
    private fun parse(s: String) = InnerTube.json.parseToJsonElement(s)
    private val feed = parse(UpdateCheckTest::class.java.getResource("/fixtures/releases.json")!!.readText())

    @Test
    fun versionOrder() {
        assertTrue(newer("v0.2.8", "0.2.7"))
        assertTrue(newer("v0.10.0", "0.9.9"))
        assertTrue(newer("1.0", "0.99.99"))
        assertFalse(newer("v0.2.7", "0.2.7"))
        assertFalse(newer("v0.2.6", "0.2.7"))
        assertFalse(newer("", "0.2.7"))
    }

    @Test
    fun nightlyOrder() {
        // Before the version it leads up to, after the one before.
        assertTrue(newer("v0.4.1-nightly.20261126", "0.4.0"))
        assertFalse(newer("v0.4.0", "0.4.1-nightly.20261126"))
        assertTrue(newer("v0.4.1", "0.4.1-nightly.20261126"))
        assertFalse(newer("v0.4.1-nightly.20261126", "0.4.1"))
        assertTrue(newer("v0.4.1", "0.4.1-nightly.20261126.3"))
        // By build, then a second build the same day.
        assertTrue(newer("v0.4.1-nightly.20261127", "0.4.1-nightly.20261126"))
        assertTrue(newer("v0.4.1-nightly.20261126.2", "0.4.1-nightly.20261126"))
        assertTrue(newer("v0.4.1-nightly.20261126.10", "0.4.1-nightly.20261126.9"))
        assertTrue(newer("v0.4.1-nightly.20261127", "0.4.1-nightly.20261126.2"))
        assertFalse(newer("v0.4.1-nightly.20261126", "0.4.1-nightly.20261126"))
    }

    @Test
    fun twoPointOh() {
        for (v in listOf("2.0.2", "2.0.3", "2.0.2-nightly.20261124")) {
            for (later in listOf("v0.4.0", "v0.4.1-nightly.20261126", "v0.4.1", "v0.5.0-nightly.20261201")) {
                assertTrue(newer(later, v), "$later over $v")
                assertFalse(newer("v$v", later.trimStart('v')), "$v over $later")
            }
        }
        assertTrue(newer("v2.0.3", "2.0.2"))
        assertTrue(newer("v2.0.2", "0.3.4"))
        assertTrue(wanted("v0.4.1-nightly.20261126", "2.0.2"))
        assertTrue(wanted("v0.4.0", "2.0.3"))
        assertFalse(wanted("v2.0.3", "0.4.1-nightly.20261126"))
    }

    @Test
    fun aNightlyBuildGoesOnlyToANewerStableRelease() {
        assertTrue(wanted("v0.4.1", "0.4.1-nightly.20261126"))
        assertFalse(wanted("v0.4.0", "0.4.1-nightly.20261126"))
        assertFalse(wanted("", "0.4.1-nightly.20261126"))
        assertFalse(wanted("v0.4.1", "0.4.1"))
    }

    @Test
    fun theNewestStableReleaseIsPicked() {
        // Not the draft, the nightly or the test build, and 2.0.3 counts as older.
        assertEquals("v0.4.1", UpdateCheck.pickRelease(feed)["tag_name"].str)
        assertEquals("v0.5.0-nightly.20261210", UpdateCheck.pickRelease(feed, UpdateChannel.Nightly)["tag_name"].str)
        assertNull(UpdateCheck.pickRelease(JsonArray(emptyList())))
        // A single release is taken as it is.
        assertEquals("v9", UpdateCheck.pickRelease(parse("""{"tag_name":"v9"}"""))["tag_name"].str)
    }

    private fun name(release: JsonElement?, vararg abis: String = arrayOf("arm64-v8a")) = release?.let { UpdateCheck.apkAsset(it, abis.toList())["name"].str }

    @Test
    fun thePackageIsTheApkAsset() {
        assertEquals("hear-android-0.4.1-arm64-v8a.apk", name(UpdateCheck.pickRelease(feed)))
        assertEquals("Hear.APK", name(parse(release("v1", "Hear.APK"))))
        assertNull(name(parse(release("v1", "hear-setup.exe", "hear-1.apk.sha256", "test-tool.apk"))))
        assertNull(name(parse("""{"tag_name":"v1"}""")))
        // Not from GitHub, not over HTTPS, not uploaded in full.
        assertNull(name(parse("""{"assets":[{"name":"hear.apk","browser_download_url":"https://example.com/hear.apk"}]}""")))
        assertNull(name(parse("""{"assets":[{"name":"hear.apk","browser_download_url":"http://github.com/hear.apk"}]}""")))
        assertNull(name(parse("""{"assets":[{"name":"hear.apk","state":"starter","browser_download_url":"https://github.com/hear.apk"}]}""")))
    }

    @Test
    fun thePackageIsOneThePhoneRuns() {
        val all = parse(release("v1", "hear-1-x86_64.apk", "hear-1-armeabi-v7a.apk", "hear-1-arm64-v8a.apk", "hear-1.apk"))
        assertEquals("hear-1-arm64-v8a.apk", name(all, "arm64-v8a", "armeabi-v7a"))
        assertEquals("hear-1-armeabi-v7a.apk", name(all, "armeabi-v7a", "armeabi"))
        assertEquals("hear-1-x86_64.apk", name(all, "x86_64", "x86"))
        // One that names no processor runs on any.
        assertEquals("hear-1.apk", name(all, "x86"))
        assertNull(name(parse(release("v1", "hear-1-arm64-v8a.apk")), "x86_64"))
    }

    @Test
    fun anUpdateIsOfferedOnlyWhenNewerAndWithAPackage() {
        val base = "https://github.com/shanmukhasaireddy13/hear-android/releases/download/v0.4.1/hear-android-0.4.1-arm64-v8a.apk"
        assertEquals(
            Update("0.4.1", base, 23456789, "$base.sha256", "abcdef0123456789".repeat(4), "## New\n- Faster start"),
            UpdateCheck.update(feed, "0.4.0"),
        )
        assertEquals("0.4.1", UpdateCheck.update(feed, "2.0.3")?.version)
        // On it, or past it.
        assertNull(UpdateCheck.update(feed, "0.4.1"))
        assertNull(UpdateCheck.update(feed, "0.5.0"))
        // Newer, but nothing this phone can install: up to date.
        assertNull(UpdateCheck.update(parse("[${release("v0.9.0", "hear-setup.exe")}]"), "0.4.0"))
        assertNull(UpdateCheck.update(feed, "0.4.0", abis = listOf("x86_64")))
        assertNull(UpdateCheck.update(JsonArray(emptyList()), "0.4.0"))
    }

    @Test
    fun testBuildsAreOfferedToThoseWhoWantThem() {
        val u = UpdateCheck.update(feed, "0.4.1", UpdateChannel.Nightly)
        assertEquals("0.5.0-nightly.20261210", u?.version)
        assertNull(u?.sumUrl)
        assertNull(u?.digest)
        // The stable release it led up to is newer than the last test build.
        val out = parse("[${release("v0.5.0", "hear-0.5.0.apk")},${release("v0.5.0-nightly.20261210", "hear-n.apk", prerelease = true)}]")
        assertEquals("0.5.0", UpdateCheck.update(out, "0.5.0-nightly.20261210", UpdateChannel.Nightly)?.version)
    }

    private fun release(tag: String, vararg files: String, prerelease: Boolean = false, draft: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[${files.joinToString(",") { """{"name":"$it","browser_download_url":"https://github.com/$tag/$it"}""" }}]}"""

    private fun offered(channel: UpdateChannel, vararg releases: String) =
        UpdateCheck.update(parse(releases.joinToString(",", "[", "]")), "0.0.1", channel)?.version

    private fun alpha(tag: String, draft: Boolean = false) = release(tag, "hear.apk", prerelease = true, draft = draft)

    @Test
    fun stableTakesNoPrereleases() {
        val stable = release("v0.0.2", "hear.apk")
        assertEquals("0.0.2", offered(UpdateChannel.Stable, alpha("v0.0.3"), stable, alpha("v0.0.4-nightly.20261226")))
        for (tag in listOf("v0.0.3", "v0.0.3-nightly.20261226", "v0.0.3-beta.1")) {
            assertNull(offered(UpdateChannel.Stable, alpha(tag)), tag)
        }
        assertNull(offered(UpdateChannel.Stable, release("v0.0.3", "hear.apk", draft = true)))
    }

    @Test
    fun nightlyTakesPlainAndNightlyPrereleases() {
        val nightly = UpdateChannel.Nightly
        assertEquals("0.0.2", offered(nightly, alpha("v0.0.2")))
        assertEquals("0.0.2-nightly.20261226", offered(nightly, alpha("v0.0.2-nightly.20261226")))
        // The newest wins, whichever kind it is.
        assertEquals("0.0.3", offered(nightly, release("v0.0.2", "hear.apk"), alpha("v0.0.3")))
        assertEquals("0.0.3", offered(nightly, alpha("v0.0.2"), release("v0.0.3", "hear.apk")))
        assertEquals("0.0.3-nightly.20261226", offered(nightly, alpha("v0.0.2"), alpha("v0.0.3-nightly.20261226")))
        assertEquals("0.0.3", offered(nightly, alpha("v0.0.3"), alpha("v0.0.3-nightly.20261226")))
        // Other prerelease tags and drafts are never picked.
        for (tag in listOf("v0.1.0-beta.1", "test", "v1", "v0.1.0.", "v0.1.0 ")) {
            assertNull(offered(nightly, alpha(tag)), tag)
        }
        assertNull(offered(nightly, alpha("v0.0.4", draft = true)))
        assertNull(offered(nightly, release("v0.0.4", "hear.apk", draft = true)))
    }

    @Test
    fun releasesWithoutAPackageArePassedOver() {
        val feed = parse(
            listOf(
                release("v0.8.0", "hear-setup.exe"),
                release("v0.7.1-nightly.20270101", "hear-0.7.1.apk", prerelease = true),
                release("v0.7.0", "hear-0.7.0.apk"),
                release("v0.6.0", "hear-0.6.0.apk"),
            ).joinToString(",", "[", "]"),
        )
        assertEquals(Update("0.7.0", "https://github.com/v0.7.0/hear-0.7.0.apk"), UpdateCheck.update(feed, "0.5.0"))
        assertEquals("0.7.0", UpdateCheck.update(feed, "0.6.0")?.version)
        // The newest with a package is the one installed, and an older one is not offered.
        assertNull(UpdateCheck.update(feed, "0.7.0"))
        assertNull(UpdateCheck.update(feed, "0.7.5"))
        // A nightly is never sent back to an older stable release.
        assertNull(UpdateCheck.update(feed, "0.8.0-nightly.20270110"))
        assertEquals("0.7.0", UpdateCheck.update(feed, "0.7.0-nightly.20261230")?.version)
    }

    @Test
    fun anUpdateIsKeptAsText() {
        val u = Update("0.4.1", "https://github.com/a.apk", 5, "https://github.com/a.apk.sha256", null, "a \"b\"\nc")
        assertEquals(u, Update.read(u.write()))
        assertNull(Update.read("not json"))
        assertNull(Update.read("{}"))
    }

    private fun check(code: Int, body: String, vararg headers: String) = runBlocking {
        val http = fakeHttp { r ->
            assertEquals("https://api.github.com/repos/shanmukhasaireddy13/hear-android/releases?per_page=30", r.url.toString())
            assertNull(r.header("Authorization"))
            reply(r, code, body.toByteArray(), *headers)
        }
        UpdateCheck.check(http, "0.4.0")
    }

    @Test
    fun aRepositoryThatIsNotPublicHasNoReleases() {
        assertNull(check(404, """{"message":"Not Found"}"""))
        assertNull(check(200, "[]"))
        assertEquals("0.4.1", check(200, feed.toString())?.version)
    }

    @Test
    fun otherAnswersAreErrors() {
        assertFailsWith<IOException> { check(500, "") }
        assertFailsWith<IOException> { check(200, "<html>") }
        assertEquals(2, assertFailsWith<RateLimited> { check(403, "", "retry-after", "61") }.minutes)
    }

    /** A release with a package downloaded [apk] times and its checksum file, fetched with it. */
    private fun counted(apk: Int) =
        """{"assets":[{"name":"aeri-arm64-v8a.apk","download_count":$apk},{"name":"aeri-arm64-v8a.apk.sha256","download_count":50}]}"""

    @Test
    fun downloadsAreThePackagesOnesOnEveryPage() {
        val some = parse(
            """[${counted(3)},{"assets":[{"name":"Aeri.APK","download_count":4},{"name":"aeri-x86_64.apk"}]},{"tag_name":"v1"}]""",
        ) as JsonArray
        assertEquals(7L, UpdateCheck.downloadCount(some))

        val asked = mutableListOf<String>()
        val http = fakeHttp { r ->
            asked += r.url.query.orEmpty()
            val releases = if (r.url.queryParameter("page") == "1") List(100) { counted(2) } else listOf(counted(5))
            reply(r, 200, releases.joinToString(",", "[", "]").toByteArray())
        }
        assertEquals(205L, runBlocking { UpdateCheck.downloads(http, "0.4.0") })
        assertEquals(listOf("per_page=100&page=1", "per_page=100&page=2"), asked)
        assertFailsWith<IOException> { runBlocking { UpdateCheck.downloads(fakeHttp { reply(it, 404, ByteArray(0)) }, "0.4.0") } }
    }

    @Test
    fun rateLimitWaits() {
        fun headers(vararg h: Pair<String, String>): (String) -> String? = { name -> h.toMap()[name] }
        assertNull(UpdateCheck.rateLimitWait(200, headers(), 1000))
        assertNull(UpdateCheck.rateLimitWait(404, headers("retry-after" to "90"), 1000))
        assertNull(UpdateCheck.rateLimitWait(403, headers(), 1000))
        assertEquals(90L, UpdateCheck.rateLimitWait(403, headers("retry-after" to "90"), 1000))
        assertEquals(60L, UpdateCheck.rateLimitWait(429, headers("retry-after" to "5"), 1000))
        assertEquals(60L, UpdateCheck.rateLimitWait(429, headers(), 1000))
        assertEquals(600L, UpdateCheck.rateLimitWait(403, headers("x-ratelimit-remaining" to "0", "x-ratelimit-reset" to "1600"), 1000))
        assertEquals(3600L, UpdateCheck.rateLimitWait(403, headers("x-ratelimit-remaining" to "0"), 1000))
        assertEquals(3600L, UpdateCheck.rateLimitWait(403, headers("x-ratelimit-remaining" to "0", "x-ratelimit-reset" to "99999"), 1000))
        assertEquals(60L, UpdateCheck.rateLimitWait(403, headers("x-ratelimit-remaining" to "0", "x-ratelimit-reset" to "10"), 1000))
        assertNull(UpdateCheck.rateLimitWait(403, headers("x-ratelimit-remaining" to "12"), 1000))
    }
}
