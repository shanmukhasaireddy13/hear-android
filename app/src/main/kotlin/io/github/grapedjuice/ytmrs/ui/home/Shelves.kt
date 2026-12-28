package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.ui.CardRow
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Origin
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.openCard
import io.github.grapedjuice.ytmrs.ui.routeForMore

/** The mixes made for the listener. */
internal val mixesSection = HomeSection { feed -> feed.layout?.mixes?.let { shelf(feed, it, "mixes") } }

/** One shelf: its heading, which opens all of it, and its cards. */
internal fun LazyListScope.shelf(feed: HomeFeed, shelf: Shelf, key: String) {
    val ui = feed.ui
    val menu = feed.cardMenu
    val m = feed.next()
    val head = feed.heading(m)
    val look = shelf.look
    item(key = "title/$key", contentType = "title") { HomeHeading(shelf.title, head, feed.arrange) { ui.go(routeForAll(shelf)) } }
    item(key = key, contentType = look) { Box(m) { ShelfRow(shelf, look, feed.model.videoLengths, menu) } }
}

/** The page with everything in [shelf]: YouTube Music's own when it has one, or the shelf's cards as a grid. */
internal fun routeForAll(shelf: Shelf): Route = shelf.more?.let { routeForMore(it, shelf.title, null) } ?: Route.Cards(shelf.title, shelf.cards())

@Composable
private fun ShelfRow(shelf: Shelf, look: ShelfLook, lengths: VideoLengths, onLongPress: (Card) -> Unit) {
    val ui = LocalUi.current
    val cards = remember(shelf) { shelf.cards() }
    val open: (Card, Origin?) -> Unit = { c, o -> openCard(c, ui, o) }
    when (look) {
        ShelfLook.Mixes -> MixRow(cards, onLongPress, open)
        ShelfLook.Videos -> VideoRow(cards, lengths, onLongPress, open)
        ShelfLook.Covers -> CardRow(cards, onLongPress = onLongPress, onOpen = open)
    }
}
