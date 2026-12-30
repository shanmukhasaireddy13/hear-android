package io.github.grapedjuice.ytmrs.player.sources

import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A source that a backup brought back without its address, which may hold a key. It waits on the
 * Sources page for the address to be typed in again, and then has its settings and its [place] in
 * the list back. Nothing in it is private: see [SourcePrivacy].
 */
data class WaitingSource(val name: String, val host: String, val enabled: Boolean, val allowDownloads: Boolean, val place: Int, val quality: String? = null) {
    /** Whether [source] is the one that is waited for, by what a backup says of it. */
    fun fits(source: UserSource): Boolean = name == SourcePrivacy.name(source) && host == SourcePrivacy.host(source)

    companion object {
        fun write(list: List<WaitingSource>): JsonArray = JsonArray(
            list.map { w ->
                buildJsonObject {
                    put("name", w.name)
                    put("host", w.host)
                    put("enabled", w.enabled)
                    put("allow_downloads", w.allowDownloads)
                    put("place", w.place)
                    w.quality?.let { put("quality", it) }
                }
            },
        )

        fun read(v: JsonElement?): List<WaitingSource> = v.items.mapIndexedNotNull { i, o ->
            WaitingSource(
                o["name"].str ?: return@mapIndexedNotNull null, o["host"].str.orEmpty(),
                o["enabled"].bool ?: false, o["allow_downloads"].bool ?: false, (o["place"].long ?: i.toLong()).coerceIn(0, 1000).toInt(), o["quality"].str,
            )
        }
    }
}

/**
 * What may be told of a source outside the phone: its name, its host and the quality picked, and its address only when
 * that is all there is to it. Its id is never told. A source makes up its own name and id, and may
 * put the key from its address in either; the host can have one too.
 */
internal object SourcePrivacy {
    /** A run of letters and digits as a key is written: long, with a digit in it, or very long. Or a UUID. */
    private val KEY = Regex("(?=[a-z_+/=]*[0-9])[a-z0-9_+/=]{16,}|[a-z0-9_+/=]{32,}|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    /** The name the source gave itself, or its host when there is a key in that. */
    fun name(s: UserSource): String = if (secret(s, s.name)) host(s) else s.name

    /** The quality picked for it, which is in the source's own words too. */
    fun quality(s: UserSource): String? = s.quality?.takeUnless { secret(s, it) }

    /** Whether what the source [said] may have a key in it. */
    private fun secret(s: UserSource, said: String): Boolean =
        KEY.containsMatchIn(said) || s.url.toHttpUrlOrNull()?.let { pieces(it) }.orEmpty().any { said.contains(it, ignoreCase = true) }

    fun host(s: UserSource): String = host(s.host)

    /** [host] without the parts of it that are a key. */
    private fun host(host: String): String = host.split('.').filterNot { key(it) }.joinToString(".")

    /** A name in another alphabet is long and has digits too, and is no key. */
    private fun key(label: String): Boolean = !label.startsWith("xn--") && KEY.containsMatchIn(label)

    /** Whether [url] names a server and nothing more: nothing in it could be a secret. */
    fun plain(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        return u.encodedPath == "/" && u.encodedQuery == null && u.encodedFragment == null && u.username.isEmpty() && u.password.isEmpty() && host(u.host) == u.host
    }

    /** The parts of an address that may be a secret. A short word in its path ("music") is none. */
    private fun pieces(u: HttpUrl): List<String> {
        val query = (0 until u.querySize).flatMap { listOfNotNull(u.queryParameterName(it), u.queryParameterValue(it)) }
        val long = (u.pathSegments + u.encodedPathSegments + query).filter { p -> p.length >= 8 || (p.length >= 4 && p.any { it.isDigit() }) }
        return long + listOf(u.username, u.password).filter { it.isNotEmpty() }
    }
}

/** Takes the first that [match] says out of the list; null when there is none. */
internal fun <T> MutableList<T>.takeOut(match: (T) -> Boolean): T? = indexOfFirst(match).takeIf { it >= 0 }?.let { removeAt(it) }
