package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.distinctKeys

/** What a part of Home is drawn as. */
internal enum class PartKind { Hero, Dial, Mixes, Followed, Forgotten, Artists, TopSongs, Shelf }

/**
 * One titled part of Home, which can be hidden and moved. It goes by [name]: a shelf of the feed
 * by the title YouTube Music gives it, the app's own by a word that stays the same.
 */
internal data class HomePart(
    val kind: PartKind,
    val name: String,
    val title: String,
    /** Its [name], numbered when two shelves have one title: what the order is kept by. The speed dial has [HomeParts.DIAL] on every feed. */
    val key: String = name,
    val shelf: Shelf? = null,
    /** What the list on Home keeps [shelf]'s place by. */
    val shelfKey: String = "",
    /** The first cover in it, which it goes by in Arrange Home. */
    val art: List<Thumb> = emptyList(),
)

/** Which parts Home has, and in which order. */
internal object HomeParts {
    const val HERO = "quick_pick"
    const val DIAL = "speed_dial"
    const val FOLLOWED = "artists_you_follow"
    const val FORGOTTEN = "forgotten_favorites"
    const val ARTISTS = "from_your_artists"
    const val TOP_SONGS = "top_songs"

    /** The fewest songs or cards a row of the app's own is shown for. */
    private const val FEWEST = 4

    /** How many of the feed's shelves come before the rows of [ARTISTS] and [TOP_SONGS], which arrive last. */
    private const val BEFORE_LATE = 2

    /** The rows of the app's own that Home itself has and a mood's feed does not, in the usual order. */
    private val OWN = linkedMapOf(FOLLOWED to PartKind.Followed, FORGOTTEN to PartKind.Forgotten, ARTISTS to PartKind.Artists, TOP_SONGS to PartKind.TopSongs)

    /** There is enough to show for the row of [kind], one of [OWN]. */
    private fun enough(kind: PartKind, own: Own, top: TopSongs, followed: List<Card>): Boolean = when (kind) {
        PartKind.Followed -> followed.isNotEmpty()
        PartKind.Forgotten -> own.forgotten.size >= FEWEST
        PartKind.Artists -> own.artists.size >= FEWEST
        PartKind.TopSongs -> top.songs.size >= TopSongs.SHOWN
        else -> false
    }

    /**
     * Everything there is to show, in the usual order. [main]: the feed is Home itself, not a
     * mood's. [loaded]: a song is, which the big cards begin with. [word] reads a string.
     */
    fun of(layout: HomeLayout?, main: Boolean, setup: HomeSetup, own: Own, top: TopSongs, followed: List<Card>, loaded: Boolean, word: (Int) -> String): List<HomePart> {
        val out = ArrayList<HomePart>()
        fun first(cards: List<Card>): List<Thumb> = cards.firstOrNull()?.thumbs.orEmpty()
        if (layout != null && (loaded || layout.hero.isNotEmpty())) out += HomePart(PartKind.Hero, HERO, word(R.string.quick_pick), art = first(layout.hero.map { it.card }))
        if (layout?.dial?.isNotEmpty() == true || setup.pins.isNotEmpty()) {
            // Hiding Home's own speed dial leaves a mood's songs where they are.
            out += HomePart(PartKind.Dial, if (main) DIAL else layout?.dialShelf?.title ?: DIAL, word(R.string.speed_dial), art = first(DialPins.tiles(setup.pins, layout?.dial.orEmpty())))
        }
        layout?.mixes?.let { out += HomePart(PartKind.Mixes, it.title, it.title, art = first(it.cards())) }
        if (layout != null && enough(PartKind.Followed, own, top, followed)) out += HomePart(PartKind.Followed, FOLLOWED, word(R.string.artists_you_follow), art = first(followed))
        if (enough(PartKind.Forgotten, own, top, followed)) out += HomePart(PartKind.Forgotten, FORGOTTEN, word(R.string.forgotten_favorites), art = own.forgotten[0].thumbs)
        val rest = layout?.rest.orEmpty().mapIndexed { i, s -> HomePart(PartKind.Shelf, s.title, s.title, shelf = s, shelfKey = layout!!.restKeys[i], art = first(s.cards())) }
        out += rest.take(BEFORE_LATE)
        if (enough(PartKind.Artists, own, top, followed)) out += HomePart(PartKind.Artists, ARTISTS, word(R.string.from_your_artists), art = first(own.artists))
        // A chart goes by its own name: only the charts page's songs are the week's.
        if (layout != null && enough(PartKind.TopSongs, own, top, followed)) out += HomePart(PartKind.TopSongs, TOP_SONGS, top.list?.title ?: word(R.string.top_songs_week), art = top.songs[0].value.thumbs)
        out += rest.drop(BEFORE_LATE)
        // The dial's key is taken first, so that no title can have it too.
        val keys = distinctKeys(listOf(DIAL) + out.map { it.name }) { it }.drop(1)
        return out.mapIndexed { i, p -> p.copy(key = if (p.kind == PartKind.Dial) DIAL else keys[i]) }
    }

