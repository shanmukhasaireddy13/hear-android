package io.github.grapedjuice.ytmrs.innertube.update

import io.github.grapedjuice.ytmrs.innertube.await
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.innertube.wholeText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** A newer release that has an app package to download. */
data class Update(
    /** The version, without a leading "v". */
    val version: String,
    /** The package's download address. */
    val url: String,
    /** The package's length in bytes; 0 when the release does not say. */
    val size: Long = 0,
    /** The address of the `.sha256` file beside the package. */
    val sumUrl: String? = null,
    /** The package's SHA-256 as GitHub worked it out, in hex. */
    val digest: String? = null,
    /** The release's notes, in Markdown as written. */
    val notes: String = "",
) {
    /** As text, to keep between runs; [read] takes it back. */
    fun write(): String = buildJsonObject {
        put("version", version)
        put("url", url)
        put("size", size)
        put("sumUrl", sumUrl)
        put("digest", digest)
        put("notes", notes)
    }.toString()

    companion object {
        fun read(text: String): Update? {
            val v = runCatching { Json.parseToJsonElement(text) }.getOrNull()
            return Update(
                v["version"].str ?: return null, v["url"].str ?: return null,
                v["size"].long ?: 0, v["sumUrl"].str, v["digest"].str, v["notes"].str.orEmpty(),
            )
        }
    }
}

/** Which releases are offered: the stable ones, or those and the nightly ones. */
enum class UpdateChannel { Stable, Nightly }

/** GitHub is limiting how often this network may ask; try again in [minutes]. */
class RateLimited(val minutes: Int) : IOException("rate limited for $minutes min")

/**
 * The update check: the releases of the mobile app's repository, compared by the desktop app's
 * version order (`update.rs`). A newer release only counts when it carries an `.apk` this phone
 * can run.
 */
object UpdateCheck {
    /** Where the app's releases are. They can be read without signing in once the repository is public. */
    const val REPO = "shanmukhasaireddy13/hear-android"
    const val RELEASES_API = "https://api.github.com/repos/$REPO/releases"
    private const val NIGHTLY = "-nightly."

    /** A tag that is a version and nothing more. */
    private val PLAIN = Regex("""v?\d+(\.\d+)+""")

    fun isNightly(version: String): Boolean = NIGHTLY in version

