package io.github.grapedjuice.ytmrs.innertube

/** Whether a music video and a song are the same recording. Only a sure match counts, so a wrong song never plays. */
object SongMatch {
    /**
     * Whether [hit] (a song from a search) is the song of the music video [video]: the same title
     * once the video's own markings are off, the same kind of recording (no live, remix, cover or
     * clean on one side only), everyone on the video credited on the song, and a length that fits.
     * A video can run longer (an intro, a skit), and often shorter: many are cut down.
     */
    fun sameSong(video: Track, hit: Track): Boolean {
        val title = withoutArtist(songTitle(video.title), video.artists)
        val base = baseTitle(title)
        val v = video.duration ?: return false
        val s = hit.duration ?: return false
        return !hit.musicVideo &&
            base.isNotEmpty() &&
            base == baseTitle(hit.title) &&
            // The whole title: "Song | Acoustic Version" says what the cut-off part is.
            variants(video.title) == variants(hit.title) &&
            qualifiersAgree(title, hit.title) &&
            video.artists.isNotEmpty() &&
            video.artists.all { a -> hit.artists.any { b -> sameArtist(a, b) } } &&
            s + maxOf(30, v / 5) >= v && s <= v * 2
    }

    /** What to search for to find [video]'s song: its title without the video's markings, and its first artist. */
    fun query(video: Track): String? =
        video.artists.firstOrNull()?.let { "${withoutArtist(songTitle(video.title), video.artists)} ${it.name}" }

    /**
     * Whether [hit] is the song another service calls [title] by [artist] (all of them in one
     * line, "Calvin Harris feat. Rihanna"): the same title and kind of recording, and [hit]'s own
     * first artist in that line. A guest alone could be on another song of that name.
     */
    fun heardAs(title: String, artist: String, hit: Track): Boolean {
        val base = baseTitle(title)
        return !hit.musicVideo &&
            base.isNotEmpty() &&
            base == baseTitle(hit.title) &&
            variants(title) == variants(hit.title) &&
            qualifiersAgree(title, hit.title) &&
            hit.artists.firstOrNull()?.let { sameArtist(it, Link(artist)) } == true
    }

    /**
     * Bracketed parts on one title only must be ones that don't change the recording: a featured
     * artist, where it's from, a remaster. "(Clean)" against "(Explicit)", or "(7" Mix)" on one
     * side only: not sure enough.
     */
    private fun qualifiersAgree(a: String, b: String): Boolean {
        val qa = qualifiers(a)
        val qb = qualifiers(b)
        return (qa.filter { it !in qb } + qb.filter { it !in qa }).all { q ->
            val w = q.split(' ')
            // A guest as other languages credit one too ("avec Justice", "con Bad Bunny").
            w.first() in GUESTS || w.any { it.startsWith("remaster") } || w.all { p -> p.all { it in '0'..'9' } }
        }
    }

    /** The words of each bracketed part of a title. */
    private fun qualifiers(title: String): List<String> {
        val out = ArrayList<String>()
        val part = StringBuilder()
        var depth = 0
        for (c in title) {
            when {
                c == '(' || c == '[' -> {
                    if (depth == 0) part.clear()
                    depth++
                }
                (c == ')' || c == ']') && depth > 0 -> if (--depth == 0) out += words(part.toString())
                depth > 0 -> part.append(c)
            }
        }
        return out
    }

    /** A title without the "Artist - " some music videos lead with. */
    private fun withoutArtist(title: String, artists: List<Link>): String {
        val cut = title.indexOf(" - ")
        if (cut < 0) return title
        val lead = words(title.take(cut))
        val rest = title.substring(cut + 3).trim()
        return if (rest.isNotEmpty() && artists.any { words(it.name) == lead }) rest else title
    }

    /**
     * The same artist: the same page, or the same name, also as one of the names in an unlinked
     * credit ("Asha Bhosle | Bhupinder"). Not a name inside a longer one ("Queen Tribute Band").
     */
    private fun sameArtist(a: Link, b: Link): Boolean {
        if (a.id != null && a.id == b.id) return true
        val name = words(a.name)
        val whole = b.name.lowercase()
        // The whole credit too: "Simon & Garfunkel" is one artist.
        return name.isNotEmpty() && (listOf(whole) + whole.split(*SEPARATORS)).any { words(it) == name }
    }

    /**
     * A music video's title without what marks it as a video: "(Official Video)", "[4K]",
     * "| Lyric Video", "Official Music Video" at the end.
     */
    internal fun songTitle(title: String): String {
        val head = title.substringBefore(" | ")
        // Bracketed parts only about the video ("(Remix Official Video)" says more: it stays).
        val out = StringBuilder()
        var rest = head
        while (true) {
            val open = rest.indexOfAny(charArrayOf('(', '['))
            if (open < 0) break
            val close = rest.indexOf(if (rest[open] == '(') ')' else ']', open)
            if (close < 0) break
            out.append(rest, 0, open)
            if (!words(rest.substring(open + 1, close)).split(' ').all { it in VIDEO_WORDS }) out.append(rest, open, close + 1)
            rest = rest.substring(close + 1)
        }
        var t = out.append(rest).trim().toString()
        while (true) {
            val tail = TRAILING.firstOrNull { t.endsWith(it, ignoreCase = true) } ?: break
            val shorter = t.dropLast(tail.length).trimEnd { it.isWhitespace() || it in "-–|:\"'" }
            if (shorter.isEmpty()) break
            t = shorter
        }
        return t
    }

    /** The title's words without anything in brackets ("(feat. X)", "(2009 Remaster)"). */
    private fun baseTitle(title: String): String {
        val out = StringBuilder()
        var depth = 0
        for (c in title) {
            when {
                c == '(' || c == '[' -> depth++
                c == ')' || c == ']' -> depth = maxOf(0, depth - 1)
                depth == 0 -> out.append(c)
            }
        }
        return words(out.toString())
    }

    /** Words that make a recording something other than the song itself. */
    private fun variants(title: String): Set<String> = words(title).split(' ').filterTo(HashSet()) { it in VARIANTS }

    /** Lowercase words, punctuation dropped ("Don't" = "dont"). */
    private fun words(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() || it.isWhitespace() }.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    private val GUESTS = setOf("feat", "ft", "featuring", "with", "from", "avec", "con", "mit", "com")

    private val SEPARATORS = arrayOf(" | ", " & ", ", ", " x ", " feat. ", " ft. ", " and ", " with ")

    private val VIDEO_WORDS = setOf(
        "official", "video", "music", "lyric", "lyrics", "lyrical", "audio", "visualizer", "visualiser", "hd", "4k", "hq", "mv", "clip", "videoclip",
        "officiel", "full", "song", "with",
    )

    private val TRAILING = listOf(
        "official music video", "official lyric video", "official video", "official audio", "official visualizer", "music video", "lyric video",
        "lyrical video", "video song", "full video",
    )

    private val VARIANTS = setOf(
        "live", "acoustic", "remix", "remixed", "cover", "instrumental", "karaoke", "sped", "slowed", "reverb", "nightcore", "8d", "demo",
        "unplugged", "orchestral", "extended", "version", "mashup", "rehearsal", "edit", "mix", "rework", "bootleg",
    )
}
