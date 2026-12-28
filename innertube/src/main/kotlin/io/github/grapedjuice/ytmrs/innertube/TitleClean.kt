package io.github.grapedjuice.ytmrs.innertube

/**
 * Cleaning song titles for lookups by name: a music video's title without what marks it as
 * a video, without a leading "Artist - " and without a closing "(feat. ...)".
 */
object TitleClean {
    private val VIDEO_WORDS = setOf(
        "official", "video", "music", "lyric", "lyrics", "lyrical", "audio", "visualizer", "visualiser", "hd", "4k", "hq", "mv", "clip",
        "videoclip", "officiel", "full", "song", "with",
    )
    private val TRAILING = listOf(
        "official music video", "official lyric video", "official video", "official audio", "official visualizer", "music video",
        "lyric video", "lyrical video", "video song", "full video",
    )

    /** Lower case, letters and digits only, single spaces. */
    fun words(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() || it.isWhitespace() }.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    /** A music video's title without "(Official Video)", "[4K]", "| Lyric Video", "Official Music Video" at the end. */
    fun songTitle(title: String): String {
        var rest = title.substringBefore(" | ")
        val out = StringBuilder()
        // Bracketed parts that are only about the video; "(Remix Official Video)" says more and stays.
        while (true) {
            val open = rest.indexOfFirst { it == '(' || it == '[' }
            if (open < 0) break
            val close = rest.indexOf(if (rest[open] == '(') ')' else ']', open)
            if (close < 0) break
            val inner = rest.substring(open + 1, close)
            out.append(rest, 0, open)
            if (!words(inner).split(' ').all { it in VIDEO_WORDS }) out.append(rest, open, close + 1)
            rest = rest.substring(close + 1)
        }
        out.append(rest)
        var t = out.toString().trim()
        while (true) {
            val p = TRAILING.firstOrNull { t.endsWith(it, ignoreCase = true) } ?: break
            val shorter = t.dropLast(p.length).trimEnd { it.isWhitespace() || it in "-–|:\"'" }
            if (shorter.isEmpty()) break
            t = shorter
        }
        return t
    }

    /** A title without the "Artist - " some music videos lead with. */
    fun withoutArtist(title: String, artists: List<Link>): String {
        val i = title.indexOf(" - ")
        if (i < 0) return title
        val lead = words(title.substring(0, i))
        val rest = title.substring(i + 3)
        return if (rest.isNotBlank() && artists.any { words(it.name) == lead }) rest.trim() else title
    }

    /** A title without a closing "(feat. ...)", "(ft. ...)" or "[featuring ...]". */
    fun withoutGuests(title: String): String {
        val s = title.trimEnd()
        val open = s.lastIndexOfAny(charArrayOf('(', '['))
        if (open >= 0 && (s.endsWith(')') || s.endsWith(']'))) {
            val inner = s.substring(open + 1).lowercase()
            if (inner.startsWith("feat") || inner.startsWith("ft.")) return s.substring(0, open).trimEnd()
        }
        return s
    }

    /**
     * What to look a song's lyrics up by where only names match: the title without video
     * marks, a leading "Artist - " and closing guests, and the first artist.
     */
    fun lyricsNames(track: Track): Pair<String, String> {
        val title = withoutArtist(songTitle(track.title), track.artists)
        return withoutGuests(title) to (track.artists.firstOrNull()?.name ?: "")
    }
}
