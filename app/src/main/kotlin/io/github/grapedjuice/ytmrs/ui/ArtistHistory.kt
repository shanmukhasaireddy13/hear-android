package io.github.grapedjuice.ytmrs.ui

import android.text.format.DateFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Listening
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.Ranked
import io.github.grapedjuice.ytmrs.player.StatsMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** What was heard of one artist on this phone. */
internal class ArtistHistory(
    val plays: Int,
    val heardMs: Long,
    /** The day of the first play: days since 1970. */
    val firstDay: Long,
    /** Their songs, the most played first. */
    val songs: List<Ranked<Track>>,
) {
    companion object {
        /**
         * What [all] the plays kept have of the artist who goes by the channel [ids], or by [name]
         * where a play came without a channel; null when none of their songs was played.
         */
        fun of(all: List<Play>, ids: kotlin.collections.Collection<String>, name: String): ArtistHistory? {
            val own = ids.toSet()
            val named = name.trim()
            val theirs = all.filter { p ->
                p.song.artists.any { a ->
                    val id = a.id
                    if (id != null) id in own else named.isNotEmpty() && a.name.trim().equals(named, ignoreCase = true)
                }
            }
            val counted = theirs.filter { it.counts }
            if (counted.isEmpty()) return null
            return ArtistHistory(counted.size, theirs.sumOf { it.heardMs }, counted.minOf { it.day }, StatsMath.topSongs(counted))
        }
    }
}

/** What was heard of [page]'s artist, once it is worked out; null when nothing was. */
@Composable
internal fun rememberArtistHistory(listening: Listening, page: ArtistPage?): ArtistHistory? {
    val changes by listening.changes.collectAsState()
    var history by remember(page?.id) { mutableStateOf<ArtistHistory?>(null) }
    LaunchedEffect(changes, page) {
        if (page == null) return@LaunchedEffect
        val plays = listening.plays()
        history = withContext(Dispatchers.Default) { ArtistHistory.of(plays, ContentFilter.idsOf(page), page.name) }
    }
    return history
}

/** "You and this artist": how often, how long and since when, then the song of theirs played most (none when [filter] leaves them all out). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ArtistHistoryCard(h: ArtistHistory, filter: ContentFilter) {
    val ui = LocalUi.current
    val locale = LocalConfiguration.current.locales[0]
    val first = remember(h, locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMyyyy"), locale).format(LocalDate.ofEpochDay(h.firstDay))
    }
    val number = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val minutes = ((h.heardMs + StatsMath.MINUTE_MS / 2) / StatsMath.MINUTE_MS).coerceAtLeast(1)
    val time = if (minutes < 60) stringResource(R.string.duration_min, minutes.toInt()) else stringResource(R.string.stats_hours, number.format((minutes + 30) / 60))
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface).padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Figure(number.format(h.plays), pluralStringResource(R.plurals.artist_plays, h.plays), Modifier.weight(1f))
            Figure(time, stringResource(R.string.artist_listened), Modifier.weight(1f))
            Figure(first, stringResource(R.string.artist_first_play), Modifier.weight(1.2f))
        }
        val top = h.songs.firstOrNull { filter.shows(it.item) }
        if (top != null) {
            val t = top.item
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp).fillMaxWidth().height(1.dp).background(Ytm.line))
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(onLongClickLabel = stringResource(R.string.more_options), onLongClick = { ui.openMenu(t) }, onClick = { ui.player.play(t) })
                    .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(t.thumbs, 48.dp, Modifier.size(48.dp), Ytm.corners.thumb(12))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(15.sp, lookWeight(FontWeight.SemiBold), (-0.005).em))
                    Text(
                        pluralStringResource(R.plurals.artist_most_played, top.plays, number.format(top.plays)),
                        color = Ytm.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(13.sp, FontWeight.Normal),
                    )
                }
            }
        }
    }
}

/** A number and what it counts, under it. */
@Composable
private fun Figure(value: String, label: String, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, color = Ytm.text, fontSize = 19.sp, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.03).em), lineHeight = 1.25.em, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
