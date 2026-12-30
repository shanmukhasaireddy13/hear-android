package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import io.github.grapedjuice.ytmrs.innertube.Spelling
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.episode
import io.github.grapedjuice.ytmrs.ui.glass.coverGlass
import io.github.grapedjuice.ytmrs.ui.glass.glassSource
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.rememberGlassLayer

/** How the results rise in: longer and from further down than a page's rows. */
internal val RISE = Entrance(ms = 340, rise = 18.dp)

/**
 * Everything found: how the search was read, the top result, then kind by kind. [none] when that
 * is nothing. A search of everywhere lists the first six songs of a kind and has "Show all" beside
 * each heading; any other lists them all.
 */
internal fun LazyListScope.resultItems(
    r: SearchResults, playing: String?, ui: Ui, cascade: Cascade,
    onSearch: (String) -> Unit, onShowAll: (SearchFilter) -> Unit, none: @Composable () -> Unit,
) {
    val player = ui.player
    val everywhere = r.scope == SearchScope.Everywhere
    var block = 0
    fun next(): Modifier = Modifier.cascade(cascade, block++)
    // Rows of songs come in one after the other.
    fun songs(l: List<Track>) {
        val first = block
        block += l.size
        itemsIndexed(l, contentType = { _, _ -> "song" }) { i, t -> Box(Modifier.cascade(cascade, first + i)) { SongRow(t, t.id == playing, onClick = { player.play(t) }) } }
    }
    fun heading(title: Int, all: SearchFilter, top: Dp, bottom: Dp): Modifier {
        val m = next()
        item {
            val name = stringResource(title)
            SectionTitle(name, m.padding(top = top, bottom = bottom)) { if (everywhere) ShowAll(name) { onShowAll(all) } }
        }
        return m
    }
    fun songShelf(title: Int, all: SearchFilter, l: List<Track>, top: Dp) {
        if (l.isEmpty()) return
        heading(title, all, top, 4.dp)
        songs(if (everywhere) l.take(6) else l)
    }
    fun cardShelf(title: Int, all: SearchFilter, l: List<Card>) {
        if (l.isEmpty()) return
        val m = heading(title, all, 20.dp, 10.dp)
        item { Box(m) { CardRow(l, withKind = true) { c, o -> openCard(c, ui, o) } } }
    }
    if (r.isEmpty) {
        item(key = "none") { Box(Modifier.cascade(cascade, 0)) { none() } }
        return
    }
    r.spelling?.let { s -> val m = next(); item { SpellingLine(s, m, onSearch) } }
    r.top?.let { top -> val m = next(); item { Box(m) { TopResult(top, onLongClick = { ui.openCardMenu(top) }) { openCard(top, ui, null) } } } }
    songShelf(R.string.songs, SearchFilter.Songs, r.songs, 16.dp)
    cardShelf(R.string.artists, SearchFilter.Artists, r.artists)
    cardShelf(R.string.albums, SearchFilter.Albums, r.albums)
    songShelf(R.string.videos, SearchFilter.Videos, r.videos, 20.dp)
    cardShelf(R.string.playlists, SearchFilter.Playlists, r.playlists)
    cardShelf(R.string.community_playlists, SearchFilter.Playlists, r.community)
    cardShelf(R.string.podcasts, SearchFilter.Podcasts, r.podcasts)
    songShelf(R.string.episodes, SearchFilter.Episodes, r.episodes, 20.dp)
}

/** The words the results are for, or ones that may have been meant, which a tap searches. */
@Composable
private fun SpellingLine(s: Spelling, modifier: Modifier, onSearch: (String) -> Unit) {
    val line = when (s) {
        is Spelling.ShowingFor -> stringResource(R.string.showing_results_for, s.words)
        is Spelling.DidYouMean -> stringResource(R.string.did_you_mean_words, s.words)
    }
    val tap = if (s is Spelling.DidYouMean) Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onSearch(s.words) } else Modifier
    Box(modifier.fillMaxWidth().then(tap).padding(horizontal = 16.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
        Text(line, color = Ytm.dim, fontSize = 14.sp)
    }
}

