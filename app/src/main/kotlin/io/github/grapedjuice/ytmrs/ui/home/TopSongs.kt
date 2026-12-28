package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.ContentFilter
import io.github.grapedjuice.ytmrs.ui.Cover
import io.github.grapedjuice.ytmrs.ui.CoverSpot
import io.github.grapedjuice.ytmrs.ui.EqBars
import io.github.grapedjuice.ytmrs.ui.ExplicitBadge
import io.github.grapedjuice.ytmrs.ui.LinkLine
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalContentFilter
import io.github.grapedjuice.ytmrs.ui.LocalListedId
import io.github.grapedjuice.ytmrs.ui.PageData
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.RowMore
import io.github.grapedjuice.ytmrs.ui.SwipeRow
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.linkedText
import io.github.grapedjuice.ytmrs.ui.lookWeight
import io.github.grapedjuice.ytmrs.ui.playNext
import io.github.grapedjuice.ytmrs.ui.routeFor
import io.github.grapedjuice.ytmrs.ui.rowDimmed
import io.github.grapedjuice.ytmrs.ui.rowMark
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** The country's most played songs. */
internal data class TopSongs(
    /** Each with its place in the chart, from 0. */
    val songs: List<IndexedValue<Track>> = emptyList(),
    /** The chart playlist they are from; null when the charts page itself has them. */
    val list: Card? = null,
) {
    /** Without what [f] leaves out; the others keep their places. */
    fun by(f: ContentFilter): TopSongs = if (f.off) this else copy(songs = songs.filter { f.shows(it.value) })

    companion object {
        /** How many are on Home. */
        const val SHOWN = 3

        /** What the ids of YouTube Music's own lists of songs start with. The charts page's other playlists are of videos. */
        private const val OF_SONGS = "OLAK5uy_"

        /** The charts page's playlist of songs. */
        fun listOf(playlists: List<Card>): Card? = playlists.firstOrNull { (it.target as? Target.Playlist)?.id?.startsWith(OF_SONGS) == true }
    }
}

/**
 * Asks for [TopSongs]. Most accounts' charts page has no songs on it, only a playlist of them:
 * then they come from there. Both pages are the ones [pages] keeps, so opening them asks for nothing again.
 */
internal class TopSongsSource(private val pages: PageData) {
    private val _top = MutableStateFlow(TopSongs())
    val top: StateFlow<TopSongs> = _top.asStateFlow()

    /** Gets them unless they are kept already, or anyway ([again]). When it can't, what there was stays. */
    suspend fun load(again: Boolean = false) {
        val page = pages.charts()
        if (again && page.state.value !is Load.Loading) page.load()
        val charts = (page.state.first { it !is Load.Loading } as? Load.Ready)?.value ?: return
        if (charts.top.size >= TopSongs.SHOWN) {
            _top.value = TopSongs(charts.top.withIndex().toList())
            return
        }
        val list = TopSongs.listOf(charts.playlists)
        if (list == null) {
            _top.value = TopSongs()
            return
        }
        val source = pages.playlist((list.target as Target.Playlist).id)
        if (source.state.value is Load.Failed || again && source.state.value !is Load.Loading) source.load()
        val songs = (source.state.first { it !is Load.Loading } as? Load.Ready)?.value?.items ?: return
        _top.value = TopSongs(songs.withIndex().toList(), list)
    }
}

/** The first places of the charts. A tap plays the chart from there. */
internal val topSongsSection = HomeSection { feed ->
    val top = feed.top
    val title = feed.part?.title ?: return@HomeSection
    val ui = feed.ui
    val m = feed.next()
    val head = feed.heading(m)
    item(key = "title/top songs", contentType = "title") {
        HomeHeading(title, head, feed.arrange) { ui.go(top.list?.let { routeFor(it) } ?: Route.Charts) }
    }
    item(key = "top songs") {
        val listed = LocalListedId.current
        val tracks = remember(top) { top.songs.map { it.value } }
        Column(m) {
            top.songs.take(TopSongs.SHOWN).forEachIndexed { i, (place, t) ->
                RankRow(place + 1, t, live = t.id == feed.state.mediaId || t.id == listed, ui) { ui.player.play(tracks, i, PlaySource(SourceKind.Songs, title)) }
            }
        }
    }
}

/** A song and its place: the number large, a 54 cover, its title and artist. Like any song's row otherwise. */
@Composable
private fun RankRow(place: Int, t: Track, live: Boolean, ui: Ui, onClick: () -> Unit) {
    val dim = rowDimmed(t.id, live, LocalContentFilter.current.dims(t))
    // Where the row is, for the cover's flight into the queue badge on a swipe right.
    val spot = remember { CoverSpot() }
    val density = LocalDensity.current
    SwipeRow(
        onClick = onClick,
        modifier = Modifier.onPlaced { spot.at = it },
        onLongClick = { ui.openMenu(t) },
        // The cover comes after the row's 12, the number's 37 and 4 more.
        onSwipeRight = { ui.playNext(t, with(density) { spot.lead(53.dp.toPx(), 54.dp.toPx()) }) },
        rightLabel = stringResource(R.string.play_next),
    ) {
        Row(Modifier.fillMaxSize().rowMark(picked = false, live).graphicsLayer { alpha = if (dim) 0.45f else 1f }.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                place.toString(), color = Ytm.text, style = tight(22.sp, FontWeight.ExtraBold, (-0.03).em).copy(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.Center, maxLines = 1, softWrap = false, modifier = Modifier.width(37.dp),
            )
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(54.dp)) {
                val shape = Ytm.corners.thumb(14)
                Cover(t.thumbs, 54.dp, Modifier.fillMaxSize(), shape)
                if (live) {
                    Box(Modifier.fillMaxSize().clip(shape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) { EqBars(false, Color.White) }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        t.title, color = if (live) Ytm.accentText else Ytm.text, style = tight(15.sp, lookWeight(FontWeight.SemiBold), (-0.005).em),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (t.explicit) {
                        Spacer(Modifier.width(6.dp))
                        ExplicitBadge()
                    }
                }
                val line = linkedText(t.artistLine, t.artists)
                if (line.isNotEmpty()) LinkLine(line, Ytm.dim, tight(13.sp, FontWeight.Normal))
            }
            RowMore { ui.openMenu(t) }
        }
    }
}
