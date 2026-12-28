package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.glass.FILLED
import io.github.grapedjuice.ytmrs.ui.glass.GlassKind
import io.github.grapedjuice.ytmrs.ui.glass.glass
import io.github.grapedjuice.ytmrs.ui.glass.glassOverPage
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Which way the playing song's row is from what can be seen of its list. */
internal enum class Toward { Here, Up, Down }

/** The sums of going to a row that is somewhere else in a list. */
internal object RowTrip {
    /** Lists with fewer songs than this show the playing one soon enough. */
    const val MIN_ROWS = 20

    /** How many rows short of one far away the list lands, to go the rest of the way in one glide: about a screen each way. */
    private const val SHORT_DOWN = 14
    private const val SHORT_UP = 5

    /** The item to land on before gliding to [item], when that is too far from the shown ones ([first] to [last]) to pass every row; null when it isn't. */
    fun landing(item: Int, first: Int, last: Int): Int? = when {
        item > last + SHORT_DOWN -> item - SHORT_DOWN
        item < first - SHORT_UP -> item + SHORT_UP
        else -> null
    }

    /** Where the top of [item] is, as far as can be told from a shown item [near] ([size] high, at [offset]) with rows [row] high between them. */
    fun offset(item: Int, near: Int, offset: Int, size: Int, row: Int): Int = when {
        item > near -> offset + size + (item - near - 1) * row
        else -> offset - (near - item) * row
    }

    /** Which way a row is with its middle at [middle], where [top] to [bottom] can be seen. */
    fun toward(middle: Int, top: Int, bottom: Int): Toward = if (middle < top) Toward.Up else if (middle > bottom) Toward.Down else Toward.Here
}

/** The row that was gone to lights up for a moment. */
@Stable
internal class RowGlow {
    var row by mutableIntStateOf(-1)
        private set
    val light = Animatable(0f)

    suspend fun pulse(row: Int, motion: Motion) {
        this.row = row
        try {
            light.snapTo(0f)
            light.animateTo(1f, motion.fadeTween(270))
            // With fades off it just stands there for as long.
            if (motion.fm == 0f) delay(600)
            light.animateTo(0f, motion.fadeTween(630))
        } finally {
            this.row = -1
        }
    }
}

/** The light behind a [row]'s content, when it is the one [glow] is on. */
@Composable
internal fun BoxScope.Glow(glow: RowGlow, row: Int) {
    if (glow.row != row) return
    Box(
        Modifier.matchParentSize().padding(horizontal = 8.dp, vertical = 3.dp).graphicsLayer { alpha = glow.light.value }
            .background(Ytm.accentSoft, Ytm.corners.panel(16)),
    )
}

/** Where [item]'s row is from what is seen between [top] and [bottom], which are covered. */
private fun LazyListState.wayTo(item: Int, top: Int, bottom: Int): Toward {
    val shown = layoutInfo.visibleItemsInfo
    if (item < 0 || shown.isEmpty()) return Toward.Here
    val row = shown.firstOrNull { it.index == item }
    return when {
        row != null -> RowTrip.toward(row.offset + row.size / 2, layoutInfo.viewportStartOffset + top, layoutInfo.viewportEndOffset - bottom)
        item < shown.first().index -> Toward.Up
        else -> Toward.Down
    }
}

/** Glides to [item], one of the [rows], and leaves it in the middle of what is seen between [top] and [bottom]. */
private suspend fun LazyListState.glideTo(item: Int, rows: IntRange, rowPx: Int, top: Int, bottom: Int, motion: Motion) {
    val from = layoutInfo.viewportStartOffset + top
    val room = layoutInfo.viewportEndOffset - bottom - from
    fun row() = layoutInfo.visibleItemsInfo.firstOrNull { it.index in rows }?.size ?: rowPx
    if (motion.still) return scrollToItem(item, -(from + (room - row()) / 2))
    val shown = layoutInfo.visibleItemsInfo
    if (shown.isEmpty()) return
    RowTrip.landing(item, shown.first().index, shown.last().index)?.let { scrollToItem(it) }
    val near = layoutInfo.visibleItemsInfo.minByOrNull { abs(it.index - item) } ?: return
    val row = row()
    val at = RowTrip.offset(item, near.index, near.offset, near.size, row)
    animateScrollBy((at - from - (room - row) / 2).toFloat(), motion.moveTween(520))
}

