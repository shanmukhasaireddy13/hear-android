package io.github.grapedjuice.ytmrs.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How dark the page under a sliding one is when the top page covers it. */
private const val DIM = 0.25f

/** How far the page under a sliding one is to the left when covered, in widths. */
private const val UNDER_SHIFT = 0.3f

/** A finger moving at least this fast (dp/s) toward the inside as it lifts throws the page off. */
private const val FLING_DP = 400f

/**
 * The page slide's curve: it slows all the way, but evenly enough that the move reads (about
 * half the way at 30% of the time), not one that is nearly done in the first frames.
 */
private val PageEase = CubicBezierEasing(0.25f, 0.46f, 0.35f, 1f)

/** How wide the shadow at a sliding page's left edge is. */
private val SHADOW = 14.dp

/**
 * Whether anything of the page this is on can be seen: always for the top one, and for the one kept
 * under it only while pages move or are held by the finger. What moves by itself in a page stands still
 * when not. Now Playing and the sheets don't count.
 */
internal val LocalPageSeen = compositionLocalOf<() -> Boolean> { { true } }

/**
 * The shown tab's pages, with the moves between them, as one slide:
 *
 * - The back gesture (from either edge) moves the page right with the finger, one to one,
 *   (or with the gesture's progress on phones that do not say where the finger is), with a
 *   soft shadow at its left edge. The page under it sits 30% to the left and dimmed,
 *   and comes in as the top page goes. When the system says Back happened the page goes on off
 *   the screen from where it is, keeping its speed, however short the swipe was; when it says
 *   the gesture was called off it springs back. See [BackSwipe].
 * - Back (the button or key, the header's Back, phones without the gesture) slides the page off
 *   to the right over 350 ms; opening a page slides it in from the right over 350 ms.
 * - Back while pages move goes back one more page: the move ends at once and the next starts.
 * - A tab switch fades and rises.
 * - With Reduce motion every one of them is a 200 ms crossfade, and the gesture only fades
 *   the page a little.
 *
 * No page has a background of its own: the app's is behind them all ([PagesBackdrop]) and holds still
 * while they move. So the page under a sliding one is cut off at that page's left edge, or it would
 * show through it, and with Reduce motion it fades as much as the other one does.
 *
 * The page under the top one stays composed (hidden) so the gesture's first frames do not
 * wait for it. Every move is drawn by layers, so a frame of it recomposes nothing. Each page
 * keeps its saved state (scroll and the like) while it is on a stack.
 *
 * Back at a tab's first page is [onRootBack]'s; at Home's it is the system's (out of the app).
 */
