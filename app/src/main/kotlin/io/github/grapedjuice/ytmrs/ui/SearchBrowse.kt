package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onPlaced
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Charts
import io.github.grapedjuice.ytmrs.innertube.MoodGroup
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track

/** What Search shows before anything is typed: Moods & genres, Charts and New releases. */
class Browse(
    val moods: State<Load<List<MoodGroup>>>,
    val charts: State<Load<Charts>>,
    val releases: State<Load<List<Card>>>,
    /** The covers on the mood tiles, by the mood's params. */
    val moodCovers: State<Map<String, List<Thumb>>>,
    /** How the three parts come in, each once its own has loaded. */
    val moodsIn: Cascade,
    val chartsIn: Cascade,
    val releasesIn: Cascade,
    val retryMoods: () -> Unit,
)

@Composable
fun rememberBrowse(model: AppModel): Browse {
    val moods = remember { model.pages.moods() }
    val charts = remember { model.pages.charts() }
    val releases = remember { model.pages.newReleases() }
    val moodsNow = moods.state.collectAsState()
    val chartsNow = charts.state.collectAsState()
    val releasesNow = releases.state.collectAsState()
    val browse = Browse(
        moodsNow, chartsNow, releasesNow, model.moodCovers.tiles.collectAsState(),
        rememberArrival(moodsNow.value is Load.Ready), rememberArrival(chartsNow.value is Load.Ready), rememberArrival(releasesNow.value is Load.Ready),
    ) { moods.load() }
    val home by model.home.collectAsState()
    val filter = LocalContentFilter.current
    // The tiles take their covers from what Home and this page load, once all of it is there: from the
    // first part alone, a few covers would have to do for every tile.
    LaunchedEffect(browse.moods.value, home, browse.charts.value, browse.releases.value) {
        val groups = (browse.moods.value as? Load.Ready)?.value ?: return@LaunchedEffect
        if (home is Load.Loading || browse.charts.value is Load.Loading || browse.releases.value is Load.Loading) return@LaunchedEffect
        val shelves = filter.shelves((home as? Load.Ready)?.value?.shelves.orEmpty())
        val cards = (browse.releases.value as? Load.Ready)?.value.orEmpty() + (browse.charts.value as? Load.Ready)?.value?.playlists.orEmpty()
        model.moodCovers.fill(groups.flatMap { it.moods }, shelves, cards.filter(filter::offers))
    }
    return browse
}

/** Where the search looks, over the chips: all of YouTube Music, or the account's library or uploads. */
@Composable
internal fun SearchTabsRow(selected: SearchScope, onPick: (SearchScope) -> Unit) {
    LazyRow(
        // The chips under them are tapped a little above where they are drawn, as these are below: room for both.
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(SearchScope.entries) { s -> FilterChip(stringResource(s.label()), s == selected) { onPick(s) } }
    }
}

internal fun SearchScope.label(): Int = when (this) {
    SearchScope.Everywhere -> R.string.search_tab_music
    SearchScope.Library -> R.string.nav_library
    SearchScope.Uploads -> R.string.lib_uploads
}

/** The chips over the results: All, then one kind each. */
@Composable
fun FilterChips(selected: SearchFilter, podcasts: Boolean, onPick: (SearchFilter) -> Unit) {
    val theme = Ytm.theme
    LazyRow(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(if (podcasts) CHIPS + PODCAST_CHIPS else CHIPS) { f ->
            val on = f == selected
            if (LocalSpec.current.style != LookStyle.Aeri) {
                FilterChip(stringResource(f.label()), on) { onPick(f) }
                return@items
            }
            // Drawn 36 tall, tapped in 48 ([minTouchTarget]); the press shows on the drawn chip only.
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier.minTouchTarget().clickable(interactionSource = press, indication = null) { onPick(f) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.heightIn(min = 36.dp).clip(CircleShape)
                        .tokenBackground(theme) { if (on) it.chipSelBg else it.chipBg }
                        .indication(press, LocalIndication.current)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(f.label()), color = if (on) Ytm.chipSelFg else Ytm.text, style = tight(13.5.sp, FontWeight.Bold))
                }
            }
        }
        // Videos on its own, after a rule: a toggle with a check, off back to everything.
        item {
            Box(Modifier.width(1.dp).height(20.dp).background(Ytm.line2))
        }
        item {
            val on = selected == SearchFilter.Videos
            // Drawn 36 tall, tapped in 48 ([minTouchTarget]); the press shows on the drawn chip only.
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier.minTouchTarget()
                    .toggleable(on, interactionSource = press, indication = null, role = Role.Switch) { onPick(if (it) SearchFilter.Videos else SearchFilter.All) },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.heightIn(min = 36.dp)
                        .chipBox(on, press, Modifier.clip(CircleShape).tokenBackground(theme) { if (on) it.chipSelBg else it.chipBg }.indication(press, LocalIndication.current))
                        .padding(start = if (on) 12.dp else 16.dp, top = 4.dp, end = 16.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (on) {
                        Icon(Icons.Check, contentDescription = null, tint = Ytm.chipSelFg, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.videos), color = if (on) Ytm.chipSelFg else Ytm.text, style = tight(13.5.sp, lookWeight(FontWeight.Bold)))
                }
            }
        }
    }
}

