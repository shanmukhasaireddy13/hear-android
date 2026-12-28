package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.PlayPauseGlyph
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.np.JUMP_SECS
import io.github.grapedjuice.ytmrs.ui.tight

/** How much of the row a button takes: a little more while it is pressed, and less while its neighbor is. */
private const val PRESSED = 1.15f
private const val SQUEEZED = 0.85f

/**
 * Now Playing's buttons in the Material You look, in the room the design's have: previous, play and
 * next filled, side by side, the pressed one growing into the others; shuffle and repeat as toggles.
 * Play is a pill while paused and a rounded box while playing.
 */
@Composable
internal fun MaterialTransport(
    state: PlayerState,
    empty: Boolean,
    /** The skip buttons can be held to go through the song. */
    holds: Boolean,
    onShuffle: () -> Unit,
    onSkip: (dir: Int) -> Unit,
    onHold: (dir: Int, pressed: Boolean) -> Unit,
    onLetGo: () -> Unit,
    onPlay: () -> Unit,
    onRepeat: () -> Unit,
) {
    val back = remember { MutableInteractionSource() }
    val play = remember { MutableInteractionSource() }
    val ahead = remember { MutableInteractionSource() }
    val backDown by back.collectIsPressedAsState()
    val playDown by play.collectIsPressedAsState()
    val aheadDown by ahead.collectIsPressedAsState()
    val any = backDown || playDown || aheadDown
    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ModeToggle(Icons.ShuffleL, stringResource(R.string.shuffle), state.shuffle, enabled = !empty, onClick = onShuffle)
        SkipPill(
            Icons.SkipBack, stringResource(R.string.previous), back, backDown, enabled = !empty, holds, stringResource(R.string.go_back_secs, JUMP_SECS),
            { onHold(-1, it) }, onLetGo, Modifier.weight(share(backDown, any)),
        ) { onSkip(-1) }
        PlayPill(state.playWhenReady, enabled = !empty, play, Modifier.weight(1.3f * share(playDown, any)), onPlay)
        SkipPill(
            Icons.SkipForward, stringResource(R.string.next), ahead, aheadDown, enabled = !empty && state.hasNext, holds, stringResource(R.string.go_ahead_secs, JUMP_SECS),
            { onHold(1, it) }, onLetGo, Modifier.weight(share(aheadDown, any)),
        ) { onSkip(1) }
        val one = state.repeatMode == Player.REPEAT_MODE_ONE
        ModeToggle(
            Icons.Repeat,
            stringResource(if (one) R.string.repeat_one else if (state.repeatMode == Player.REPEAT_MODE_ALL) R.string.repeat_all else R.string.repeat),
            state.repeatMode != Player.REPEAT_MODE_OFF, enabled = !empty, mark = if (one) "1" else null, onClick = onRepeat,
        )
    }
}

@Composable
private fun share(down: Boolean, any: Boolean): Float {
    val motion = LocalMotion.current
    val to = if (motion.still || !any) 1f else if (down) PRESSED else SQUEEZED
    val now by animateFloatAsState(to, motion.moveTween(220), label = "share")
    return now
}

/** Play and pause: filled in the accent, its corners closing while it plays. */
@Composable
private fun PlayPill(playing: Boolean, enabled: Boolean, source: MutableInteractionSource, modifier: Modifier, onClick: () -> Unit) {
    val motion = LocalMotion.current
    val corner by animateFloatAsState(if (playing) 20f else 32f, motion.moveTween(220, FastOutSlowInEasing), label = "playCorner")
    val desc = stringResource(if (playing) R.string.pause else R.string.play)
    Box(
        modifier.height(64.dp).graphicsLayer { alpha = if (enabled) 1f else 0.5f }.clip(RoundedCornerShape(corner.dp)).background(Ytm.accent)
            .clickable(source, LocalIndication.current, enabled = enabled, onClickLabel = desc, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        PlayPauseGlyph(playing, Ytm.onAccent, 28.dp, solid = true)
    }
}

/** Previous and next: tonal pills. They can be held with nothing to skip to, as the design's. */
@Composable
private fun SkipPill(
    icon: ImageVector, description: String, source: MutableInteractionSource, pressed: Boolean, enabled: Boolean,
    holds: Boolean, holdDescription: String, onHold: (pressed: Boolean) -> Unit, onLetGo: () -> Unit, modifier: Modifier, onClick: () -> Unit,
) {
    LaunchedEffect(pressed) { if (!pressed) onLetGo() }
    Box(
        modifier.height(56.dp).clip(CircleShape).background(Ytm.chipSelBg)
            .combinedClickable(
                source, LocalIndication.current, enabled = enabled || holds, onClickLabel = description, role = Role.Button,
                onLongClickLabel = holdDescription, onLongClick = if (holds) ({ onHold(pressed) }) else null, hapticFeedbackEnabled = false,
            ) { if (enabled) onClick() }
            .semantics {
                contentDescription = description
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Ytm.chipSelFg.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(26.dp))
    }
}

/** Shuffle and repeat: a plain icon, on a tonal box when it is on. [mark] is a small sign in its corner. */
@Composable
private fun ModeToggle(icon: ImageVector, description: String, on: Boolean, enabled: Boolean, mark: String? = null, onClick: () -> Unit) {
    val lit = on && enabled
    // Drawn 40 wide; taps land in a 48 box around it, and the press shows on the drawn one.
    val press = remember { MutableInteractionSource() }
    val tint = (if (lit) Ytm.chipSelFg else Ytm.npDim).let { if (enabled) it else it.copy(alpha = 0.4f) }
    Box(
        Modifier.size(40.dp).minTouchTarget()
            .toggleable(on, press, indication = null, enabled = enabled, role = Role.Checkbox) { onClick() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        ToggleBox(lit, press) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            if (mark != null && enabled) {
                Text(mark, color = tint, style = tight(9.sp, FontWeight.ExtraBold), modifier = Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 6.dp))
            }
        }
    }
}

/** What a toggle is drawn on: nothing while it is off, a tonal rounded box while it is on. The press shows on it. */
@Composable
internal fun ToggleBox(on: Boolean, press: InteractionSource, content: @Composable BoxScope.() -> Unit) {
    val motion = LocalMotion.current
    val corner by animateFloatAsState(if (on) 12f else 20f, motion.moveTween(220), label = "toggleCorner")
    val back by animateColorAsState(if (on) Ytm.chipSelBg else Ytm.chipSelBg.copy(alpha = 0f), motion.fadeTween(180), label = "toggleBack")
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(corner.dp)).background(back).indication(press, LocalIndication.current),
        contentAlignment = Alignment.Center, content = content,
    )
}

/** The shape of the button at [index] of [count] in a row of connected ones: round at the row's ends, nearly square ([inner]) between. */
internal fun connected(index: Int, count: Int, inner: Dp = 8.dp): RoundedCornerShape {
    val start = if (index == 0) 24.dp else inner
    val end = if (index == count - 1) 24.dp else inner
    return RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end)
}

/** The shape of a small play button, 40 to 48 large: a circle, and in the Material You look a rounded box while it plays. */
@Composable
internal fun playShape(playing: Boolean): Shape {
    if (LocalSpec.current.style != LookStyle.Material) return CircleShape
    val motion = LocalMotion.current
    val corner by animateFloatAsState(if (playing) 14f else 24f, motion.moveTween(220, FastOutSlowInEasing), label = "playShape")
    return RoundedCornerShape(corner.dp)
}
