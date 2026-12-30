package io.github.grapedjuice.ytmrs.player

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.innertube.episode

/** Request extra: when this song is played alone, its radio follows it. Never an episode's: that ends by itself. */
internal const val EXTRA_RADIO = "aeri.radio"

// Metadata extras: they travel with the item between the UI and the service.
private const val EXTRA_ORIGIN = "aeri.origin"
private const val EXTRA_EXPLICIT = "aeri.explicit"
private const val EXTRA_ARTIST_IDS = "aeri.artistIds"
private const val EXTRA_ARTIST_NAMES = "aeri.artistNames"
private const val EXTRA_ALBUM_ID = "aeri.albumId"
private const val EXTRA_VIDEO = "aeri.video"
private const val EXTRA_MUSIC_VIDEO = "aeri.musicVideo"
private const val EXTRA_LISTED = "aeri.listed"
private const val EXTRA_UPLOAD = "aeri.upload"
private const val EXTRA_MIXED = "aeri.mixed"
private const val EXTRA_START = "aeri.start"
private const val EXTRA_REST = "aeri.rest"

/**
 * Why a song is in the queue: the list that was played ([Context]), added by the person with
 * Play next or Add to queue ([User]), or the radio that goes on after the list ([Auto]).
 */
enum class Origin { Context, User, Auto }

/**
 * The player's item for a song: its id, and what the notification and lock screen show.
 * The stream itself is found when the song is prepared ([ResolvingMediaSource]).
 */
fun Track.toMediaItem(radio: Boolean = false, origin: Origin = Origin.Context): MediaItem {
    val extras = Bundle().apply {
        putInt(EXTRA_ORIGIN, origin.ordinal)
        putBoolean(EXTRA_EXPLICIT, explicit)
        putBoolean(EXTRA_VIDEO, video)
        putBoolean(EXTRA_MUSIC_VIDEO, musicVideo)
        putStringArray(EXTRA_ARTIST_IDS, artists.map { it.id.orEmpty() }.toTypedArray())
        putStringArray(EXTRA_ARTIST_NAMES, artists.map { it.name }.toTypedArray())
        album?.id?.let { putString(EXTRA_ALBUM_ID, it) }
        uploadEntity?.let { putString(EXTRA_UPLOAD, it) }
    }
    val meta = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artistLine)
        .setAlbumTitle(album?.name)
        .setArtworkUri(coverUrl(thumbs, 1200)?.toUri())
        .setDurationMs(duration?.let { it * 1000L })
        .setIsPlayable(true)
        .setIsBrowsable(false)
        .setMediaType(if (episode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_MUSIC)
        .setExtras(extras)
        .build()
    val request = MediaItem.RequestMetadata.Builder()
        .setExtras(Bundle().apply { putBoolean(EXTRA_RADIO, radio && !episode) })
        .build()
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(ChunkedDataSource.uriFor(id))
        .setMediaMetadata(meta)
        .setRequestMetadata(request)
        .build()
}

/** Why this item is in the queue; items from before origins existed count as the played list. */
val MediaItem.origin: Origin
    get() = mediaMetadata.extras?.getInt(EXTRA_ORIGIN, 0)?.let { Origin.entries.getOrNull(it) } ?: Origin.Context