/**
 * "Go to the playing song", over the mini player, while that song's row is somewhere else in a
 * long list: a tap glides there and its row lights up ([glow], by its number [row]). [rows] are
 * the list's items that are songs, and the [at]th of them plays (-1: none does). What is above
 * [top] is under the header. [onShown] hears when it comes and goes.
 */
@Composable
internal fun BoxScope.GoToPlaying(list: LazyListState, rows: IntRange, at: Int, row: Int, glow: RowGlow, top: Dp, show: Boolean, onShown: (Boolean) -> Unit) {
    val ui = LocalUi.current
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val topPx = with(density) { top.roundToPx() }
    val dockPx = with(density) { dockHeight().roundToPx() }
    val rowPx = with(density) { 64.dp.roundToPx() }
    val item = if (at >= 0 && rows.last - rows.first + 1 >= RowTrip.MIN_ROWS) rows.first + at else -1
    val toward by remember(list, item, topPx, dockPx) { derivedStateOf { list.wayTo(item, topPx, dockPx) } }
    var going by remember { mutableStateOf(false) }
    val shown = show && !going && toward != Toward.Here
    val heard by rememberUpdatedState(onShown)
    LaunchedEffect(shown) { heard(shown) }
    DisposableEffect(Unit) { onDispose { heard(false) } }
    val a = animateFloatAsState(if (shown) 1f else 0f, motion.fadeTween(if (shown) 200 else 160, ColorEase), label = "goto")
    val m by animateFloatAsState(if (shown) 1f else 0f, motion.moveTween(260), label = "gotoY")
    // The way it points stays as it was while it fades.
    val way = remember { arrayOf(Toward.Down) }
    if (shown) way[0] = toward
    val turn = if (way[0] == Toward.Up) 180f else 0f
    if (!a.shows() && !shown) return
    // Drawn 36 tall, taps land in 48; the press shows on the drawn pill.
    val press = remember { MutableInteractionSource() }
    val shape = Ytm.corners.button(18)
    Box(
        Modifier.align(Alignment.BottomCenter).padding(bottom = dockHeight() + 10.dp).besideFloatingPlay()
            .graphicsLayer {
                alpha = a.value
                // It rides down with the mini player when the nav hides.
                val drop = if (motion.still) 0f else ui.dockHide.value * DOCK_DROP.toPx()
                translationY = (1f - m) * 10.dp.toPx() + drop
            }
            .minTouchTarget()
            .clickable(interactionSource = press, indication = null, enabled = shown, role = Role.Button) {
                going = true
                scope.launch {
                    try {
                        list.glideTo(item, rows, rowPx, topPx, dockPx, motion)
                    } finally {
                        going = false
                    }
                    glow.pulse(row, motion)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 36.dp)
                .then(
                    if (isGlass()) {
                        Modifier.glass(shape, GlassKind.Button, source = glassOverPage(), strength = FILLED, press = press) { it.accent }
                    } else {
                        Modifier.dropShadow(shape, Shadow(radius = 24.dp, spread = (-8).dp, color = Ytm.shadow(0.55f), offset = DpOffset(0.dp, 10.dp)))
                            .clip(shape).background(Ytm.accent)
                    },
                )
                .indication(press, LocalIndication.current).padding(start = 10.dp, end = 15.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(PointDown, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = turn })
            Text(
                stringResource(R.string.go_to_playing), color = Ytm.onAccent, style = tight(13.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

private val PointDown = icon("point_down", "M6 9l6 6 6-6", width = 2.6f)

/** In the middle of the page's width, or as near to it as leaves the floating Play at the right end free. */
private fun Modifier.besideFloatingPlay(): Modifier = layout { measurable, c ->
    val side = 16.dp.roundToPx()
    val end = 72.dp.roundToPx()
    val p = measurable.measure(Constraints(maxWidth = (c.maxWidth - side - end).coerceAtLeast(0)))
    layout(c.maxWidth, p.height) { p.place(minOf((c.maxWidth - p.width) / 2, c.maxWidth - end - p.width).coerceAtLeast(side), 0) }
}
