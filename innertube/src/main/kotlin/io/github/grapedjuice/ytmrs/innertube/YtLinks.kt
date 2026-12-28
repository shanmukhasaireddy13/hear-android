package io.github.grapedjuice.ytmrs.innertube

/** What a YouTube or YouTube Music address stands for. */
sealed interface YtLink {
    /** A song or video, perhaps as one of a playlist's; [start] is the second in it starts at. */
    data class Song(val id: String, val list: String? = null, val start: Int? = null) : YtLink

    /** A page of an album, playlist or artist. */
    data class Page(val target: Target) : YtLink

    /** Only YouTube Music knows what this address stands for ([InnerTube.resolveUrl]). */
    data class Resolve(val url: String) : YtLink
}

/**
 * Links to YouTube Music and YouTube, pasted into the app or opened from another one: the
 * same rules the desktop app reads them by.
 */
object YtLinks {
    /** The first link in [text], or null when it holds none. */
    fun parse(text: String): YtLink? = text.split(WHITESPACE).firstNotNullOfOrNull { parseOne(it) }

    private val WHITESPACE = Regex("\\s+")
    private val EDGE = charArrayOf('<', '>', '(', ')', '"', '\'', ',', '.', '!', ';')

    private fun parseOne(raw: String): YtLink? {
        val word = raw.trim(*EDGE)
        val scheme = word.indexOf("://")
        val rest0 = if (scheme >= 0) {
            val s = word.substring(0, scheme)
            if (!s.equals("https", ignoreCase = true) && !s.equals("http", ignoreCase = true)) return null
            word.substring(scheme + 3)
        } else {
            word
        }
        val rest = rest0.substringBefore('#')
        val address = rest.substringBefore('?')
        val query = if (rest.contains('?')) rest.substringAfter('?') else ""
        val slash = address.indexOf('/')
        if (slash < 0) return null
        var host = address.substring(0, slash).lowercase()
        val path = address.substring(slash + 1).split('/')
        host = host.removePrefix("www.").let { if (it == host) host.removePrefix("m.") else it }
        val first = path.getOrElse(0) { "" }
        val second = path.getOrElse(1) { "" }
        fun param(name: String): String? = query.split('&').firstNotNullOfOrNull { p ->
            p.takeIf { it.startsWith("$name=") }?.substring(name.length + 1)
        }
        val list = param("list")?.takeIf { isId(it) }
        val start = param("t")?.let { seconds(it) }
        val youtube = host == "youtube.com" || host == "music.youtube.com"
        return when {
            host == "youtu.be" -> song(first, list, start)
            youtube && first == "watch" && param("v") != null -> song(param("v")!!, list, start)
            youtube && (first == "watch" || first == "playlist") -> list?.let { playlist(it) }
            youtube && (first == "shorts" || first == "live" || first == "embed") -> song(second, null, start)
            youtube && (first == "browse" || first == "channel") -> page(second)?.let { YtLink.Page(it) }
            youtube && first.length > 1 && first.startsWith('@') -> YtLink.Resolve("https://music.youtube.com/$first")
            else -> null
        }
    }

    /** The page of a browse id. */
    fun page(id: String): Target? {
        if (!isId(id)) return null
        return when {
            id.startsWith("MPRE") -> Target.Album(id)
            id.startsWith("UC") -> Target.Artist(id)
            id.startsWith("MPSP") -> Target.Playlist(id)
            id.startsWith("VL") -> Target.Playlist(id.removePrefix("VL"))
            else -> null
        }
    }

    /** What a playlist's id is a link to. */
    fun playlist(id: String): YtLink {
        // An album's own list.
        if (id.startsWith("OLAK5uy_")) return YtLink.Resolve("https://music.youtube.com/playlist?list=$id")
        return YtLink.Page(Target.Playlist(id.removePrefix("VL")))
    }

    /** A link's start time as YouTube writes it: `90`, `90s`, `1m30s`, `1h2m3s`; null for none or 0. */
    internal fun seconds(t: String): Int? {
        var rest = t
        var total = 0L
        for ((unit, scale) in listOf('h' to 3600L, 'm' to 60L, 's' to 1L)) {
            val i = rest.indexOf(unit)
            if (i >= 0) {
                val n = digits(rest.substring(0, i)) ?: return null
                total += n * scale
                rest = rest.substring(i + 1)
            }
        }
        if (rest.isNotEmpty()) total += digits(rest) ?: return null
        return total.takeIf { it in 1..Int.MAX_VALUE }?.toInt()
    }

    private fun digits(s: String): Long? = if (s.isNotEmpty() && s.all { it in '0'..'9' } && s.length <= 10) s.toLongOrNull() else null

    private fun song(id: String, list: String?, start: Int?): YtLink? {
        // Radios and mixes (other RD lists) and Liked Music are whoever's copied the link.
        val kept = list?.takeIf { l -> listOf("PL", "OLAK5uy_", "RDCLAK5uy_").any { l.startsWith(it) } }
        return if (id.length == 11 && isId(id)) YtLink.Song(id, kept, start) else null
    }

    private fun isId(s: String): Boolean = s.isNotEmpty() && s.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
}
