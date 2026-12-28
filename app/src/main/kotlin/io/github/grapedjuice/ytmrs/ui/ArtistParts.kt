package io.github.grapedjuice.ytmrs.ui

import android.icu.text.CompactDecimalFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.releases.ReleaseRules
import java.util.Locale

/** An artist's newest release: its [card] on their page, the [year] it says and what [kind] it is. */
internal class LatestRelease(val card: Card, val year: Int, val kind: ItemKind) {
    companion object {
        /**
         * The newest of [p]'s albums and singles by the year under them. The page lists each with the
         * newest first, so of one year it is the first listed, an album before a single. Null when
         * no year is known: nothing then says which is the newest.
         */
        fun of(p: ArtistPage): LatestRelease? {
            fun shelf(kind: ArtistShelfKind, word: ItemKind) = p.shelves.filter { it.kind == kind }.flatMap { it.cards }.mapNotNull { c ->
                if (c.target !is Target.Album) return@mapNotNull null
                val said = c.kind.takeIf { it == ItemKind.Album || it == ItemKind.Single || it == ItemKind.Ep }
                ReleaseRules.year(c.detail)?.let { LatestRelease(c, it, said ?: word) }
            }
            return (shelf(ArtistShelfKind.Albums, ItemKind.Album) + shelf(ArtistShelfKind.Singles, ItemKind.Single)).maxByOrNull { it.year }
        }
    }
}

/** The latest release as a card of its own: a tap opens it, its button plays it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LatestCard(latest: LatestRelease, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val card = latest.card
    // How many songs it has only its own page says, and that is what a tap opens next.
    val load by remember(card) { ui.pages.album((card.target as Target.Album).id).state }.collectAsState()
    val album = (load as? Load.Ready)?.value
    val line = listOfNotNull(
        latest.year.toString(), kindWord(album?.kind ?: latest.kind), album?.let { pluralString(R.plurals.songs_count, it.trackCount, it.trackCount) },
    ).joinToString(" · ")
    Row(
        modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp).fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface)
            .combinedClickable(onLongClickLabel = stringResource(R.string.more_options), onLongClick = { ui.openCardMenu(card) }, onClick = { openCard(card, ui, null) })
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(card.thumbs, 96.dp, Modifier.size(96.dp), Ytm.corners.thumb(12))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.artist_latest), color = Ytm.accentText, style = tight(12.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                card.title, color = Ytm.text, fontSize = 16.sp, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.02).em), lineHeight = 1.2.em,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 2.dp),
            )
            Text(line, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.3.em, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val label = stringResource(R.string.play_name, card.title)
        // Drawn 44, taps land in 48; the press shows on the drawn circle.
        val press = remember { MutableInteractionSource() }
        Box(
            Modifier.size(44.dp).minTouchTarget().clickable(interactionSource = press, indication = null, role = Role.Button) { ui.playCard(card) }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(44.dp).accentBox(CircleShape, press), contentAlignment = Alignment.Center) {
                if (ui.cardBusy == card.target) BusyRing(Ytm.onAccent) else Icon(Icons.Play, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** How many top songs stand in a column, and how many the page shows in all; the rest are behind the heading. */
internal const val TOP_COLUMN = 4
private const val TOP_SONGS = 12

/**
 * The songs the artist's page shows: its own ([own], which say how often each was played), then
 * more from the list behind them ([rest]), each once.
 */
internal fun topSongs(own: List<Track>, rest: List<Track>): List<Track> = (own + rest).distinctBy { it.id }.take(TOP_SONGS)

/** The top songs, four to a column, the columns side by side: a tap plays from there on, a long press opens the song's menu. */
@Composable
internal fun TopSongs(p: ArtistPage, playing: String?, filter: ContentFilter) {
    val ui = LocalUi.current
    // The page has five; the list behind them fills the columns.
    val behind = remember(p.topSongsMore) { p.topSongsMore?.let { routeForMore(it, "", null) as? Route.Playlist }?.let { ui.pages.playlist(it.id).state } }
    val rest = if (behind != null) (behind.collectAsState().value as? Load.Ready)?.value?.items.orEmpty() else emptyList()
    val songs = remember(p.topSongs, rest, filter) { topSongs(p.topSongs, filter.tracks(rest)) }
    val columns = remember(songs) { songs.chunked(TOP_COLUMN) }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(columns.size, key = { it }) { c ->
            Column(if (columns.size == 1) Modifier.fillParentMaxWidth() else Modifier.width(296.dp)) {
                columns[c].forEachIndexed { r, t ->
                    TopSong(t, t.id == playing, filter.dims(t), divided = r > 0) { ui.player.play(songs, c * TOP_COLUMN + r, artistSource(p)) }
                }
            }
        }
    }
}

private val plays by lazy { CompactDecimalFormat.getInstance(Locale.US, CompactDecimalFormat.CompactStyle.SHORT).apply { maximumFractionDigits = 1 } }

/** One of the [TopSongs]: with no swipes of its own, as the columns are swiped sideways. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopSong(t: Track, playing: Boolean, dimmed: Boolean, divided: Boolean, onClick: () -> Unit) {
    val ui = LocalUi.current
    val lit = playing || (t.musicVideo && t.id == LocalListedId.current)
    val dim = rowDimmed(t.id, lit, dimmed)
    val rule = Ytm.line
    val line = t.plays?.let { pluralString(R.plurals.plays_count, it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), plays.format(it)) } ?: t.album?.name ?: t.artistLine
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp)
            .drawBehind {
                val x = 60.dp.toPx()
                if (divided) drawRect(rule, Offset(x, 0f), Size(size.width - x, 1.dp.toPx()))
            }
            .clip(Ytm.corners.thumb(12))
            .combinedClickable(onLongClickLabel = stringResource(R.string.more_options), onLongClick = { ui.openMenu(t) }, onClick = onClick)
            .graphicsLayer { alpha = if (dim) 0.45f else 1f }
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Cover(t.thumbs, 48.dp, Modifier.size(48.dp), Ytm.corners.thumb(12))
            if (lit) {
                Box(Modifier.size(48.dp).clip(Ytm.corners.thumb(12)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                    EqBars(false, Color.White)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.title, color = if (lit) Ytm.accentText else Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = tight(15.sp, lookWeight(FontWeight.SemiBold), (-0.005).em), modifier = Modifier.weight(1f, fill = false),
                )
                if (t.explicit) {
                    Spacer(Modifier.width(6.dp))
                    ExplicitBadge()
                }
            }
            if (line.isNotEmpty()) Text(line, color = Ytm.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(13.sp, FontWeight.Normal))
        }
    }
}

/** A heading that opens the whole of what is under it, with an arrow after it; without [onClick] it is only a heading. */
@Composable
internal fun OpenTitle(title: String, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    Row(
        modifier.padding(horizontal = 8.dp).clip(Ytm.corners.thumb(12)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, color = Ytm.text, fontSize = 21.sp, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.03).em), lineHeight = 1.15.em,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
        if (onClick != null) Icon(Icons.ChevronRight, contentDescription = null, tint = Ytm.text, modifier = Modifier.padding(start = 2.dp).size(20.dp))
    }
}
