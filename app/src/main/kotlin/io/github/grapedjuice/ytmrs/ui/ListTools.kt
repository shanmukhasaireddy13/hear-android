package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.ui.glass.LocalGlassBehind
import io.github.grapedjuice.ytmrs.ui.glass.glass
import io.github.grapedjuice.ytmrs.ui.glass.glassOverPage
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.pageWash
import io.github.grapedjuice.ytmrs.ui.material.MaterialCheckMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val SelectIcon = icon("select", "M11 6h10", "M11 12h10", "M11 18h10", "M3 6l1.5 1.5L7.5 4.5", "M3 12l1.5 1.5 3-3", "M3 18l1.5 1.5 3-3")

/** A row while songs are being picked: whether it is picked, and what a tap does. */
class Pick(val on: Boolean, val toggle: () -> Unit)

/** A text field to find songs in a list: 42 high, round, on the surface. [hint] shows while it is empty; [onFocus] hears when it is typed in and left. */
@Composable
internal fun FindBox(state: TextFieldState, hint: Int, modifier: Modifier, onFocus: (Boolean) -> Unit = {}) {
    val shape = Ytm.corners.button(21)
    Row(
        modifier.heightIn(min = 42.dp).then(if (isGlass()) Modifier.glassPane(shape) { it.surface } else Modifier.clip(shape).background(Ytm.surface)).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        val placeholder = stringResource(hint)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (state.text.isEmpty()) Text(placeholder, color = Ytm.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 14.sp),
                cursorBrush = SolidColor(Ytm.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                // The placeholder is drawn, not part of the field: TalkBack hears it this way.
                modifier = Modifier.fillMaxWidth().onFocusChanged { onFocus(it.isFocused) }.semantics { contentDescription = placeholder },
            )
        }
        if (state.text.isNotEmpty()) IconButton(Icons.Close, stringResource(R.string.clear_search), { state.clearText() }, size = 36.dp, iconSize = 18.dp)
    }
}

/** Over a page's songs: a box to find one ([hint] in it), and the [orders] it offers as chips, the list's own by what it is ([own]). */
@Composable
internal fun ListTools(find: TextFieldState, hint: Int, orders: List<SongSort>, sort: SongSort, own: Int, onSort: (SongSort) -> Unit, onFocus: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        FindBox(find, hint, Modifier.padding(horizontal = 16.dp).fillMaxWidth(), onFocus)
        Row(
            Modifier.padding(top = 10.dp, bottom = 8.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (order in orders) {
                val reversed = order == SongSort.Default && sort == SongSort.Reversed
                val on = order == sort || reversed
                FilterChip(
                    stringResource(if (order == SongSort.Default) own else order.label), on,
                    end = if (on && order == SongSort.Default) ({ Direction(reversed) }) else null,
                ) { onSort(if (order == SongSort.Default && sort == SongSort.Default) SongSort.Reversed else order) }
            }
        }
    }
}

/** Which way the list's own order goes, on its chip: down as it is, up when it is [reversed]. */
@Composable
private fun Direction(reversed: Boolean) {
    val turn by animateFloatAsState(if (reversed) 180f else 0f, LocalMotion.current.moveTween(200), label = "direction")
    Icon(
        Icons.ChevronDown, contentDescription = if (reversed) stringResource(R.string.sort_reversed) else null, tint = Ytm.chipSelFg,
        modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = turn },
    )
}

/** The key of the empty item that keeps a list's room for its [PinnedTools]. */
internal const val TOOLS = "tools"

/** Where the tools stand, in px from the top: on their item in the list, but never over [bar]. */
private fun LazyListState.toolsTop(bar: Float): Float {
    val slot = layoutInfo.visibleItemsInfo.firstOrNull { it.key == TOOLS }
    return when {
        slot != null -> maxOf(slot.offset.toFloat(), bar)
        // Scrolled past, or not come up yet.
        firstVisibleItemIndex > 0 -> bar
        else -> layoutInfo.viewportSize.height.toFloat()
    }
}

/** The list's tools are up under the header, so its first row is at the top of what can be seen. */
internal fun LazyListState.toolsPinned(bar: Float): Boolean = toolsTop(bar) <= bar

/**
 * The page's color (under glass its background) behind the [PinnedTools] once they are up under the header,
 * from the top of the screen down: under glass the header's own wash lets the page through. It goes before
 * the header, whose buttons and title stay whole. [height] is the tools' own, in px.
 */
