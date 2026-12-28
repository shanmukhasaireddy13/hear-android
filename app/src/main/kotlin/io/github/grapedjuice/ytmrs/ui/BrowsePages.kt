package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.glass.underGlass

/**
 * A page with a plain big title (no cover): the glass header over it, the title pill once the
 * title scrolls away. [tokens] gives it an accent of its own (a mood's color), else it keeps the app's.
 */
@Composable
internal fun TitledPage(title: String, tokens: Tokens?, content: LazyListScope.() -> Unit) {
    val ui = LocalUi.current
    YtmTheme(tokens ?: Ytm.theme.to) {
        val list = rememberLazyListState()
        val anchor = remember { Anchor() }
        val barPx = with(LocalDensity.current) { (statusTop() + 52.dp).toPx() }
        val clockPx = with(LocalDensity.current) { statusTop().toPx() }
        val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
        val collapsed by remember { derivedStateOf { list.scrolledPast(anchor.bottom(), barPx) } }
        val underClock by remember { derivedStateOf { list.underClock(anchor, clockPx) } }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = pageEndPadding()) {
                item(key = "title") {
                    // Placed before the room at its top, which is scrolled past too.
                    Column(Modifier.fillMaxWidth().onPlaced { anchor.item = it }.padding(top = statusTop() + 52.dp)) {
                        PageTitle(title, Modifier.onPlaced { anchor.target = it })
                    }
                }
                content()
            }
            GlassHeader(title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = null, float = false, underClock = underClock)
        }
    }
}

/** A mood's or genre's page, with its own color for an accent. */
@Composable
fun MoodPage(route: Route.Mood, model: AppModel) {
    val src = remember(route.params) { model.pages.mood(route.params) }
    // Its first covers go on its tile in Search.
    LaunchedEffect(src) { model.moodCovers.learn(route.params, src.state) }
    val spec = LocalSpec.current
    val app = Ytm.theme.to
    ShelvesPage(route.title, remember(route.color, spec, app) { Palette.onPage(Palette.tokensFor(Color(route.color), spec), app, spec) }, src)
}

/** Any page of shelves behind a "More". */
@Composable
fun BrowseShelvesPage(route: Route.Browse, model: AppModel) {
    val src = remember(route.ref) { model.pages.browse(route.ref) }
    ShelvesPage(route.title, null, src)
}

@Composable
private fun ShelvesPage(title: String, tokens: Tokens?, src: PagedSource<io.github.grapedjuice.ytmrs.innertube.BrowsePage, io.github.grapedjuice.ytmrs.innertube.Shelf>) {
    val ui = LocalUi.current
    val load by src.state.collectAsState()
    val state by ui.player.state.collectAsState()
    val p = (load as? Load.Ready)?.value
    val filter = LocalContentFilter.current
    val shelves = remember(p, filter) { filter.shelves(p?.items.orEmpty()) }
    val arrival = rememberArrival(p != null)
    TitledPage(p?.head?.title?.takeIf { it.isNotBlank() } ?: title, tokens) {
        when (val l = load) {
            is Load.Ready -> {
                shelves.forEachIndexed { i, s -> shelfItems(s, state.mediaId, top = if (i == 0) 8.dp else 24.dp, arrival, i) }
                if (shelves.isEmpty() && l.value.token == null) item(key = "empty") { NothingHere(Icons.ListMusic) { src.load() } }
                if (l.value.token != null) item(key = "more") {
                    // The next shelves load as this comes into view.
                    androidx.compose.runtime.LaunchedEffect(l.value.items.size) { src.more() }
                    if (l.value.busy) ShelvesSkeleton(1) else Spacer(Modifier.height(1.dp))
                }
            }
            is Load.Failed -> item { Failed(l.message, onRetry = { src.load() }) }
            Load.Loading -> skeletonItem { ShelvesSkeleton(top = 8.dp) }
        }
    }
}

/** A page that loaded and has nothing in it; [again] loads it once more. */
@Composable
private fun NothingHere(icon: ImageVector, again: () -> Unit) =
    EmptyPage(icon, stringResource(R.string.page_empty), stringResource(R.string.page_empty_line), action = stringResource(R.string.retry), onAction = again)

