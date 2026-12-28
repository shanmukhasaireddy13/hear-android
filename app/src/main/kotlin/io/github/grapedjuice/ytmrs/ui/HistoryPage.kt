package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.HistoryShelf
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Backups
import io.github.grapedjuice.ytmrs.player.DayName
import io.github.grapedjuice.ytmrs.player.HistoryDay
import io.github.grapedjuice.ytmrs.player.HistoryDays
import io.github.grapedjuice.ytmrs.player.HistoryRow
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.settings.NavRow
import io.github.grapedjuice.ytmrs.ui.settings.SearchBox
import io.github.grapedjuice.ytmrs.ui.settings.Segmented
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A group of the page: its heading and its songs. */
private class HistoryGroup(val key: String, val title: String, val rows: List<HistoryRow>)

/**
 * Everything played on this phone, a group a day, newest first; signed in, the account's own
 * history is a tap away. A song plays with what follows it; swiped left, it is taken out.
 */
@Composable
fun HistoryPage(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val listening = model.services.listening
    val account by model.account.state.collectAsState()
    val signedIn = account is AccountState.SignedIn
    var accountSide by rememberSaveable { mutableStateOf(false) }
    val remote by model.library.remote.collectAsState()
    val onAccount = signedIn && accountSide

    val find = rememberTextFieldState()
    val query = find.text.toString().trim()
    val filter = LocalContentFilter.current.withVideos()
    val changes by listening.changes.collectAsState()
    val recent by model.services.history.tracks.collectAsState()
    val keep by listening.keep.collectAsState()
    var days by remember { mutableStateOf<List<HistoryDay>?>(null) }
    LaunchedEffect(changes, recent, query, filter) {
        // A moment for more typing.
        if (days != null) delay(100)
        val plays = listening.plays()
        days = withContext(Dispatchers.Default) {
            HistoryDays.of(if (filter.off) plays else plays.filter { filter.shows(it.song) }, filter.tracks(recent), query)
        }
    }
    val today = rememberToday()
    val locale = LocalConfiguration.current.locales[0]
    val shelves = (remote.history as? Load.Ready)?.value
    val groups: List<HistoryGroup>? = if (onAccount) {
        remember(shelves, query, filter) { shelves?.let { accountGroups(it, query, filter) } }
    } else {
        remember(days, today, locale) { days?.map { d -> HistoryGroup("d${d.day}", dayTitle(context, d.day, today, locale), d.rows) } }
    }
    val rows = remember(groups) { groups.orEmpty().flatMap { it.rows } }
    val arrival = androidx.compose.runtime.key(onAccount) { rememberArrival(groups != null) }

    val queue by ui.player.queue.collectAsState()
    val nowItem = queue.current?.item
    // Its row of the latest day it was played on.
    val playingAt = remember(rows, nowItem) { playingIndex(rows.map { it.track }, nowItem?.toTrack()) }
    val clock = remember(context) { DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone("UTC") } }

    val title = stringResource(R.string.history)
    val source = PlaySource(SourceKind.Songs, title)
    val play = { from: Int -> ui.player.play(HistoryDays.playFrom(rows, from), 0, source) }
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
    val collapsed by remember { derivedStateOf { list.headerScroll() > 60f } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = pageEndPadding()) {
            item(key = "title") {
                Column(Modifier.padding(top = statusTop() + 60.dp)) {
                    PageTitle(title)
                    SearchBox(find, R.string.history_search)
                    if (signedIn) {
                        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                            Segmented(listOf(stringResource(R.string.history_on_phone), stringResource(R.string.history_on_account)), if (onAccount) 1 else 0) { accountSide = it == 1 }
                        }
                    }
                    Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).clip(Ytm.corners.panel(24)).background(Ytm.surface)) {
                        NavRow(Icons.Stats, stringResource(R.string.stats), stringResource(R.string.stats_detail)) { ui.go(Route.Stats) }
                    }
                    if (!keep && !onAccount) HistoryOff { ui.go(Route.Settings(SettingsPage.History)) }
                }
            }
            val load = remote.history
            when {
                onAccount && load is Load.Failed -> item(key = "failed") { Failed(load.message, onRetry = { model.library.loadRemote() }) }
                groups == null -> skeletonItem { HistorySkeleton() }
                rows.isEmpty() -> item(key = "empty") {
                    if (query.isEmpty()) {
                        NoSongs(Icons.History, stringResource(R.string.no_history_yet), stringResource(R.string.no_history))
                    } else {
                        NothingFound(stringResource(R.string.history_no_match)) { find.clearText() }
                    }
                }
                else -> historyRows(ui, groups, arrival, playingAt, { Date(it) }, clock::format, play, if (onAccount) null else { row -> removeRow(model, ui, row) })
            }
        }
        GlassHeader(title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = {
            ui.openActions(
                ActionMenu(
                    title, ui.plural(R.plurals.songs_count, rows.size, rows.size), emptyList(), false,
                    listOfNotNull(
                        Action(Icons.Play, ui.string(R.string.play), enabled = rows.isNotEmpty()) { play(0) },
                        Action(Icons.Shuffle, ui.string(R.string.shuffle), enabled = rows.isNotEmpty()) { ui.player.playAll(HistoryDays.playFrom(rows, 0).shuffled(), source) },
                        if (onAccount) null else Action(Icons.Trash, ui.string(R.string.clear_history), enabled = !days.isNullOrEmpty() || query.isNotEmpty()) { askToClearHistory(model, ui) },
                    ),
                    art = { m -> HistoryArt(m) },
                ),
            )
        })
    }
}

