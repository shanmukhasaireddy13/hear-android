package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Chip
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.State
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Cascade
import io.github.grapedjuice.ytmrs.ui.Entrance
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LoadMoreAtEnd
import io.github.grapedjuice.ytmrs.ui.LocalContentFilter
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.cascade
import io.github.grapedjuice.ytmrs.ui.distinctKeys
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.listKey
import io.github.grapedjuice.ytmrs.ui.dockPadding
import io.github.grapedjuice.ytmrs.ui.openCardMenu
import io.github.grapedjuice.ytmrs.ui.rememberCascade
import kotlinx.coroutines.delay

/** Home's parts, picked from the feed: the big cards, the speed dial, the mixes and the other shelves. */
internal class HomeLayout(page: HomePage) {
    /** The first song shelf (Quick picks): the speed dial. */
    val dialShelf: Shelf? = page.shelves.firstOrNull { it.kind is ShelfKind.Songs && it.look != ShelfLook.Videos }
    val dial: List<Track> = (dialShelf?.kind as? ShelfKind.Songs)?.tracks?.take(HeroPicks.DIALED).orEmpty()

    /** What the account played last ("Listen again"). It is no row of its own: the big cards begin with it. */
    val again: Shelf? = page.shelves.firstOrNull { it.kind is ShelfKind.Cards && it.isAgain }

    /** The first shelf of mixes ("Mixed for you"): large, up by the speed dial. */
    val mixes: Shelf? = page.shelves.firstOrNull { it.look == ShelfLook.Mixes && it !== again }

    val rest: List<Shelf> = page.shelves.filter { it !== dialShelf && it !== again && it !== mixes }

    /** A key for each of [rest], so that a shelf keeps its place in the list as others come in. */
    val restKeys: List<String> = distinctKeys(rest) { "shelf/${it.title}" }

    /** The big cards at the top, beside the loaded song's. */
    val hero: List<HeroPick> = HeroPicks.of(page.shelves, quick = dialShelf, again = again)

    /** Behind their heading: the big cards, all of what was played last, and all of the quick picks. */
    val picked: List<Card> get() = (hero.map { it.card } + again?.cards().orEmpty() + dialShelf?.cards().orEmpty()).distinctBy { it.target.listKey }

    /** The feed has nothing to show, and no more is on its way. */
    val empty: Boolean = page.shelves.isEmpty() && page.continuation == null
}

/**
 * What Home's sections are made from: the feed as it stands, what plays, and what touches do.
 * Made afresh each time the list is built.
 */
internal class HomeFeed(
    val model: AppModel,
    val player: PlayerController,
    val state: PlayerState,
    val ui: Ui,
    val home: Load<HomePage>,
    /** The feed's parts, once it is there. */
    val layout: HomeLayout?,
    /** Which feed it is: Home, or a mood's. */
    val which: Any?,
    /** Home's own list, for what stops while it scrolls. */
    val list: LazyListState,
    /** The artists the account follows. */
    val artists: List<Card>,
    /** What the listener changed about Home, as far as it goes for this feed. */
    val setup: HomeSetup,
    /** What the app made of the listening history. */
    val own: Own,
    /** The charts' songs, once they are there. */
    val top: TopSongs,
    /** The titled parts to show, in the listener's order. */
    val parts: List<HomePart>,
    /** While the feed loads: what it will likely begin with. Empty until the listener's order is read. */
    val coming: List<PartKind>,
    /** Opens Arrange Home. */
    val arrange: () -> Unit,
    /** What the end of the feed is doing. */
    val more: HomeMore,
    /** Read inside an item, so that only the item follows it. */
    val online: State<Boolean>,
    /** The mood chips, and whether they have cascaded in already. */
    val chips: List<Chip>,
    val chipsSettled: Boolean,
    val pick: (String?) -> Unit,
    /** Opens a song's menu, or an album's, playlist's or artist's. */
    val menu: (Track) -> Unit,
    val cardMenu: (Card) -> Unit,
    private val cascade: Cascade,
    /** What brings in a refresh's rows, over all of them. */
    private val fade: Modifier,
) {
    private var block = 0

    /** For a section's next block, heading and content alike: it comes in one step after the one before it. */
    fun next(): Modifier = Modifier.cascade(cascade, block++).then(fade)

    /** The room over the next section's heading: less over the first one, which is right under the chips. */
    var gap: Dp = 12.dp

    /** The part being added. */
    var part: HomePart? = null

    /** For the heading of the part being added, [m] being its block's: [gap] over its words, once, and 10 under them. */
    fun heading(m: Modifier): Modifier {
        val top = (gap - HEADING_ROOM).coerceAtLeast(0.dp)
        gap = 24.dp
        return m.padding(top = top, bottom = 10.dp - HEADING_ROOM)
    }
}

/**
 * One section of Home. [items] adds it to the list, or adds nothing when there is nothing to
 * show. It runs as the list is built, so it only picks; state is collected inside an `item`.
 */
internal class HomeSection(val items: LazyListScope.(HomeFeed) -> Unit)

/** Home, from the top. A new section goes in its place here, one line. */
private val homeSections: List<HomeSection> = listOf(
    headerSection,
    offlineSection,
    chipsSection,
    statusSection,
    // Everything with a title, in the listener's order ([HomeParts]).
    partsSection,
    endSection,
    editSection,
)

private const val OWN_ROWS_DELAY_MS = 1500L

