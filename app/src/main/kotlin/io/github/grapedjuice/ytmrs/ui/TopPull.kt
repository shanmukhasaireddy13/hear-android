package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.withoutEventHandling
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Dragging down past the top of a page with a big cover, as plain numbers. [travel] is how far the finger has gone past
 * the top, the pull how far the page has come down for it, both in px; [height] is the list's own.
 */
internal object PullMath {
    /** How much of the finger's way the page follows at first; less and less after that. */
    private const val BAND = 0.55f

    /** The spring that takes the page back. It never bounces. */
    const val STIFFNESS = 380f

    /** The most speed the page starts back with, in dp a second. */
    const val MOST_SPEED = 600f

    /** A pull smaller than this, in dp, can't be seen: it no longer takes the next tap for itself. */
    const val SEEN = 2f

    fun pull(travel: Float, height: Float): Float =
        if (travel <= 0f || height <= 0f) 0f else (1f - 1f / (travel * BAND / height + 1f)) * height

    /** The other way round: the travel a [pull] is as far as. */
    fun travel(pull: Float, height: Float): Float {
        if (pull <= 0f || height <= 0f) return 0f
        // The pull only gets near the height, never to it.
        val p = pull.coerceAtMost(height * 0.999f)
        return height * p / (BAND * (height - p))
    }

    /**
     * The speed the page starts back with when the finger leaves at [finger] px a second (down is positive): what the
     * page itself was doing, at most [most] on the way down, and never so fast on the way up that it would pass the top.
     * [omega] is the spring's own speed, the square root of its stiffness.
     */
    fun startSpeed(finger: Float, pull: Float, height: Float, omega: Float, most: Float): Float {
        if (pull <= 0f || height <= 0f) return 0f
        val band = travel(pull, height) * BAND / height + 1f
        return (finger * BAND / (band * band)).coerceIn(-omega * pull, most)
    }
}

/**
 * What a page with a big cover does instead of the phone's stretch at its top: a drag down brings the whole page with it
 * and the cover grows ([growsWith]), and on letting go it all goes back. The list's end is left to [platform].
 */
