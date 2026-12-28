package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toTrack
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val RowHeight = 64.dp

/**
 * Up next: the songs already played, dimmed, what plays now, "Added by you" (always plays first;
 * drag the grip to reorder), then the rest of the list and its autoplay, with the autoplay switch. It
 * opens at the last played songs, and the earlier ones are above. Swipe a row right to
 * play it next or left to remove it (both with Undo), tap it to play it, long-press it for its menu.
 */
@Composable
internal fun ColumnScope.UpNext(ui: Ui, state: PlayerState, queue: QueueView, modifier: Modifier) {
    val player = ui.player
    val autoplay by player.autoplay.collectAsState()
    val source by player.source.collectAsState()
    val jam by player.jam.state.collectAsState()
    // A computer's queue: one list, all of it to move and take out, with autoplay its own business.
    val computer = state.computer
    val density = LocalDensity.current
    // A row is 64, or taller with large text: measured from the rows themselves.
    var measuredRow by remember { mutableFloatStateOf(0f) }
    val rowPx = if (measuredRow > 0f) measuredRow else with(density) { RowHeight.toPx() }
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()

    // Reordering: which added song is lifted, and how far it has moved.
    var lifted by remember { mutableIntStateOf(-1) }
    var liftDy by remember { mutableFloatStateOf(0f) }
    val settle = remember { Animatable(0f) }
    LaunchedEffect(queue) {
        lifted = -1
        liftDy = 0f
    }
    val userCount by rememberUpdatedState(queue.user.size)
    // Where the lifted song would land; read when needed, so the gesture's callbacks see it now.
    fun targetSlot(): Int = if (lifted >= 0) (lifted + (liftDy / rowPx).roundToInt()).coerceIn(0, (userCount - 1).coerceAtLeast(0)) else -1
    // The same for the rows, which are composed again when it changes and not as the finger moves.
    val landing by remember(rowPx, userCount) { derivedStateOf { targetSlot() } }

    Column(modifier.padding(start = 20.dp, end = 12.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.up_next), color = Ytm.text, style = sheetHeading(24, letterSpacing = -0.03f))
                val from = computer?.let { stringResource(R.string.playing_on_name, it.name) } ?: source?.let { stringResource(R.string.playing_from_name, it.name) }
                val toCome = remember(state.repeatMode, state.computer?.id, state.queueSize, queue, autoplay, jam.guest) { lengthsToCome(state, queue, autoplay, jam.guest) }
                QueueFrom(ui, state, from, toCome)
            }
            IconButton(Icons.Close, stringResource(R.string.close_queue), onClick = ui::closeSheet)
        }
        if (jam.active) {
            // In a jam: the room's queue. The host keeps it in order here; a guest sees it.
            Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                QueueButton(Icons.Users, stringResource(R.string.jam_in_a_jam), on = true) { ui.openJam() }
                if (jam.host) OrderChips(ui, jam)
                if (queue.current != null) QueueButton(Icons.PlaylistAdd, stringResource(R.string.save_queue), on = false) { ui.saveQueue(queue) }
            }
        } else Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QueueButton(Icons.ShuffleL, stringResource(R.string.shuffle), on = state.shuffle) { player.toggleShuffle() }
            if (queue.current != null) QueueButton(Icons.PlaylistAdd, stringResource(R.string.save_queue), on = false) { ui.saveQueue(queue) }
            if (queue.user.isNotEmpty() && computer == null) {
                QueueButton(Icons.ListX, stringResource(R.string.clear), on = false) {
                    val removed = player.clearAdded()
                    if (removed.isNotEmpty()) ui.toast(ui.string(R.string.toast_cleared), { player.restoreAll(removed) })
                }
            }
            queue.current?.let { cur -> QueueButton(Icons.Disc, stringResource(R.string.related), on = false) { ui.openRelated(cur.item.toTrack()) } }
        }
    }
    // Rows keep their key while the list changes around them (a song's id and which copy of
    // it this is), so they slide to their new places and fade in and out (320 ms).
    val playedKeys = remember(queue.played) { stableKeys("p", queue.played) }
    val userKeys = remember(queue.user) { stableKeys("u", queue.user) }
    val restKeys = remember(queue.rest) { stableKeys("r", queue.rest) }
    // The rows there when the sheet opened; any row after that is new and slides in from the left.
    val known = remember { (userKeys + restKeys).toMutableSet() }
    val reordering = lifted >= 0
    val place = if (reordering) null else motion.moveTween<IntOffset>(320, Settle)
    // It opens with the last played songs in view and stays there as songs go by, until it is scrolled.
    val list = rememberLazyListState(opensAt(queue.played.size))
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var scrolled by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) scrolled = true }
    LaunchedEffect(queue.played) {
        if (scrolled) return@LaunchedEffect
        val at = opensAt(queue.played.size)
        if (motion.still) list.scrollToItem(at) else list.animateScrollToItem(at)
    }
    LazyColumn(
        Modifier.fillMaxWidth().weight(1f),
        state = list,
        contentPadding = PaddingValues(bottom = sheetBottom() + 20.dp),
    ) {
        if (queue.played.isNotEmpty()) item(key = "h-played") { QueueSection(stringResource(R.string.queue_played)) }
        itemsIndexed(queue.played, key = { i, _ -> playedKeys[i] }, contentType = { _, _ -> "song" }) { _, item ->
            Box(Modifier.animateItem(fadeInSpec = motion.fadeTween<Float>(320), placementSpec = place, fadeOutSpec = motion.fadeTween<Float>(200))) {
                QueueRow(ui, item, dimmed = true, lifted = false, grip = null)
            }
        }
        item(key = "h-now") { QueueSection(stringResource(R.string.now_playing_section)) }
        queue.current?.let { cur -> item(key = "now") { NowRow(cur, state.isPlaying) } }
        if (computer != null) {
            if (queue.user.isNotEmpty()) item(key = "h-user") { QueueSection(stringResource(R.string.link_coming_up)) }
        } else if (!jam.active) item(key = "h-user") {
            QueueSection(
                stringResource(R.string.added_by_you),
                pluralStringResource(R.plurals.added_count, queue.user.size, queue.user.size),
            )
        }
        if (queue.user.isEmpty() && !jam.active && computer == null) {
            item(key = "added-none") { Text(stringResource(R.string.added_empty), color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)) }
        }
        itemsIndexed(queue.user, key = { i, _ -> userKeys[i] }, contentType = { _, _ -> "song" }) { i, item ->
            // The others make room for the lifted one as it passes them.
            val target = landing
            val shift = when {
                lifted < 0 || i == lifted -> 0f
                target > lifted && i in (lifted + 1)..target -> -rowPx
                target < lifted && i in target until lifted -> rowPx
                else -> 0f
            }
            val shiftAnim by animateFloatAsState(shift, motion.moveTween(220), label = "qshift")
            val isLifted = i == lifted
            Box(
                Modifier.animateItem(fadeInSpec = motion.fadeTween<Float>(320), placementSpec = place, fadeOutSpec = motion.fadeTween<Float>(200))
                    .slideInIfNew(known, userKeys[i])
                    .onSizeChanged { if (it.height > 0) measuredRow = it.height.toFloat() }
                    .zIndex(if (isLifted) 5f else 0f).graphicsLayer {
                    translationY = if (isLifted) liftDy + settle.value else shiftAnim
                    val s = if (isLifted) 1.02f else 1f
                    scaleX = s
                    scaleY = s
                },
            ) {
                QueueRow(
                    ui, item, dimmed = item.hidden,
                    lifted = isLifted,
                    grip = if (jam.active) null else Modifier.pointerInput(item.index) {
                        detectDragGestures(
                            onDragStart = { lifted = i; liftDy = 0f },
                            onDrag = { c, d -> c.consume(); liftDy += d.y },
                            onDragEnd = {
                                val from = lifted
                                val to = targetSlot()
                                scope.launch {
                                    // Settle into the new slot, then move it in the queue (which redraws the list in its new order).
                                    settle.snapTo(0f)
                                    settle.animateTo((to - from) * rowPx - liftDy, motion.moveTween(220))
                                    liftDy = (to - from) * rowPx
                                    settle.snapTo(0f)
                                    if (from >= 0 && to != from) player.moveAdded(from, to) else { lifted = -1; liftDy = 0f }
                                }
                            },
                            onDragCancel = { lifted = -1; liftDy = 0f },
                        )
                    },
                )
            }
        }
        if (!jam.guest && computer == null) item(key = "autoplay") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.autoplay), color = Ytm.text, style = tight(14.sp, FontWeight.Bold))
                    Text(stringResource(R.string.autoplay_note), color = Ytm.dim, style = tight(12.sp, FontWeight.Medium))
                }
                Switch(autoplay, stringResource(R.string.autoplay)) { player.setAutoplay(it) }
            }
        }
        itemsIndexed(queue.rest, key = { i, _ -> restKeys[i] }, contentType = { _, _ -> "song" }) { i, item ->
            Box(Modifier.animateItem(fadeInSpec = motion.fadeTween<Float>(320), placementSpec = place, fadeOutSpec = motion.fadeTween<Float>(200)).slideInIfNew(known, restKeys[i])) {
                QueueRow(ui, item, dimmed = item.hidden || (!autoplay && item.origin == Origin.Auto), lifted = false, grip = null)
            }
        }
    }
}

