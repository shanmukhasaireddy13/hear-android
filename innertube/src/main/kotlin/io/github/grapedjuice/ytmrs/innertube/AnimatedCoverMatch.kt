package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import java.text.Normalizer
import java.util.Locale

/**
 * Whether a song Apple Music found is the one asked for, on the album asked for, and which clip
 * its answer has. A wrong clip is worse than none. Pure functions.
 */
internal object CoverMatch {
    /** Letters and digits of every script, lowercase, without accents, single-spaced. */
    fun normalize(s: String): String {
        val plain = Normalizer.normalize(s, Normalizer.Form.NFD)
        val out = StringBuilder(plain.length)
        var i = 0
        while (i < plain.length) {
            val cp = plain.codePointAt(i)
            i += Character.charCount(cp)
            if (isMark(cp)) continue
            // One at a time: a whole text's lowercase writes a last sigma differently.
            val low = Character.toLowerCase(cp)
            if (isAlphanumeric(low)) out.appendCodePoint(low) else out.append(' ')
        }
        return out.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    private fun isAlphanumeric(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> Character.isAlphabetic(cp)
    }

    private fun lower(s: String): String = s.lowercase(Locale.ROOT)

    private fun isDigits(s: String): Boolean = s.isNotEmpty() && s.all { it in '0'..'9' }

    /** The artists credited in one line ("A, B & C feat. D"). */
    fun splitArtists(line: String): List<String> {
        var s = " ${lower(line)} "
        for (sep in SEPARATORS) s = s.replace(sep, "\u0001")
        return s.split('\u0001').map(::normalize).filter { it.isNotEmpty() }
    }

    /** The title without "(feat. …)", "[Live]", " - Remastered 2011" and the like. */
    fun cleanTitle(title: String): String {
        val main = title.substringBefore(" - ")
        val out = StringBuilder()
        var depth = 0
        for (c in main) {
            when {
                c == '(' || c == '[' -> depth++
                c == ')' || c == ']' -> depth = maxOf(0, depth - 1)
                depth == 0 -> out.append(c)
            }
        }
        return out.toString().trim().ifEmpty { main }
    }

    /** The same song, give or take what [cleanTitle] leaves out. Not a prefix: "Love" isn't "Love Is Lonely". */
    fun sameTitle(a: String, b: String): Boolean {
        val x = normalize(cleanTitle(a))
        return x.isNotEmpty() && x == normalize(cleanTitle(b))
    }

    /** Every artist asked for is credited on the hit. */
    fun sameArtists(wanted: List<String>, credited: String): Boolean {
        val there = splitArtists(credited)
        return wanted.isNotEmpty() && wanted.all { it in there }
    }

    /**
     * An album's name without its edition: "(Remastered)", "- Deluxe Edition", "[Bonus Track
     * Version]", a trailing "20th Anniversary Edition", "- Single" and the like. Only edition
     * words go: "Fearless (Taylor's Version)" isn't "Fearless".
     */
    fun cleanAlbum(album: String): String {
        val words = normalize(album).split(' ')
        var n = words.size
        // "Deluxe", "1989 (Deluxe)": the first word is the name.
        while (n > 1 && (words[n - 1] in EDITION || isDated(words[n - 1]))) n--
        return words.take(n).joinToString(" ")
    }

    /** A year or an ordinal ("2011", "20th") belongs to the edition too; a bare "2" doesn't ("Vol. 2"). */
    private fun isDated(w: String): Boolean =
        (w.length == 4 && (w.startsWith("19") || w.startsWith("20")) && isDigits(w)) ||
            ORDINALS.any { w.endsWith(it) && isDigits(w.removeSuffix(it)) }

    /** The same album, in whichever edition. The clip of the artist's other album would be the wrong cover. */
    fun sameAlbum(a: String, b: String): Boolean {
        val x = cleanAlbum(a)
        return x.isNotEmpty() && x == cleanAlbum(b)
    }

    /**
     * A hit from the song's own album. A single (its album named after the song) takes the album's
     * clip when the album has the very same song: "Love Story (Taylor's Version)", not "Master of
     * Puppets (Live at the Troubadour)".
     */
    fun ownAlbum(hitAlbum: String, hitTitle: String, album: String, title: String): Boolean {
        if (sameAlbum(hitAlbum, album)) return true
        val name = normalize(title)
        return title.isNotEmpty() && normalize(album) == name && normalize(hitTitle) == name
    }

    /** Whether Apple lists this album as a single or an EP: "Not Like Us - Single". */
    fun isSingle(album: String): Boolean = SINGLE.containsMatchIn(album)

    fun isCompilation(album: String): Boolean {
        val a = lower(album)
        return COMPILATIONS.any { it in a }
    }

    /** A song in Apple Music's answer. */
    class Hit(val json: JsonElement) {
        val title: String = json["attributes"]["name"].str.orEmpty()
        val album: String = json["attributes"]["albumName"].str.orEmpty()
        val artists: String = json["attributes"]["artistName"].str.orEmpty()
    }

    /**
     * The hits whose clip can stand in for the cover of the song [title] by [artist] on [album],
     * the likeliest first.
     */
    fun candidates(hits: List<Hit>, title: String, artist: String, album: String): List<Hit> {
        val wanted = splitArtists(artist)
        val main = cleanTitle(title)
        val song = hits.filter { !isCompilation(it.album) && sameArtists(wanted, it.artists) && sameTitle(it.title, main) }
        // Named after the song, yet Apple has it as an album: a title track, not a single. The same
        // recording on a soundtrack has another cover.
        val titleTrack = song.any { sameAlbum(it.album, album) && !isSingle(it.album) }
        val name = normalize(album)
        return song.filter { if (titleTrack) sameAlbum(it.album, album) else ownAlbum(it.album, it.title, album, title) }
            // The very edition before the others, whose clip can differ. Otherwise Apple's order stays.
            .sortedBy { normalize(it.album) != name }
    }

    /** What to search for: the artist, the title, and the album unless the title already has its name. */
    fun term(artist: String, title: String, album: String): String =
        listOfNotNull(artist, title, album.takeIf { lower(it) !in lower(title) }).joinToString(" ")

    /** The square clip in an `editorialVideo`, else the tall one. */
    fun motion(video: JsonElement?): String? = CLIPS.firstNotNullOfOrNull { kind ->
        LINKS.firstNotNullOfOrNull { video[kind][it].str }?.takeIf { it.isNotEmpty() }
    }

    /** The album's id in a song's web address: `…/album/<name>/<id>?i=<song>`. */
    fun albumId(url: String): String? =
        url.split("/album/").getOrNull(1)?.substringBefore('?')?.substringAfterLast('/')?.takeIf(::isDigits)

    // Replaced in this order.
    private val SEPARATORS = listOf(",", "&", " × ", " x ", " feat. ", " feat ", " ft. ", " ft ", " featuring ", " with ")

    private val EDITION = setOf(
        "deluxe", "edition", "expanded", "remastered", "remaster", "version", "bonus", "track", "tracks", "special", "anniversary", "super",
        "explicit", "clean", "complete", "reissue", "box", "set", "single", "ep",
    )

    private val ORDINALS = listOf("st", "nd", "rd", "th")

    /** After a dash of any kind; the minus sign counts as one. */
    private val SINGLE = Regex("""[\p{Pd}\u2212]\s+(single|ep)\s*$""", RegexOption.IGNORE_CASE)

    private val COMPILATIONS = listOf("playlist", "essentials", "dj mix", "mixed", "apple music", "today's hits", "set list")

    private val CLIPS = listOf("motionDetailSquare", "motionSquareVideo1x1", "motionDetailTall", "motionTallVideo3x4")

    private val LINKS = listOf("video", "videoUrl", "hlsUrl", "url")
}
