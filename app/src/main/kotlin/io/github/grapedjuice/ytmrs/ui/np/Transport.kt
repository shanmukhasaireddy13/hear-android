package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.material.MaterialTransport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.grapedjuice.ytmrs.ui.dropShadow
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Seamless
import io.github.grapedjuice.ytmrs.ui.Settle
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.FILLED
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.playerGlass
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import kotlin.math.roundToInt

/**
 * The transport on one centerline, edge to edge on the seek bar's margins: shuffle and
 * repeat 40, previous and next 48, play 64. Play is a circle when paused and a rounded
 * square while playing. Quick taps on the skip buttons add up (140 ms); held, they go through
 * the song ([jump]).
 */
@Composable
internal fun Transport(state: PlayerState, ui: Ui, empty: Boolean, jump: SongJump) {
    val player = ui.player
    val scope = rememberCoroutineScope()
    var pending by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun skip(d: Int) {
        pending += d
        job?.cancel()
        job = scope.launch {
            delay(140)
            val n = pending
            pending = 0
            player.jumpBy(n)
        }
    }
    val holds = !empty && state.durationMs > 0
    fun hold(dir: Int, pressed: Boolean) = if (pressed) jump.hold(dir) else jump.once(dir, state)
    if (LocalSpec.current.style == LookStyle.Material) {
        MaterialTransport(state, empty, holds, player::toggleShuffle, ::skip, ::hold, jump::letGo, player::togglePlayPause, player::cycleRepeat)
        return
    }
    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        ToggleIcon(Icons.ShuffleL, stringResource(R.string.shuffle), state.shuffle, enabled = !empty, onClick = player::toggleShuffle)
        SkipButton(Icons.SkipBack, stringResource(R.string.previous), -1, enabled = !empty, holds, stringResource(R.string.go_back_secs, JUMP_SECS), { hold(-1, it) }, jump::letGo) { skip(-1) }
        PlayPause(state.playWhenReady, enabled = !empty, onClick = player::togglePlayPause)
        SkipButton(Icons.SkipForward, stringResource(R.string.next), 1, enabled = !empty && state.hasNext, holds, stringResource(R.string.go_ahead_secs, JUMP_SECS), { hold(1, it) }, jump::letGo) { skip(1) }
        Box {
            ToggleIcon(
                Icons.Repeat,
                stringResource(
                    when (state.repeatMode) {
                        androidx.media3.common.Player.REPEAT_MODE_ONE -> R.string.repeat_one
                        androidx.media3.common.Player.REPEAT_MODE_ALL -> R.string.repeat_all
                        else -> R.string.repeat
                    },
                ),
                state.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF, enabled = !empty, onClick = player::cycleRepeat,
            )
            if (state.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE && !empty) {
                Text("1", color = Ytm.accentText, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 5.dp))
            }
        }
    }
}

/** Shuffle and repeat: 40, accent with a dot under it when on. */
@Composable
private fun ToggleIcon(icon: ImageVector, description: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val color = if (on && enabled) Ytm.accentText else PText
    // Drawn 40 wide; taps land in a 48 box around it, and the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(40.dp).minTouchTarget()
            .clickable(press, indication = null, enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description; selected = on },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(40.dp).then(if (isGlass()) Modifier.playerGlass(CircleShape, press) else Modifier.clip(CircleShape).indication(press, LocalIndication.current)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) color else color.copy(alpha = 0.4f), modifier = Modifier.size(22.dp))
            if (on && enabled) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).size(4.dp).clip(CircleShape).background(color))
        }
    }
}

/**
 * Previous and next: 48, a 16% disc and a 0.88 dip while held, and on release the glyph
 * steps 8 toward the skip and back over 340 ms. Where it [holds], [onHold] says it was held for
 * a moment (with false when no finger is on it: a screen reader's long press) and [onLetGo] that it
 * was let go. It can be held with nothing to skip to.
 */
