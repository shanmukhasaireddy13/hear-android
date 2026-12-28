package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrl

/** Makes what the car lists: nodes to open and songs to press ([CarIds] names them). */
@OptIn(UnstableApi::class)
internal class CarItems(private val context: Context, private val services: YtmServices) {
    /** A node to open. [group] is the heading it is listed under. */
    fun node(
        id: String,
        title: String,
        detail: String = "",
        cover: String? = null,
        @DrawableRes icon: Int = 0,
        type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        group: String? = null,
    ): MediaItem = item(
        id,
        MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setSubtitle(detail.ifEmpty { null })
            .setArtworkUri(if (icon != 0) iconUri(icon) else CoverUris.of(context, cover))
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(type)
            .setExtras(extras(group)),
    )

    /** The song [t] of [list]. */
    fun song(list: String, t: Track, group: String? = null): MediaItem = item(
        CarIds.song(list, t.id),
        MediaMetadata.Builder()
            .setTitle(t.title)
            .setDisplayTitle(t.title)
            .setArtist(t.artistLine)
            .setSubtitle(t.artistLine.ifEmpty { null })
            .setAlbumTitle(t.album?.name)
            .setArtworkUri(CoverUris.of(context, coverUrl(t.thumbs, SONG_PX)))
            .setDurationMs(t.duration?.let { it * 1000L })
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(
                extras(group).apply {
                    if (t.explicit) putLong(MediaConstants.EXTRAS_KEY_IS_EXPLICIT, MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT)
                    if ((services.offline.index[t.id]?.size ?: 0) > 0) {
                        putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED)
                    }
                },
            ),
    )

    /** "Shuffle all" over the songs of [list]. */
    fun shuffle(list: String, group: String? = null): MediaItem {
        val title = context.getString(R.string.car_shuffle)
        return item(
            CarIds.shuffle(list),
            MediaMetadata.Builder()
                .setTitle(title)
                .setDisplayTitle(title)
                .setArtworkUri(iconUri(R.drawable.ic_ctl_shuffle))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras(group)),
        )
    }

    /** What the card [c] opens or plays; a song on it is one of [list]. */
    fun card(c: Card, list: String, group: String? = null): MediaItem {
        val cover = coverUrl(c.thumbs, CARD_PX)
        return when (val t = c.target) {
            is Target.Song -> song(list, t.track, group)
            is Target.Album -> node(CarIds.list(CarIds.ALBUM, t.id), c.title, c.detail, cover, type = MediaMetadata.MEDIA_TYPE_ALBUM, group = group)
            is Target.Playlist ->
                node(CarIds.list(CarIds.PLAYLIST, t.id.removePrefix("VL")), c.title, c.detail, cover, type = MediaMetadata.MEDIA_TYPE_PLAYLIST, group = group)
            is Target.Artist -> node(CarIds.list(CarIds.ARTIST, t.id), c.title, c.detail, cover, type = MediaMetadata.MEDIA_TYPE_ARTIST, group = group)
        }
    }

    private fun item(id: String, about: MediaMetadata.Builder): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(about.build()).build()

    private fun extras(group: String?): Bundle = Bundle().apply { if (!group.isNullOrEmpty()) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group) }

    /** By number and not by name: a release build may give the app's pictures other names. */
    private fun iconUri(@DrawableRes id: Int) = "android.resource://${context.packageName}/$id".toUri()

    private companion object {
        /** How large the pictures are drawn, in pixels: beside a song, and on a card. */
        const val SONG_PX = 256
        const val CARD_PX = 544
    }
}