/** Under the title: where the queue is [from], and how long it plays on, by the lengths of the songs [toCome] (null when that can't be told). */
@Composable
private fun QueueFrom(ui: Ui, state: PlayerState, from: String?, toCome: List<Long?>?) {
    val duration = state.durationMs
    fun minutes(): Int? = toCome?.let { timeLeftMs(duration - ui.player.positionMs(), it) }?.let(::wholeMinutes)
    // Counted again every few seconds, but it only changes with the minute.
    var left by remember(toCome, duration, state.jumps) { mutableStateOf(minutes()) }
    LaunchedEffect(toCome, duration, state.jumps) {
        while (toCome != null) {
            delay(5_000)
            left = minutes()
        }
    }
    val time = left?.let { stringResource(R.string.queue_time_left, durationWords(it * 60)) }
    if (from == null && time == null) return
    Spacer(Modifier.height(1.dp))
    Row(Modifier.semantics(mergeDescendants = true) {}) {
        // A long name gives way to the time.
        from?.let { Text(it, color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
        time?.let { Text(if (from != null) " · $it" else it, color = Ytm.dim, fontSize = 13.sp, maxLines = 1) }
    }
}

/** Keys that stay with a song as the list changes: its id, and which copy of it in the list this is. */
private fun stableKeys(prefix: String, items: List<QueueItem>): List<String> {
    val seen = HashMap<String, Int>()
    return items.map { item ->
        val n = seen.getOrDefault(item.id, 0)
        seen[item.id] = n + 1
        "$prefix-${item.id}-$n"
    }
}

/** A section heading in the queue: bold 14, with an optional dim line under it. */
@Composable
private fun QueueSection(title: String, note: String? = null) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)) {
        Text(title, color = Ytm.text, style = tight(14.sp, FontWeight.Bold))
        if (note != null) Text(note, color = Ytm.dim, style = tight(12.sp, FontWeight.Medium))
    }
}

