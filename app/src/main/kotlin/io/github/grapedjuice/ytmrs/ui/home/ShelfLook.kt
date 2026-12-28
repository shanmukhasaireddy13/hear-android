package io.github.grapedjuice.ytmrs.ui.home

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target

/** How a shelf of Home is drawn. */
internal enum class ShelfLook {
    /** Covers (and artists) with their lines under them. */
    Covers,

    /** "Mixed for you": larger covers with the name on them. */
    Mixes,

    /** Music videos and live performances: wide pictures. */
    Videos,
}

/** The shelf's cards, a song shelf's songs among them. */
internal fun Shelf.cards(): List<Card> = when (val k = kind) {
    is ShelfKind.Cards -> k.cards
    is ShelfKind.Songs -> k.tracks.map { it.asCard() }
}

/** The page behind the account's own shelf. */
private const val AGAIN_PAGE = "FEmusic_listen_again"

/** The account's own shelf ("Listen again"), told by the account's picture on it or the page behind it: its title is in any language. */
internal val Shelf.isAgain: Boolean get() = own || more?.browseId == AGAIN_PAGE

/** Mixes when most of its cards are endless ones, videos when all of them are. */
internal val Shelf.look: ShelfLook
    get() = when (val k = kind) {
        is ShelfKind.Songs -> if (k.tracks.isNotEmpty() && k.tracks.all { it.video }) ShelfLook.Videos else ShelfLook.Covers
        is ShelfKind.Cards -> when {
            k.cards.count { it.isMix } * 2 > k.cards.size -> ShelfLook.Mixes
            k.cards.isNotEmpty() && k.cards.all { (it.target as? Target.Song)?.track?.video == true } -> ShelfLook.Videos
            else -> ShelfLook.Covers
        }
    }
