package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SavedKind
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.player.YtmServices

/** The downloads as the library's lists, made again when they change. */
@Composable
internal fun rememberOnDownloads(): OnDownloads {
    val ui = LocalUi.current
    val entries by ui.offline.index.entries.collectAsState()
    val records by ui.offline.lists.entries.collectAsState()
    return remember(entries, records) { OnDownloads(entries, records) }
}

/**
 * The page of the album, playlist or show [id] made from the downloads, while [load] failed for
 * want of a network. Null otherwise, and when none of it is on the phone. Never kept as the
 * page itself.
 */
@Composable
internal fun downloadedPage(load: Load<*>, online: Boolean, id: String, knownTitle: String, knownThumbs: List<Thumb>): Collection? {
    if (load !is Load.Failed || !offlinePart(load, online)) return null
    val page = rememberOnDownloads().page(id) ?: return null
    return downloadedCollection(id, page, knownTitle, knownThumbs, emptyList())
}

/** The same for an artist: the songs on the phone, and under them the downloaded albums. */
@Composable
internal fun downloadedArtist(load: Load<*>, online: Boolean, id: String, knownName: String?, knownThumbs: List<Thumb>): Collection? {
    if (load !is Load.Failed || !offlinePart(load, online)) return null
    val kept = rememberOnDownloads()
    val page = kept.artist(id) ?: return null
    val albums = kept.artistAlbums(id)
    val more = if (albums.isEmpty()) emptyList() else listOf(Shelf(stringResource(R.string.lib_albums), kind = ShelfKind.Cards(albums)))
    return downloadedCollection(id, page, knownName.orEmpty(), knownThumbs, more, artist = true)
}

@Composable
private fun downloadedCollection(id: String, page: DownloadedPage, knownTitle: String, knownThumbs: List<Thumb>, more: List<Shelf>, artist: Boolean = false): Collection {
    val title = page.title.ifBlank { knownTitle }
    val episodes = page.kind == SavedKind.Podcast
    val word = stringResource(
        when {
            artist -> R.string.kind_artist
            page.kind == SavedKind.Album -> R.string.kind_album
            episodes -> R.string.kind_podcast
            else -> R.string.kind_playlist
        },
    )
    val count = pluralString(if (episodes) R.plurals.episodes_count else R.plurals.songs_count, page.tracks.size, page.tracks.size)
    val kind = when {
        artist -> SourceKind.Artist
        page.kind == SavedKind.Album -> SourceKind.Album
        else -> SourceKind.Playlist
    }
    return Collection(
        title = title,
        thumbs = page.thumbs.ifEmpty { knownThumbs },
        by = page.by,
        meta = "$word · $count",
        description = null,
        tracks = page.tracks,
        numbered = false,
        more = more,
        source = PlaySource(kind, title, id, if (page.kind == SavedKind.Album) page.by else emptyList()),
        sortId = id,
        radio = null,
        shareUrl = null,
        // The button would say "All downloaded" of the songs that are here: only when they are all of it.
        download = if (page.whole) Downloadable(id) { page.tracks } else null,
        episodes = episodes,
        downloadsOnly = true,
    )
}

/**
 * For a page whose load [failed]: [reload] once a network is back, and once when the page is
 * opened again with one there. It goes by the failure, not by whether the downloads still show:
 * with the network back they may not, a moment before the reload.
 */
@Composable
internal fun ReloadWhenBack(failed: Boolean, reload: () -> Unit) {
    val context = LocalContext.current
    val services = remember { YtmServices.get(context) }
    val now by rememberUpdatedState(failed)
    val again by rememberUpdatedState(reload)
    LaunchedEffect(services) {
        if (now && services.online.value) again()
        onNetworkReturn(services.networkReturns) { if (now) again() }
    }
}