/** The same item, marked as coming from [origin]. */
fun MediaItem.withOrigin(origin: Origin): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { putInt(EXTRA_ORIGIN, origin.ordinal) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

/** Smart shuffle mixed this song into the queue: it goes again when shuffle is switched off. */
val MediaItem.mixed: Boolean
    get() = mediaMetadata.extras?.getBoolean(EXTRA_MIXED) ?: false

/** The same item, marked as mixed in by Smart shuffle (or not). */
fun MediaItem.withMixed(mixed: Boolean): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply { if (mixed) putBoolean(EXTRA_MIXED, true) else remove(EXTRA_MIXED) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

/** The number of the start ([PlayerController.started]) that put this item in the queue, -1 for one put in another way. */
val MediaItem.startedBy: Int
    get() = mediaMetadata.extras?.getInt(EXTRA_START, -1) ?: -1

/** Which [PlayerController.addRest] brought the item in, 0 for none. */
val MediaItem.restBatch: Int
    get() = mediaMetadata.extras?.getInt(EXTRA_REST) ?: 0

/** The same item, marked as put in by the start numbered [started], in the batch [rest] when it came later. */
fun MediaItem.withStart(started: Int, rest: Int = 0): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply {
        putInt(EXTRA_START, started)
        if (rest != 0) putInt(EXTRA_REST, rest)
    }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

/** The id it was asked for by: a music video's, when it plays as its song ([asSong]). */
val MediaItem.listedId: String
    get() = mediaMetadata.extras?.getString(EXTRA_LISTED) ?: mediaId

/** Whether [id] is this item's, by either of its ids. */
internal fun MediaItem.goesBy(id: String): Boolean = mediaId == id || listedId == id

/** The music video this item is, as [song] instead: in the queue for the same reason, and still known by its own id. */
internal fun MediaItem.asSong(song: Track): MediaItem {
    val made = song.toMediaItem(radio = requestMetadata.extras?.getBoolean(EXTRA_RADIO) ?: false, origin = origin).withMixed(mixed)
    val extras = Bundle(made.mediaMetadata.extras ?: Bundle())
    extras.putString(EXTRA_LISTED, listedId)
    return made.buildUpon().setMediaMetadata(made.mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

/** The artists' channel ids, where known (empty strings where not). */
val MediaItem.artistIds: List<String>
    get() = mediaMetadata.extras?.getStringArray(EXTRA_ARTIST_IDS)?.toList().orEmpty()

/** The song back from its queue item, as far as the item knows it. */
fun MediaItem.toTrack(): Track {
    val m = mediaMetadata
    val x = m.extras
    val names = x?.getStringArray(EXTRA_ARTIST_NAMES)?.toList()
        ?: listOfNotNull(m.artist?.toString()?.takeIf { it.isNotEmpty() })
    val ids = x?.getStringArray(EXTRA_ARTIST_IDS)?.toList().orEmpty()
    val artists = names.mapIndexed { i, n -> Link(n, ids.getOrNull(i)?.takeIf { it.isNotEmpty() }) }
    val album = m.albumTitle?.toString()?.let { Link(it, x?.getString(EXTRA_ALBUM_ID)) }
    return Track(
        id = mediaId,
        title = m.title?.toString().orEmpty(),
        artists = artists,
        album = album,
        duration = m.durationMs?.let { (it / 1000).toInt() },
        thumbs = listOfNotNull(m.artworkUri?.toString()?.let { Thumb(it, 1200, 1200) }),
        musicVideo = x?.getBoolean(EXTRA_MUSIC_VIDEO) ?: false,
        video = x?.getBoolean(EXTRA_VIDEO) ?: false,
        explicit = x?.getBoolean(EXTRA_EXPLICIT) ?: false,
        uploadEntity = x?.getString(EXTRA_UPLOAD),
    )
}

/** One of the account's own uploads: private, so the others in a jam could not play it. */
val MediaItem.uploaded: Boolean
    get() {
        val x = mediaMetadata.extras ?: return false
        return x.getString(EXTRA_UPLOAD) != null || io.github.grapedjuice.ytmrs.innertube.Uploads.uploaded(x.getString(EXTRA_ALBUM_ID)) ||
            artistIds.any { io.github.grapedjuice.ytmrs.innertube.Uploads.uploaded(it.takeIf(String::isNotEmpty)) }
    }

/** True when any of [track]'s artists is in [banned] (channel ids, or lowercased names for artists without one). */
fun isBanned(artistIds: List<String>, artistNames: List<String>, banned: Set<String>): Boolean {
    if (banned.isEmpty()) return false
    return artistIds.any { it.isNotEmpty() && it in banned } || artistNames.any { name(it) in banned }
}

/** The key a banned artist is kept under when it has no channel id. */
fun name(artist: String): String = "name:" + artist.trim().lowercase()

/** The keys [track]'s artists are banned under: their ids where known, and their names. */
fun banKeys(track: Track): List<String> = track.artists.flatMap { listOfNotNull(it.id, name(it.name)) }

fun Track.isBannedBy(banned: Set<String>): Boolean =
    isBanned(artists.map { it.id.orEmpty() }, artists.map { it.name }, banned)

fun MediaItem.isBannedBy(banned: Set<String>): Boolean {
    val names = mediaMetadata.extras?.getStringArray(EXTRA_ARTIST_NAMES)?.toList().orEmpty()
    return isBanned(artistIds, names, banned)
}

// Jam marks: which added occurrence of a song this is, who added it, and in which room.
private const val EXTRA_JAM_ID = "aeri.jamId"
private const val EXTRA_JAM_OWNER = "aeri.jamOwner"
private const val EXTRA_JAM_BY = "aeri.jamBy"
private const val EXTRA_JAM_ROOM = "aeri.jamRoom"

/** The same item marked as [entry] of room [room] (or unmarked when [entry] is null). */
fun MediaItem.withJam(entry: io.github.grapedjuice.ytmrs.jam.QueueEntry?, room: String): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply {
        if (entry == null) {
            remove(EXTRA_JAM_ID)
            remove(EXTRA_JAM_OWNER)
            remove(EXTRA_JAM_BY)
            remove(EXTRA_JAM_ROOM)
        } else {
            putString(EXTRA_JAM_ID, entry.id)
            putString(EXTRA_JAM_OWNER, entry.owner)
            putString(EXTRA_JAM_BY, entry.by)
            putString(EXTRA_JAM_ROOM, room)
        }
    }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

/** Who added this item in room [room]; null outside it (marks from an earlier room do not count). */
fun MediaItem.jamEntry(room: String?): io.github.grapedjuice.ytmrs.jam.QueueEntry? {
    val x = mediaMetadata.extras ?: return null
    if (room == null || x.getString(EXTRA_JAM_ROOM) != room) return null
    val id = x.getString(EXTRA_JAM_ID) ?: return null
    return io.github.grapedjuice.ytmrs.jam.QueueEntry(id, x.getString(EXTRA_JAM_OWNER).orEmpty(), x.getString(EXTRA_JAM_BY))
}
