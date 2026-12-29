package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.glass.glassPress
import io.github.grapedjuice.ytmrs.ui.material.MaterialRing
import io.github.grapedjuice.ytmrs.ui.material.materialTonal
import io.github.grapedjuice.ytmrs.ui.material.playShape
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import io.github.grapedjuice.ytmrs.innertube.coverBucket
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Scale
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Thumb

/**
 * A cover loaded at the size it is drawn ([size]), rounded up to a shared size bucket so it is
 * never blurry, cropped to fill [modifier]'s box.
 */
@Composable
fun Cover(thumbs: List<Thumb>, size: Dp, modifier: Modifier = Modifier, shape: Shape = Ytm.corners.thumb(12)) {
    CoverPx(thumbs, coverPx(size), modifier, shape)
}

/** The pixel size a cover drawn [size] wide is asked for in (256, 544 or 1200). */
@Composable
fun coverPx(size: Dp): Int = coverBucket(with(LocalDensity.current) { size.roundToPx() })

/**
 * A cover asked for at [px] pixels (rounded up to a size bucket), cropped to fill [modifier]'s box.
 * With [overlay] it is a sharper layer over a smaller copy: clear (no placeholder, no fade) until
 * it is decoded, so the copy under it shows meanwhile. With [trimEdges] a dark frame drawn into
 * the cover is cut away (for a wide card, where its sides would show as bars).
 */
@Composable
fun CoverPx(thumbs: List<Thumb>, px: Int, modifier: Modifier = Modifier, shape: Shape = Ytm.corners.thumb(12), overlay: Boolean = false, trimEdges: Boolean = false) {
    if (LocalHideCovers.current) {
        if (!overlay) HiddenCover(modifier, shape)
        return
    }
    // A fixed size lets a cover already in memory show in the first frame, with no fade, when a
    // page comes back (as the cover flying home lands on it).
    val context = LocalPlatformContext.current
    val bucket = coverBucket(px)
    val url = coverUrl(thumbs, bucket)
    RetryImage { failed ->
        // This size didn't load: the large one is tried before the placeholder.
        val larger = remember(url) { androidx.compose.runtime.mutableStateOf<String?>(null) }
        val data = larger.value ?: url
        val request = remember(data, bucket, overlay, trimEdges) {
            ImageRequest.Builder(context).data(data).size(bucket).scale(Scale.FILL)
                .apply {
                    if (overlay) crossfade(false)
                    if (trimEdges) transformations(io.github.grapedjuice.ytmrs.TrimDarkEdges())
                }
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            placeholder = if (overlay) null else ColorPainter(Ytm.placeholder),
            error = if (overlay) null else ColorPainter(Ytm.placeholder),
            onError = {
                val next = coverFallback(thumbs, data)
                if (next != null) larger.value = next else failed()
            },
            modifier = if (overlay) modifier.clip(shape) else modifier.clip(shape).background(Ytm.placeholder),
        )
    }
}

/**
 * What to load when [url] didn't: the cover at 1200, the one size every download has kept.
 * Null when that is what failed.
 */
internal fun coverFallback(thumbs: List<Thumb>, url: String?): String? = coverUrl(thumbs, 1200)?.takeIf { it != url }

/** How wide the window is, for covers whose box follows it. */
@Composable
fun windowWidth(): Dp = with(LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }

/**
 * An image ([content]) that is loaded again once the network comes back after it failed to
 * load (a cover that failed offline). [content] calls the function it gets when its load fails.
 * Costs nothing until a load fails.
 */
@Composable
fun RetryImage(content: @Composable (failed: () -> Unit) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val returns = remember { io.github.grapedjuice.ytmrs.player.YtmServices.get(context).networkReturns }
    var failedAt by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    var attempt by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val since = failedAt
    if (since != null) androidx.compose.runtime.LaunchedEffect(since) {
        returns.first { it > since }
        failedAt = null
        attempt++
    }
    androidx.compose.runtime.key(attempt) { content { if (failedAt == null) failedAt = returns.value } }
}

/** An icon to tap. A [tonal] one is in a page's head, and stands on a circle in the looks that have one there ([headBox]). */
@Composable
fun IconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    tonal: Boolean = false,
) {
    // Drawn [size] wide, but taps land in a 48 box around it ([minTouchTarget]); the press shows on the drawn circle only.
    val press = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.size(size).minTouchTarget()
            .clickable(interactionSource = press, indication = null, enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val drawn = if (tonal) Modifier.headBox(press) else Modifier.glassPress(press).clip(CircleShape).indication(press, LocalIndication.current)
        Box(Modifier.size(size).then(drawn), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, tint = if (enabled) Ytm.text else Ytm.text.copy(alpha = 0.38f), modifier = Modifier.size(iconSize))
        }
    }
}

