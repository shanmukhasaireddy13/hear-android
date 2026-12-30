package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a long list is and where its handle takes it, in items: a part of one is a fraction. */
internal object Flight {
    /** A list with fewer items than this needs no handle. */
    const val LONG = 50

    /** How far down a list of [total] items is, 0 to 1: its top is at item [at], and [fits] of them are on the screen. */
    fun share(at: Float, fits: Float, total: Int): Float {
        val room = total - fits
        return if (room <= 0f) 0f else (at / room).coerceIn(0f, 1f)
    }

    /** The item at the top of the screen when the list is [share] of the way down. */
    fun at(share: Float, fits: Float, total: Int): Float = share.coerceIn(0f, 1f) * (total - fits).coerceAtLeast(0f)

    /** What [name] is under: its first letter without accents, or # for a number, a sign or no name. */
    fun letter(name: String?): String {
        val s = SongList.fold(name.orEmpty()).trim()
        if (s.isEmpty()) return "#"
        val first = s.codePointAt(0)
        return if (Character.isLetter(first)) String(Character.toChars(first)).uppercase() else "#"
    }
}

/** How many items the screen holds, over the room left for the dock. */
private fun LazyListState.fits(): Float {
    val info = layoutInfo
    val end = info.viewportEndOffset - info.afterContentPadding
    var n = 0f
    for (item in info.visibleItemsInfo) {
        if (item.size > 0) n += ((minOf(item.offset + item.size, end) - maxOf(item.offset, 0)).toFloat() / item.size).coerceIn(0f, 1f)
    }
    return n
}

private fun LazyListState.share(): Float {
    val first = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.size ?: 0
    val part = if (first > 0) firstVisibleItemScrollOffset.toFloat() / first else 0f
    return Flight.share(firstVisibleItemIndex + part, fits(), layoutInfo.totalItemsCount)
}

private fun LazyListState.flyTo(share: Float) {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return
    val at = Flight.at(share, fits(), info.totalItemsCount)
    val index = at.toInt().coerceIn(0, info.totalItemsCount - 1)
    // One that isn't on the screen is taken to be as tall as the last that is.
    val size = (info.visibleItemsInfo.firstOrNull { it.index == index } ?: info.visibleItemsInfo.lastOrNull())?.size ?: 0
    requestScrollToItem(index, ((at - index) * size).roundToInt().coerceAtLeast(0))
}

/** The box a finger holds the handle by, and what is drawn in it. */
private val GRIP_WIDTH = 48.dp
private val GRIP_HEIGHT = 56.dp

/**
 * The handle at the right edge of a long list: it shows while the list moves and a moment after,
 * and dragging it flies through the list, with a bubble saying the letter it is at ([letter] of
 * the item there; none where the order isn't by a name). It goes between [top] and [bottom].
 *
 * The edge stays the list's: a tap reaches the row under the handle and its menu button, a drag
 * beside the handle scrolls, and only the handle's own box is kept from the system's back swipe,
 * for as long as it shows. A direct child of the page's box, over the list.
 */
@Composable
internal fun BoxScope.FlyHandle(list: LazyListState, top: Dp, bottom: Dp, letter: ((Int) -> String?)?) {
    val long by remember(list) { derivedStateOf { list.layoutInfo.totalItemsCount >= Flight.LONG } }
    if (!long) return
    val motion = LocalMotion.current
    var held by remember { mutableStateOf(false) }
    // Where the finger has it. The list goes by whole pixels of rows, so it is not read back while held.
    var share by remember { mutableFloatStateOf(0f) }
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress || held }.collectLatest { moves ->
            if (!moves) delay(LINGER_MS)
            awake = moves
        }
    }
    val alpha = animateFloatAsState(if (awake) 1f else 0f, motion.fadeTween(if (awake) 180 else 300), label = "fly")
    var track by remember { mutableIntStateOf(0) }
    val gripPx = with(LocalDensity.current) { GRIP_HEIGHT.roundToPx() }
    val y = { ((track - gripPx).coerceAtLeast(0) * (if (held) share else list.share())).roundToInt() }
    Box(
        Modifier.align(Alignment.TopEnd).padding(top = top, bottom = bottom).fillMaxHeight().width(GRIP_WIDTH)
            .onSizeChanged { track = it.height }
            .sharedTouches(list) {
                awaitEachGesture {
                    // In the first pass all through: in the main one the list hears of a move before this does, and takes it.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val at = y()
                    if (alpha.value < 0.05f || down.position.y < at || down.position.y > at + gripPx) return@awaitEachGesture
                    // A list on the move would take the finger as it lands, so the handle does. From one
                    // that stands still nothing is taken until the finger moves up or down.
                    val moving = list.isScrollInProgress
                    if (moving) down.consume() else if (!goesUpOrDown(down.id)) return@awaitEachGesture
                    share = list.share()
                    held = true
                    try {
                        if (moving) list.flyTo(share)
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            val moved = change.positionChange().y
                            change.consume()
                            if (!change.pressed) break
                            val room = size.height - gripPx
                            if (room > 0) share = (share + moved / room).coerceIn(0f, 1f)
                            list.flyTo(share)
                        }
                    } finally {
                        held = false
                    }
                }
            },
    ) {
        val width by animateDpAsState(if (held) 14.dp else 10.dp, motion.moveTween(140, LinearOutSlowInEasing), label = "flyWidth")
        val strength by animateFloatAsState(if (held) 0.85f else 0.6f, motion.fadeTween(140, LinearOutSlowInEasing), label = "flyStrength")
        Box(
            Modifier.offset { IntOffset(0, y()) }.size(GRIP_WIDTH, GRIP_HEIGHT)
                .then(if (awake) Modifier.systemGestureExclusion() else Modifier)
                .graphicsLayer { this.alpha = alpha.value * strength }
                .padding(end = 6.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(Modifier.width(width).height(44.dp).background(Ytm.accent, Ytm.corners.thumb(7)))
        }
    }
    Bubble(list, top, held, letter) { y() }
}

