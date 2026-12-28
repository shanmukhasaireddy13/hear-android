package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.selected
import kotlin.math.roundToInt
import io.github.grapedjuice.ytmrs.player.DownloadState
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.glass.FILLED
import io.github.grapedjuice.ytmrs.ui.glass.GlassKind
import io.github.grapedjuice.ytmrs.ui.glass.TOP_VEIL
import io.github.grapedjuice.ytmrs.ui.glass.glass
import io.github.grapedjuice.ytmrs.ui.glass.glassOverPage
import io.github.grapedjuice.ytmrs.ui.glass.glassPress
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.pageWash
import io.github.grapedjuice.ytmrs.ui.material.MaterialHeader
import io.github.grapedjuice.ytmrs.ui.material.MaterialTopButton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** How far a page's list has scrolled past its first item's top, in px; huge once that item is gone. */
fun LazyListState.headerScroll(): Float =
    if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else 1e7f

/**
 * Where something in a page's header sits within the header item, read when needed: the
 * header item's and the thing's own coordinates, set as they are placed.
 */
class Anchor {
    var item: LayoutCoordinates? = null
    var target: LayoutCoordinates? = null

    /** The thing's bottom in the header item, in px, or null before both are placed. */
    fun bottom(): Float? = box()?.bottom

    /** The thing's top in the header item, in px, or null before both are placed. */
    fun top(): Float? = box()?.top

    // The last place seen: once the header item has scrolled out of the list it is no longer
    // attached, and the header still has to know where the thing was.
    private var last: androidx.compose.ui.geometry.Rect? = null

    private fun box(): androidx.compose.ui.geometry.Rect? {
        val i = item ?: return last
        val t = target ?: return last
        if (!i.isAttached || !t.isAttached) return last
        return i.localBoundingBoxOf(t, clipBounds = false).also { last = it }
    }
}

/**
 * What is [at] px down the page's header (an [Anchor]'s top or bottom) has scrolled up past [line] px from the top of the
 * screen; or the header is gone, also on a page come back to further down, where nothing in it was placed yet ([at] is null).
 */
internal fun LazyListState.scrolledPast(at: Float?, line: Float): Boolean = firstVisibleItemIndex > 0 || headerScroll() > (at ?: Float.MAX_VALUE) - line

/** The page's big [title] has come up under the status bar ([status] px high), as the first line of a long one does before the pill takes over. */
internal fun LazyListState.underClock(title: Anchor, status: Float): Boolean = scrolledPast(title.top(), status)

/** The status bar's height. */
@Composable
fun statusTop(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** A round 44 button with a 40 glass disc under its icon, for the floating page header. */
@Composable
fun GlassButton(icon: ImageVector, description: String, onClick: () -> Unit, glassAlpha: () -> Float = { 1f }) {
    if (LocalSpec.current.style == LookStyle.Material) return MaterialTopButton(icon, description, onClick, glassAlpha)
    val glass = Ytm.glass
    val line = Ytm.line2
    // Drawn 44, taps land in 48; the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).minTouchTarget().clickable(interactionSource = press, indication = null, onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (isGlass()) {
            Box(Modifier.size(44.dp).glassPress(press), contentAlignment = Alignment.Center) {
                Box(Modifier.size(40.dp).graphicsLayer { alpha = glassAlpha() }.glass(CircleShape, GlassKind.Button, source = glassOverPage()).indication(press, LocalIndication.current))
                Icon(icon, contentDescription = null, tint = Ytm.text, modifier = Modifier.size(22.dp))
            }
            return@Box
        }
        Box(Modifier.size(44.dp).clip(CircleShape).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp).graphicsLayer { alpha = glassAlpha() }.clip(CircleShape).background(glass).border(0.5.dp, line, CircleShape))
            Icon(icon, contentDescription = null, tint = Ytm.text, modifier = Modifier.size(22.dp))
        }
    }
}

/** Whether something fading in or out by this shows at all: whoever asks is composed again when that changes, not in every frame of the fade. */
@Composable
internal fun State<Float>.shows(): Boolean {
    val shows by remember(this) { derivedStateOf { value > 0f } }
    return shows
}

/** The Liquid Glass look's wash under the clock while [shown]: the page's background, solid behind the status bar and fading out 26 below it. */
@Composable
internal fun BoxScope.ClockWash(shown: Boolean) {
    val theme = Ytm.theme
    val wash = animateFloatAsState(if (shown) 1f else 0f, LocalMotion.current.fadeTween(200, ColorEase), label = "clockWash")
    if (!wash.shows()) return
    val top = statusTop()
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 26.dp)
            .pageWash(theme, 0f to 1f, top / (top + 26.dp) to 1f, 1f to 0f) { wash.value },
    )
}

