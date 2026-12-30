package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.glass.isGlass

/**
 * Fades the page out behind the dock, however tall that measures (large text makes it taller): gone from the
 * mini player's middle down, so no row reads through the gaps around the bars. It drops with the mini player
 * when the nav hides, and goes while songs are being picked, whose bar has its own ([PickBar]). It is the
 * page's, so that what floats over the page's list (a Play button, "Go to the playing song") lies over it: a
 * page with something like that places it by itself ([fadesItself]), under that and over the list.
 */
@Composable
internal fun BoxScope.DockFade() {
    val ui = LocalUi.current
    val motion = LocalMotion.current
    val away by animateFloatAsState(if (ui.picking) 1f else 0f, motion.moveTween(260), label = "dockFadeAway")
    val moved: Density.() -> Float = { if (motion.still) 0f else ui.dockHide.value * DOCK_DROP.toPx() }
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(dockHeight() + DOCK_FADE)
            .graphicsLayer {
                alpha = 1f - away
                translationY = moved()
            }
            // Under Reduce motion the mini player stays where it is, and is the lowest bar all the same.
            .dockFade(Ytm.theme, isGlass(), dockFoot(), moved = moved) { ui.dockHide.value },
    )
}

/** The room under the dock's lowest bar: the gap there and the phone's own bar. */
@Composable
internal fun dockFoot(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp

/** Whether the page of this route has things floating over its list, and so its own [DockFade]. */
internal val Route.fadesItself: Boolean
    get() = when (this) {
        is Route.Root -> tab == Tab.Library
        is Route.Album, is Route.Playlist, is Route.Artist, Route.Liked, Route.Downloads, Route.Forgotten, is Route.LocalPlaylist -> true
        else -> false
    }
