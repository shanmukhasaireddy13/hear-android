package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.ui.CardLine
import io.github.grapedjuice.ytmrs.ui.CardStrip
import io.github.grapedjuice.ytmrs.ui.CardTitle
import io.github.grapedjuice.ytmrs.ui.CoverPx
import io.github.grapedjuice.ytmrs.ui.CoverSpot
import io.github.grapedjuice.ytmrs.ui.cardShadow
import io.github.grapedjuice.ytmrs.ui.Origin
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.coverPx
import io.github.grapedjuice.ytmrs.ui.np.formatTime

private val MIX_SIZE = 172.dp
private val VIDEO_WIDTH = 247.dp
private val VIDEO_HEIGHT = 139.dp

/** What a video's picture is asked for at: 544 brings its large 16:9 one, made smaller as it is decoded. */
private const val VIDEO_PX = 544

/** The shade under a mix's name, from the bottom up to 62% of the picture. */
private val MixShade: Brush = Brush.verticalGradient(0.38f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))

/** "Mixed for you": larger pictures with the mix's name on them, and who is in it below. */
@Composable
internal fun MixRow(cards: List<Card>, onLongPress: (Card) -> Unit, onOpen: (Card, Origin?) -> Unit) = CardStrip(cards) { c ->
    val corners = Ytm.corners
    val shape = corners.card(20)
    val px = coverPx(MIX_SIZE)
    // Where the picture is, so it can fly from here into the mix's page.
    val spot = remember { CoverSpot() }
    Column(
        Modifier.width(MIX_SIZE).clip(corners.cardPress(20))
            .combinedClickable(onLongClick = { onLongPress(c) }) { onOpen(c, Origin(spot.box(), coverUrl(c.thumbs, px), 20f * corners.card)) },
    ) {
        Box(
            Modifier.size(MIX_SIZE).onPlaced { spot.at = it }
                .cardShadow(shape)
                .clip(shape),
        ) {
            CoverPx(c.thumbs, px, Modifier.fillMaxSize(), shape)
            Box(Modifier.fillMaxSize().background(MixShade))
            Text(
                c.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em, lineHeight = 1.02.em,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 12.dp, bottom = 11.dp),
            )
        }
        if (c.detail.isNotEmpty()) {
            Text(c.detail, color = Ytm.dim, style = CardLine, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
        }
    }
}

/** Music videos and live performances: 16:9 pictures with their length on them, the title and line below. A tap plays one. */
@Composable
internal fun VideoRow(cards: List<Card>, lengths: VideoLengths, onLongPress: (Card) -> Unit, onOpen: (Card, Origin?) -> Unit) {
    val known by lengths.known.collectAsState()
    LaunchedEffect(cards) { lengths.load(cards.mapNotNull { c -> (c.target as? Target.Song)?.track?.takeIf { it.duration == null }?.id }) }
    CardStrip(cards) { c -> VideoCard(c, (c.target as? Target.Song)?.track?.let { it.duration ?: known[it.id] }, onLongPress, onOpen) }
}

@Composable
private fun VideoCard(c: Card, seconds: Int?, onLongPress: (Card) -> Unit, onOpen: (Card, Origin?) -> Unit) {
    val corners = Ytm.corners
    val shape = corners.card(20)
    Column(Modifier.width(VIDEO_WIDTH).clip(corners.cardPress(20)).combinedClickable(onLongClick = { onLongPress(c) }) { onOpen(c, null) }) {
        Box(
            Modifier.size(VIDEO_WIDTH, VIDEO_HEIGHT)
                .cardShadow(shape),
        ) {
            CoverPx(c.thumbs, VIDEO_PX, Modifier.fillMaxSize(), shape)
            if (seconds != null) {
                Text(
                    formatTime(seconds * 1000L), color = Color.White, fontSize = 11.5.sp, lineHeight = 1.2.em, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 10.dp)
                        .background(Color.Black.copy(alpha = 0.6f), corners.thumb(8)).padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        Text(c.title, color = Ytm.text, style = CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
        if (c.detail.isNotEmpty()) {
            Text(c.detail, color = Ytm.dim, style = CardLine, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        }
    }
}