@Composable
fun HomeScreen(model: AppModel, player: PlayerController, state: PlayerState, list: LazyListState) {
    val home by model.home.collectAsState()
    val page = (home as? Load.Ready)?.value
    // Worked out once per page, not on every recomposition.
    val filter = LocalContentFilter.current
    val layout = remember(page, filter) { page?.let { HomeLayout(filter.home(it)) } }
    val ui = LocalUi.current
    val menu: (Track) -> Unit = { ui.openMenu(it) }
    // A song's menu, or an album's, playlist's or artist's.
    val cardMenu: (Card) -> Unit = { c -> ui.openCardMenu(c) }
    val library by model.library.remote.collectAsState()
    val mood = page?.chips?.any { it.selected } == true
    val artists = remember(library.artists, filter, mood) {
        if (mood) emptyList() else filter.cards((library.artists as? Load.Ready)?.value.orEmpty())
    }
    // Before the setup, which is there once this is true.
    val read by model.library.home.read.collectAsState()
    val saved by model.library.home.setup.collectAsState()
    // The pins belong to Home itself, not to a mood's feed.
    val setup = remember(saved, mood) { if (mood) saved.copy(pins = emptyList()) else saved }
    val made by model.ownRows.own.collectAsState()
    val own = remember(made, filter, mood) { if (mood) Own() else made.by(filter) }
    // Looked at a moment after the feed came or could not, and again after a song was heard.
    val plays by model.services.listening.changes.collectAsState()
    val here = home !is Load.Loading
    LaunchedEffect(plays, here) {
        if (!here) return@LaunchedEffect
        delay(OWN_ROWS_DELAY_MS)
        model.ownRows.refresh()
    }
    val chart by model.topSongs.top.collectAsState()
    val top = remember(chart, filter, mood) { if (mood) TopSongs() else chart.by(filter) }
    // After what is on screen first, and not for a row that is hidden.
    val charts = home is Load.Ready && !mood && !saved.hides(HomeParts.TOP_SONGS)
    LaunchedEffect(charts) {
        if (!charts) return@LaunchedEffect
        delay(OWN_ROWS_DELAY_MS)
        model.topSongs.load()
    }
    val loaded = state.mediaId != null
    // While the feed loads its shape stands for everything; when it can't, what the phone has shows.
    val parts = remember(home is Load.Loading, layout, setup, own, top, artists, loaded, mood) {
        if (home is Load.Loading) emptyList() else HomeParts.of(layout, !mood, setup, own, top, artists, loaded) { ui.string(it) }
    }
    val shown = remember(parts, setup) { HomeParts.shown(parts, setup) }
    val arrange: () -> Unit = remember(ui, model) { { ui.openArrange(model) } }
    // Which feed shows (Home or a mood chip's) and how it starts: with another one the big cards
    // begin again and the chips have come in already.
    val feedKey = remember(page) { page?.let { p -> listOf(p.chips.firstOrNull { it.selected }?.params, p.shelves.firstOrNull()?.title) } }
    val arrival by model.homeArrival.collectAsState()
    // The blocks (chips, big cards, speed dial, shelves) cascade in when a feed arrives, once; more
    // shelves of it appear in place.
    val cascade = rememberCascade(page?.let { arrival.feed }, Entrance.Page)
    // What a refresh brings fades in where the old rows were.
    val before = remember { arrival.refreshes }
    val fresh = remember(arrival.refreshes) { Animatable(if (arrival.refreshes == before) 1f else 0f) }
    val motion = LocalMotion.current
    LaunchedEffect(fresh) { if (fresh.value < 1f) fresh.animateTo(1f, motion.fadeTween(250, EaseOut)) }
    val fade = remember(fresh) { if (arrival.refreshes == before) Modifier else Modifier.graphicsLayer { alpha = fresh.value } }
    // The chips stay put while a mood loads, the tapped one lit; only the feed under them swaps.
    var chips by remember { mutableStateOf(page?.chips.orEmpty()) }
    if (page != null && page.chips.isNotEmpty() && page.chips != chips) chips = page.chips
    // They cascade in with the first feed only.
    var firstFeed by remember { mutableStateOf<Any?>(null) }
    var chipsSettled by remember { mutableStateOf(false) }
    if (feedKey != null) {
        if (firstFeed == null) firstFeed = feedKey else if (feedKey != firstFeed) chipsSettled = true
    }
    val pick: (String?) -> Unit = { params ->
        chips = chips.map { it.copy(selected = it.params == params && !it.selected) }
        model.loadHome(params)
    }
    // While the feed loads, its shape is in the listener's order too.
    var dialTitle by remember { mutableStateOf<String?>(null) }
    layout?.dialShelf?.let { dialTitle = it.title }
    // Not by the chips alone: after a failure the lit one may be of the feed before. And the lit one has params too when it is put out.
    val params by model.homeParams.collectAsState()
    val forMood = params != null && (chips.isEmpty() || chips.any { it.selected })
    val coming = remember(home is Load.Loading, read, saved, forMood, dialTitle, own, top, artists) {
        if (home is Load.Loading && read) HomeParts.expected(saved, !forMood, dialTitle, own, top, artists) else emptyList()
    }
    val online = model.services.online.collectAsState()
    val more by model.homeMore.collectAsState()
    LoadMoreAtEnd(list, page?.continuation != null && more == HomeMore.Idle, model::moreHome)
    PullToRefresh(enabled = home !is Load.Loading, model.homeRefreshing, model::refreshHome) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().underGlass(), contentPadding = dockPadding()) {
            val feed = HomeFeed(
                model, player, state, ui, home, layout, feedKey, list, artists, setup, own, top, shown, coming, arrange, more, online,
                chips, chipsSettled || arrival.refreshes != before, pick, menu, cardMenu, cascade, fade,
            )
            for (section in homeSections) section.items(this, feed)
        }
    }
}
