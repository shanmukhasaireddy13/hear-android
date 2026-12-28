package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.dropShadow
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.floatingGlass
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.material.MaterialPull
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** How far the finger goes for the puck to come all the way: let go there, and Home refreshes. */
private val REACH = 120.dp

/** Where the puck comes from, over its place. */
private val ABOVE = 56.dp

/** Its place under the status bar: just below the header. */
private val TOP = 86.dp

/** Room around it for its shadow, which fading would cut off. */
private val ROOM = 28.dp

private val RefreshMark = icon("refresh_bold", "M20 12a8 8 0 1 1-2.3-5.7L20 8.5", "M20 3.5v5h-5", width = 2.4f)

/** A pull on a list that is at its top already, [reach] pixels long. */
internal class Pull(private val reach: Float) {
    private var pulled by mutableFloatStateOf(0f)

    /** From 0, nothing pulled, to 1, all the way. */
    val at: Float get() = (pulled / reach).coerceAtMost(1f)

    /** Let go now, it refreshes. */
    val ready: Boolean get() = pulled >= reach

    /**
     * The finger went [dy] pixels, down being more than 0. What of that was for the pull: all of it
     * on the way down, and up again as much as was pulled. Past the end there is some slack, so
     * that a finger that trembles as it lets go still refreshes.
     */
    fun drag(dy: Float): Float {
        val was = pulled
        pulled = (was + dy).coerceIn(0f, reach * 1.25f)
        return if (dy > 0f) dy else pulled - was
    }

    /** Puts it [at] a place, without a finger. */
    fun put(at: Float) {
        pulled = at * reach
    }
}

/**
 * [content], a list, with a pull at its top that asks for it again ([refresh], which says whether
 * it does). A round puck follows the finger down and turns while the list is [refreshing]; the
 * list itself stays as it is. With Reduce motion the puck only fades.
 */
@Composable
internal fun PullToRefresh(enabled: Boolean, refreshing: StateFlow<Boolean>, refresh: () -> Boolean, content: @Composable () -> Unit) {
    val motion = LocalMotion.current
    val still = motion.still
    val style = LocalSpec.current.style
    val scope = rememberCoroutineScope()
    val reach = with(LocalDensity.current) { REACH.toPx() }
    val pull = remember(reach) { Pull(reach) }
    val busy by refreshing.collectAsState()
    // Counts up as a pull is let go of: one that is over before the screen knew of it goes away too.
    var asked by remember { mutableIntStateOf(0) }
    val leave = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }
    val on by rememberUpdatedState(enabled)
    val ask by rememberUpdatedState(refresh)
    val moves by rememberUpdatedState(motion)
    val touch = remember(pull, refreshing) {
        object : NestedScrollConnection {
            private var back: Job? = null

            /** The puck is the finger's to move: not while the list refreshes, nor as it goes away after that. */
            private val free: Boolean get() = !refreshing.value && !leave.isRunning

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f && pull.at > 0f && source == NestedScrollSource.UserInput && free) take(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f && on && source == NestedScrollSource.UserInput && free) take(available.y) else Offset.Zero

            private fun take(dy: Float): Offset {
                back?.cancel()
                return Offset(0f, pull.drag(dy))
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.at == 0f || !free) return Velocity.Zero
                if (pull.ready && ask()) {
                    asked++
                } else {
                    back?.cancel()
                    back = scope.launch { animate(pull.at, 0f, animationSpec = if (moves.still) moves.fadeTween(150) else moves.moveTween(220)) { v, _ -> pull.put(v) } }
                }
                return Velocity(0f, available.y.coerceAtLeast(0f))
            }
        }
    }
    LaunchedEffect(busy, asked, pull) {
        if (refreshing.value) {
            pull.put(1f)
            leave.snapTo(0f)
            // Material's mark moves by itself.
            while (!still && style != LookStyle.Material) {
                turn.snapTo(0f)
                turn.animateTo(360f, tween(900, easing = LinearEasing))
            }
        } else if (pull.at > 0f) {
            leave.animateTo(1f, motion.fadeTween(200, EaseOut))
            pull.put(0f)
            leave.snapTo(0f)
            turn.snapTo(0f)
        }
    }
    val out by remember(pull) { derivedStateOf { pull.at > 0f } }
    Box(Modifier.fillMaxSize().nestedScroll(touch)) {
        content()
        if (out) {
            Box(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = TOP - ROOM)
                    .graphicsLayer {
                        alpha = pull.at * (1f - leave.value)
                        if (!still) {
                            val s = 1f - 0.4f * leave.value
                            scaleX = s
                            scaleY = s
                            translationY = (pull.at - 1f) * ABOVE.toPx()
                        }
                    }
                    .padding(ROOM),
            ) {
                if (style == LookStyle.Material) {
                    val words = stringResource(R.string.loading)
                    MaterialPull(busy, { pull.at.coerceIn(0f, 1f) }, Modifier.clearAndSetSemantics {
                        if (busy) {
                            contentDescription = words
                            liveRegion = LiveRegionMode.Polite
                        }
                    })
                    return@Box
                }
                val puck = if (style == LookStyle.Glass) {
                    Modifier.floatingGlass(CircleShape)
                } else {
                    Modifier.dropShadow(CircleShape, Shadow(radius = 20.dp, spread = (-6).dp, color = Ytm.shadow(0.6f), offset = DpOffset(0.dp, 8.dp)))
                        .background(Ytm.menu, CircleShape).border(1.dp, Ytm.line, CircleShape)
                }
                Box(
                    Modifier.size(40.dp).then(puck)
                        .semantics { if (busy) liveRegion = LiveRegionMode.Polite },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        RefreshMark, contentDescription = if (busy) stringResource(R.string.loading) else null, tint = Ytm.accentText,
                        modifier = Modifier.size(20.dp).graphicsLayer { if (!still) rotationZ = (pull.at - 1f) * 180f + turn.value },
                    )
                }
            }
        }
    }
}