@Composable
fun PageHost(nav: Nav, ui: Ui, onRootBack: () -> Unit, content: @Composable (Entry) -> Unit) {
    val holder = rememberSaveableStateHolder()
    val motion = LocalMotion.current
    val focus = LocalFocusManager.current
    val top = nav.top
    var shown by remember { mutableStateOf(top) }
    var leaving by remember { mutableStateOf<Entry?>(null) }
    var mode by remember { mutableStateOf(NavChange.None) }
    // A page change is running.
    var busy by remember { mutableStateOf(false) }
    // How far the top page has slid right, in widths: the finger's travel, or a slide's place.
    val x = remember { Animatable(0f).apply { updateBounds(0f, 1f) } }
    // The crossfades: [enter] for the page coming in, [exit] for the one going.
    val enter = remember { Animatable(1f) }
    val exit = remember { Animatable(1f) }
    // The speed (widths a second) a gesture was let go at, for the slide that finishes it.
    var flung by remember { mutableFloatStateOf(0f) }
    // Where a page still sliding in was when it was sent back.
    var turned by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    // Changes only as a move starts and ends, not with each step of it.
    val underMoves = remember { derivedStateOf { busy || x.value > 0f } }
    val underSeen = remember { { underMoves.value } }
    val topSeen = remember { { true } }
    val scope = rememberCoroutineScope()
    // Every page drawn so far, so the state of those taken off every stack is let go.
    val seen = remember { mutableSetOf<Long>() }

    LaunchedEffect(top.key) {
        if (top.key == shown.key) return@LaunchedEffect
        val old = shown
        val change = nav.change
        val still = motion.still
        mode = change
        leaving = old
        shown = top
        busy = true
        // A page opened from a search field: the field lets go of the keyboard.
        if (change == NavChange.Push) focus.clearFocus()
        try {
            when {
                change == NavChange.Tab -> {
                    exit.snapTo(0f)
                    enter.snapTo(0f)
                    withFrameNanos { }
                    launch { exit.animateTo(1f, motion.fadeTween(120, LinearEasing)) }
                    enter.animateTo(1f, motion.fadeTween(300, ColorEase, delay = 60))
                }
                still && change == NavChange.Push -> {
                    enter.snapTo(0f)
                    withFrameNanos { }
                    enter.animateTo(1f, motion.fadeTween(200, ColorEase))
                }
                still -> {
                    exit.snapTo(0f)
                    exit.animateTo(1f, motion.fadeTween(200, ColorEase))
                }
                change == NavChange.Push -> {
                    // The new page starts off the screen. The frame that first composes and lays it
                    // out is the slow one: let it draw first, so the slide's clock starts after it.
                    x.snapTo(1f)
                    withFrameNanos { }
                    x.animateTo(0f, motion.moveTween(350, PageEase))
                }
                change == NavChange.Gesture -> {
                    // From where the finger let go, at the speed it was moving: no jump.
                    x.animateTo(1f, finishSpec(motion, x.value, flung))
                }
                else -> {
                    // From its place, or from where it had come when it was still sliding in or
                    // springing back.
                    if (turned > 0f) x.snapTo(turned)
                    turned = 0f
                    x.animateTo(1f, motion.moveTween(350, PageEase))
                }
            }
        } finally {
            turned = if (change == NavChange.Push && !still && nav.change == NavChange.Pop) x.value else 0f
            withContext(NonCancellable) {
                // In one go, so no frame shows the page that came back slid off.
                x.snapTo(0f)
                enter.snapTo(1f)
                exit.snapTo(1f)
            }
            leaving = null
            busy = false
            val gone = seen.filter { it != shown.key && !nav.alive(it) }
            for (k in gone) {
                holder.removeState(k)
                seen -= k
            }
        }
    }

    val density = LocalDensity.current
    val swipe = remember { BackSwipe() }
    // The page on its way off since the finger lifted, before the system's word.
    var coast by remember { mutableStateOf<Job?>(null) }
    val back = object : BackEvents {
        override fun started(e: BackEventCompat) = swipe.begin(e.touchX, e.swipeEdge)

        override fun moved(e: BackEventCompat) {
            val move = swipe.move(
                e.touchX, e.progress, e.swipeEdge, System.nanoTime(), width, page = x.value,
                fling = FLING_DP * density.density / width, busy = leaving != null || !nav.canPop, coasts = !motion.still,
                reach = (FULL_DP * density.density / width).coerceAtMost(1f),
            )
            when (move) {
                BackSwipe.Move.None -> {}
                is BackSwipe.Move.Follow -> {
                    coast = null
                    scope.launch { if (move.eased) x.animateTo(move.x, motion.spring(1500f, 1f, 0.0005f)) else x.snapTo(move.x) }
                }
                is BackSwipe.Move.Coast -> coast = scope.launch { x.animateTo(1f, finishSpec(motion, x.value, move.speed)) }
            }
        }

        override fun finished() {
            val end = swipe.finish(System.nanoTime())
            when {
                !nav.canPop -> onRootBack()
                end is BackSwipe.End.Release -> {
                    flung = end.speed
                    nav.pop(gesture = true)
                }
                // The page change goes on from its place and speed.
                end == BackSwipe.End.Coasting -> {
                    flung = x.velocity
                    nav.pop(gesture = true)
                }
                else -> nav.pop()
            }
            coast = null
        }

        override fun cancelled() {
            if (!swipe.cancel()) return
            coast?.cancel()
            coast = null
            scope.launch { settle(x, motion) }
        }
    }
    // Every Back with no sheet, Now Playing or Lyrics open is the pages', also while they move.
    val ours = !ui.nowPlayingOpen && ui.sheet == Sheet.None
    val pageBack = ui.pageBack
    BackHandling(enabled = ours && pageBack == null && (nav.canPop || nav.tab != Tab.Home), back)
    BackHandler(enabled = ours && pageBack != null) { pageBack?.invoke() }
    // Something opened over the page under the finger (a link): the page goes back to its place.
    LaunchedEffect(ours) { if (!ours) back.cancelled() }

    val still = motion.still
    // Right after a pop, before the change starts, the page under the old one is already the top.
    // Right after a push or a tab switch there is none until the change starts.
    val under = when {
        shown.key == top.key -> nav.under
        nav.change == NavChange.Pop || nav.change == NavChange.Gesture -> top
        else -> null
    }

    // The top page: it slides with [x], its shadow at its left edge.
    val topLayer = { alpha: (() -> Float)? ->
        Modifier.graphicsLayer {
            if (!still) translationX = x.value * size.width
            if (alpha != null) this.alpha = alpha()
        }.drawBehind {
            if (!still) {
                val w = SHADOW.toPx()
                drawRect(
                    Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.28f), startX = -w, endX = 0f),
                    topLeft = Offset(-w, 0f),
                    size = Size(w, size.height),
                )
            }
        }
    }
    // The page under it, cut off where the top page begins, and [topAlpha] the other way around when that
    // only fades. Not drawn at all while the top page covers it.
    val underLayer = { topAlpha: (() -> Float)? ->
        Modifier.graphicsLayer {
            val v = x.value
            alpha = if (!busy && v == 0f) 0f else if (topAlpha != null) 1f - topAlpha() else 1f
            if (!still) {
                translationX = -(1f - v) * size.width
                clip = true
            }
        }
    }
    // Inside that cut it is 30% to the left and dimmed while covered, and in place as the top one goes.
    val underShift = if (still) Modifier else Modifier.graphicsLayer { translationX = (1f - x.value) * (1f - UNDER_SHIFT) * size.width }
    val underDim: (() -> Float)? = if (still) null else ({ DIM * (1f - x.value) })

    class Layer(val e: Entry, val mod: Modifier, val onTop: Boolean, val inner: Modifier = Modifier, val dim: (() -> Float)? = null)

    // A page, the one under it, and with Reduce motion how much of the page there is.
    fun MutableList<Layer>.addPair(page: Entry, below: Entry?, alpha: (() -> Float)?) {
        if (below != null) add(Layer(below, underLayer(alpha), false, underShift, underDim))
        add(Layer(page, topLayer(alpha), true))
    }

    // Every page drawn, bottom first.
    val layers = buildList<Layer> {
        val l = leaving
        when {
            l != null && mode == NavChange.Tab -> {
                add(Layer(l, Modifier.graphicsLayer { alpha = 1f - exit.value }, false))
                add(
                    Layer(
                        shown,
                        Modifier.graphicsLayer {
                            val v = enter.value
                            alpha = v
                            if (!still) translationY = (1f - v) * 12.dp.toPx()
                        },
                        true,
                    ),
                )
            }
            l != null && mode == NavChange.Push -> addPair(shown, l, if (still) ({ enter.value }) else null)
            l != null -> addPair(
                l, shown,
                when {
                    !still -> null
                    mode == NavChange.Gesture -> ({ (1f - 0.25f * x.value) * (1f - exit.value) })
                    else -> ({ 1f - exit.value })
                },
            )
            // With Reduce motion the gesture only fades the page a little.
            else -> addPair(shown, under, if (still) ({ 1f - 0.25f * x.value }) else null)
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }) {
        // They are all composed from this one loop, each under its own key, so a page that
        // changes place (top, then under) keeps its state and scroll.
        for (layer in layers) key(layer.e.key) {
            val e = layer.e
            seen += e.key
            Box(
                Modifier.fillMaxSize().then(layer.mod)
                    // The top page takes every touch on it, so none reaches the page under it.
                    .then(if (layer.onTop) Modifier.blockPointers() else Modifier.clearAndSetSemantics { }),
            ) {
                Box(Modifier.fillMaxSize().then(layer.inner)) {
                    CompositionLocalProvider(LocalPageSeen provides if (layer.onTop) topSeen else underSeen) {
                        holder.SaveableStateProvider(e.key) { content(e) }
                    }
                }
                // The page under a sliding one darkens; a layer of its own, so only its alpha changes.
                val dim = layer.dim
                if (dim != null) Box(Modifier.matchParentSize().graphicsLayer { alpha = dim() }.background(Color.Black))
            }
        }
    }
}