@Composable
private fun SkipButton(
    icon: ImageVector,
    description: String,
    dir: Int,
    enabled: Boolean,
    holds: Boolean,
    holdDescription: String,
    onHold: (pressed: Boolean) -> Unit,
    onLetGo: () -> Unit,
    onClick: () -> Unit,
) {
    val motion = LocalMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val disc by animateFloatAsState(if (pressed) 1f else 0f, if (pressed) motion.fadeTween(60, Settle) else motion.fadeTween(260, Settle), label = "disc")
    val dip by animateFloatAsState(if (pressed) 0.88f else 1f, motion.moveTween(120), label = "dip")
    val nudge = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pressed) { if (!pressed) onLetGo() }
    Box(
        Modifier.size(48.dp).combinedClickable(
            source, indication = null, enabled = enabled || holds, onClickLabel = description, role = Role.Button,
            onLongClickLabel = holdDescription, onLongClick = if (holds) ({ onHold(pressed) }) else null, hapticFeedbackEnabled = false,
        ) {
            if (!enabled) return@combinedClickable
            if (!motion.still) {
                scope.launch {
                    nudge.snapTo(0f)
                    nudge.animateTo(0f, keyframes { durationMillis = motion.move(340); (8f * dir) at motion.move(130) using Seamless })
                }
            }
            onClick()
        }.semantics {
            contentDescription = description
            if (!enabled) disabled()
        },
        contentAlignment = Alignment.Center,
    ) {
        if (isGlass()) {
            // The glass gives way with the glyph in it.
            Box(Modifier.size(48.dp).playerGlass(CircleShape, source), contentAlignment = Alignment.Center) {
                Icon(
                    icon, contentDescription = null, tint = if (enabled) PText else PText.copy(alpha = 0.4f),
                    modifier = Modifier.size(28.dp).graphicsLayer { translationX = nudge.value * density },
                )
            }
            return@Box
        }
        Box(
            Modifier.size(48.dp).graphicsLayer {
                alpha = disc * 0.16f
                val s = 0.85f + 0.15f * disc
                scaleX = s
                scaleY = s
            }.clip(CircleShape).background(PText),
        )
        Icon(
            icon, contentDescription = null, tint = if (enabled) PText else PText.copy(alpha = 0.4f),
            modifier = Modifier.size(28.dp).graphicsLayer {
                translationX = nudge.value * density
                scaleX = dip
                scaleY = dip
            },
        )
    }
}

/**
 * Play and pause: 64, in the accent. Paused it is a circle with a play glyph; playing, a
 * rounded square with a pause glyph. Shapes cross over 320 ms, glyphs turn over 180 ms.
 */
@Composable
private fun PlayPause(playing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val motion = LocalMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape by animateFloatAsState(if (playing) 1f else 0f, motion.moveTween(320, androidx.compose.animation.core.FastOutSlowInEasing), label = "ppShape")
    val glyph by animateFloatAsState(if (playing) 1f else 0f, motion.moveTween(180), label = "ppGlyph")
    val press by animateFloatAsState(if (pressed) 0.92f else 1f, motion.moveTween(120), label = "ppPress")
    val desc = stringResource(if (playing) R.string.pause else R.string.play)
    val accent = Ytm.accent
    val on = Ytm.onAccent
    val round = Ytm.corners.button.coerceAtMost(1.6f)
    val glass = isGlass()
    Box(
        Modifier.size(64.dp).clickable(source, indication = null, enabled = enabled, onClickLabel = desc, onClick = onClick)
            .semantics { contentDescription = desc }
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f },
        contentAlignment = Alignment.Center,
    ) {
        if (glass) {
            // A drop of glass full of the accent, round all the time.
            Box(Modifier.size(64.dp).playerGlass(CircleShape, source, FILLED) { it.accent }, contentAlignment = Alignment.Center) {
                PlayPauseMark({ glyph }, on)
            }
            return@Box
        }
        // One shape: a circle while paused, its corners closing to a 20 rounded square while playing.
        val r = 32f - (32f - 20f * round) * shape
        val corners = RoundedCornerShape(r.dp)
        // Its shadow follows in whole steps: each corner it is given is another blur, made in that frame and kept.
        val shade = RoundedCornerShape(r.roundToInt().dp)
        Box(
            Modifier.size(64.dp).graphicsLayer {
                scaleX = press
                scaleY = press
            }.dropShadow(shade, Shadow(radius = 24.dp, color = Ytm.shadow(0.6f), offset = DpOffset(0.dp, 12.dp), spread = (-12).dp))
                .clip(corners).background(accent),
        )
        PlayPauseMark({ glyph }, on)
    }
}

/** The play glyph, turning into the pause one as [turned] goes from 0 to 1. */
@Composable
private fun PlayPauseMark(turned: () -> Float, tint: Color) {
    Box(Modifier.size(28.dp)) {
        Icon(
            Icons.PlaySolid, contentDescription = null, tint = tint,
            modifier = Modifier.size(28.dp).graphicsLayer {
                val glyph = turned()
                alpha = 1f - glyph
                rotationZ = 90f * glyph
                val s = 1f - 0.5f * glyph
                scaleX = s
                scaleY = s
            },
        )
        Icon(
            Icons.PauseSolid, contentDescription = null, tint = tint,
            modifier = Modifier.size(28.dp).graphicsLayer {
                val glyph = turned()
                alpha = glyph
                rotationZ = -90f * (1f - glyph)
                val s = 0.5f + 0.5f * glyph
                scaleX = s
                scaleY = s
            },
        )
    }
}