/** Waits for the finger [id] to move up or down, and takes that move; false when it lifted, or what is under this used it. */
private suspend fun AwaitPointerEventScope.goesUpOrDown(id: PointerId): Boolean {
    var y = 0f
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id } ?: return false
        if (!change.pressed || change.isConsumed) return false
        y += change.positionChange().y
        if (abs(y) >= viewConfiguration.touchSlop) {
            change.consume()
            return true
        }
        // A row swiped sideways, or held.
        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == id && it.isConsumed }) return false
    }
}

/** How long the handle stays once the list stands still. */
private const val LINGER_MS = 1500L

/** The letter the list is at, beside the handle while it is held. */
@Composable
private fun BoxScope.Bubble(list: LazyListState, top: Dp, held: Boolean, letter: ((Int) -> String?)?, y: () -> Int) {
    val motion = LocalMotion.current
    val name by rememberUpdatedState(letter)
    val topPx = with(LocalDensity.current) { top.roundToPx() }
    // Of the first row that isn't under the header.
    val now by remember(list, topPx, held) {
        derivedStateOf { if (held) list.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size / 2 > topPx }?.let { name?.invoke(it.index) } else null }
    }
    val said = now
    val up = held && said != null
    val alpha by animateFloatAsState(if (up) 1f else 0f, motion.fadeTween(if (up) 140 else 160, LinearOutSlowInEasing), label = "bubble")
    val grown by animateFloatAsState(if (up) 1f else 0f, motion.moveTween(140, LinearOutSlowInEasing), label = "bubbleSize")
    // The last one stays in it as it fades.
    val last = remember { arrayOf("") }
    if (said != null) last[0] = said
    if (alpha == 0f && !up) return
    Box(
        Modifier.align(Alignment.TopEnd).padding(top = top + (GRIP_HEIGHT - BUBBLE) / 2, end = 56.dp).offset { IntOffset(0, y()) }.size(BUBBLE)
            .graphicsLayer {
                this.alpha = alpha
                val s = 0.8f + 0.2f * grown
                scaleX = s
                scaleY = s
            }
            .background(Ytm.accent, Ytm.corners.thumb(12)),
        contentAlignment = Alignment.Center,
    ) {
        Text(last[0], color = Ytm.onAccent, style = tight(26.sp, FontWeight.ExtraBold), maxLines = 1)
    }
}

private val BUBBLE = 52.dp

/**
 * Touches handled by [handler], and seen by what is drawn under this too. Other touch handling
 * keeps what lies under its whole box from a touch, whether it uses it or not; here only what
 * [handler] consumes is taken. It has to be on a direct child of the box both are in, as the
 * touch is shared between brothers. A new [handler] is only used with a new [key].
 */
internal fun Modifier.sharedTouches(key: Any, handler: PointerInputEventHandler): Modifier = this then SharedTouches(key, handler)

private class SharedTouches(private val key: Any, private val handler: PointerInputEventHandler) : ModifierNodeElement<SharedTouchesNode>() {
    override fun create() = SharedTouchesNode(key, handler)

    override fun update(node: SharedTouchesNode) = node.update(key, handler)

    override fun equals(other: Any?) = other is SharedTouches && other.key == key

    override fun hashCode() = key.hashCode()

    override fun InspectorInfo.inspectableProperties() {
        name = "sharedTouches"
    }
}

private class SharedTouchesNode(private var key: Any, handler: PointerInputEventHandler) : DelegatingNode(), PointerInputModifierNode {
    private val touches = delegate(SuspendingPointerInputModifierNode(handler))

    fun update(key: Any, handler: PointerInputEventHandler) {
        if (this.key == key) return
        this.key = key
        touches.pointerInputEventHandler = handler
    }

    override fun sharePointerInputWithSiblings() = true

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = touches.onPointerEvent(pointerEvent, pass, bounds)

    override fun onCancelPointerInput() = touches.onCancelPointerInput()
}