/**
 * The pill buttons under the queue's title: Shuffle, Clear. The pill is drawn 38 tall; the
 * touch area around it is 48, and the press shows on the pill.
 */
@Composable
private fun QueueButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.heightIn(min = 48.dp).clickable(press, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 38.dp).sheetChip(Ytm.corners.button(19), on, press).padding(start = 11.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fg = if (on) Ytm.chipSelFg else Ytm.text
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun NowRow(item: QueueItem, playing: Boolean) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp)) {
            Cover(thumbsOf(item), 56.dp, Modifier.size(56.dp), Ytm.corners.thumb(12))
            Box(Modifier.size(56.dp).clip(Ytm.corners.thumb(12)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                EqBars(playing, Color.White)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, color = Ytm.accentText, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.artist, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun thumbsOf(item: QueueItem): List<Thumb> = listOfNotNull(item.artwork?.let { Thumb(it, 1200, 1200) })

/** [grip] is the drag handle's gesture, for the songs that can be reordered. */
@Suppress("ModifierParameter")
@Composable
private fun QueueRow(ui: Ui, item: QueueItem, dimmed: Boolean, lifted: Boolean, grip: Modifier?) {
    val player = ui.player
    SwipeRow(
        onClick = { player.skipTo(item.index) },
        onLongClick = { ui.openMenu(item.item.toTrack(), queued = item.index) },
        // Right: this song plays next (into "Added by you"), with Undo.
        onSwipeRight = {
            val moved = player.moveToNext(item.index)
            if (moved != null) ui.toast(ui.string(R.string.toast_playing_next, item.title), { player.undoMoveToNext(moved) })
        },
        rightLabel = stringResource(R.string.play_next),
        onSwipeLeft = {
            val removed = player.remove(item.index)
            if (removed != null) ui.toast(ui.string(R.string.toast_removed), { player.restore(removed) })
        },
        leftLabel = stringResource(R.string.remove),
        modifier = Modifier.graphicsLayer { alpha = if (dimmed) 0.45f else 1f }
            .then(
                if (lifted) {
                    Modifier.dropShadow(Ytm.corners.panel(16), Shadow(radius = 26.dp, color = Ytm.shadow(0.4f), offset = DpOffset(0.dp, 10.dp)))
                        .clip(Ytm.corners.panel(16)).background(Ytm.surface2.compositeOn(Ytm.menu))
                } else {
                    Modifier
                },
            ),
    ) {
        // The grip's touch area is 48 and reaches the edge; the icon stays where it was.
        Row(Modifier.fillMaxSize().padding(start = 16.dp, end = if (grip != null) 2.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(thumbsOf(item), 48.dp, Modifier.size(48.dp), Ytm.corners.thumb(12))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title, color = Ytm.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (item.explicit) {
                        Spacer(Modifier.width(6.dp))
                        ExplicitBadge()
                    }
                }
                Text(item.artist, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // In a jam: who put it there.
                item.addedBy?.let { Text(stringResource(R.string.added_by, it), color = Ytm.accentText, style = tight(11.5.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (grip != null) {
                val label = stringResource(R.string.drag_to_reorder)
                Box(grip.size(48.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Grip, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

private fun Color.compositeOn(under: Color): Color = Color(
    red * alpha + under.red * (1 - alpha),
    green * alpha + under.green * (1 - alpha),
    blue * alpha + under.blue * (1 - alpha),
)

/** A row added while the queue is open (Undo, Play next) slides in from 28 to the left as it fades in. */
@Composable
private fun Modifier.slideInIfNew(known: MutableSet<String>, key: String): Modifier {
    val motion = LocalMotion.current
    val x = remember { Animatable(if (known.add(key)) -28f else 0f) }
    LaunchedEffect(Unit) { if (x.value != 0f) x.animateTo(0f, motion.moveTween(320, Settle)) }
    return graphicsLayer { translationX = x.value.dp.toPx() }
}
