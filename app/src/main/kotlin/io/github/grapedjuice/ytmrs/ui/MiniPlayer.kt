package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.glass.glassPress
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.material.ToggleBox
import io.github.grapedjuice.ytmrs.ui.material.drawSquiggle
import io.github.grapedjuice.ytmrs.ui.material.rememberSquiggle
import kotlinx.coroutines.launch
import kotlin.math.sign
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.lineAlpha
import io.github.grapedjuice.ytmrs.ui.steps.LocalFirstSteps
import io.github.grapedjuice.ytmrs.ui.steps.Step
import kotlinx.coroutines.delay
import kotlin.math.abs

/** How large the mini player's cover is. */
internal val MINI_COVER = 44.dp

/** The mini player's bar with nothing on it: its shadow and its color. [height] is the mini player's. Of glass, it goes along with the player ([io.github.grapedjuice.ytmrs.ui.glass.GlassMini]) and only its shadow is here. */
@Composable
internal fun MiniBar(height: Dp) {
    val shape = Ytm.corners.bar(24)
    val glass = isGlass()
    Box(
        Modifier.fillMaxWidth().height(height)
            .dropShadow(shape, Shadow(radius = 30.dp, spread = (-14).dp, color = Ytm.shadow(0.55f), offset = DpOffset(0.dp, 14.dp)))
            .then(if (glass) Modifier else Modifier.clip(shape).tokenBackground(Ytm.theme) { it.miniBg }),
    )
}

/**
 * The mini player: always there, above the nav. With nothing loaded it says so and its
 * buttons, like and play, are off. Tap it or drag it up to open Now Playing; long-press it for
 * Up next; swipe it sideways to skip (the song rides a shallow arc, the next one comes in behind
 * it), which a screen reader has as actions of its own.
 *
 * This is what is on it. The bar itself ([MiniBar]) lies under it with the tabs; the fine line around
 * it and the drag up are the whole player's ([io.github.grapedjuice.ytmrs.ui.np.PlayerSheet]), which
 * this is a part of.
 */
