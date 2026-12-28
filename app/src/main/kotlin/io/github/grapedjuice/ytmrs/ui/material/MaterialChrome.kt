package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.ColorEase
import io.github.grapedjuice.ytmrs.ui.FitLine
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.blockPointers
import io.github.grapedjuice.ytmrs.ui.drawPageVeil
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.shows
import io.github.grapedjuice.ytmrs.ui.statusTop
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.tokenBackground

/** A round button over a page in the Material You look: its icon on a tonal circle, of which there is as much as [tonal] says. */
@Composable
internal fun MaterialTopButton(icon: ImageVector, description: String, onClick: () -> Unit, tonal: () -> Float) {
    // Drawn 40, taps land in 48; the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).minTouchTarget().clickable(interactionSource = press, indication = null, onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp).graphicsLayer { alpha = tonal() }.background(Ytm.accentSoft, CircleShape))
            Icon(icon, contentDescription = null, tint = Ytm.text, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * The top of a page in the Material You look, as tall as the design's. Over the page's own big title
 * Back and More float as tonal buttons; once that has scrolled away ([collapsed]) Material's top bar
 * fades in behind them with the small title after Back, led by the [cover] if there is one, and the
 * buttons are plain icons on it.
 */
@Composable
internal fun BoxScope.MaterialHeader(
    title: String, scrolled: Boolean, collapsed: Boolean, onBack: () -> Unit, onMore: (() -> Unit)?, float: Boolean, cover: (@Composable (Modifier) -> Unit)?,
) {
    val motion = LocalMotion.current
    val theme = Ytm.theme
    val wash = animateFloatAsState(if (scrolled) 1f else 0f, motion.fadeTween(220, ColorEase), label = "wash")
    val bar = animateFloatAsState(if (collapsed) 1f else 0f, motion.fadeTween(200, ColorEase), label = "bar")
    val rise = animateFloatAsState(if (collapsed) 0f else 1f, motion.moveTween(240), label = "barTitle")
    val there = bar.shows()
    val top = statusTop()
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 26.dp)
            .graphicsLayer { alpha = wash.value }
            .drawBehind { drawPageVeil(theme, 0f to 1f, 0.52f to 1f, 0.72f to 0.7f, 1f to 0f) },
    )
    if (there) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 52.dp)
                .graphicsLayer { alpha = bar.value }
                // A row under the bar is not there to tap.
                .then(if (collapsed) Modifier.blockPointers() else Modifier)
                .tokenBackground(theme) { it.navBg },
        )
    }
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = top).height(52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val tonal = { (if (float) 1f else wash.value) * (1f - bar.value) }
        MaterialTopButton(Icons.ArrowLeft, stringResource(R.string.back), onBack, tonal)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (there) {
                Row(
                    Modifier.padding(start = 4.dp).graphicsLayer {
                        alpha = bar.value
                        translationY = rise.value * 6.dp.toPx()
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (cover != null) {
                        cover(Modifier.size(36.dp).clip(Ytm.corners.thumb(12)))
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(title, color = Ytm.text, style = tight(20.sp, FontWeight.Medium), autoSize = FitLine(20.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (onMore != null) MaterialTopButton(Icons.MoreV, stringResource(R.string.more_options), onMore, tonal) else Spacer(Modifier.width(44.dp))
    }
}
