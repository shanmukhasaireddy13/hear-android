package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Want

/**
 * The song whose audio a download of [track] keeps, when that is a music video with one: the
 * rule playback goes by ([songInstead]). Null keeps the track's own audio. Throws when it
 * can't be told: the download is tried again rather than kept as the video for good. A jam has
 * no say: what is downloaded stays, and [keptSongPlays] leaves a song's file out while one is on.
 */
internal suspend fun downloadSong(track: Track, playSongs: Boolean, clean: Boolean, versions: SongVersions): Track? {
    if (!track.musicVideo || !playSongs) return null
    return versions.surely(track, clean)
}

/** How the downloads cache marks a file that is [song]'s, kept under its music video's id; null for the id's own. */
internal fun songMark(song: Track?): String? = song?.let { "youtube-song:${it.id}" }

/**
 * Whether a download whose file is [song]'s plays: not in a jam, where everyone plays what was
 * added, and not an explicit song with [clean] (Hide explicit). A file of its own id always does.
 */
internal fun keptSongPlays(song: Track?, inJam: Boolean, clean: Boolean): Boolean =
    song == null || !inJam && !(clean && song.explicit)

/** How often a download asks again to get High, before the standard file is taken. */
private const val HIGH_TRIES_AGAIN = 2

/** How long a download waits before it asks again: longer than a failed Premium check is remembered. */
internal const val HIGH_WAIT_MS = 31_000L

/**
 * Whether a download waits and asks again rather than take what it got: High was [want]ed and
 * standard came back for a passing reason ([provisional]), with [askedAgain] tries used so far.
 */
internal fun holdsBack(want: Want, provisional: Boolean, askedAgain: Int): Boolean =
    want.high && provisional && askedAgain < HIGH_TRIES_AGAIN

/**
 * Whether what is kept under an id is of another file than the one about to be read, and has to
 * go: another's mark ([songMark], or a provider's), size or itag. A [keptSize] or [keptItag]
 * below zero is one not noted.
 */
internal fun otherFile(keptFrom: String?, from: String?, keptSize: Long, size: Long, keptItag: Long, itag: Int): Boolean =
    keptFrom != from || keptSize >= 0 && keptSize != size || keptItag >= 0 && keptItag != itag.toLong()

/**
 * What [item] plays as from the download [d]: a music video kept as its song is that song, as a
 * streamed one is ([songInstead]). Anything else stays as it is.
 */
internal fun downloadedAs(item: MediaItem, d: Downloaded): MediaItem =
    d.song?.takeIf { item.mediaId == d.id }?.let { item.asSong(it) } ?: item

/** [item] as the file of the download [d] is read: the bytes are kept under the download's own id, whatever plays them. */
@OptIn(UnstableApi::class)
internal fun downloadedFile(item: MediaItem, d: Downloaded): MediaItem =
    item.buildUpon().setUri(ChunkedDataSource.uriFor(d.id)).setMimeType(d.mime).setCustomCacheKey(d.id).build()