    /**
     * Whether version [a] is newer than [b]: numbers compared part by part, a leading "v"
     * aside. A nightly build comes before the version it leads up to and after the one before,
     * and nightlies of one version go by build. 2.0.x counts as 0.3.4.x (it came between 0.3.4
     * and 0.4.0), so 0.4.0 is newer than it.
     */
    fun newer(a: String, b: String): Boolean {
        fun nums(s: String) = s.split('.').map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: 0L }
        fun base(s: String): List<Long> {
            val n = nums(s)
            return if (n.size >= 2 && n[0] == 2L && n[1] == 0L) listOf(0L, 3L, 4L) + n.drop(2) else n
        }
        fun parse(v: String): Pair<List<Long>, List<Long>?> {
            val t = v.trimStart('v')
            val i = t.indexOf(NIGHTLY)
            return if (i >= 0) base(t.substring(0, i)) to nums(t.substring(i + NIGHTLY.length)) else base(t) to null
        }
        fun cmp(x: List<Long>, y: List<Long>): Int {
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = (x.getOrNull(i) ?: 0L).compareTo(y.getOrNull(i) ?: 0L)
                if (c != 0) return c
            }
            return 0
        }
        val (pa, pb) = parse(a) to parse(b)
        val c = cmp(pa.first, pb.first)
        if (c != 0) return c > 0
        val (x, y) = pa.second to pb.second
        return when {
            x != null && y != null -> cmp(x, y) > 0
            x == null && y != null -> true
            else -> false
        }
    }

    /**
     * The release to update to from what the feed returned: the newest one [channel] offers.
     * Stable offers releases that aren't prereleases; Nightly those, and prereleases tagged
     * with a plain version (like "v0.0.1") or a nightly one. Drafts and other prereleases are
     * never picked.
     */
    fun pickRelease(feed: JsonElement, channel: UpdateChannel = UpdateChannel.Stable): JsonElement? {
        if (feed !is JsonArray) return feed
        fun tag(r: JsonElement) = r["tag_name"].str.orEmpty()
        return feed
            .filter { it["draft"].bool != true }
            .filter { it["prerelease"].bool != true || channel == UpdateChannel.Nightly && (PLAIN.matches(tag(it)) || isNightly(tag(it))) }
            .reduceOrNull { best, r -> if (newer(tag(r), tag(best))) r else best }
    }

    /**
     * Whether [tag] is the one to install over [current]: only when newer. The desktop also goes
     * from a nightly build back to an older stable one; Android does not install over a newer app.
     */
    fun wanted(tag: String, current: String): Boolean = newer(tag, current)

    /** What a release's packages start with. */
    private const val ASSET_APP = "hear"

    /** The processor types a package's name can carry; one naming none runs on any. */
    private val ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    /**
     * The release's package for a phone that runs [abis] (its best one first), if it has one:
     * the `.apk` naming one of them, else one that names none.
     */
    fun apkAsset(release: JsonElement, abis: List<String> = ABIS): JsonElement? {
        val apks = release["assets"].items.filter {
            val name = it["name"].str.orEmpty()
            name.startsWith(ASSET_APP, ignoreCase = true) && name.endsWith(".apk", ignoreCase = true) &&
                (it["state"].str ?: "uploaded") == "uploaded" && GitHubFiles.allowed(it["browser_download_url"].str)
        }
        fun abi(asset: JsonElement) = ABIS.firstOrNull { it in asset["name"].str.orEmpty().lowercase() }
        return abis.firstNotNullOfOrNull { want -> apks.firstOrNull { abi(it) == want } } ?: apks.firstOrNull { abi(it) == null }
    }

    /** The `.sha256` file beside the package named [apk]. */
    private fun sumAsset(release: JsonElement, apk: String): String? =
        release["assets"].items.firstOrNull { it["name"].str.equals("$apk.sha256", ignoreCase = true) }
            ?.get("browser_download_url").str?.takeIf { GitHubFiles.allowed(it) }

    /**
     * What to offer from [feed] to someone on [current]: the newest release that has a package
     * for this phone ([abis]), if it is newer. Releases without one are passed over. Which
     * releases count is up to [channel].
     */
    fun update(feed: JsonElement, current: String, channel: UpdateChannel = UpdateChannel.Stable, abis: List<String> = ABIS): Update? {
        val packaged = if (feed is JsonArray) JsonArray(feed.filter { apkAsset(it, abis) != null }) else feed
        val release = pickRelease(packaged, channel) ?: return null
        val tag = release["tag_name"].str.orEmpty()
        if (!wanted(tag, current)) return null
        val apk = apkAsset(release, abis) ?: return null
        return Update(
            version = tag.trimStart('v'),
            url = apk["browser_download_url"].str ?: return null,
            size = apk["size"].long ?: 0,
            sumUrl = sumAsset(release, apk["name"].str.orEmpty()),
            digest = Checksum.fromDigest(apk["digest"].str),
            notes = release["body"].str.orEmpty().take(MAX_NOTES),
        )
    }

    /** Longer notes than this are cut. */
    private const val MAX_NOTES = 20_000

    /**
     * How long GitHub asks to wait, in seconds, when [status] and the headers say the network
     * is over its limit (null when this is not that): at least a minute, at most an hour.
     */
    fun rateLimitWait(status: Int, header: (String) -> String?, nowSec: Long): Long? {
        if (status != 403 && status != 429) return null
        fun num(name: String) = header(name)?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        val retry = num("retry-after")
        val wait = when {
            retry != null -> retry
            num("x-ratelimit-remaining") == 0L -> num("x-ratelimit-reset")?.let { (it - nowSec).coerceAtLeast(0) } ?: 3600L
            status == 429 -> 60L
            else -> return null
        }
        return wait.coerceIn(60L, 3600L)
    }

    /**
     * Asks GitHub for the releases and returns what to offer someone on [current], if anything.
     * A repository that is not there (or not public yet) has no releases: that is no error.
     */
    suspend fun check(
        http: OkHttpClient,
        current: String,
        channel: UpdateChannel = UpdateChannel.Stable,
        abis: List<String> = ABIS,
        nowSec: Long = System.currentTimeMillis() / 1000,
    ): Update? {
        val feed = releases(http, current, "per_page=30", nowSec) ?: return null
        return update(feed, current, channel, abis)
    }

    /** How many releases one page of [downloads] holds. */
    private const val PAGE = 100

    /** How many times the packages of [releases] were downloaded. The files beside them don't count. */
    fun downloadCount(releases: JsonArray): Long = releases.sumOf { release ->
        release["assets"].items.filter { it["name"].str.orEmpty().endsWith(".apk", ignoreCase = true) }
            .sumOf { it["download_count"].long ?: 0L }
    }

    /** Asks GitHub for every release and adds up how often their packages were downloaded. */
    suspend fun downloads(http: OkHttpClient, current: String, nowSec: Long = System.currentTimeMillis() / 1000): Long {
        var total = 0L
        var page = 1
        while (true) {
            val feed = releases(http, current, "per_page=$PAGE&page=$page", nowSec) ?: throw IOException("HTTP 404")
            total += downloadCount(feed)
            if (feed.size < PAGE) return total
            page++
        }
    }

    /** One answer with releases, or null when the repository is not there. */
    private suspend fun releases(http: OkHttpClient, current: String, query: String, nowSec: Long): JsonArray? {
        val request = Request.Builder()
            .url("$RELEASES_API?$query")
            .header("User-Agent", "Hear/$current")
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(request).await(30_000L).use { r ->
            if (r.code == 404) return null
            rateLimitWait(r.code, { r.header(it) }, nowSec)?.let { throw RateLimited(((it + 59) / 60).toInt()) }
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            // A Wi-Fi sign-in page can answer in GitHub's place: that does not mean "up to date".
            return try {
                Json.parseToJsonElement(r.body.wholeText()) as? JsonArray
            } catch (_: Exception) {
                null
            } ?: throw IOException("GitHub did not answer with its releases")
        }
    }
}
