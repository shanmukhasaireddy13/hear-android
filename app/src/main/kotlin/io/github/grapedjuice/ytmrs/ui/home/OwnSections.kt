package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.CardRow
import io.github.grapedjuice.ytmrs.ui.CollageArt
import io.github.grapedjuice.ytmrs.ui.collageTop
import io.github.grapedjuice.ytmrs.ui.Collection
import io.github.grapedjuice.ytmrs.ui.CollectionScreen
import io.github.grapedjuice.ytmrs.ui.Downloadable
import io.github.grapedjuice.ytmrs.ui.Entry
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalContentFilter
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.openCard

/** How many forgotten favorites Home shows; the page behind the heading has them all. */
private const val FORGOTTEN_SHOWN = 20

/** Songs heard a lot some time ago and hardly since. */
internal val forgottenSection = HomeSection { feed ->
    row(feed, "forgotten", R.string.forgotten_favorites, feed.own.forgotten.take(FORGOTTEN_SHOWN).map { it.asCard() }) { Route.Forgotten }
}

/** Songs and releases not played yet, by the artists heard lately. */
internal val fromArtistsSection = HomeSection { feed -> row(feed, "from artists", R.string.from_your_artists, feed.own.artists) { title -> Route.Cards(title, feed.own.artists) } }

/** [all] is the page with everything in the row, from its title. */
private fun LazyListScope.row(feed: HomeFeed, key: String, title: Int, cards: List<Card>, all: (String) -> Route) {
    val ui = feed.ui
    val menu = feed.cardMenu
    val m = feed.next()
    val head = feed.heading(m)
    item(key = "title/$key", contentType = "title") {
        val words = stringResource(title)
        HomeHeading(words, head, feed.arrange) { ui.go(all(words)) }
    }
    item(key = key, contentType = ShelfLook.Covers) { Box(m) { CardRow(cards, onLongPress = menu) { c, o -> openCard(c, ui, o) } } }
}

/** The page of forgotten favorites, played and downloaded like a playlist. */
@Composable
internal fun ForgottenPage(entry: Entry, model: AppModel) {
    val own by model.ownRows.own.collectAsState()
    // Opened by itself, after the app was ended in the background.
    LaunchedEffect(Unit) { if (!own.ready) model.ownRows.refresh() }
    val filter = LocalContentFilter.current
    val tracks: List<Track> = remember(own, filter) { own.by(filter).forgotten }
    val title = stringResource(R.string.forgotten_favorites)
    val c = if (!own.ready) null else Collection(
        title = title, thumbs = emptyList(), by = emptyList(),
        meta = pluralStringResource(R.plurals.songs_count, tracks.size, tracks.size),
        description = stringResource(R.string.forgotten_favorites_detail),
        tracks = tracks, numbered = false, more = emptyList(),
        source = PlaySource(SourceKind.Songs, title),
        sortId = HomeParts.FORGOTTEN,
        radio = null, shareUrl = null,
        art = { m -> CollageArt(tracks, m) },
        artTop = remember(tracks) { collageTop(tracks) },
        empty = stringResource(R.string.forgotten_favorites_none),
        emptyIcon = Icons.History,
        download = Downloadable(null) { tracks },
        tintFromSongs = true,
    )
    val load: Load<Unit> = if (own.ready) Load.Ready(Unit) else Load.Loading
    CollectionScreen(entry, title, emptyList(), c, load, hasMore = false, failedMore = false, busy = false, onMore = {}, onRetry = {})
}