@Composable
internal fun BoxScope.ToolsWash(list: LazyListState, bar: Float, height: () -> Int) {
    val theme = Ytm.theme
    val pinned by remember(list, bar) { derivedStateOf { list.toolsPinned(bar) } }
    val wash = animateFloatAsState(if (pinned) 1f else 0f, LocalMotion.current.fadeTween(160, ColorEase), label = "toolsWash")
    if (LocalGlassBehind.current != null) {
        if (!wash.shows()) return
        val end = with(LocalDensity.current) { (bar + height()).toDp() }
        val whole = end + 12.dp
        return Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(whole).pageWash(theme, 0f to 1f, (end - 4.dp) / whole to 1f, 1f to 0f) { wash.value })
    }
    Box(
        Modifier.matchParentSize().drawBehind {
            if (wash.value == 0f) return@drawBehind
            // Solid to below the chips: a white title shows even through very little less.
            val end = bar + height()
            val whole = end + 12.dp.toPx()
            drawPageVeil(theme, 0f to 1f, (end - 4.dp.toPx()) / whole to 1f, 1f to 0f, height = whole, alpha = wash.value)
        },
    )
}

/**
 * What stands over a list's rows and stays under the page's header ([bar] px) while they scroll by.
 * It is one thing all along, so the keyboard stays up and what is typed stays put: the list only
 * has an empty item of its height ([onHeight], in px) under the key [TOOLS], which it follows.
 * [ToolsWash] goes with it. With a [pull] at the list's top it comes down with the rows.
 */
@Composable
internal fun BoxScope.PinnedTools(list: LazyListState, bar: Float, onHeight: (Int) -> Unit, pull: TopPull, content: @Composable () -> Unit) {
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .offset {
                val top = list.toolsTop(bar)
                // The rows are drawn lower while pulled; up under the header the tools stay put.
                IntOffset(0, (if (top > bar) top + pull.at else top).roundToInt())
            }
            .onSizeChanged { onHeight(it.height) }
            // A drag that starts on it scrolls the page, as one on a row does.
            .scrollable(list, Orientation.Vertical, overscrollEffect = pull, reverseDirection = true),
    ) { content() }
}

/** Starts picking several songs. */
@Composable
internal fun SelectButton(onClick: () -> Unit) = IconButton(SelectIcon, stringResource(R.string.select_songs), onClick, iconSize = 20.dp)

/** The "Select" row of a song's menu, on a row of a list whose songs can be picked: picking starts with that song. */
internal val selectSongItem = SongMenuItem(95, show = { ui, _, _ -> ui.menuSelect != null }) { ui, _, _ ->
    val start = ui.menuSelect
    MenuItem(SelectIcon, stringResource(R.string.select)) { ui.closeSheet(); start?.invoke() }
}

/** The "Select songs" row of a list's menu. */
internal fun selectAction(ui: Ui, enabled: Boolean, run: () -> Unit) = Action(SelectIcon, ui.string(R.string.select_songs), enabled, run)

/** A list longer than this is sorted and searched off the main thread from the start. */
private const val LONG_LIST = 500

/**
 * [tracks] in [sort]'s order and what [query] finds of them. A change is worked out off the main
 * thread, and until it is ready the last one stands. The first time a list has its rows at once
 * (all of them, for a long one), so that its scroll position holds.
 */
@Composable
internal fun rememberListShown(tracks: List<Track>, sort: SongSort, query: String): ListShown {
    if (sort == SongSort.Default && query.isBlank()) return remember(tracks) { SongList.shown(tracks, SongSort.Default, "") }
    var shown by remember { mutableStateOf(if (tracks.size <= LONG_LIST) SongList.shown(tracks, sort, query) else SongList.shown(tracks, SongSort.Default, "")) }
    LaunchedEffect(tracks, sort, query) { shown = withContext(Dispatchers.Default) { SongList.shown(tracks, sort, query) } }
    return shown
}

/** The circle at a row's end while songs are being picked: the accent with a check once it is. */
@Composable
internal fun PickMark(on: Boolean) {
    if (LocalSpec.current.style == LookStyle.Material) return MaterialCheckMark(on, 44.dp)
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).then(if (on) Modifier.background(Ytm.accent) else Modifier.border(2.dp, Ytm.line2, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(Icons.Check, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(15.dp))
        }
    }
}

/**
 * What to do with the picked songs, in a bar where the mini player and the nav were: stop, how
 * many there are and All of them, then Play next, Queue, Playlist, Download (when [download]) and
 * Remove (when the list has a way, [remove]). [tracks] are the ones picked, [shown] the keys of
 * every row, for All. [here] is false while another page covers this one. Back stops picking.
 */
