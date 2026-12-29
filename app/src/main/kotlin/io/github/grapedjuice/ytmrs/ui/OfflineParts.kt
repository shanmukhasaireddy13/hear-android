package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop

/**
 * The Library's parts as they are drawn: each as it loaded, or the downloads where it isn't
 * loaded and can't be with no network. [off] holds the chips that show the downloads.
 */
internal data class ShownLibrary(
    val liked: Load<List<Track>>,
    val playlists: Load<List<Card>>,
    val albums: Load<List<Card>>,
    val artists: Load<List<Card>>,
    val podcasts: Load<List<Card>>,
    val uploads: Load<List<Track>>?,
    val off: Set<LibChip>,
    /** The chips in [off] with nothing of their kind on the phone. */
    val none: Set<LibChip>,
)

/**
 * [remote] and [uploads] with the downloads ([kept], and the account's [likedIds]) in place of
 * what has no network to load from. Signed out, the likes are the phone's ([localLiked]).
 */
internal fun shownLibrary(
    remote: RemoteLibrary,
    uploads: Load<List<Track>>?,
    signedIn: Boolean,
    online: Boolean,
    localLiked: List<Track>,
    kept: OnDownloads,
    likedIds: List<String>,
    phonePlaylists: Boolean = false,
): ShownLibrary {
    val off = buildSet {
        if (if (signedIn) offlinePart(remote.playlists, online) else !online) add(LibChip.Playlists)
        if (signedIn && offlinePart(remote.liked, online)) add(LibChip.Songs)
        if (offlinePart(remote.albums, online)) add(LibChip.Albums)
        if (offlinePart(remote.artists, online)) add(LibChip.Artists)
        if (offlinePart(remote.podcasts, online)) add(LibChip.Podcasts)
        if (offlinePart(uploads, online)) add(LibChip.Uploads)
    }
    val liked = if (LibChip.Songs in off) kept.liked(likedIds) else emptyList()
    val none = off.filterTo(HashSet()) { chip ->
        when (chip) {
            LibChip.Playlists -> !playlistsKept(kept, if (signedIn) likedIds else localLiked.map { it.id }, phonePlaylists)
            LibChip.Songs -> liked.isEmpty()
            LibChip.Albums -> kept.albums.isEmpty()
            LibChip.Artists -> kept.artists.isEmpty()
            LibChip.Podcasts -> kept.podcasts.isEmpty()
            LibChip.Uploads -> kept.uploads.isEmpty()
            LibChip.Downloaded -> false
        }
    }
    return ShownLibrary(
        liked = when {
            !signedIn -> Load.Ready(localLiked)
            LibChip.Songs in off -> Load.Ready(liked)
            else -> remote.liked
        },
        playlists = if (LibChip.Playlists in off) Load.Ready(kept.playlists) else remote.playlists,
        albums = if (LibChip.Albums in off) Load.Ready(kept.albums) else remote.albums,
        artists = if (LibChip.Artists in off) Load.Ready(kept.artists) else remote.artists,
        podcasts = if (LibChip.Podcasts in off) Load.Ready(kept.podcasts) else remote.podcasts,
        uploads = if (LibChip.Uploads in off) Load.Ready(kept.uploads) else uploads,
        off = off,
        none = none,
    )
}

/**
 * Whether the Playlists tab lists something that plays with no network: a downloaded playlist,
 * one on the phone, or Liked songs ([likedIds]) with downloaded songs.
 */
private fun playlistsKept(kept: OnDownloads, likedIds: List<String>, phonePlaylists: Boolean): Boolean =
    kept.playlists.isNotEmpty() || phonePlaylists || kept.liked(likedIds).isNotEmpty()

/**
 * With no network, whether [chip] has nothing to show: not loaded, and none of its kind on
 * the phone. The Library then opens on Downloaded.
 */
internal fun nothingToShow(
    chip: LibChip,
    signedIn: Boolean,
    remote: RemoteLibrary,
    uploads: Load<List<Track>>?,
    kept: OnDownloads,
    likedIds: List<String>,
    phonePlaylists: Boolean,
    localLiked: List<String> = emptyList(),
): Boolean = when (chip) {
    LibChip.Playlists -> !(signedIn && remote.playlists is Load.Ready) && !playlistsKept(kept, if (signedIn) likedIds else localLiked, phonePlaylists)
    LibChip.Songs -> signedIn && remote.liked !is Load.Ready && kept.liked(likedIds).isEmpty()
    LibChip.Albums -> remote.albums !is Load.Ready && kept.albums.isEmpty()
    LibChip.Artists -> remote.artists !is Load.Ready && kept.artists.isEmpty()
    LibChip.Podcasts -> remote.podcasts !is Load.Ready && kept.podcasts.isEmpty()
    LibChip.Uploads -> uploads !is Load.Ready && kept.uploads.isEmpty()
    LibChip.Downloaded -> false
}

/** What of the Library is asked for again when a network is back: only what failed. */
internal data class RetryPlan(val library: Boolean, val podcasts: Boolean, val uploads: Boolean)

/** Nothing signed out, or while the library was never asked for ([loaded]). */
internal fun retryPlan(signedIn: Boolean, loaded: Boolean, remote: RemoteLibrary, uploads: Load<List<Track>>?): RetryPlan =
    if (!signedIn || !loaded) {
        RetryPlan(library = false, podcasts = false, uploads = false)
    } else {
        RetryPlan(remote.failed, remote.podcasts is Load.Failed, uploads is Load.Failed)
    }

/** Runs [reload] each time a network comes back ([returns] counts them; what it holds now doesn't count). */
internal suspend fun onNetworkReturn(returns: Flow<Int>, reload: () -> Unit) = returns.drop(1).collect {
    // A moment for the new network to be usable.
    delay(1_000)
    reload()
}

/**
 * Over the Library: that it shows the downloads, else (with no network) that songs on the phone
 * still play. With a network that has no internet nothing else asks again: [onRetry] does.
 */
@Composable
internal fun OfflineStatus(downloadsShown: Boolean, noneKept: Boolean, online: Boolean, onRetry: () -> Unit) {
    if (downloadsShown && !noneKept) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.offline_downloads), color = Ytm.dim, style = tight(13.sp, FontWeight.Medium), modifier = Modifier.weight(1f))
            if (online) {
                Box(
                    Modifier.heightIn(min = 30.dp).minTouchTarget().clip(Ytm.corners.panel(8)).clickable(role = Role.Button, onClick = onRetry).padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.retry), color = Ytm.accentText, style = tight(13.5.sp, FontWeight.Bold)) }
            }
        }
    } else if (!online && !noneKept) {
        OfflineNotice()
    }
}

/** No network and nothing of this kind on the phone; [onRetry] is null where nothing is asked for (signed out). */
@Composable
internal fun NothingKept(onRetry: (() -> Unit)?) {
    EmptyPage(
        Icons.Download, stringResource(R.string.offline_nothing_title), stringResource(R.string.offline_nothing_line),
        action = if (onRetry != null) stringResource(R.string.retry) else null,
    ) { onRetry?.invoke() }
}
