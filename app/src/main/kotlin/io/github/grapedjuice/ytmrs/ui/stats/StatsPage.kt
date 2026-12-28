package io.github.grapedjuice.ytmrs.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.ListenStats
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.PlayedAlbum
import io.github.grapedjuice.ytmrs.player.PlayedArtist
import io.github.grapedjuice.ytmrs.player.Ranked
import io.github.grapedjuice.ytmrs.player.Recaps
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.player.StatsMath
import io.github.grapedjuice.ytmrs.player.StatsPeriod
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Cover
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.GlassHeader
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalContentFilter
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.NoSongs
import io.github.grapedjuice.ytmrs.ui.PageTitle
import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SectionTitle
import io.github.grapedjuice.ytmrs.ui.SongRow
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.arrive
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.headerScroll
import io.github.grapedjuice.ytmrs.ui.linkedText
import io.github.grapedjuice.ytmrs.ui.lookSpacing
import io.github.grapedjuice.ytmrs.ui.lookWeight
import io.github.grapedjuice.ytmrs.ui.material.MaterialPanel
import io.github.grapedjuice.ytmrs.ui.pageEndPadding
import io.github.grapedjuice.ytmrs.ui.pluralString
import io.github.grapedjuice.ytmrs.ui.rememberArrival
import io.github.grapedjuice.ytmrs.ui.rememberToday
import io.github.grapedjuice.ytmrs.ui.routeFor
import io.github.grapedjuice.ytmrs.ui.settings.Divider
import io.github.grapedjuice.ytmrs.ui.settings.NavRow
import io.github.grapedjuice.ytmrs.ui.settings.Note
import io.github.grapedjuice.ytmrs.ui.settings.Segmented
import io.github.grapedjuice.ytmrs.ui.skeletonItem
import io.github.grapedjuice.ytmrs.ui.statusTop
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the page shows once the plays are read. [stats] is null when nothing was heard in the period. */
private class Shown(val stats: ListenStats?, val any: Boolean, val recaps: List<Int>)

/** The listening statistics: a period at a time, all worked out on the phone from its own listening history. */
@Composable
fun StatsPage(model: AppModel) {
    val ui = LocalUi.current
    val listening = model.services.listening
    val changes by listening.changes.collectAsState()
    val today = rememberToday()
    var period by rememberSaveable { mutableStateOf(StatsPeriod.Week) }
    var shown by remember { mutableStateOf<Shown?>(null) }
    LaunchedEffect(changes, period, today) {
        val plays = listening.plays()
        shown = withContext(Dispatchers.Default) { Shown(StatsMath.of(plays, period, today), plays.isNotEmpty(), Recaps.years(plays, today)) }
    }
    val arrival = rememberArrival(shown != null)
    val words = rememberStatsWords(today)
    // Which of the three lists are open past their first five.
    var open by rememberSaveable { mutableStateOf("") }
    val hideExplicit = LocalContentFilter.current.explicit
    val playing by ui.player.state.collectAsState()

    val title = stringResource(R.string.stats)
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
    val collapsed by remember { derivedStateOf { list.headerScroll() > 60f } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = pageEndPadding()) {
            item(key = "title") {
                Column(Modifier.padding(top = statusTop() + 60.dp)) {
                    PageTitle(title)
                    Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                        Segmented(listOf(R.string.stats_week, R.string.stats_month, R.string.stats_year, R.string.stats_all).map { stringResource(it) }, period.ordinal) { period = StatsPeriod.entries[it] }
                    }
                }
            }
            val now = shown
            val s = now?.stats
            when {
                now == null -> skeletonItem { StatsSkeleton() }
                s == null -> item(key = "none") {
                    if (now.any && period != StatsPeriod.All) {
                        EmptyPage(Icons.Stats, stringResource(R.string.stats_none_now), stringResource(R.string.stats_none_line), action = stringResource(R.string.stats_see_all)) { period = StatsPeriod.All }
                    } else {
                        NoSongs(Icons.Stats, stringResource(R.string.no_stats_yet), stringResource(R.string.stats_empty))
                    }
                }
                else -> {
                    for (year in now.recaps.take(1)) item(key = "recap") { Box(Modifier.arrive(arrival, 0)) { RecapCard(year, ui) } }
                    item(key = "sum") { Box(Modifier.arrive(arrival, 1)) { Summary(s, words) } }
                    item(key = "time") { Panel(Modifier.arrive(arrival, 2)) { BarChart(stringResource(words.barsTitle(s.bars)), remember(s, words) { words.overTime(s.bars) }, words::time) } }
                    item(key = "hours") { Panel(Modifier.arrive(arrival, 3)) { BarChart(stringResource(R.string.stats_by_hour), remember(s, words) { words.byHour(s.byHour) }, words::time) } }
                    if (s.period != StatsPeriod.Week) {
                        item(key = "weekdays") { Panel { BarChart(stringResource(R.string.stats_by_weekday), remember(s, words) { words.byWeekday(s.byWeekday) }, words::time) } }
                    }
                    insightItems(s, words, ui)
                    val songs = if (hideExplicit) s.topSongs.filter { !it.item.explicit } else s.topSongs
                    topSongs(songs, words, ui, playing.mediaId, "songs" in open) { open = flip(open, "songs") }
                    topArtists(s.topArtists, words, ui, "artists" in open) { open = flip(open, "artists") }
                    topAlbums(s.topAlbums, words, ui, "albums" in open) { open = flip(open, "albums") }
                    for (year in now.recaps.drop(1)) item(key = "recap$year") { Box(Modifier.padding(top = 14.dp)) { RecapCard(year, ui) } }
                    item(key = "note") { Box(Modifier.padding(top = 18.dp)) { Note(stringResource(R.string.stats_note)) } }
                }
            }
        }
        GlassHeader(title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = null)
    }
}