/** The kinds as chips, in the design's order; Videos is a separate toggle after them. */
private val CHIPS = listOf(SearchFilter.All, SearchFilter.Songs, SearchFilter.Albums, SearchFilter.Artists, SearchFilter.Playlists)
private val PODCAST_CHIPS = SearchFilter.entries.filter { it.podcasts }

private fun SearchFilter.label(): Int = when (this) {
    SearchFilter.All -> R.string.filter_all
    SearchFilter.Songs -> R.string.songs
    SearchFilter.Videos -> R.string.videos
    SearchFilter.Albums -> R.string.albums
    SearchFilter.Artists -> R.string.artists
    SearchFilter.Playlists -> R.string.playlists
    SearchFilter.Podcasts -> R.string.podcasts
    SearchFilter.Episodes -> R.string.episodes
}

/** One kind of result, as a list that loads more as it is scrolled; [none] when there is nothing in it. Its first rows come in with [arrival]. */
internal fun LazyListScope.filteredItems(load: Load<Paged<Unit, *>>?, playing: String?, ui: Ui, arrival: Cascade, onRetry: () -> Unit, none: @Composable () -> Unit) {
    when (load) {
        null, is Load.Loading -> item(key = "f-loading") { Loading() }
        is Load.Failed -> item(key = "f-failed") { Failed(load.message, onRetry = onRetry) }
        is Load.Ready -> {
            val p = load.value
            if (p.items.isEmpty()) {
                item(key = "f-none") { Box(Modifier.arrive(arrival, 0)) { none() } }
                return
            }
            items(p.items.size, key = { "f$it" }, contentType = { if (p.items[it] is Track) "song" else "card" }) { i ->
                Box(Modifier.arrive(arrival, i)) {
                    when (val x = p.items[i]) {
                        is Track -> SongRow(x, x.id == playing, onClick = { ui.player.play(x) })
                        is Card -> CardListRow(x) { o -> openCard(x, ui, o) }
                    }
                }
            }
            if (p.busy) item(key = "f-busy") { Loading(rows = 2) }
        }
    }
}

/** A card as a 64 row: its cover (round for an artist), its title and its line. A long press opens its menu. */
@Composable
fun CardListRow(c: Card, onClick: (Origin?) -> Unit) {
    val ui = LocalUi.current
    // Where the cover is, so an album or playlist can fly from it into its page.
    val spot = remember { CoverSpot() }
    val rowPx = coverPx(48.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).combinedClickable(onLongClick = { ui.openCardMenu(c) }) {
            val at = spot.box()
            onClick(if (c.round || at.width <= 0f) null else Origin(at, coverUrl(c.thumbs, rowPx), 12f))
        }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(c.thumbs, 48.dp, Modifier.size(48.dp).onPlaced { spot.at = it }, if (c.round) CircleShape else Ytm.corners.thumb(12))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.SemiBold)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = cardLine(c, withKind = true)
            if (line.isNotEmpty()) LinkLine(linkedText(line, c.links), Ytm.dim, tight(13.sp, FontWeight.Normal), onHold = { ui.openCardMenu(c) })
        }
        if (c.target is io.github.grapedjuice.ytmrs.innertube.Target.Song) {
            RowMore { (c.target as io.github.grapedjuice.ytmrs.innertube.Target.Song).let { ui.openMenu(it.track) } }
        }
    }
}

private const val MOODS_SHOWN = 8