/**
 * The slide that finishes a back gesture: from [from] (widths) off the screen, starting at
 * [speed] (widths a second), so the page goes on from the finger without a jump in its speed
 * (a slow release picks up speed first), and slowing to a stop at the edge. At most 280 ms,
 * sooner when flung fast.
 */
private fun finishSpec(motion: Motion, from: Float, speed: Float): FiniteAnimationSpec<Float> {
    val left = (1f - from).coerceAtLeast(0.001f)
    var ms = motion.move(280).toFloat()
    // The curve's starting slope that matches the finger's speed: distance per duration.
    var slope = speed.coerceAtLeast(0f) * (ms / 1000f) / left
    if (slope > 3f) {
        ms = (3f * left / speed * 1000f).coerceAtLeast(motion.move(120).toFloat())
        slope = speed * (ms / 1000f) / left
    }
    slope = slope.coerceIn(0.3f, 3f)
    val a = minOf(0.3f, 1f / slope)
    return tween(ms.toInt(), easing = CubicBezierEasing(a, a * slope, 0.4f, 1f))
}

/** A called-off gesture: the page springs back into place, without overshooting. */
private suspend fun settle(x: Animatable<Float, AnimationVector1D>, motion: Motion) {
    x.animateTo(0f, if (motion.still) motion.fadeTween(150, ColorEase) else motion.spring(600f, 1f, 0.0005f))
}
