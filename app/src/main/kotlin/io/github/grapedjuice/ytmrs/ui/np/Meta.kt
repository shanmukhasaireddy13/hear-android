package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LyricsPreview
import io.github.grapedjuice.ytmrs.ui.Settle
import io.github.grapedjuice.ytmrs.ui.SongLyrics
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.playerGlass
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.uiFont

@Composable
internal fun Meta(state: PlayerState, queue: QueueView, ui: Ui, empty: Boolean, song: SongLyrics?) {
    val liked by ui.library.liked.collectAsState()
    val id = state.mediaId
    Row(verticalAlignment = Alignment.CenterVertically) {
        FadeSwapText(
            if (empty) stringResource(R.string.nothing_playing) else state.title.orEmpty(),
            SongSwap.STEP_MS,
            TextStyle(fontFamily = uiFont, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em, lineHeight = 1.2.em),
            PText,
            Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        // A computer's song is liked there, by whoever is signed in on it.
        LikeButton(id, state.computer?.liked ?: (id != null && id in liked), enabled = !empty) {
            if (state.computer != null) ui.player.toggleLikeThere()
            else queue.current?.item?.toTrack()?.let { t -> ui.library.toggleLike(t) { ui.toast(ui.string(it)) } }
        }
    }
    // The artist opens their page: a tap anywhere on their line, at least 48 tall, as drawn.
    val track = queue.current?.takeIf { it.id == id }?.item?.toTrack()
    val linked = track?.artists?.any { it.id != null } == true
    val press = remember { MutableInteractionSource() }
    FadeSwapText(
        state.artist.orEmpty(), SongSwap.STEP_MS,
        TextStyle(fontFamily = uiFont, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, lineHeight = 1.3.em),
        PDim,
        Modifier.padding(end = 50.dp)
            .then(
                if (linked) {
                    Modifier.fillMaxWidth().minTouchTarget()
                        .clickable(press, indication = null, onClickLabel = stringResource(R.string.go_to_artist)) { ui.goToArtist(track) }
                        .wrapContentHeight()
                } else {
                    Modifier
                },
            )
            .clip(Ytm.corners.thumb(8)).indication(press, LocalIndication.current),
    )
    LyricsPreview(ui, state, song)
}

/**
 * Text that changes with the song as the mockup's ladder does: [delayMs] after the change,
 * the old line fades out over 180 ms and the new one fades in over 380 ms from 120 ms in.
 * No slide.
 */
@Composable
fun FadeSwapText(text: String, delayMs: Int, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val motion = LocalMotion.current
    var shown by remember { mutableStateOf(text) }
    var old by remember { mutableStateOf<String?>(null) }
    val outA = remember { Animatable(1f) }
    val inA = remember { Animatable(1f) }
    LaunchedEffect(text) {
        if (text == shown) return@LaunchedEffect
        delay(motion.fade(delayMs).toLong())
        old = shown
        shown = text
        outA.snapTo(1f)
        inA.snapTo(0f)
        launch {
            outA.animateTo(0f, motion.fadeTween(180))
            old = null
        }
        inA.animateTo(1f, motion.fadeTween(380, delay = 120))
    }
    Box(modifier) {
        old?.let {
            Text(it, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.graphicsLayer { alpha = outA.value })
        }
        Text(shown, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.graphicsLayer { alpha = inA.value })
    }
}

/**
 * The like button: a 40 circle on the player's chip color. Liking pops the heart (the one
 * overshoot besides the cover swipe); a song change crossfades it at +280 ms instead.
 */
@Composable
private fun LikeButton(songId: String?, liked: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val motion = LocalMotion.current
    var shownLiked by remember { mutableStateOf(liked) }
    var shownSong by remember { mutableStateOf(songId) }
    val alpha = remember { Animatable(1f) }
    val pop = remember { Animatable(1f) }
    // The burst: 8 dots in the accent flying out from the heart and fading (0 = none).
    val burst = remember { Animatable(1f) }
    LaunchedEffect(songId, liked) {
        if (songId != shownSong) {
            shownSong = songId
            if (liked == shownLiked) return@LaunchedEffect
            delay(motion.fade(280).toLong())
            alpha.animateTo(0f, motion.fadeTween(200))
            shownLiked = liked
            alpha.animateTo(1f, motion.fadeTween(320))
        } else if (liked != shownLiked) {
            shownLiked = liked
            if (liked && !motion.still) {
                coroutineScope {
                    launch {
                        burst.snapTo(0f)
                        burst.animateTo(1f, motion.moveTween(520, Settle))
                    }
                    pop.snapTo(0.6f)
                    pop.animateTo(1f, keyframes { durationMillis = motion.move(300); 1.25f at motion.move(150); 1.08f at motion.move(280) })
                }
            }
        }
    }
    val desc = stringResource(if (shownLiked) R.string.unlike else R.string.like)
    val accent = Ytm.accent
    // Material's toggle: a filled box when on.
    val filled = shownLiked && LocalSpec.current.style == LookStyle.Material
    // Drawn 40 wide; taps land in a 48 box around it, and the press shows on the drawn circle.
    // With nothing playing it is dimmed, as the transport's disabled buttons are.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(40.dp).minTouchTarget()
            .clickable(press, indication = null, enabled = enabled, onClickLabel = desc, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
    Box(
        Modifier.size(40.dp)
            .graphicsLayer { if (!enabled) this.alpha = 0.4f }
            // The burst's dots go past the button's edge, so they are drawn before it is clipped.
            .drawBehind {
                val b = burst.value
                if (b >= 1f) return@drawBehind
                for (i in 0 until 8) {
                    val a = i / 8f * 2f * PI.toFloat() + 0.3f
                    val r = (26f + (i % 2) * 8f) * b * density
                    val c = Offset(center.x + cos(a) * r, center.y + sin(a) * r)
                    drawCircle(accent.copy(alpha = accent.alpha * (1f - b)), radius = 3f * density * (1f - 0.7f * b), center = c)
                }
            }
            .then(
                if (isGlass()) Modifier.playerGlass(CircleShape, press)
                else Modifier.clip(if (filled) RoundedCornerShape(14.dp) else CircleShape).background(if (filled) accent else PChip).indication(press, LocalIndication.current),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (shownLiked) Icons.HeartFilled else Icons.Heart, contentDescription = null,
            tint = if (filled) Ytm.onAccent else if (shownLiked) Ytm.accentText else PText,
            modifier = Modifier.size(21.dp).graphicsLayer {
                this.alpha = alpha.value
                val s = pop.value * (if (shownLiked) 1.08f else 1f)
                scaleX = s
                scaleY = s
            },
        )
    }
    }
}
