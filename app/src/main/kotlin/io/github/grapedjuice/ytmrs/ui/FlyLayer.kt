package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

private val FlyX = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
private val FlyY = CubicBezierEasing(0.6f, -0.45f, 0.7f, 1f)

/**
 * A row's cover flying on a 650 ms arc into the queue badge (by the mini player's cover) as
 * the song goes next: across on an ease-out, up on a curve that first dips, shrinking to
 * the badge's size. The badge hops when it lands.
 */
@Composable
internal fun FlyLayer(ui: Ui, miniCover: Rect) {
    val f = ui.fly ?: return
    val density = LocalDensity.current
    val t = remember(f.id) { Animatable(0f) }
    val motion = LocalMotion.current
    LaunchedEffect(f.id) {
        t.animateTo(1f, motion.moveTween(650, LinearEasing))
        ui.flyLanded(f.id)
    }
    val to = with(density) { Offset(miniCover.left + 40.dp.toPx(), miniCover.top + 11.dp.toPx()) }
    val from = f.from
    val startSize = from.width
    val endSize = with(density) { 16.dp.toPx() }
    val round = Ytm.corners.thumb(12)
    val tile = LocalHideCovers.current
    val placeholder = Ytm.placeholder
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = if (tile) null else f.url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(with(density) { startSize.toDp() })
                .graphicsLayer {
                    val v = t.value
                    val size = startSize + (endSize - startSize) * v
                    val cx = from.center.x + (to.x - from.center.x) * FlyX.transform(v)
                    val cy = from.center.y + (to.y - from.center.y) * FlyY.transform(v)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = cx - size / 2
                    translationY = cy - size / 2
                    scaleX = size / startSize
                    scaleY = size / startSize
                    alpha = if (v > 0.9f) 1f - (v - 0.9f) * 10f * 0.4f else 1f
                    shape = round
                    clip = true
                }
                .then(if (tile) Modifier.background(placeholder) else Modifier),
        )
    }
}
