package io.github.grapedjuice.ytmrs.ui.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.Bone
import io.github.grapedjuice.ytmrs.ui.LineBones
import io.github.grapedjuice.ytmrs.ui.PanelBones
import io.github.grapedjuice.ytmrs.ui.RowBones
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.TitleBone
import io.github.grapedjuice.ytmrs.ui.Ytm

/** The stats while they are worked out: the time heard and its counts, then a chart, then a list. */
@Composable
internal fun StatsSkeleton() = Skeleton {
    PanelBones {
        Bone(Modifier.fillMaxWidth(0.52f).height(34.dp))
        Spacer(Modifier.height(9.dp))
        Bone(Modifier.fillMaxWidth(0.66f).height(11.dp))
        FigureBones(3)
        FigureBones(2)
    }
    PanelBones {
        Bone(Modifier.fillMaxWidth(0.34f).height(13.dp))
        Spacer(Modifier.height(8.dp))
        Bone(Modifier.fillMaxWidth(0.26f).height(10.dp))
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().height(134.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            for (h in BARS) Bone(Modifier.weight(1f).fillMaxHeight(h), Ytm.corners.thumb(4))
        }
    }
    TitleBone(Modifier.padding(top = 14.dp, bottom = 6.dp))
    RowBones(3)
}

/** A year's recap while it is worked out: its minutes, its artist and song, then a list. */
@Composable
internal fun RecapSkeleton() = Skeleton {
    PanelBones {
        Bone(Modifier.fillMaxWidth(0.48f).height(46.dp))
        Spacer(Modifier.height(9.dp))
        Bone(Modifier.fillMaxWidth(0.36f).height(13.dp))
        FigureBones(3)
    }
    PanelBones {
        repeat(2) { i ->
            if (i > 0) Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Bone(Modifier.size(84.dp), if (i == 0) CircleShape else Ytm.corners.thumb(16))
                Spacer(Modifier.width(14.dp))
                LineBones(i, Modifier.weight(1f))
            }
        }
    }
    TitleBone(Modifier.padding(top = 14.dp, bottom = 6.dp))
    RowBones(3)
}

/** [n] numbers and what they count, side by side. */
@Composable
private fun FigureBones(n: Int) {
    Row(Modifier.padding(top = 16.dp).fillMaxWidth(n / 3f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(n) { i -> LineBones(i, Modifier.weight(1f)) }
    }
}

/** A week's bars, of the chart's height. */
private val BARS = floatArrayOf(0.42f, 0.68f, 0.3f, 0.86f, 0.54f, 0.74f, 0.38f)