private fun flip(open: String, list: String): String = if (list in open) open.replace(list, "") else open + list

/** A rounded box as the settings groups have, for one part of the page. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val placed = modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
    if (LocalSpec.current.style == LookStyle.Material) return MaterialPanel(placed, content)
    Column(placed.fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface), content = content)
}

@Composable
private fun RecapCard(year: Int, ui: Ui) = Panel {
    NavRow(Icons.Crown, stringResource(R.string.recap_open, year), stringResource(R.string.recap_open_detail)) { ui.go(Route.Recap(year)) }
}

/** The time heard, large, with its days under it, then the counts and the streaks. */
@Composable
private fun Summary(s: ListenStats, words: StatsWords) = Panel {
    Column(Modifier.padding(14.dp)) {
        Text(words.time(s.heardMs), color = Ytm.text, fontSize = 34.sp, lineHeight = 1.1.em, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.035).em))
        val aDay = if (s.to > s.from) stringResource(R.string.stats_a_day, words.time(s.perDayMs)) else null
        Text(listOfNotNull(words.range(s.from, s.to), aDay).joinToString(" · "), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em, modifier = Modifier.padding(top = 4.dp))
        words.change(s)?.let { Text(it, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em) }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure(words.number(s.plays), pluralString(R.plurals.stats_plays, s.plays), Modifier.weight(1f))
            Figure(words.number(s.songs), pluralString(R.plurals.stats_songs, s.songs), Modifier.weight(1f))
            Figure(words.number(s.artists), pluralString(R.plurals.stats_artists, s.artists), Modifier.weight(1f))
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val streak = s.streak?.days ?: 0
            Figure(words.number(streak), pluralString(R.plurals.stats_streak, streak), Modifier.weight(1f))
            Figure(words.number(s.longest?.days ?: 0), stringResource(R.string.stats_longest), Modifier.weight(2f))
        }
    }
}

/** A number and what it counts, read together. */
@Composable
internal fun Figure(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, color = Ytm.text, style = tight(20.sp, FontWeight.ExtraBold), maxLines = 1)
        Text(label, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.3.em)
    }
}

internal fun LazyListScope.insightItems(s: ListenStats, words: StatsWords, ui: Ui) {
    if (s.insights.isEmpty()) return
    item(key = "insights-t") { SectionTitle(stringResource(R.string.stats_insights), Modifier.padding(top = 10.dp, bottom = 10.dp)) }
    item(key = "insights") {
        Panel {
            s.insights.forEachIndexed { i, insight ->
                if (i > 0) Divider()
                InsightRow(remember(insight, words) { words.of(insight) }, ui)
            }
        }
    }
}

