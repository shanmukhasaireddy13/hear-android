package io.github.grapedjuice.ytmrs.jam

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** Room codes, the share link, and reading a code back out of a link. */
object JamCodes {
    /** The relay every app joins, desktop and phone alike. */
    const val SERVER = "wss://jam.aerimusic.app"

    /** No 0/O, 1/I/L, so a code survives being read out loud. */
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val LENGTH = 6

    private const val LINK = "https://aerimusic.app/jam/?c="

    /** The website's jam page. */
    private const val SITE_PATH = "aerimusic.app/jam"

    /** The app's link scheme. */
    private const val SCHEME = "aeri"

    /** The link that opens the app (through the website) on the room. */
    fun shareLink(code: String): String = LINK + code

    /** A fresh random room code. */
    fun new(random: Random = SecureRandom().asKotlinRandom()): String =
        String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    /**
     * [code] cleaned up (case, spaces, dashes) if it is a valid room code: the 6 characters
     * themselves, or the 8-character form with `JM` in front (`JMAB-C234`). A plain code may
     * start with `JM` itself.
     */
    fun normalize(code: String): String? {
        val c = buildString {
            for (ch in code) {
                if (ch.isWhitespace() || ch == '-') continue
                append(if (ch in 'a'..'z') ch - 32 else ch)
            }
        }
        val key = if (c.length == LENGTH + 2) {
            if (!c.startsWith("JM")) return null
            c.substring(2)
        } else {
            c
        }
        return key.takeIf { k -> k.length == LENGTH && k.all { it in ALPHABET } }
    }

    /**
     * The room code in a link, if it is a jam link: `aeri://jam/CODE[/]`, `aeri://jam/?c=CODE`
     * (any case), or the https share link with `?c=CODE`. Opening one only fills the code in.
     */
    fun fromLink(link: String): String? {
        val arg = link.trim().trim('"')
        val sep = arg.indexOf("://")
        if (sep < 0) return null
        val scheme = arg.substring(0, sep)
        val rest = arg.substring(sep + 3).substringBefore('#')
        if (scheme.equals(SCHEME, ignoreCase = true)) {
            val path = rest.substringBefore('?').trimEnd('/')
            val query = if ('?' in rest) rest.substringAfter('?') else ""
            val host = path.substringBefore('/')
            val code = if ('/' in path) path.substringAfter('/') else ""
            if (!host.equals("jam", ignoreCase = true)) return null
            if (code.isNotEmpty()) return normalize(code)
            return queryParam(query, "c")?.let(::normalize)
        }
        if (scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true)) {
            if ('?' !in rest) return null
            val lower = rest.substringBefore('?').lowercase()
            val path = lower.trimEnd('/').removeSuffix("/index.html")
            if (path != SITE_PATH) return null
            return queryParam(rest.substringAfter('?'), "c")?.let(::normalize)
        }
        return null
    }

    private fun queryParam(query: String, name: String): String? = query.split('&').firstNotNullOfOrNull { kv ->
        val k = kv.substringBefore('=')
        val v = if ('=' in kv) kv.substringAfter('=') else ""
        v.takeIf { k == name }
    }
}