internal class TopPull(
    private val height: () -> Float,
    val platform: OverscrollEffect?,
    private val scope: CoroutineScope,
    private val motion: () -> Motion,
    /** Px in a dp. */
    private val density: Float,
) : OverscrollEffect {
    private val pulled = mutableFloatStateOf(0f)

    /** How far down the page is, in px; 0 at rest. Read it only where a layer or a drawing is made, so that nothing is composed again. */
    val at: Float get() = pulled.floatValue

    private var settle: Job? = null

    // What the drag at hand came with, and one function for all of them: nothing new is made for every frame of a scroll.
    private var from = NestedScrollSource.UserInput
    private var scroll: (Offset) -> Offset = { it }
    private val scrollAndPull: (Offset) -> Offset = { delta ->
        val used = scroll(delta)
        val left = delta.y - used.y
        // What a finger drags past the top is ours, so the phone's stretch never sees it. A fling stops there as it did.
        if (left > 0f && from == NestedScrollSource.UserInput) {
            pullBy(left)
            Offset(used.x, delta.y)
        } else {
            used
        }
    }

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        var undone = 0f
        if (source == NestedScrollSource.UserInput) {
            // Caught on its way back: the finger has it from where it is, even one that doesn't move (its drag starts at nothing).
            settle?.cancel()
            // Going back up takes the pull back first, and only then scrolls.
            if (delta.y < 0f && at > 0f) {
                val h = height()
                val left = PullMath.travel(at, h) + delta.y
                if (left > 0f) {
                    pulled.floatValue = PullMath.pull(left, h)
                    return Offset(0f, delta.y)
                }
                pulled.floatValue = 0f
                undone = delta.y - left
            }
        }
        from = source
        scroll = performScroll
        val rest = Offset(delta.x, delta.y - undone)
        val used = platform?.applyToScroll(rest, source, scrollAndPull) ?: scrollAndPull(rest)
        return Offset(used.x, used.y + undone)
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        if (at > 0f) {
            // Let go while pulled: no fling, the page only goes back.
            release(velocity.y)
            if (platform != null) platform.applyToFling(Velocity.Zero, performFling) else performFling(Velocity.Zero)
            return
        }
        if (platform == null) {
            performFling(velocity)
            return
        }
        platform.applyToFling(velocity) { v ->
            val used = performFling(v)
            // A fling that hits the top doesn't stretch the cover: its speed counts as used up.
            if (v.y - used.y > 0f) Velocity(used.x, v.y) else used
        }
    }

    // While this says so, a finger coming down takes hold of the list and taps nothing: not for the tail that can't be seen.
    override val isInProgress: Boolean get() = platform?.isInProgress == true || at > PullMath.SEEN * density

    // Only drawn lower, not placed lower: the list itself must stay where it is under the finger.
    override val node: DelegatableNode = object : Modifier.Node(), DrawModifierNode {
        override fun ContentDrawScope.draw() {
            val down = at
            if (down > 0f) translate(top = down) { this@draw.drawContent() } else drawContent()
        }
    }

    /** Goes back if nothing has seen to it: a drag taken away, or a list that became too short to scroll. */
    fun letGo() {
        if (at > 0f && settle?.isActive != true) release(0f)
    }

    /** At rest, at once. */
    fun reset() {
        settle?.cancel()
        pulled.floatValue = 0f
    }

    private fun pullBy(travel: Float) {
        if (motion().still) return
        val h = height()
        pulled.floatValue = PullMath.pull(PullMath.travel(at, h) + travel, h)
    }

    private fun release(finger: Float) {
        settle?.cancel()
        val m = motion()
        if (m.still) {
            pulled.floatValue = 0f
            return
        }
        // Slowed as the spring itself is ([Motion.spring]).
        val speed = PullMath.startSpeed(finger, at, height(), sqrt(PullMath.STIFFNESS) / m.dm, PullMath.MOST_SPEED * density / m.dm)
        settle = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            animate(at, 0f, speed, m.spring(PullMath.STIFFNESS, 1f, 0.5f)) { value, _ -> pulled.floatValue = value.coerceAtLeast(0f) }
            pulled.floatValue = 0f
        }
    }
}

/** The [TopPull] of the page whose list is [list]. */
@Composable
internal fun rememberTopPull(list: LazyListState): TopPull {
    val platform = rememberOverscrollEffect()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val still = LocalMotion.current.still
    val motion = rememberUpdatedState(LocalMotion.current)
    val pull = remember(list, platform, scope, density) {
        TopPull({ list.layoutInfo.viewportSize.height.toFloat() }, platform, scope, { motion.value }, density)
    }
    LaunchedEffect(pull) { snapshotFlow { !list.isScrollInProgress && pull.at > 0f }.collect { if (it) pull.letGo() } }
    LaunchedEffect(pull, still) { if (still) pull.reset() }
    return pull
}

/** For a cover [height] tall in a list with [pull]: it grows as one from the middle of its top, which stays at the top of the screen. */
internal fun Modifier.growsWith(pull: TopPull, height: Dp): Modifier = graphicsLayer {
    val p = pull.at
    if (p > 0f) {
        val s = 1f + p / height.toPx()
        translationY = -p
        scaleX = s
        scaleY = s
        transformOrigin = TransformOrigin(0.5f, 0f)
    }
}

/** The list of a page with a big cover: [pull] at its top, the phone's own stretch at its end. */
@Composable
internal fun PulledList(list: LazyListState, pull: TopPull, content: LazyListScope.() -> Unit) {
    // The stretch is drawn here; what it hears, it hears through [pull].
    val stretch = remember(pull) { pull.platform?.withoutEventHandling() }
    LazyColumn(
        state = list, modifier = Modifier.underGlass().overscroll(stretch).fillMaxSize(), contentPadding = pageEndPadding(),
        overscrollEffect = pull, content = content,
    )
}
