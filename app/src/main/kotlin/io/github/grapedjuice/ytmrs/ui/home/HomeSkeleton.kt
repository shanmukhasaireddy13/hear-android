package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.Bone
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.TitleBone
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Home while its feed loads, in the feed's own layout. [chips]: the mood chips are still to come too. */
@Composable
internal fun HomeSkeleton(chips: Boolean) = Skeleton {
    if (chips) ChipBones()
    TitleBone(Modifier.padding(top = 12.dp, bottom = 10.dp))
    HeroBones()
    TitleBone(Modifier.padding(bottom = 10.dp), share = 0.3f)
    DialBones()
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