@Composable
internal fun MiniPlayer(state: PlayerState, queue: QueueView, ui: Ui, geo: PlayerGeometry) {
    val theme = Ytm.theme
    val player = ui.player
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val empty = state.mediaId == null
    // Held up with no network: the artist line says so until playback goes on by itself.
    val held by player.waitingForNetwork.collectAsState()
    val computer = state.computer
    val waiting = held && computer == null
    val waitingText = stringResource(R.string.waiting_for_network)
    // A computer's song says where it plays, and one that is gone that it is looked for.
    val computerText = computer?.let {
        val by = state.artist
        if (!it.connected) stringResource(R.string.link_reconnecting, it.name) else if (by.isNullOrEmpty()) it.name else stringResource(R.string.link_song, by, it.name)
    }
    val link by player.link.now.collectAsState()
    // With nothing to open Now Playing for, the way to the paired computers.
    val places = empty && link.computers.isNotEmpty()
    var position by remember { mutableLongStateOf(0L) }
    // The player does not push its position, so read it while playing.
    LaunchedEffect(state.isPlaying, state.mediaId, state.connected, state.jumps) {
        while (true) {
            position = player.positionMs()
            if (!state.isPlaying) break
            delay(500)
        }
    }
    val duration = state.durationMs
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    // The sideways swipe.
    val sx = remember { Animatable(0f) }
    // The cover and words' own width: the next song waits just past its right edge.
    var infoWidth by remember { mutableFloatStateOf(1f) }
    var peek by remember { mutableStateOf<QueueItem?>(null) }
    // After a landed swipe, what to show until the player catches up.
    var shownOverride by remember { mutableStateOf<QueueItem?>(null) }
    LaunchedEffect(state.mediaId) { if (shownOverride?.id == state.mediaId) shownOverride = null }
    LaunchedEffect(shownOverride) { if (shownOverride != null) { delay(1500); shownOverride = null } }
    // The big cover flies out of the small one's place, once it knows where to ([CoverStage]).
    val coverGone = { ui.np.value > 0f && !geo.bigCover.isEmpty && ui.npFade.value == 1f }
    // Where the small one is on the bar. Not in the middle of a swipe, when it isn't at its place.
    val bar = remember { CoverSpot() }
    val onCoverAt: (LayoutCoordinates) -> Unit = { cover ->
        val b = bar.at
        if (b != null && b.isAttached && sx.value == 0f) geo.miniCover = b.localBoundingBoxOf(cover, clipBounds = false)
    }
    val openLabel = stringResource(R.string.open_now_playing)
    val placesLabel = stringResource(R.string.play_on)
    val nextLabel = stringResource(R.string.next)
    val previousLabel = stringResource(R.string.previous)
    val haptics = LocalHapticFeedback.current
    val steps = LocalFirstSteps.current
    val queueNow by rememberUpdatedState(queue)
    // The Material You look has a wave for the line. It is there on every page, so it doesn't travel: it is drawn again only as the song goes on.
    val wave = if (LocalSpec.current.style == LookStyle.Material) rememberSquiggle(waving = state.isPlaying, runs = false) else null

    val glass = isGlass()

    // 60 tall, taller only when large text needs it (its lines are never cut).
    Box(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .onPlaced { bar.at = it }
            .pointerInput(empty, places) {
                axisDrags(
                    // With nothing loaded there is no Now Playing to open.
                    onTap = if (places) ({ ui.openPlayOn() }) else if (empty) null else ({ ui.openNowPlaying() }),
                    // A finger that holds the player on its way up or down is not here for Up next.
                    onLongPress = if (empty) null else ({ if (!ui.playerCaught && ui.np.value < 0.02f) ui.show(Sheet.Queue) }),
                    // Up is the whole player's.
                    accept = { it == Axis.X && !empty && ui.np.value < 0.02f },
                    onStart = { peek = null },
                    onDrag = { _, d ->
                        val sg = sign(d.x)
                        val want = if (sg < 0) queueNow.next else if (sg > 0) queueNow.previous else null
                        if (want?.id != peek?.id || want?.index != peek?.index) peek = want
                        val shown = if (peek == null) d.x * 0.3f else d.x
                        scope.launch { sx.snapTo(shown) }
                    },
                    onCancel = {
                        scope.launch {
                            sx.animateTo(0f, motion.spring(380f, 0.6f, 0.5f))
                            peek = null
                        }
                    },
                    onEnd = { _, v ->
                        val x = sx.value
                        val sg = sign(x)
                        val target = peek
                        val flick = abs(v.x) > 450.dp.toPx() && sign(v.x) == sg
                        scope.launch {
                            if (target != null && sg != 0f && (abs(x) > 0.21f * infoWidth || flick)) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                // The neighbor waits one info width away: landing there puts it exactly in place.
                                sx.animateTo(sg * infoWidth, motion.spring(240f, 0.66f, 0.5f), v.x)
                                shownOverride = target
                                peek = null
                                sx.snapTo(0f)
                                if (sg < 0) player.next() else player.previousSong()
                                steps?.did(Step.SwipePlayer)
                            } else {
                                sx.animateTo(0f, motion.spring(380f, 0.6f, 0.5f), v.x)
                                peek = null
                            }
                        }
                    },
                )
            }
            .semantics {
                contentDescription = miniDescription(state, empty, if (waiting) waitingText else null)
                if (!empty) onClick(label = openLabel) { ui.openNowPlaying(); true }
                if (places) onClick(label = placesLabel) { ui.openPlayOn(); true }
                if (!empty) {
                    customActions = buildList {
                        if (state.hasNext) add(CustomAccessibilityAction(nextLabel) { player.next(); true })
                        add(CustomAccessibilityAction(previousLabel) { player.previousSong(); true })
                    }
                }
            }
            // Progress: a 2 dp line along the bottom, inset 16, drawn without relayout as it moves. As the
            // player opens it stays on the shape's bottom edge and is soon gone; faded in place it stays where it is.
            .drawWithContent {
                drawContent()
                val moves = ui.npFade.value == 1f
                val left = if (moves) lineAlpha(ui.np.value) else 1f
                if (left == 0f) return@drawWithContent
                // On glass, whose ends are round, it is a little thicker and lies in the bar.
                val inset = (if (glass) 28.dp else 16.dp).toPx()
                val h = (if (glass) 3.dp else 2.dp).toPx()
                val w = size.width - 2 * inset
                val top = size.height - h - (if (glass) 3.dp.toPx() else 0f) + if (moves) geo.lineDrop else 0f
                val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                if (wave != null) {
                    if (!empty) drawSquiggle(
                        wave, y = top - 2.dp.toPx(), inset = 24.dp.toPx(), stroke = h, share = fraction, loaded = 0f,
                        played = theme.color { it.accent }, track = theme.color { it.ov2 }, alpha = left,
                    )
                    return@drawWithContent
                }
                val r = CornerRadius(h / 2f)
                drawRoundRect(theme.color { it.ov2 }, Offset(inset, top), Size(w, h), r, alpha = left)
                // From the side the seek bar starts at.
                val from = if (rtl) inset + w * (1f - fraction) else inset
                if (fraction > 0f) drawRoundRect(theme.color { if (glass) it.accentText else it.accent }, Offset(from, top), Size(w * fraction, h), r, alpha = left)
            },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            // The cover and the words ride the swipe; the buttons stay.
            Box(
                Modifier.weight(1f).heightIn(min = 60.dp).onSizeChanged { infoWidth = it.width.toFloat() }.clipToBounds(),
                contentAlignment = Alignment.CenterStart,
            ) {
                val o = shownOverride
                val nothing = if (computer != null) stringResource(R.string.link_nothing_on, computer.name) else stringResource(R.string.nothing_playing)
                val main = if (o != null) {
                    MiniInfo(o.title, o.artist, o.artwork)
                } else {
                    MiniInfo(state.title.orEmpty(), computerText ?: if (waiting) waitingText else state.artist.orEmpty(), state.artworkUri)
                }
                val p = peek
                if (p != null) {
                    MiniInfoRow(MiniInfo(p.title, p.artist, p.artwork), null, Modifier.miniArc { sx.value - sign(sx.value) * infoWidth })
                }
                MiniInfoRow(
                    main, nothing.takeIf { empty && o == null }, Modifier.miniArc { sx.value },
                    coverGone, onCoverAt, onCover = { geo.smallCover = it }, aside = { if (coverGone()) geo.wordsAside(rtl) else 0f },
                )
                QueueBadge(if (computer != null) 0 else queue.user.size, ui.queueBump)
            }
            // Drawn 44 as in the mockup, each in a 48 wide cell so its touch area is 48 by 48.
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                MiniLike(state, shownOverride ?: queue.current, shownOverride?.id ?: state.mediaId, ui)
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                PlayPauseButton(state.playWhenReady, onClick = player::togglePlayPause, enabled = !empty)
            }
        }
    }
}