/** An artist's albums or singles, as a grid that loads more as it is scrolled. */
@Composable
fun ReleasesPage(route: Route.Releases, model: AppModel) {
    val src = remember(route.ref) { model.pages.releases(route.ref, route.artist) }
    val load by src.state.collectAsState()
    val filter = LocalContentFilter.current
    val items = (load as? Load.Ready)?.value?.items
    // An artist's own releases stay on their page even while the artist is hidden.
    val cards = remember(items, filter) { if (route.artist != null) filter.cards(items.orEmpty()) else items.orEmpty().filter(filter::offers) }
    val arrival = rememberArrival(items != null)
    TitledPage(route.title, null) {
        when (val l = load) {
            is Load.Ready -> {
                cardGrid(cards, "r", arrival)
                if (cards.isEmpty() && l.value.token == null) item(key = "empty") { NothingHere(Icons.Disc) { src.load() } }
                if (l.value.token != null && !l.value.failed) item(key = "more") {
                    androidx.compose.runtime.LaunchedEffect(l.value.items.size) { src.more() }
                    if (l.value.busy) GridSkeleton(rows = 1) else Spacer(Modifier.height(1.dp))
                }
            }
            is Load.Failed -> item { Failed(l.message, onRetry = { src.load() }) }
            Load.Loading -> skeletonItem { GridSkeleton() }
        }
    }
}

/** Cards already loaded, as a grid (New releases' "More"). */
@Composable
fun CardsPage(route: Route.Cards) {
    val filter = LocalContentFilter.current
    val cards = remember(route.cards, filter) { route.cards.filter(filter::offers) }
    TitledPage(route.title, null) {
        cardGrid(cards, "c")
        if (cards.isEmpty()) item(key = "empty") { EmptyPage(Icons.Disc, stringResource(R.string.page_empty), stringResource(R.string.page_empty_line)) }
    }
}

/** The charts: the top songs, then the chart playlists, artists and albums. */
@Composable
fun ChartsPage(model: AppModel) {
    val ui = LocalUi.current
    val src = remember { model.pages.charts() }
    val load by src.state.collectAsState()
    val state by ui.player.state.collectAsState()
    val title = stringResource(R.string.charts)
    val filter = LocalContentFilter.current
    val page = (load as? Load.Ready)?.value
    val top = remember(page, filter) { filter.tracks(page?.top.orEmpty()) }
    val arrival = rememberArrival(page != null)
    TitledPage(title, null) {
        when (val l = load) {
            is Load.Ready -> {
                val c = l.value
                if (c.playlists.isNotEmpty()) {
                    item(key = "pl") { Box(Modifier.arrive(arrival, 0)) { CardRow(c.playlists) { card, o -> openCard(card, ui, o) } } }
                }
                if (top.isNotEmpty()) {
                    item(key = "top-t") { SectionTitle(ui.string(R.string.top_songs), Modifier.arrive(arrival, 1).padding(top = 24.dp, bottom = 10.dp)) }
                    val source = PlaySource(SourceKind.Songs, title)
                    items(top.size, key = { "top$it" }, contentType = { "song" }) { i ->
                        val t = top[i]
                        // Its place in the chart, whatever is hidden above it.
                        Box(Modifier.arrive(arrival, i + 2)) {
                            SongRow(t, t.id == state.mediaId, onClick = { ui.player.play(top, i, source) }, lead = Lead.Number(c.top.indexOf(t) + 1))
                        }
                    }
                }
                cardShelf("artists", ui.string(R.string.top_artists), c.artists.filter(filter::offers), ui)
                cardShelf("albums", ui.string(R.string.albums), c.albums.filter(filter::offers), ui)
                if (c.playlists.isEmpty() && top.isEmpty() && c.artists.none(filter::offers) && c.albums.none(filter::offers)) item(key = "empty") { NothingHere(Icons.Stats) { src.load() } }
            }
            is Load.Failed -> item { Failed(l.message, onRetry = { src.load() }) }
            Load.Loading -> skeletonItem { ChartsSkeleton() }
        }
    }
}

private fun LazyListScope.cardShelf(key: String, title: String, cards: List<Card>, ui: Ui) {
    if (cards.isEmpty()) return
    item(key = "$key-t", contentType = "title") { SectionTitle(title, Modifier.padding(top = 24.dp, bottom = 10.dp)) }
    item(key = key, contentType = "cards") { CardRow(cards) { c, o -> openCard(c, ui, o) } }
}

/** A card filling a grid cell. */
@Composable
fun GridCard(card: Card, modifier: Modifier, onClick: (Origin?) -> Unit) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        CardItem(card, withKind = false, width = maxWidth, onClick = onClick)
    }
}