/**
 * The page's floating top: never an opaque bar. Back and More float as glass circles, the
 * status bar gets its wash once the page scrolls ([scrolled]), and the title shows as a
 * small glass pill once the page's own big title has scrolled away ([collapsed]); the wash
 * then reaches under the pill, so no row reads beside it. Over a cover
 * or a photo ([float]) the buttons keep their glass from the start; else it comes with the wash.
 * With a [cover] the pill is taller and led by it, small. Under glass both washes let the page through, so
 * from the pill on, or from when the big title is behind the clock ([underClock]), a solid one is there too.
 */
@Composable
fun BoxScope.GlassHeader(title: String, scrolled: Boolean, collapsed: Boolean, onBack: () -> Unit, onMore: (() -> Unit)?, float: Boolean = true, underClock: Boolean = false, cover: (@Composable (Modifier) -> Unit)? = null) {
    if (LocalSpec.current.style == LookStyle.Material) return MaterialHeader(title, scrolled, collapsed, onBack, onMore, float, cover)
    val motion = LocalMotion.current
    val theme = Ytm.theme
    val wash by animateFloatAsState(if (scrolled) 1f else 0f, motion.fadeTween(220, ColorEase), label = "wash")
    val pillA = animateFloatAsState(if (collapsed) 1f else 0f, motion.fadeTween(200, ColorEase), label = "pillA")
    val pillY by animateFloatAsState(if (collapsed) 0f else 1f, motion.moveTween(240), label = "pillY")
    val pill = pillA.shows()
    val top = statusTop()
    // The page runs on under glass, only quieter.
    val glass = isGlass()
    val veil = if (glass) TOP_VEIL else 1f
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 26.dp)
            .pageWash(theme, 0f to 1f, 0.52f to 1f, 0.72f to 0.7f, 1f to 0f) { wash * veil },
    )
    if (pill) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 52.dp + 24.dp)
                .pageWash(theme, 0f to 1f, (top + 44.dp) / (top + 52.dp + 24.dp) to 0.97f, 1f to 0f) { pillA.value * veil },
        )
    }
    if (glass) ClockWash(collapsed || underClock)
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = top).height(52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val glassAlpha = { if (float) 1f else wash }
        GlassButton(Icons.ArrowLeft, stringResource(R.string.back), onBack, glassAlpha)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (pill) {
                val shape = Ytm.corners.button(if (cover != null) 17 else 16)
                val look = Modifier
                    .graphicsLayer {
                        alpha = pillA.value
                        translationY = pillY * 6.dp.toPx()
                    }
                    .heightIn(min = if (cover != null) 47.dp else 32.dp)
                    .then(if (glass) Modifier.glass(shape, GlassKind.Button, source = glassOverPage()) else Modifier.clip(shape).background(Ytm.glass).border(0.5.dp, Ytm.line2, shape))
                if (cover != null) {
                    Row(look.padding(start = 5.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        cover(Modifier.size(37.dp).clip(Ytm.corners.thumb(12)))
                        Spacer(Modifier.width(9.dp))
                        Text(title, color = Ytm.text, style = tight(14.sp, FontWeight.Bold), autoSize = FitLine(14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text(
                        title, color = Ytm.text, style = tight(14.5.sp, FontWeight.Bold), autoSize = FitLine(14.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = look.padding(horizontal = 14.dp).wrapLine(),
                    )
                }
            }
        }
        if (onMore != null) GlassButton(Icons.MoreV, stringResource(R.string.more_options), onMore, glassAlpha) else Spacer(Modifier.width(44.dp))
    }
}

/** Centers a one-line text in a 32 pill (taller with large text). */
private fun Modifier.wrapLine(): Modifier = this.then(Modifier.padding(vertical = 7.dp))

/**
 * The floating Play: once the page's own Play has scrolled under the header, a 48 circle in
 * the page's accent docks 10 above the mini player, at its right. [beside]: something else
 * floats next to it, so toasts sit higher for that too. In the Material You look it is a rounded box.
 */
@Composable
fun BoxScope.FloatingPlay(shown: Boolean, description: String, beside: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    val motion = LocalMotion.current
    val a = animateFloatAsState(if (shown) 1f else 0f, motion.fadeTween(200, ColorEase), label = "fplayA")
    val m by animateFloatAsState(if (shown) 1f else 0f, motion.moveTween(260), label = "fplayM")
    LaunchedEffect(shown || beside) { ui.floatingPlay = shown || beside }
    DisposableEffect(Unit) { onDispose { ui.floatingPlay = false } }
    if (!a.shows() && !shown) return
    val theme = Ytm.theme
    val shape = if (LocalSpec.current.style == LookStyle.Material) Ytm.corners.button(16) else CircleShape
    val glass = isGlass()
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = dockHeight() + 10.dp).size(48.dp)
            .graphicsLayer {
                alpha = a.value
                // It rides down with the mini player when the nav hides.
                val drop = if (motion.still) 0f else ui.dockHide.value * DOCK_DROP.toPx()
                translationY = (1f - m) * 10.dp.toPx() + drop
                val s = 0.86f + 0.14f * m
                scaleX = s
                scaleY = s
            }
            .then(
                if (glass) {
                    Modifier.glass(CircleShape, GlassKind.Button, source = glassOverPage(), strength = FILLED, press = press) { it.accent }
                } else {
                    Modifier.dropShadow(shape, Shadow(radius = 24.dp, spread = (-8).dp, color = Ytm.shadow(0.55f), offset = DpOffset(0.dp, 10.dp)))
                        .clip(shape).tokenBackground(theme) { it.accent }
                },
            )
            .then(if (shown) Modifier.blockPointers().clickable(interactionSource = press, indication = LocalIndication.current, onClickLabel = description, role = Role.Button, onClick = onClick) else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Play, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(22.dp))
    }
}

/**
 * What a page's Play button casts: on a light page a glow in its own color, on a dark one a soft black shadow,
 * since the glow of a light accent would be a bright spot there.
 */
@Composable
internal fun playShadow(): () -> Color {
    val theme = Ytm.theme
    if (Ytm.light) return { theme.color { it.accent }.copy(alpha = 0.6f) }
    val shadow = Ytm.shadow(0.55f)
    return { shadow }
}

/** The small "More" pill at a shelf's right: h32, r16, the surface. */
@Composable
fun MorePill(label: String = stringResource(R.string.more), onClick: () -> Unit) {
    PillButton(label, onClick, background = Ytm.surface, padding = 12.dp, fontSize = 12.5.sp)
}

/**
 * [text] with every name in [links] that opens a page made tappable (it opens that page). The
 * names keep the line's own [color]; pressed, one turns to the text color, underlined.
 */
@Composable
fun linkedText(text: String, links: List<Link>, color: Color = Ytm.dim): AnnotatedString {
    val ui = LocalUi.current
    val pressed = Ytm.text
    return remember(text, links, color, pressed) {
        val styles = TextLinkStyles(
            style = SpanStyle(color = color, textDecoration = TextDecoration.None),
            pressedStyle = SpanStyle(color = pressed, textDecoration = TextDecoration.Underline),
        )
        buildAnnotatedString {
            append(text)
            var from = 0
            for (l in links) {
                val route = routeFor(l) ?: continue
                if (l.name.isEmpty()) continue
                val i = text.indexOf(l.name, from)
                if (i < 0) continue
                addLink(LinkAnnotation.Clickable(l.id ?: l.name, styles) { ui.go(route) }, i, i + l.name.length)
                from = i + l.name.length
            }
        }
    }
}

/** A row's grip: [drag] handles the finger on it; [key] restarts it for another song. */
class Grip(val key: Any, val drag: suspend androidx.compose.ui.input.pointer.PointerInputScope.() -> Unit)

/** What leads a song row: its cover, its number on the album, or nothing. */
sealed interface Lead {
    data object Cover : Lead
    data class Number(val n: Int) : Lead
}

/**
 * A song row as the mockup draws them: a 48 cover (or the track number), the title with its
 * explicit mark, a dim line whose artist and album names open their pages, and a ⋯ button
 * for the menu. Tap plays, long-press opens the menu, swipe right plays it next.
 */
@Composable
fun SongRow(
    t: Track,
    playing: Boolean,
    onClick: () -> Unit,
    lead: Lead = Lead.Cover,
    sub: AnnotatedString? = null,
    /** Swiping left takes the song out of the list. */
    onRemove: (() -> Unit)? = null,
    /** A grip at the end to drag the song elsewhere. */
    grip: Grip? = null,
    /**
     * The song its menu is for: [t], or the one playing when that is this song under another id
     * (so its menu, its like included, matches Now Playing's).
     */
    menuTrack: Track = t,
    /** Playback goes past it. */
    dimmed: Boolean = LocalContentFilter.current.dims(t),
    /** Set while songs of the list are being picked: a tap picks the row, and it does nothing else. */
    pick: Pick? = null,
    /** Starts picking songs with this one, from its menu. */
    onSelect: (() -> Unit)? = null,
) {
    val ui = LocalUi.current
    // A music video that plays as its song goes by the song's id there.
    val lit = playing || (t.musicVideo && t.id == LocalListedId.current)
    val line = if (pick != null) AnnotatedString(sub?.text ?: t.artistLine) else sub ?: linkedText(t.artistLine, t.artists)
    // Only this row's download: rows don't redraw for every other song's progress.
    val downloads = ui.offline.states.collectAsState()
    val dl by remember(t.id) { derivedStateOf { downloads.value[t.id] } }
    val dim = rowDimmed(t.id, lit, dimmed)
    // Where the row is, for the cover's flight into the queue badge on a swipe right.
    val spot = remember { CoverSpot() }
    val density = androidx.compose.ui.platform.LocalDensity.current
    SwipeRow(
        onClick = pick?.toggle ?: onClick,
        modifier = Modifier.onPlaced { spot.at = it }.then(if (pick != null) Modifier.semantics { selected = pick.on } else Modifier),
        onLongClick = if (pick != null) null else ({ ui.openMenu(menuTrack, select = onSelect) }),
        onSwipeRight = if (pick != null) null else ({ ui.playNext(t, with(density) { spot.lead(16.dp.toPx(), 48.dp.toPx()) }) }),
        rightLabel = stringResource(R.string.play_next),
        onSwipeLeft = onRemove.takeIf { pick == null },
        leftLabel = stringResource(R.string.remove),
        clickLabel = if (pick != null) stringResource(R.string.select) else null,
    ) {
        Row(Modifier.fillMaxSize().rowMark(picked = pick?.on == true, lit).graphicsLayer { alpha = if (dim) 0.45f else 1f }.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            when (lead) {
                is Lead.Number -> Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                    if (lit) {
                        EqBars(false, Ytm.accentText)
                    } else {
                        Text(lead.n.toString(), color = Ytm.dim, style = tight(14.sp, FontWeight.Bold))
                    }
                }
                Lead.Cover -> Box(Modifier.size(48.dp)) {
                    Cover(t.thumbs, 48.dp, Modifier.size(48.dp), Ytm.corners.thumb(12))
                    if (lit) {
                        Box(Modifier.size(48.dp).clip(Ytm.corners.thumb(12)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                            EqBars(false, Color.White)
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        t.title, color = if (lit) Ytm.accentText else Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = tight(15.sp, lookWeight(FontWeight.SemiBold), (-0.005).em), modifier = Modifier.weight(1f, fill = false),
                    )
                    if (t.explicit) {
                        Spacer(Modifier.width(6.dp))
                        ExplicitBadge()
                    }
                }
                val mark = dl
                if (line.isNotEmpty() || mark != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (mark != null) {
                            DownloadMark(mark, Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                        }
                        LinkLine(line, Ytm.dim, tight(13.sp, FontWeight.Normal))
                    }
                }
            }
            if (pick != null) PickMark(pick.on) else RowMore { ui.openMenu(menuTrack, select = onSelect) }
            if (grip != null && pick == null) {
                val dragLabel = stringResource(R.string.drag_to_reorder)
                Box(Modifier.pointerInput(grip.key, grip.drag).size(width = 40.dp, height = 56.dp).semantics { contentDescription = dragLabel }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Grip, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * A song's download, small: a check in the accent once it is on the phone, a ring filling
 * up while it downloads (empty while it waits), a faint arrow when it failed.
 */
@Composable
fun DownloadMark(s: DownloadState, modifier: Modifier) {
    val label = when (s.status) {
        DownloadStatus.Done -> stringResource(R.string.downloaded)
        DownloadStatus.Downloading -> stringResource(R.string.downloading_percent, (s.fraction * 100).roundToInt())
        DownloadStatus.Queued -> stringResource(R.string.download_queued)
        DownloadStatus.Failed -> stringResource(R.string.download_failed_retry)
    }
    val m = modifier.semantics { contentDescription = label }
    when (s.status) {
        DownloadStatus.Done -> Icon(Icons.CircleCheck, contentDescription = null, tint = Ytm.accentText, modifier = m)
        DownloadStatus.Failed -> Icon(Icons.Download, contentDescription = null, tint = Ytm.faint, modifier = m)
        else -> {
            val track = Ytm.line2
            val fill = Ytm.accentText
            val motion = LocalMotion.current
            val sweep by animateFloatAsState(s.fraction, motion.moveTween(300), label = "dlring")
            Canvas(m) {
                val w = size.minDimension * 0.16f
                val inset = w / 2 + size.minDimension * 0.06f
                val box = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
                val at = Offset(inset, inset)
                drawArc(track, 0f, 360f, false, at, box, style = Stroke(w))
                if (sweep > 0f) drawArc(fill, -90f, sweep * 360f, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
    }
}

/** The ⋯ at a row's end: 44, dim. */
@Composable
fun RowMore(onClick: () -> Unit) {
    val label = stringResource(R.string.more_options)
    // Drawn 44, taps land in 48; the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).minTouchTarget().clickable(interactionSource = press, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) {
            Icon(Icons.MoreV, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(22.dp))
        }
    }
}

/** Opens what a card is: a song plays (with its radio), anything else opens its page. */
fun openCard(card: Card, ui: Ui, origin: Origin?) {
    val route = routeFor(card)
    if (route == null) {
        (card.target as? io.github.grapedjuice.ytmrs.innertube.Target.Song)?.let { ui.player.play(it.track) }
    } else {
        ui.go(route, origin)
    }
}

/** A shelf: its title (with its "More" when it has one) and its cards or songs. */
fun LazyListScope.shelfItems(shelf: Shelf, playing: String?, top: Dp = 24.dp, arrival: Cascade? = null, at: Int = 0) {
    // Worked out once: it goes through every card or song of the shelf.
    val id = shelf.hashCode()
    item(key = "shelf-title-${shelf.title}-$id", contentType = "title") {
        val ui = LocalUi.current
        SectionTitle(shelf.title, Modifier.arrive(arrival, at).padding(top = top, bottom = 10.dp)) {
            shelf.more?.let { ref -> MorePill { ui.go(routeForMore(ref, shelf.title, null)) } }
        }
    }
    when (val k = shelf.kind) {
        is ShelfKind.Cards -> item(key = "shelf-$id", contentType = "cards") {
            val ui = LocalUi.current
            Box(Modifier.arrive(arrival, at)) { CardRow(k.cards, withKind = false) { c, o -> openCard(c, ui, o) } }
        }
        is ShelfKind.Songs -> items(k.tracks.size, key = { "shelf-$id-$it" }, contentType = { "song" }) { i ->
            val ui = LocalUi.current
            val t = k.tracks[i]
            Box(Modifier.arrive(arrival, at)) { SongRow(t, t.id == playing, onClick = { ui.player.play(t) }) }
        }
    }
}

/** Cards in a two-column grid (an artist's releases, New releases, a "More" page). Its first rows come in with [arrival]. */
fun LazyListScope.cardGrid(cards: List<Card>, keyPrefix: String, arrival: Cascade? = null) {
    val rows = (cards.size + 1) / 2
    items(rows, key = { "$keyPrefix-$it" }, contentType = { "grid" }) { r ->
        val ui = LocalUi.current
        Row(Modifier.arrive(arrival, r).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (c in 0 until 2) {
                val card = cards.getOrNull(r * 2 + c)
                if (card == null) {
                    Spacer(Modifier.weight(1f))
                } else {
                    GridCard(card, Modifier.weight(1f)) { o -> openCard(card, ui, o) }
                }
            }
        }
    }
}

/** Loads the next page when the list's end comes within a few items. */
@Composable
fun LoadMoreAtEnd(list: LazyListState, enabled: Boolean, onMore: () -> Unit) {
    LaunchedEffect(list, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= info.totalItemsCount - 6
        }.distinctUntilChanged().filter { it }.collect { onMore() }
    }
}

/** The room the page leaves at its end, for the dock (and the floating Play). */
@Composable
fun pageEndPadding(): PaddingValues = PaddingValues(bottom = dockHeight() + 80.dp)

/** A page's big title (32, extra bold), for pages without a cover. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, color = Ytm.text, fontSize = 32.sp, lineHeight = 1.1.em, letterSpacing = lookSpacing((-0.035).em), fontWeight = lookWeight(FontWeight.ExtraBold),
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp).widthIn(max = 600.dp),
    )
}