private fun LazyListScope.historyRows(
    ui: Ui,
    groups: List<HistoryGroup>,
    arrival: Cascade,
    playingAt: Int,
    date: (Long) -> Date,
    clock: (Date) -> String,
    play: (Int) -> Unit,
    remove: ((HistoryRow) -> Unit)?,
) {
    var base = 0
    for (g in groups) {
        val first = base
        base += g.rows.size
        item(key = g.key, contentType = "day") { SectionTitle(g.title, Modifier.arrive(arrival, first).padding(top = 14.dp, bottom = 6.dp), size = 18.sp) }
        items(g.rows.size, key = { "${g.key}:${g.rows[it].track.id}" }, contentType = { "song" }) { i ->
            val row = g.rows[i]
            val t = row.track
            val times = row.plays.size
            val line = listOfNotNull(
                t.artistLine.takeIf { it.isNotEmpty() },
                row.plays.firstOrNull()?.let { clock(date(it.localMs)) },
                if (times > 1) ui.plural(R.plurals.plays_times, times, times) else null,
            ).joinToString(" · ")
            Box(Modifier.arrive(arrival, first + i + 1)) {
                SongRow(t, first + i == playingAt, onClick = { play(first + i) }, sub = linkedText(line, t.artists), onRemove = remove?.let { r -> { r(row) } })
            }
        }
    }
}

/** The switch is off: what shows here stays, and nothing joins it. */
@Composable
private fun HistoryOff(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 22.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
        Text(stringResource(R.string.history_off), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.4.em)
    }
}

/** Asks before every play on the phone is forgotten. */
internal fun askToClearHistory(model: AppModel, ui: Ui) = ui.ask(
    ConfirmAsk(ui.string(R.string.history_clear_title), ui.string(R.string.history_clear_body), ui.string(R.string.clear_history)) {
        model.services.listening.clear()
        // The plays are in the copy a restore can be undone from too.
        Backups.get(ui.context).forgetUndo()
        ui.toast(ui.string(R.string.toast_history_cleared))
    },
)

/** Takes out that day's plays of the song, or the song itself when it is from before plays were noted. */
private fun removeRow(model: AppModel, ui: Ui, row: HistoryRow) {
    val recent = model.services.history
    if (row.plays.isNotEmpty()) {
        model.services.listening.remove(row.plays)
        ui.toast(ui.string(R.string.toast_history_removed)) { model.services.listening.restore(row.plays) }
    } else {
        val after = recent.tracks.value.dropWhile { it.id != row.track.id }.drop(1).mapTo(HashSet()) { it.id }
        recent.remove(setOf(row.track.id))
        ui.toast(ui.string(R.string.toast_history_removed)) { recent.putBack(row.track) { it.id in after } }
    }
}

private fun accountGroups(shelves: List<HistoryShelf>, query: String, filter: ContentFilter): List<HistoryGroup> {
    val words = HistoryDays.words(query)
    return shelves.mapIndexedNotNull { i, s ->
        // A song played twice that day may be listed twice: once is enough, and a list may not have a key twice.
        val rows = s.tracks.filter { t: Track -> filter.shows(t) && HistoryDays.matches(t, words) }.distinctBy { it.id }.map { HistoryRow(it, emptyList()) }
        if (rows.isEmpty()) null else HistoryGroup("a$i", s.title, rows)
    }
}

/** Today, Yesterday, the weekday for the last week, else the date; the phone's own way of writing it. */
internal fun dayTitle(context: Context, day: Long?, today: Long, locale: Locale): String {
    if (day == null) return context.getString(R.string.history_earlier)
    val date = LocalDate.ofEpochDay(day)
    fun written(skeleton: String) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
    return when (HistoryDays.name(day, today, date.year == LocalDate.ofEpochDay(today).year)) {
        DayName.Today -> context.getString(R.string.history_today)
        DayName.Yesterday -> context.getString(R.string.history_yesterday)
        DayName.Weekday -> written("EEEE")
        DayName.Date -> written("MMMMd")
        DayName.DateAndYear -> written("MMMMdyyyy")
    }
}

/** Today's date as days since 1970, kept right past midnight while the page is up. */
@Composable
internal fun rememberToday(): Long {
    var today by remember { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = LocalDateTime.now()
                today = now.toLocalDate().toEpochDay()
                delay(now.until(now.toLocalDate().plusDays(1).atStartOfDay(), ChronoUnit.MILLIS) + 500)
            }
        }
    }
    return today
}