/**
 * Likes the song [id] that the mini player shows, whose place in the queue is [song]: filled and in
 * the accent when it is liked. It pulses once when tapped, up to 118% and back over 220 ms.
 * In the Material You look a liked one stands on a tonal box.
 */
@Composable
private fun MiniLike(state: PlayerState, song: QueueItem?, id: String?, ui: Ui) {
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val library by ui.library.liked.collectAsState()
    // A computer's song is liked there, by whoever is signed in on it.
    val liked = state.computer?.liked ?: (id != null && id in library)
    val enabled = id != null
    val label = stringResource(if (liked) R.string.unlike else R.string.like)
    val pulse = remember { Animatable(1f) }
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).minTouchTarget()
            .clickable(interactionSource = press, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button) {
                if (!motion.still) {
                    scope.launch {
                        pulse.snapTo(1f)
                        pulse.animateTo(1f, keyframes { durationMillis = motion.move(220); 1f at 0 using EaseOut; 1.18f at motion.move(75) using EaseOut })
                    }
                }
                if (state.computer != null) {
                    ui.player.toggleLikeThere()
                } else {
                    song?.item?.toTrack()?.let { t -> ui.library.toggleLike(t) { ui.toast(ui.string(it)) } }
                }
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val heart = @Composable {
            Icon(
                if (liked) Icons.HeartFilled else Icons.Heart, contentDescription = null,
                tint = if (!enabled) Ytm.text.copy(alpha = 0.38f) else if (liked) Ytm.accentText else Ytm.text,
                modifier = Modifier.size(24.dp).graphicsLayer {
                    scaleX = pulse.value
                    scaleY = pulse.value
                },
            )
        }
        if (LocalSpec.current.style == LookStyle.Material) {
            ToggleBox(liked && enabled, press) { heart() }
        } else {
            Box(Modifier.size(44.dp).glassPress(press).clip(CircleShape).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) { heart() }
        }
    }
}

private fun miniDescription(state: PlayerState, empty: Boolean, note: String?): String =
    if (empty) "" else listOfNotNull(state.title, state.artist, note).joinToString(", ")

private class MiniInfo(val title: String, val artist: String, val artwork: String?)

/** The mini player's swipe arc: it dips 6·t², tilts 3°·t and shrinks by 6%·|t|, t in mini player widths. */
private fun Modifier.miniArc(offset: () -> Float): Modifier = graphicsLayer {
    val x = offset()
    val t = (x / size.width.coerceAtLeast(1f)).coerceIn(-1.4f, 1.4f)
    translationX = x
    translationY = 6.dp.toPx() * t * t
    rotationZ = 3f * t
    val s = 1f - 0.06f * abs(t)
    scaleX = s
    scaleY = s
}

