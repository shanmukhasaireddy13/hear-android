package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.Bone
import io.github.grapedjuice.ytmrs.ui.CardBones
import io.github.grapedjuice.ytmrs.ui.CardLine
import io.github.grapedjuice.ytmrs.ui.CardTitle
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.RowBones
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.TitleBone
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Home while its feed loads: [parts], in the feed's own layout. [chips]: the mood chips are still to come too. */
@Composable
internal fun HomeSkeleton(chips: Boolean, parts: List<PartKind>) = Skeleton {
    if (chips) ChipBones()
    parts.forEachIndexed { i, part ->
        // As over the real headings ([HomeFeed.heading]): the big cards leave the room under them themselves.
        val top = if (i == 0) 12.dp else if (parts[i - 1] == PartKind.Hero) 0.dp else 24.dp
        TitleBone(Modifier.padding(top = top, bottom = 10.dp), share = if (part == PartKind.Dial) 0.3f else 0.4f)
        when (part) {
            PartKind.Hero -> HeroBones()
            PartKind.Dial -> DialBones()
            PartKind.Followed -> CoverBones(112.dp, round = true)
            PartKind.TopSongs -> RowBones(TopSongs.SHOWN, lead = 54.dp, shape = Ytm.corners.thumb(14))
            PartKind.Mixes, PartKind.Forgotten, PartKind.Artists, PartKind.Shelf -> CoverBones(144.dp)
        }
    }
}

/** A row of covers as tall as the real one, whose two lines grow with the text. */
@Composable
private fun CoverBones(size: Dp, round: Boolean = false) =
    Box(Modifier.height(size + 9.dp + lineHeight(CardTitle) + 3.dp + lineHeight(CardLine))) { CardBones(size, round = round) }

/** How tall one line of [style] is. */
@Composable
private fun lineHeight(style: TextStyle): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    return with(LocalDensity.current) { measurer.measure("A", LocalTextStyle.current.merge(style)).size.height.toDp() }
}

/** The big cards, the second one peeking in, and the room of their dots. */
@Composable
private fun HeroBones() {
    val width = heroWidth()
    Box(Modifier.fillMaxWidth().padding(bottom = DOTS_ROOM + HEADING_ROOM).clipToBounds()) {
        Row(
            Modifier.wrapContentWidth(Alignment.Start, unbounded = true).padding(start = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(2) { Bone(Modifier.size(width, HERO_HEIGHT), Ytm.corners.card(28)) }
        }
    }
}

/** The mood chips, running off the right edge as they do. */
@Composable
private fun ChipBones() {
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        Row(
            Modifier.wrapContentWidth(Alignment.Start, unbounded = true).padding(start = 16.dp, top = 2.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val shape = if (LocalSpec.current.style == LookStyle.Material) Ytm.corners.thumb(8) else CircleShape
            for (w in CHIP_WIDTHS) Bone(Modifier.size(w.dp, 36.dp), shape)
        }
    }
}

private val CHIP_WIDTHS = intArrayOf(78, 92, 66, 104, 84, 90)