    /**
     * What a feed that is still loading will begin with, as far as can be told without it: down to
     * the big cards and the speed dial, in the listener's order, and never fewer than two. Of what
     * else was moved before them, only Home itself ([main]) has the rows of the app's own, those
     * there is something for, and the shelves that go by their title; which of those a mood has
     * isn't known. [dialTitle]: what the last feed called the songs of its speed dial.
     */
    fun expected(setup: HomeSetup, main: Boolean, dialTitle: String?, own: Own, top: TopSongs, followed: List<Card>): List<PartKind> {
        val order = if (main) setup.order else dialPlaced(setup.order, dialTitle)
        val kinds = linkedMapOf(HERO to PartKind.Hero, DIAL to PartKind.Dial)
        // Without the dial's key the order was made on a mood's feed, and one of its titles may be the dial.
        if (!main || DIAL in order || dialTitle != null) {
            for (key in order) if (key !in OWN && key != dialTitle && key !in kinds) kinds[key] = PartKind.Shelf
        }
        if (main) kinds += OWN.filterValues { enough(it, own, top, followed) }
        return arrange(kinds.keys.toList(), order)
            .filterNot { key -> (if (key == DIAL && !main) dialTitle else key.substringBefore('\n'))?.let(setup::hides) == true }
            .map(kinds::getValue)
            .filter { main || it != PartKind.Shelf }
            .dropLastWhile { it != PartKind.Hero && it != PartKind.Dial }
            .take(MOST_EXPECTED)
            .let { it + List((LEAST_EXPECTED - it.size).coerceAtLeast(0)) { PartKind.Shelf } }
    }

    private const val LEAST_EXPECTED = 2

    /** More than a screen has room for. */
    private const val MOST_EXPECTED = 4

    /** [order] with [DIAL] in it: one made on a mood's feed had the speed dial by its shelf's title there ([name]). */
    private fun dialPlaced(order: List<String>, name: String?): List<String> = if (DIAL in order) order else order.map { if (it == name) DIAL else it }

    /** [order], as it goes for [parts]. */
    fun orderOf(parts: List<HomePart>, order: List<String>): List<String> = dialPlaced(order, parts.firstOrNull { it.kind == PartKind.Dial }?.name)

    /** [parts] in the listener's order, hidden ones too. */
    fun arranged(parts: List<HomePart>, order: List<String>): List<HomePart> {
        val byKey = parts.associateBy { it.key }
        return arrange(parts.map { it.key }, orderOf(parts, order)).map(byKey::getValue)
    }

    fun shown(parts: List<HomePart>, setup: HomeSetup): List<HomePart> = arranged(parts, setup.order).filterNot { setup.hides(it.name) }

    /** [keys] with those that were ever put in an [order] standing in it. A key that never was stays where it is. */
    fun arrange(keys: List<String>, order: List<String>): List<String> {
        val here = keys.toHashSet()
        val placed = order.filter { it in here }.distinct()
        val slots = placed.toHashSet()
        val next = placed.iterator()
        return keys.map { if (it in slots) next.next() else it }
    }

    /**
     * The order to keep once [key] is moved to be number [to] among [shown], all of them being in
     * [keys] (which has the hidden ones too, in their order). What [order] had that is not here
     * today keeps its place behind the one before it.
     */
    fun move(keys: List<String>, shown: List<String>, order: List<String>, key: String, to: Int): List<String> {
        val at = shown.indexOf(key)
        val other = shown.getOrNull(to)
        if (at < 0 || other == null || to == at) return order
        val now = keys.toMutableList()
        now.remove(key)
        val beside = now.indexOf(other)
        now.add(if (to < at) beside else beside + 1, key)
        order.forEachIndexed { i, k ->
            if (k !in now) {
                val before = order.subList(0, i).lastOrNull { it in now }
                now.add(if (before == null) 0 else now.indexOf(before) + 1, k)
            }
        }
        return now.take(KEPT)
    }

    /** How many sections' places are remembered. */
    private const val KEPT = 150
}

/** Home's parts, one after another. */
internal val partsSection = HomeSection { feed ->
    for (p in feed.parts) {
        feed.part = p
        when (p.kind) {
            PartKind.Hero -> heroSection.items(this, feed)
            PartKind.Dial -> speedDialSection.items(this, feed)
            PartKind.Mixes -> mixesSection.items(this, feed)
            PartKind.Followed -> artistsSection.items(this, feed)
            PartKind.Forgotten -> forgottenSection.items(this, feed)
            PartKind.Artists -> fromArtistsSection.items(this, feed)
            PartKind.TopSongs -> topSongsSection.items(this, feed)
            PartKind.Shelf -> p.shelf?.let { shelf(feed, it, p.shelfKey) }
        }
    }
    feed.part = null
}

/** At the end of the feed, the way to hide and move its parts. A long press on any heading is another. */
internal val editSection = HomeSection { feed ->
    val page = (feed.home as? Load.Ready)?.value ?: return@HomeSection
    if (page.continuation != null || feed.layout?.empty != false) return@HomeSection
    item(key = "edit") {
        Box(Modifier.fillMaxWidth().padding(top = 28.dp), contentAlignment = Alignment.Center) {
            PillButton(stringResource(R.string.arrange_home), onClick = feed.arrange)
        }
    }
}

/** Moves the part called [key] to be number [to] of what Home shows of [all]. */
internal fun HomePrefs.move(all: List<HomePart>, key: String, to: Int) {
    val now = setup.value
    val keys = HomeParts.arranged(all, now.order)
    setOrder(HomeParts.move(keys.map { it.key }, keys.filterNot { now.hides(it.name) }.map { it.key }, HomeParts.orderOf(all, now.order), key, to))
}