/**
 * Moved sideways by [by] px, and fading out toward the end it is moved to: its place there is the last
 * before the buttons, and what goes past that is cut off. At 0 it is as if this weren't there.
 */
private fun Modifier.goesAside(by: () -> Float): Modifier = graphicsLayer {
    val x = by()
    translationX = x
    compositingStrategy = if (x == 0f) CompositingStrategy.Auto else CompositingStrategy.Offscreen
}.drawWithContent {
    drawContent()
    val x = by()
    if (x == 0f) return@drawWithContent
    // Where that end is on the moved words, and how much before it they begin to fade: at first as little as they have moved.
    val end = if (x > 0f) size.width - x else -x
    val fade = minOf(abs(x), 28.dp.toPx())
    drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = if (x > 0f) end - fade else end + fade, endX = end), blendMode = BlendMode.DstIn)
}

/**
 * [nothing] is what it says in the place of a song when there is none. [coverGone] tells, as it is
 * drawn, whether the cover's place is empty right now; [onCoverAt] is told where that is, and [onCover]
 * the address of the picture once it is loaded. [aside] is how far the words have made way for the big
 * cover, in px.
 */
@Composable
private fun MiniInfoRow(
    info: MiniInfo, nothing: String?, modifier: Modifier,
    coverGone: (() -> Boolean)? = null, onCoverAt: ((LayoutCoordinates) -> Unit)? = null, onCover: (String) -> Unit = {}, aside: () -> Float = { 0f },
) {
    val empty = nothing != null
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(MINI_COVER)
                .then(if (onCoverAt != null) Modifier.onGloballyPositioned(onCoverAt) else Modifier)
                .then(if (coverGone != null) Modifier.graphicsLayer { alpha = if (coverGone()) 0f else 1f } else Modifier),
        ) {
            if (LocalHideCovers.current && !empty) {
                HiddenCover(Modifier.fillMaxSize(), Ytm.corners.thumb(12))
            } else if (empty || info.artwork == null) {
                Box(Modifier.fillMaxSize().clip(Ytm.corners.thumb(12)).background(Ytm.placeholder))
            } else {
                RetryImage { failed ->
                    AsyncImage(
                        model = info.artwork,
                        contentDescription = stringResource(R.string.artwork_description),
                        contentScale = ContentScale.Crop,
                        placeholder = ColorPainter(Ytm.placeholder),
                        error = ColorPainter(Ytm.placeholder),
                        onSuccess = { onCover(info.artwork) },
                        onError = { failed() },
                        modifier = Modifier.fillMaxSize().clip(Ytm.corners.thumb(12)).background(Ytm.placeholder),
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        // Title and artist: two plain lines at a 1.3 line height, centered on the cover as one block.
        // Large text in the Material You look keeps off the wave under it, which is taller than a line: the bar grows for that.
        val clear = if (LocalSpec.current.style == LookStyle.Material && LocalDensity.current.fontScale > 1f) 10.dp else 0.dp
        Column(Modifier.weight(1f).padding(vertical = clear).goesAside(aside), verticalArrangement = Arrangement.Center) {
            Text(
                nothing ?: info.title,
                color = if (empty) Ytm.dim else Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = lines(14.5.sp, FontWeight.Bold, letterSpacing = (-0.01).em),
            )
            if (!empty) {
                Text(
                    info.artist, color = Ytm.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = lines(12.5.sp, FontWeight.Normal),
                )
            }
        }
    }
}

/** How many songs the user added, over the mini cover's corner; it hops when one is added. */
@Composable
private fun BoxScope.QueueBadge(count: Int, bump: Long) {
    if (count <= 0) return
    val motion = LocalMotion.current
    val hop = remember { Animatable(0f) }
    LaunchedEffect(bump) {
        if (bump == 0L || motion.still) return@LaunchedEffect
        hop.snapTo(1f)
        hop.animateTo(0f, motion.spring(500f, 0.45f, 0.01f))
    }
    // A band 4 above and below the cover (which is centered), so the badge's top sits 4 over the cover's.
    Box(Modifier.align(Alignment.CenterStart).height(52.dp)) {
    Box(
        Modifier.align(Alignment.TopStart).offset(x = 33.dp).wrapContentHeight(Alignment.Top, unbounded = true).heightIn(min = 15.dp)
            .graphicsLayer {
                val s = 1f + 0.25f * hop.value
                scaleX = s
                scaleY = s
            }
            .clip(RoundedCornerShape(8.dp)).background(Ytm.accent).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(count.toString(), color = Ytm.onAccent, style = tight(10.sp, FontWeight.ExtraBold))
    }
    }
}