/** A heading's "Show all"; a screen reader hears which [heading] it belongs to. */
@Composable
private fun ShowAll(heading: String, onClick: () -> Unit) {
    val said = stringResource(R.string.show_all_of, heading)
    PillButton(
        stringResource(R.string.stats_show_all), onClick, background = Ytm.surface, padding = 12.dp, fontSize = 12.5.sp,
        modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = said; role = Role.Button },
    )
}

/**
 * [c]'s detail without the kind it may start with, which the top result's chip ([word]) already
 * says. The kind may be in another language: then the artist right after it gives it away, but not
 * for an episode, whose date may come before its show with no kind at all.
 */
internal fun withoutKind(c: Card, word: String): String {
    val parts = c.detail.split(" • ")
    val first = parts.first()
    val english = if (c.kind == ItemKind.Ep) "EP" else c.kind.takeIf { it != ItemKind.Other }?.name
    val artist = ((c.target as? Target.Song)?.track?.artists ?: c.links).firstOrNull()?.name.orEmpty()
    val beforeArtist = c.kind != ItemKind.Episode && artist.isNotEmpty() && parts.size > 1 && parts[1].startsWith(artist, ignoreCase = true) && !first.startsWith(artist, ignoreCase = true)
    val kind = first.equals(word, ignoreCase = true) || first.equals(english, ignoreCase = true) || beforeArtist
    return if (kind) parts.drop(1).joinToString(" • ") else c.detail
}

/** The top result, drawn large ([SearchResults.top]). It grows taller with large text. */
@Composable
internal fun TopResult(c: Card, onLongClick: () -> Unit, onClick: () -> Unit) {
    val shape = Ytm.corners.card(28)
    val label = kindWord(c.kind) ?: stringResource(
        when (val t = c.target) {
            is Target.Artist -> R.string.kind_artist
            is Target.Album -> R.string.kind_album
            is Target.Playlist -> R.string.kind_playlist
            is Target.Song -> if (t.track.episode) R.string.kind_episode else if (t.track.video) R.string.kind_video else R.string.kind_song
        },
    )
    val detail = withoutKind(c, label)
    Box(Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 200.dp).clip(shape).background(Ytm.surface).combinedClickable(onLongClick = onLongClick, onClick = onClick)) {
        // A wide card: a dark frame drawn into a square cover would show as bars at its sides.
        // Kept for the glass of the button over it, in the look that has glass.
        val kept = rememberGlassLayer()
        Box(Modifier.matchParentSize().glassSource(kept)) {
            CoverPx(c.thumbs, coverPx(windowWidth() - 32.dp), Modifier.fillMaxSize(), shape, trimEdges = true)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Black.copy(alpha = 0.15f), 1f to Color.Black.copy(alpha = 0.85f))))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, top = 18.dp, end = 80.dp, bottom = 18.dp)) {
            Box(Modifier.clip(Ytm.corners.button(12)).background(Color.Black.copy(alpha = 0.46f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(label.uppercase(LocalConfiguration.current.locales[0]), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(c.title, color = Color.White, fontSize = 26.sp, lineHeight = 1.05.em, letterSpacing = (-0.035).em, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) {
                Text(detail, color = Color.White.copy(alpha = 0.86f), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (c.target is Target.Song) {
            val glass = isGlass()
            Box(
                Modifier.align(Alignment.BottomEnd).padding(18.dp).size(48.dp).then(if (glass) Modifier.coverGlass(kept) else Modifier.clip(CircleShape).background(Ytm.accent)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Play, contentDescription = stringResource(R.string.play), tint = if (glass) Color.White else Ytm.onAccent, modifier = Modifier.size(24.dp))
            }
        }
    }
}