@Composable
internal fun PickBar(
    picks: SongPicks, here: Boolean, tracks: List<Track>, shown: List<String>, source: PlaySource?, download: Boolean = true, remove: ((List<Track>) -> Unit)? = null,
    allowAll: Boolean = true,
) {
    val ui = LocalUi.current
    val motion = LocalMotion.current
    val on = picks.on && here
    DisposableEffect(on) {
        val stop: () -> Unit = { picks.stop() }
        if (on) {
            ui.pageBack = stop
            ui.picking = true
        }
        onDispose {
            if (ui.pageBack === stop) {
                ui.pageBack = null
                ui.picking = false
                ui.floatingPlay = false
            }
        }
    }
    // Toasts sit above the bar, as they do above a page's floating Play (which says it is gone as this comes).
    LaunchedEffect(on) { if (on) ui.floatingPlay = true }
    val up by animateFloatAsState(if (on) 1f else 0f, motion.moveTween(260), label = "pickBar")
    val seen by animateFloatAsState(if (on) 1f else 0f, motion.fadeTween(200, ColorEase), label = "pickBarA")
    // The count stays as it was while the bar goes.
    val count = remember { arrayOf(0) }
    if (on) count[0] = tracks.size
    if (!on && seen == 0f) return
    val n = count[0]
    val any = on && tracks.isNotEmpty()
    val name = pluralString(R.plurals.songs_count, n, n)
    fun last(act: () -> Unit): () -> Unit = {
        act()
        picks.stop()
    }
    val theme = Ytm.theme
    val shape = Ytm.corners.bar(24)
    // Material tells the bar from the page by its color alone.
    val edge = if (LocalSpec.current.style == LookStyle.Material) Modifier else Modifier.border(1.dp, Ytm.line, shape)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // The page fades out behind the bar, as it does behind the dock.
        Box(Modifier.fillMaxWidth().height(dockHeight() + DOCK_FADE).graphicsLayer { alpha = seen }.dockFade(theme, isGlass(), dockFoot(), picking = true))
        Column(
            Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).widthIn(max = 480.dp).fillMaxWidth()
                .graphicsLayer {
                    alpha = seen
                    translationY = (1f - up) * size.height
                }
                .then(if (on) Modifier.blockPointers() else Modifier)
                .then(
                    if (isGlass()) {
                        Modifier.glass(shape, source = glassOverPage()) { it.miniBg }
                    } else {
                        Modifier.dropShadow(shape, Shadow(radius = 30.dp, spread = (-14).dp, color = Ytm.shadow(0.55f), offset = DpOffset(0.dp, 14.dp)))
                            .clip(shape).tokenBackground(theme) { it.miniBg }.then(edge)
                    },
                )
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.Close, stringResource(R.string.stop_selecting), picks::stop, iconSize = 22.dp)
                Text(
                    pluralString(R.plurals.n_selected, n, n), color = Ytm.text,
                    style = tight(15.sp, FontWeight.Bold).copy(fontFeatureSettings = "tnum"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                val every = shown.isNotEmpty() && picks.keys.containsAll(shown)
                if (allowAll) PillButton(stringResource(if (every) R.string.select_none else R.string.select_all), { picks.all(shown) }, padding = 12.dp, fontSize = 12.5.sp)
            }
            Row(Modifier.fillMaxWidth()) {
                PickAction(Icons.ListStart, R.string.play_next, R.string.play_next, any, last { ui.queueTracks(tracks, source, name, next = true) })
                PickAction(Icons.ListPlus, R.string.pick_queue, R.string.add_to_queue, any, last { ui.queueTracks(tracks, source, name, next = false) })
                PickAction(Icons.PlaylistAdd, R.string.kind_playlist, R.string.add_to_playlist, any) { ui.addToPlaylist(tracks, picks::stop) }
                if (download) PickAction(Icons.Download, R.string.download, R.string.download, any, last { ui.download(tracks) })
                if (remove != null) PickAction(Icons.Trash, R.string.remove, R.string.remove, any, last { remove(tracks) })
            }
        }
    }
}

/** One thing to do with the picked songs: its icon over [label], a word, with [description] said in full. */
@Composable
private fun RowScope.PickAction(icon: ImageVector, label: Int, description: Int, enabled: Boolean, onClick: () -> Unit) {
    val said = stringResource(description)
    Column(
        Modifier.weight(1f).heightIn(min = 48.dp).clip(Ytm.corners.thumb(14)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = said }
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Ytm.text, modifier = Modifier.size(22.dp))
        // With large text a word may be a little wider than its fifth of the bar: it is not cut.
        Text(stringResource(label), color = Ytm.dim, style = tight(11.5.sp, FontWeight.SemiBold), maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
    }
}