/** A finding: its song plays on a tap, its artist opens. */
@Composable
private fun InsightRow(w: InsightWords, ui: Ui) {
    val route = w.artist?.let(::routeFor)
    val song = w.song
    val tap: (() -> Unit)? = if (song != null) ({ ui.player.play(song) }) else if (route != null) ({ ui.go(route) }) else null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (tap != null) Modifier.clickable(onClick = tap) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (song != null) {
            Cover(song.thumbs, 36.dp, Modifier.size(36.dp), Ytm.corners.thumb(10))
        } else {
            Box(Modifier.size(36.dp).clip(Ytm.corners.thumb(14)).background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
                Icon(w.icon, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(19.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(w.title, color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.SemiBold)))
            Text(w.text, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
        }
    }
}

private const val FIRST = 5

/** A list's heading, with Show all beside it when there is more than fits. */
private fun LazyListScope.topTitle(key: String, title: Int, size: Int, open: Boolean, toggle: () -> Unit) {
    item(key = "$key-t") {
        SectionTitle(stringResource(title), Modifier.padding(top = 14.dp, bottom = 6.dp)) {
            if (size > FIRST) PillButton(stringResource(if (open) R.string.stats_show_less else R.string.stats_show_all), toggle)
        }
    }
}

internal fun LazyListScope.topSongs(songs: List<Ranked<Track>>, words: StatsWords, ui: Ui, playing: String?, open: Boolean, toggle: () -> Unit) {
    if (songs.isEmpty()) return
    topTitle("songs", R.string.stats_top_songs, songs.size, open, toggle)
    items(if (open) songs.size else minOf(FIRST, songs.size), key = { "s:${songs[it].item.id}" }) { i ->
        val r = songs[i]
        val line = listOf(r.item.artistLine, words.playsAndTime(r.plays, r.heardMs)).filter { it.isNotEmpty() }.joinToString(" · ")
        SongRow(
            r.item, r.item.id == playing,
            onClick = { ui.player.play(songs.map { it.item }, i, PlaySource(SourceKind.Songs, ui.string(R.string.stats_top_songs))) },
            sub = linkedText(line, r.item.artists),
        )
    }
}

internal fun LazyListScope.topArtists(artists: List<Ranked<PlayedArtist>>, words: StatsWords, ui: Ui, open: Boolean, toggle: () -> Unit) {
    if (artists.isEmpty()) return
    topTitle("artists", R.string.stats_top_artists, artists.size, open, toggle)
    items(if (open) artists.size else minOf(FIRST, artists.size), key = { "a:$it:${artists[it].item.link.name}" }) { i ->
        val r = artists[i]
        TopRow(r.item.thumbs, round = true, r.item.link.name, words.playsAndTime(r.plays, r.heardMs), routeFor(r.item.link), ui)
    }
}

internal fun LazyListScope.topAlbums(albums: List<Ranked<PlayedAlbum>>, words: StatsWords, ui: Ui, open: Boolean, toggle: () -> Unit) {
    if (albums.isEmpty()) return
    topTitle("albums", R.string.stats_top_albums, albums.size, open, toggle)
    items(if (open) albums.size else minOf(FIRST, albums.size), key = { "b:$it:${albums[it].item.link.name}" }) { i ->
        val r = albums[i]
        val line = listOfNotNull(r.item.artist?.name, words.playsAndTime(r.plays, r.heardMs)).joinToString(" · ")
        TopRow(r.item.thumbs, round = false, r.item.link.name, line, routeFor(r.item.link), ui)
    }
}

/** An artist or an album in its list, as wide and tall as a song's row. It opens its page, when it has one. */
@Composable
private fun TopRow(thumbs: List<Thumb>, round: Boolean, title: String, line: String, route: Route?, ui: Ui) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (route != null) Modifier.clickable { ui.go(route) } else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(thumbs, 48.dp, Modifier.size(48.dp), if (round) CircleShape else Ytm.corners.thumb(12))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ytm.text, style = tight(15.sp, lookWeight(FontWeight.SemiBold)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, color = Ytm.dim, style = tight(13.sp, FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
