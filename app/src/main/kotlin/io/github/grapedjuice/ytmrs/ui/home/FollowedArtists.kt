package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.ui.CardItem
import io.github.grapedjuice.ytmrs.ui.CardStrip
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.openCard

/** How many are in the row; the heading opens all of them. */
private const val ARTISTS_SHOWN = 12

/** The artists the account follows, from its library: on Home itself, not on a mood's feed. */
internal val artistsSection = HomeSection { feed ->
    val artists = feed.artists
    if (feed.layout == null || artists.isEmpty()) return@HomeSection
    val ui = feed.ui
    val menu = feed.cardMenu
    val m = feed.next()
    val head = feed.heading(m)
    item(key = "title/artists", contentType = "title") {
        val title = stringResource(R.string.artists_you_follow)
        HomeHeading(title, head, feed.arrange) { ui.go(Route.Cards(title, artists)) }
    }
    item(key = "artists") {
        val shown: List<Card> = remember(artists) { artists.take(ARTISTS_SHOWN) }
        val word = stringResource(R.string.kind_artist)
        Box(m) {
            CardStrip(shown) { c -> CardItem(c, onLongClick = { menu(c) }, under = word, onClick = { o -> openCard(c, ui, o) }) }
        }
    }
}
