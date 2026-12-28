package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track

/**
 * What the car's lists leave out, as the app's own do: explicit songs, music videos and Home's
 * row from Shorts while those are hidden, and songs by a hidden artist. A song hidden itself is
 * only dimmed in the app; the car can't show that, so there it goes too.
 */
internal data class CarFilter(
    val explicit: Boolean = false,
    val hidden: Hidden = Hidden.NONE,
    val videos: Boolean = false,
    val shorts: Boolean = false,
) {
    /** [t] may play when it is asked for by name. */
    fun allows(t: Track): Boolean = !(explicit && t.explicit)

    /** For what YouTube Music offers by itself. */
    fun offers(t: Track): Boolean = allows(t) && !(videos && ListPrefs.isVideo(t)) && !hidden.hides(t)

    fun offers(c: Card): Boolean = when (val t = c.target) {
        is Target.Song -> offers(t.track)
        is Target.Artist -> !hidden.artist(t.id)
        is Target.Album -> c.links.none { hidden.artist(it.id) }
        is Target.Playlist -> true
    }

    fun shelves(l: List<Shelf>): List<Shelf> = if (shorts) l.filterNot(ShortsShelf::matches) else l

    /** The songs of a list that was opened. A hidden artist's songs stay on their own page and albums, and videos in the listener's own lists. */
    fun songs(s: CarSongs): List<Track> {
        val theirs = hidden.owns(s.source?.by.orEmpty(), s.tracks)
        return s.tracks.filter { allows(it) && (s.own || !(videos && ListPrefs.isVideo(it))) && !hidden.song(it.id) && (theirs || !hidden.byArtist(it)) }
    }
}