/** The smallest box a finger should have to hit. */
val MinTouch = 48.dp

/**
 * Takes the room it is given, as drawn, but lays what follows (a clickable and its content) out
 * at least [min] each way, centered over it: a control drawn smaller than [min] gets a hit area
 * (and an accessibility box) of [min] without moving anything around it.
 */
fun Modifier.minTouchTarget(min: Dp = MinTouch): Modifier = layout { measurable, c ->
    val m = min.roundToPx()
    // The size it is drawn at: what it is given, or what its content needs.
    val w = if (c.hasFixedWidth) c.maxWidth else measurable.maxIntrinsicWidth(c.maxHeight).coerceIn(c.minWidth, c.maxWidth)
    val h = if (c.hasFixedHeight) c.maxHeight else measurable.minIntrinsicHeight(w).coerceIn(c.minHeight, c.maxHeight)
    val p = measurable.measure(Constraints.fixed(maxOf(w, m), maxOf(h, m)))
    layout(w, h) { p.place((w - p.width) / 2, (h - p.height) / 2) }
}

/** A shelf's or section's heading: 21 (22 for Home's first) extra bold, gutter 16. */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, size: TextUnit = 21.sp, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = Ytm.text,
            fontSize = size,
            fontWeight = lookWeight(FontWeight.ExtraBold),
            letterSpacing = lookSpacing((-0.03).em),
            lineHeight = 1.15.em,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** A pill button on the translucent surface (Edit, Clear all, More). */
@Composable
fun PillButton(label: String, onClick: () -> Unit, background: Color = Ytm.surface2, padding: Dp = 14.dp, fontSize: TextUnit = 13.sp, modifier: Modifier = Modifier) {
    // Drawn 32 tall (taller with large text); taps land in 48.
    val press = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.minTouchTarget().clickable(interactionSource = press, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val shape = Ytm.corners.button(16)
        val style = LocalSpec.current.style
        val drawn = when (style) {
            LookStyle.Aeri -> Modifier.clip(shape).background(background).indication(press, LocalIndication.current)
            LookStyle.Material -> Modifier.materialTonal(shape, press)
            LookStyle.Glass -> Modifier.glassPane(shape, press) { background }
        }
        Box(
            Modifier.heightIn(min = 32.dp).then(drawn).padding(horizontal = padding, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = if (style == LookStyle.Material) Ytm.chipSelFg else Ytm.text, fontSize = fontSize, fontWeight = lookWeight(FontWeight.Bold))
        }
    }
}

/**
 * A horizontal shelf of cards: rounded squares, or circles for artists. A long press opens the
 * card's menu ([Ui.openCardMenu]) unless [onLongPress] says otherwise.
 */
@Composable
fun CardRow(cards: List<Card>, withKind: Boolean = false, onLongPress: ((Card) -> Unit)? = null, onOpen: (Card, Origin?) -> Unit) {
    val ui = LocalUi.current
    val long = onLongPress ?: ui::openCardMenu
    CardStrip(cards) { c -> CardItem(c, withKind, onLongClick = { long(c) }, onClick = { o -> onOpen(c, o) }) }
}

/** The row [CardRow] and its like are: [cards] side by side, 12 apart, each drawn by [item]. */
@Composable
internal fun CardStrip(cards: List<Card>, item: @Composable (Card) -> Unit) {
    val keys = remember(cards) { distinctKeys(cards) { it.target.listKey } }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(cards, key = { i, _ -> keys[i] }, contentType = { _, c -> c.round }) { _, c -> item(c) }
    }
}

/** The two lines under a card's picture. */
internal val CardTitle: androidx.compose.ui.text.TextStyle @Composable @ReadOnlyComposable get() = tight(14.5.sp, lookWeight(FontWeight.Bold), lookSpacing((-0.01).em))
internal val CardLine: androidx.compose.ui.text.TextStyle get() = tight(12.5.sp, FontWeight.Normal)

/** The mockup's shadow under a card's picture (0 14 28 -18 at .6). Material's cards lie flat. */
@Composable
internal fun Modifier.cardShadow(shape: Shape): Modifier =
    if (LocalSpec.current.style == LookStyle.Material) this else dropShadow(shape, Shadow(radius = 28.dp, spread = (-18).dp, color = Ytm.shadow(0.6f), offset = DpOffset(0.dp, 14.dp)))

