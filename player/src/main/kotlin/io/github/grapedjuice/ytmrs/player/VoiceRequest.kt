package io.github.grapedjuice.ytmrs.player

import android.os.Bundle
import android.provider.MediaStore

/** What kind of thing was asked for by voice, when the assistant could tell. */
internal enum class VoiceFocus { Any, Song, Artist, Album, Playlist }

/** Something that could be what was asked for. */
internal data class VoiceChoice(val kind: VoiceFocus, val title: String, val artists: List<String> = emptyList(), val album: String = "")

/**
 * "Play X", as the assistant passes it on: the words, and what it made of them. With only
 * words, [focus] is [VoiceFocus.Any] and the rest is empty.
 */
internal data class VoiceRequest(
    val words: String,
    val focus: VoiceFocus = VoiceFocus.Any,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val playlist: String = "",
) {
    /** "Play some music": nothing in particular. */
    val anything: Boolean get() = name.isEmpty()

    /** The name of what was asked for. */
    val name: String
        get() = when (focus) {
            VoiceFocus.Song -> title
            VoiceFocus.Artist -> artist
            VoiceFocus.Album -> album
            VoiceFocus.Playlist -> playlist
            VoiceFocus.Any -> ""
        }.ifBlank { words }.trim()

    /** What to search for: the name, with the artist for a song or an album. */
    val query: String
        get() = listOf(name, artist.takeIf { focus == VoiceFocus.Song || focus == VoiceFocus.Album }.orEmpty())
            .filter { it.isNotBlank() }.distinct().joinToString(" ")

    /** The name as one of the listener's own lists has it: "my road trip playlist" is "road trip". */
    val listName: String
        get() {
            var words = SpokenNames.words(name)
            if (words.size > 1 && words.first() in OWN) words = words.drop(1)
            if (words.size > 1 && words.last() == "playlist") words = words.dropLast(1)
            return words.joinToString(" ")
        }

    /** Which of [choices] was meant, or null when none is close enough. Between equals the first one wins, as a search ranks them. */
    fun best(choices: List<VoiceChoice>): Int? = choices.indices
        .mapNotNull { i -> rank(choices[i])?.let { i to it } }
        // maxWith keeps the first of equals.
        .maxWithOrNull(compareBy({ it.second.first }, { it.second.second }))?.first

    /**
     * Which was meant, of YouTube Music's own answer [top], its lists [ranked] and the filtered
     * results [found]: an index into [top] (when there is one), then [ranked], then [found]. Null
     * when there is nothing that was asked for, or, with [VoiceFocus.Any] and no [top], when none
     * is close enough.
     */
    fun meant(top: VoiceChoice?, ranked: List<VoiceChoice>, found: List<VoiceChoice>): Int? {
        val all = listOfNotNull(top) + ranked + found
        val lead = if (top == null) 0 else 1
        if (top == null || !fits(top)) {
            return best(ranked)?.let { lead + it } ?: best(found)?.let { lead + ranked.size + it }
                ?: lead.takeIf { focus != VoiceFocus.Any && it < all.size }
        }
        // Its title is just what was said: no other reading of the words goes before it.
        if (SpokenNames.same(top.title, name)) return 0
        // A title said with its artist is that one, the top answer before the rest.
        val said = all.indexOfFirst { fits(it) && named(it) }
        if (said >= 0) return said
        // Close to what was said is enough: another act that merely has the exact name doesn't take its place.
        if (rank(top) != null) return 0
        val rest = ranked + found
        val other = best(rest)?.takeIf { focus == VoiceFocus.Song || rank(rest[it])?.first == true }
        return if (other == null) 0 else other + 1
    }

    /** Whether [c] is the kind asked for, by the artist and on the album that were named. */
    private fun fits(c: VoiceChoice): Boolean {
        if (focus != VoiceFocus.Any && focus != c.kind) return false
        // The artist or album that was named has to be the right one, however well the title fits.
        if (artist.isNotBlank() && (focus == VoiceFocus.Song || focus == VoiceFocus.Album) && c.artists.none { SpokenNames.score(artist, it) >= SpokenNames.STRONG }) return false
        return !(focus == VoiceFocus.Song && album.isNotBlank() && c.album.isNotEmpty() && SpokenNames.score(album, c.album, brackets = true) < SpokenNames.STRONG)
    }

    /** Whether what was said is the title of the song or album [c] and then its artist. */
    private fun named(c: VoiceChoice): Boolean = (c.kind == VoiceFocus.Song || c.kind == VoiceFocus.Album) && SpokenNames.titleThenArtist(query, c.title, c.artists)

    /** Whether [c] is exactly what was said, and how well it matches; null when it is not what was asked for. */
    private fun rank(c: VoiceChoice): Pair<Boolean, Double>? {
        if (!fits(c)) return null
        val song = c.kind == VoiceFocus.Song
        val exact = SpokenNames.same(c.title, name) || (song && SpokenNames.titleThenArtist(query, c.title, c.artists))
        val score = SpokenNames.score(name, c.title, c.artists, brackets = song || c.kind == VoiceFocus.Album)
        return if (exact || score >= SpokenNames.STRONG) exact to score else null
    }

    companion object {
        /** Said before the name of a list of one's own. */
        private val OWN = setOf("my", "the")

        /** What the assistant may put along with the words. */
        @Suppress("DEPRECATION")
        val EXTRAS = listOf(
            MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.EXTRA_MEDIA_TITLE, MediaStore.EXTRA_MEDIA_ARTIST,
            MediaStore.EXTRA_MEDIA_ALBUM, MediaStore.EXTRA_MEDIA_PLAYLIST,
        )

        /** Reads the request [words] with the assistant's [extras]. */
        @Suppress("DEPRECATION")
        fun of(words: String, extras: Bundle?): VoiceRequest = VoiceRequest(
            words = words.trim(),
            focus = when (extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS)) {
                MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE -> VoiceFocus.Artist
                MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE -> VoiceFocus.Album
                MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE -> VoiceFocus.Playlist
                MediaStore.Audio.Media.ENTRY_CONTENT_TYPE -> VoiceFocus.Song
                else -> VoiceFocus.Any
            },
            title = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE).orEmpty().trim(),
            artist = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST).orEmpty().trim(),
            album = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM).orEmpty().trim(),
            playlist = extras?.getString(MediaStore.EXTRA_MEDIA_PLAYLIST).orEmpty().trim(),
        )
    }
}