/** Moods & genres as color tiles, two by two; the charts; new releases. */
fun LazyListScope.browseItems(b: Browse, ui: Ui) {
    when (val m = b.moods.value) {
        is Load.Ready -> if (m.value.isNotEmpty()) {
            item(key = "moods-title") { SectionTitle(stringResource(R.string.moods_genres), Modifier.cascade(b.moodsIn, 0).padding(top = 16.dp, bottom = 10.dp)) }
            m.value.forEachIndexed { i, g -> moodGroup(g, b.moodCovers, ui, Modifier.arrive(b.moodsIn, i + 1)) }
        }
        is Load.Failed -> item(key = "moods-failed") { Failed(m.message, onRetry = b.retryMoods) }
        Load.Loading -> skeletonItem("moods-loading") { MoodsSkeleton() }
    }
    if (b.charts.value is Load.Loading) skeletonItem("charts-loading") { ChartRowSkeleton() }
    (b.charts.value as? Load.Ready)?.value?.let { c ->
        if (c.playlists.isNotEmpty()) {
            item(key = "charts-title") {
                SectionTitle(stringResource(R.string.charts), Modifier.cascade(b.chartsIn, 0).padding(top = 10.dp, bottom = 10.dp)) { MorePill { ui.go(Route.Charts) } }
            }
            item(key = "charts") { Box(Modifier.cascade(b.chartsIn, 1)) { ChartRow(c.playlists, ui) } }
        }
    }
    if (b.releases.value is Load.Loading) skeletonItem("new-loading") { ShelvesSkeleton(1) }
    (b.releases.value as? Load.Ready)?.value?.let { cards ->
        if (cards.isNotEmpty()) {
            item(key = "new-title") {
                val title = stringResource(R.string.new_releases)
                SectionTitle(title, Modifier.cascade(b.releasesIn, 0).padding(top = 24.dp, bottom = 10.dp)) { MorePill { ui.go(Route.Cards(title, cards)) } }
            }
            item(key = "new") { Box(Modifier.cascade(b.releasesIn, 1)) { CardRow(cards) { c, o -> openCard(c, ui, o) } } }
        }
    }
}

/** A group of moods: its name, then its tiles. [entrance] moves both in as one. */
private fun LazyListScope.moodGroup(g: MoodGroup, covers: State<Map<String, List<Thumb>>>, ui: Ui, entrance: Modifier) {
    item(key = "mg-${g.title}") {
        Text(
            g.title, color = Ytm.dim, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.02.em,
            modifier = entrance.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        )
    }
    item(key = "mgt-${g.title}") {
        val open = remember { mutableStateMapOf<String, Boolean>() }
        val all = open[g.title] == true
        val shown = if (all) g.moods else g.moods.take(MOODS_SHOWN)
        Column(entrance.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in shown.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (mood in row) {
                        MoodTile(mood.title, Color(mood.color), covers.value[mood.params].orEmpty(), Modifier.weight(1f)) { ui.go(Route.Mood(mood.params, mood.title, mood.color)) }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (g.moods.size > MOODS_SHOWN) {
                Row(
                    Modifier.minTouchTarget().clip(Ytm.corners.thumb(12)).clickable { open[g.title] = !all }.padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(if (all) R.string.show_less else R.string.see_all), color = Ytm.dim, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(2.dp))
                    Icon(if (all) Icons.ChevronDown else Icons.ChevronRight, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** A mood: a 76 tile in the mood's color, stronger at the left, its name at the top and two tilted [covers] in the corner. */
@Composable
fun MoodTile(title: String, color: Color, covers: List<Thumb>, modifier: Modifier, onClick: () -> Unit) {
    val theme = Ytm.theme
    val text = Ytm.text
    val page = Ytm.bg
    // Less of the color where the name would not read on it.
    val strong = remember(color, text, page) {
        var share = 0.55f
        while (share > 0.16f && Palette.contrast(text, Palette.mix(page, color, share)) < 4.5) share -= 0.05f
        share
    }
    Box(
        modifier.heightIn(min = 76.dp).clip(Ytm.corners.thumb(14))
            .drawBehind {
                val bg = theme.color { it.bg }
                drawRect(Brush.horizontalGradient(listOf(Palette.mix(bg, color, strong), Palette.mix(bg, color, 0.16f))))
            }
            .clickable(onClick = onClick),
    ) {
        TiltedCovers(covers)
        Text(
            title, color = text, style = tight(15.sp, FontWeight.Bold, (-0.01).em), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 10.dp),
        )
    }
}

private val chartColors = listOf(Color(0xFFFF2E78), Color(0xFF3B5BDB), Color(0xFFD9573A))

@Composable
private fun ChartRow(cards: List<Card>, ui: Ui) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(cards.size) { i -> ChartCard(cards[i], chartColors[i % chartColors.size], onLongClick = { ui.openCardMenu(cards[i]) }) { openCard(cards[i], ui, null) } }
    }
}

/** A chart: a 150 square in its color, the playlist's art faint under it, its name at the bottom. */
@Composable
fun ChartCard(c: Card, color: Color, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = Ytm.corners.card(20)
    Box(modifier.size(150.dp).clip(shape).background(color).combinedClickable(onLongClick = onLongClick, onClick = onClick)) {
        Cover(c.thumbs, 150.dp, Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f }, shape)
        Box(
            Modifier.fillMaxSize().drawBehind {
                // 160deg: from the top, leaning right.
                drawRect(Brush.linearGradient(0.1f to color, 0.9f to color.copy(alpha = 0f), start = Offset(size.width * 0.33f, 0f), end = Offset(size.width * 0.67f, size.height)))
            },
        )
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 12.dp, bottom = 12.dp)) {
            Text(c.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em, lineHeight = 1.05.em, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (c.detail.isNotEmpty()) {
                Text(c.detail, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