/** One card of a [CardRow]. An artist's has only the name, and [under] below it when given. */
@Composable
fun CardItem(c: Card, withKind: Boolean = false, onLongClick: (() -> Unit)? = null, width: Dp = 144.dp, under: String? = null, onClick: (Origin?) -> Unit) {
    // A long press opens the card's menu unless the caller says otherwise; a tap opens its page.
    val ui = LocalUi.current
    val long = onLongClick ?: { ui.openCardMenu(c) }
    // Where the cover is, so an album or playlist can fly from it into its page.
    val spot = remember { CoverSpot() }
    // The card's own cover URL, so the flight starts from the image already in memory.
    val px = coverPx(width)
    val origin = { r: Float -> Origin(spot.box(), coverUrl(c.thumbs, px), r) }
    if (c.round) {
        Column(
            modifier = Modifier.width(112.dp).clip(Ytm.corners.card(16)).combinedClickable(onLongClick = long, onClick = { onClick(null) }),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Cover(c.thumbs, 112.dp, Modifier.size(112.dp), CircleShape)
            Spacer(Modifier.height(9.dp))
            Text(c.title, color = Ytm.text, style = CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (under != null) Text(under, color = Ytm.dim, style = CardLine, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        }
    } else {
        val corners = Ytm.corners
        // The press shape rounds like the cover at the top only: a 20 corner at the bottom would
        // shave the first letter of the lines under it.
        Column(modifier = Modifier.width(width).clip(corners.cardPress(20)).combinedClickable(onLongClick = long, onClick = { onClick(origin(20f * corners.card)) })) {
            CoverPx(
                c.thumbs, px,
                Modifier.size(width).onPlaced { spot.at = it }.cardShadow(corners.card(20)),
                corners.card(20),
            )
            Spacer(Modifier.height(9.dp))
            Text(c.title, color = Ytm.text, style = CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = cardLine(c, withKind)
            if (line.isNotEmpty()) {
                Text(line, color = Ytm.dim, style = CardLine, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

/** The small "E" for explicit songs: a dim 16 box, the letter in the page's color, centered in it. */
@Composable
fun ExplicitBadge() {
    val label = stringResource(R.string.explicit)
    Box(
        Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(Ytm.dim).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // A line exactly as tall as the letter, trimmed, so it sits in the middle and not low.
        Text(
            stringResource(R.string.explicit_short), color = Ytm.bg,
            style = androidx.compose.ui.text.TextStyle(
                fontFamily = uiFont,
                fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 10.sp,
                lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                    androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                    androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                ),
            ),
        )
    }
}

/** The app's word for what a card is, or null when it has none. */
@Composable
fun kindWord(kind: ItemKind): String? = when (kind) {
    ItemKind.Song -> R.string.kind_song
    ItemKind.Video -> R.string.kind_video
    ItemKind.Album -> R.string.kind_album
    ItemKind.Single -> R.string.kind_single
    ItemKind.Ep -> R.string.kind_ep
    ItemKind.Playlist -> R.string.kind_playlist
    ItemKind.Artist -> R.string.kind_artist
    ItemKind.Podcast -> R.string.kind_podcast
    ItemKind.Episode -> R.string.kind_episode
    ItemKind.Other -> null
}?.let { stringResource(it) }

/**
 * The line under a card's title: the detail YouTube sent. With [withKind] (search, where
 * kinds mix) a playlist is led by its kind, and a card with no detail shows its kind.
 */
@Composable
fun cardLine(c: Card, withKind: Boolean): String {
    if (!withKind) return c.detail
    val word = kindWord(c.kind)
    return when {
        c.kind == ItemKind.Playlist -> listOfNotNull(word, c.detail.ifEmpty { null }).joinToString(" • ")
        c.detail.isEmpty() -> word.orEmpty()
        else -> c.detail
    }
}

/** What shows while a list of songs loads: the shape of [rows] of them ([Skeleton]). */
@Composable
fun Loading(modifier: Modifier = Modifier, rows: Int = 6) = Skeleton(modifier.padding(vertical = 8.dp)) { RowBones(rows) }

/**
 * A small "loading" mark for inside a button (a card's Play while its songs load): a faint ring
 * with a quarter of it in [color], turning once a second; with Reduce motion it stands still.
 */
@Composable
fun BusyRing(color: Color, size: Dp = 16.dp, stroke: Dp = 2.dp) {
    val motion = LocalMotion.current
    val label = stringResource(R.string.loading)
    if (LocalSpec.current.style == LookStyle.Material) return MaterialRing(color, size, stroke, Modifier.clearAndSetSemantics { contentDescription = label })
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "busy")
    val a by t.animateFloat(
        0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)),
        label = "busyTurn",
    )
    val still = motion.still
    androidx.compose.foundation.Canvas(Modifier.size(size).semantics { contentDescription = label }) {
        val w = stroke.toPx()
        val inset = w / 2
        val box = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w)
        val at = androidx.compose.ui.geometry.Offset(inset, inset)
        drawArc(color.copy(alpha = 0.25f), 0f, 360f, false, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
        drawArc(color, (if (still) 0f else a) - 90f, 90f, false, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

/** Why something did not load, and a way to try again; tried again by itself once the network comes back. */
@Composable
fun Failed(message: Int?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val returns = remember { io.github.grapedjuice.ytmrs.player.YtmServices.get(context).networkReturns }
    val retry by androidx.compose.runtime.rememberUpdatedState(onRetry)
    androidx.compose.runtime.LaunchedEffect(returns) {
        val now = returns.value
        returns.first { it > now }
        // A moment for the new network to be usable.
        kotlinx.coroutines.delay(1_000)
        retry()
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // No words when a notice above already says what is wrong: only the button.
        if (message != null) {
            Text(stringResource(message), color = Ytm.dim, fontSize = 15.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
        }
        // Drawn 44 tall, tapped in 48 ([minTouchTarget]); the press shows on the drawn pill only.
        val press = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier.height(44.dp).minTouchTarget().clickable(interactionSource = press, indication = null, onClick = onRetry),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.height(44.dp).accentBox(Ytm.corners.button(22), press).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Refresh, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.retry), color = Ytm.onAccent, fontSize = 15.sp, fontWeight = lookWeight(FontWeight.ExtraBold))
            }
        }
    }
}

/**
 * Play turning into pause and back: the old glyph turns a quarter and shrinks away as the new
 * one turns in, over 180 ms. [solid] picks the filled glyphs.
 */
@Composable
fun PlayPauseGlyph(playing: Boolean, tint: Color, size: Dp, solid: Boolean = false) {
    val motion = LocalMotion.current
    val glyph by androidx.compose.animation.core.animateFloatAsState(if (playing) 1f else 0f, motion.moveTween(180), label = "ppGlyph")
    Box(Modifier.size(size)) {
        Icon(
            if (solid) Icons.PlaySolid else Icons.Play, contentDescription = null, tint = tint,
            modifier = Modifier.size(size).graphicsLayer {
                alpha = 1f - glyph
                rotationZ = 90f * glyph
                val s = 1f - 0.5f * glyph
                scaleX = s
                scaleY = s
            },
        )
        Icon(
            if (solid) Icons.PauseSolid else Icons.Pause, contentDescription = null, tint = tint,
            modifier = Modifier.size(size).graphicsLayer {
                alpha = glyph
                rotationZ = -90f * (1f - glyph)
                val s = 0.5f + 0.5f * glyph
                scaleX = s
                scaleY = s
            },
        )
    }
}

/** A round button whose glyph turns between play and pause ([PlayPauseGlyph]). */
@Composable
fun PlayPauseButton(playing: Boolean, onClick: () -> Unit, size: Dp = 44.dp, iconSize: Dp = 24.dp, enabled: Boolean = true) {
    val description = stringResource(if (playing) R.string.pause else R.string.play)
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(size).minTouchTarget().clickable(interactionSource = press, indication = null, enabled = enabled, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (LocalSpec.current.style == LookStyle.Material) {
            // Filled, as Material has the one button of a bar that matters most.
            Box(
                Modifier.size(size - 4.dp).graphicsLayer { alpha = if (enabled) 1f else 0.38f }.clip(playShape(playing)).background(Ytm.accent).indication(press, LocalIndication.current),
                contentAlignment = Alignment.Center,
            ) {
                PlayPauseGlyph(playing, Ytm.onAccent, iconSize - 4.dp, solid = true)
            }
            return@Box
        }
        Box(Modifier.size(size).glassPress(press).clip(CircleShape).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) {
            PlayPauseGlyph(playing, if (enabled) Ytm.text else Ytm.text.copy(alpha = 0.38f), iconSize)
        }
    }
}
