package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

/** A solved stream challenge: the new `n` value and the signature, each null when not asked for. */
data class Solved(val n: String?, val sig: String?)

/** [playerId]'s prepared script is gone (the system cleared the cache): it has to be prepared again. */
class NotPrepared(val playerId: String) : IOException("player $playerId isn't prepared")

/**
 * Runs the player script's own transforms on a stream URL's challenges (the throttling `n`
 * value and a `signatureCipher`'s signature). The JavaScript engine lives on the platform
 * side; this module only hands it the script and the values.
 */
interface ChallengeSolver {
    /** The signature timestamp of [playerId] when its script is prepared and kept already, else null. */
    suspend fun prepared(playerId: String): Int?

    /** Prepares [playerId] from its script [source] (signature timestamp [sts]) and keeps it. */
    suspend fun prepare(playerId: String, source: String, sts: Int)

    /** Solves [n] and [sig] with [playerId]'s prepared script; [NotPrepared] when that is gone. */
    suspend fun solve(playerId: String, n: String?, sig: String?): Solved
}

/**
 * The current version of YouTube's player script, prepared by [solver]: its id comes from
 * `iframe_api`, and a new version is downloaded (the TV script, else the desktop one) only
 * when the solver does not have it yet. The version is checked again every hour; a failure
 * is not retried for ten minutes, so each song does not download the ~2.5 MB script again.
 */
class PlayerScript(
    private val http: OkHttpClient,
    private val solver: ChallengeSolver,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** A prepared player version and its signature timestamp. */
    data class Player(val id: String, val sts: Int)

    private val lock = Mutex()
    @Volatile private var current: Pair<Player, Long>? = null
    private var failedAt: Long? = null

    /** Whether a player version is prepared already, so solving needs no wait for a download. */
    val ready: Boolean get() = current != null

    /** Prepares the current player version now (a failure is only remembered, see [current]). */
    suspend fun warm() {
        try {
            current()
        } catch (_: IOException) {
        }
    }

    /** The current player version, prepared and ready to solve with. */
    suspend fun current(): Player = lock.withLock {
        current?.let { (p, at) -> if (clock() - at < CHECK_EVERY_MS) return@withLock p }
        failedAt?.let { if (clock() - it < RETRY_AFTER_MS) throw IOException("the player script couldn't be prepared a moment ago") }
        try {
            prepare().also {
                current = it to clock()
                failedAt = null
            }
        } catch (e: IOException) {
            failedAt = clock()
            throw e
        }
    }

    /**
     * Solves [n] and [sig] with [player]'s script. When the solver no longer has it (the
     * system cleared its cache), the same version is prepared again and asked once more.
     */
    suspend fun solve(player: Player, n: String?, sig: String?): Solved {
        if (n == null && sig == null) return Solved(null, null)
        return try {
            solver.solve(player.id, n, sig)
        } catch (e: NotPrepared) {
            lock.withLock { if (current?.first?.id == player.id) current = null }
            val again = current()
            // A newer version since: the URL's challenges belong to the old one.
            if (again.id != player.id) throw e
            solver.solve(player.id, n, sig)
        }
    }

    private suspend fun prepare(): Player {
        val id = playerId(get(IFRAME_API)) ?: throw IOException("no player version in iframe_api")
        solver.prepared(id)?.let { return Player(id, it) }
        var failure: IOException? = null
        for (url in scriptUrls(id)) {
            try {
                val source = get(url)
                val sts = signatureTimestamp(source) ?: throw IOException("no signatureTimestamp in player $id")
                solver.prepare(id, source, sts)
                return Player(id, sts)
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure ?: IOException("player $id couldn't be prepared")
    }

    private suspend fun get(url: String): String {
        val req = Request.Builder().url(url).build()
        return http.newCall(req).await(30_000).use { r ->
            if (!r.isSuccessful) throw ApiError(r.code, "")
            r.body.wholeText()
        }
    }

    companion object {
        const val IFRAME_API = "https://www.youtube.com/iframe_api"
        const val CHECK_EVERY_MS = 60 * 60 * 1000L
        const val RETRY_AFTER_MS = 10 * 60 * 1000L

        /** The TV player script first (the solver reads newer desktop scripts less reliably), then the desktop one. */
        fun scriptUrls(id: String): List<String> = listOf(
            "https://www.youtube.com/s/player/$id/tv-player-ias.vflset/tv-player-ias.js",
            "https://www.youtube.com/s/player/$id/player_ias.vflset/en_US/base.js",
        )

        /** `player\/5203c085\/` (or with plain slashes) in iframe_api's script. */
        fun playerId(iframe: String): String? {
            var i = iframe.indexOf("player")
            while (i >= 0) {
                val rest = iframe.substring(i + 6).trimStart('\\', '/')
                if (rest.length > 8 && rest.take(8).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } && (rest[8] == '\\' || rest[8] == '/')) {
                    return rest.take(8)
                }
                i = iframe.indexOf("player", i + 6)
            }
            return null
        }

        private val STS = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5})(?!\d)""")

        /** `signatureTimestamp:20732` (or `sts:20732`) in the player script. */
        fun signatureTimestamp(script: String): Int? = STS.find(script)?.groupValues?.get(1)?.toInt()
    }
}

/**
 * A format's stream URL before its challenges are solved: the [url] (with its `n` value, when
 * it has one), and for a `signatureCipher` the signature [s] to solve and the query
 * parameter [sp] it goes in.
 */
data class StreamUrl(val url: String, val s: String?, val sp: String) {
    /** The `n` value in [url]'s query, when there is one. */
    val n: String? get() = query(url).firstOrNull { it.first == "n" }?.second

    /** [url] with [solved]'s `n` in place of the old one and its signature added as [sp]. */
    fun finish(solved: Solved): String {
        val base = url.substringBefore('?')
        val pairs = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { kv ->
            val key = kv.substringBefore('=')
            if (key == "n" && solved.n != null) "n=${enc(solved.n)}" else kv
        }.toMutableList()
        if (s != null) {
            val sig = solved.sig ?: throw IOException("the signature wasn't solved")
            pairs += "${enc(sp)}=${enc(sig)}"
        }
        return if (pairs.isEmpty()) base else "$base?${pairs.joinToString("&")}"
    }

    companion object {
        /** A format's `url`, or its `signatureCipher` (`s=…&sp=…&url=…`) taken apart. Null when it has neither. */
        fun of(format: JsonElement?): StreamUrl? {
            format["url"].str?.let { return StreamUrl(it, null, "signature") }
            val cipher = format["signatureCipher"].str ?: format["cipher"].str ?: return null
            val parts = query("?$cipher")
            fun get(k: String) = parts.firstOrNull { it.first == k }?.second
            val url = get("url") ?: return null
            return StreamUrl(url, get("s") ?: return null, get("sp") ?: "signature")
        }

        /** The decoded key/value pairs of [url]'s query. */
        private fun query(url: String): List<Pair<String, String>> =
            url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { kv ->
                dec(kv.substringBefore('=')) to dec(kv.substringAfter('=', ""))
            }

        private fun dec(s: String): String = URLDecoder.decode(s, Charsets.UTF_8)
        private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)
    }
}
