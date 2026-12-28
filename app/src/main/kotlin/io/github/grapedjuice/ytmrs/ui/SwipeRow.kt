package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.glass.besideRow
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.steps.LocalFirstSteps
import io.github.grapedjuice.ytmrs.ui.steps.Spot
import io.github.grapedjuice.ytmrs.ui.steps.Step
import io.github.grapedjuice.ytmrs.ui.steps.stepSpot
import kotlin.math.sign
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The red behind a row being swiped away. */
val RemoveRed = Color(0xFFC4253A)

/**
 * A row at least 64 tall (taller when large text needs it) that can be swiped. Right ([onSwipeRight], Play next): the accent shows behind
 * it with [rightLabel], the icon grows once the swipe is far enough (30%), and the row
 * springs back. Left ([onSwipeLeft], Remove): red with [leftLabel]; past 35% (or a flick)
 * the row slides out and [onSwipeLeft] runs. A way not offered only gives a little (12%).
 * Taps and long presses go to [onClick] and [onLongClick].
 *
 * For TalkBack and Switch Access the row is one node (its texts read together) with a tap
 * ([clickLabel], "Play" unless given), a long press ([longClickLabel], "More options") and
 * each swipe as a named action ([rightLabel], [leftLabel]).
 */
@Composable
fun SwipeRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onSwipeRight: (() -> Unit)? = null,
    rightLabel: String = "",
    onSwipeLeft: (() -> Unit)? = null,
    leftLabel: String = "",
    background: Color = Color.Transparent,
    clickLabel: String? = null,
    longClickLabel: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    // The gesture below lives as long as the row; it reads the newest callbacks through these,
    // so a row that moved (a reorder) acts on the song it shows now, not the one it first had.
    val tap by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongClick)
    val left by rememberUpdatedState(onSwipeLeft)
    val right by rememberUpdatedState(onSwipeRight)
    // Which way it is swiped: -1, 0 or 1. The row follows the finger as it is drawn; it is composed again only when this changes.
    val way by remember { derivedStateOf { x.value.sign } }
    val tapLabel = clickLabel ?: stringResource(R.string.play)
    val menuLabel = longClickLabel ?: stringResource(R.string.more_options)
    val hasLong = onLongClick != null
    val steps = LocalFirstSteps.current
    // On glass, or over the blurred cover, no one color is the right one behind the row: what is beside it ends where it does.
    val clear = isGlass() && background == Color.Transparent
    val beside = if (clear) Modifier.besideRow { x.value } else Modifier
    val a11y = Modifier.semantics(mergeDescendants = true) {
        // `this.`: the row's own onClick and onLongClick parameters share these names.
        this.onClick(label = tapLabel) { tap(); true }
        if (hasLong) this.onLongClick(label = menuLabel) { long?.invoke(); true }
        customActions = listOfNotNull(
            if (onSwipeRight != null) CustomAccessibilityAction(rightLabel) { right?.invoke(); right != null } else null,
            if (onSwipeLeft != null) CustomAccessibilityAction(leftLabel) { left?.invoke(); left != null } else null,
        )
    }
    Box(modifier.stepSpot(Spot.SongRow, here = onSwipeRight != null).then(a11y).fillMaxWidth().clipToBounds().onSizeChanged { width = it.width.toFloat() }) {
        if (way > 0f && onSwipeRight != null) {
            val armed by remember { derivedStateOf { x.value > width * 0.3f } }
            val armScale by animateFloatAsState(if (armed) 1.25f else 1f, motion.moveTween(160), label = "arm")
            Row(
                Modifier.matchParentSize().then(beside).background(Ytm.accent).padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.ListStart, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(20.dp).graphicsLayer { scaleX = armScale; scaleY = armScale })
                Spacer(Modifier.width(10.dp))
                Text(rightLabel, color = Ytm.onAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (way < 0f && onSwipeLeft != null) {
            Row(
                Modifier.matchParentSize().then(beside).background(RemoveRed).padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                Text(leftLabel, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(10.dp))
                Icon(Icons.Trash, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        // The row's height: 64, or what its content needs at a large font size. Its content
        // gets that as its least height, so a fill-height row centers in it as before.
        Box(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .graphicsLayer { translationX = x.value }
                .then(if (way != 0f && !clear) Modifier.background(if (background == Color.Transparent) Ytm.menu else background, Ytm.corners.panel(16)) else Modifier)
                .pointerInput(onSwipeLeft != null, onSwipeRight != null) {
                    axisDrags(
                        onTap = { tap() },
                        onLongPress = if (onLongClick != null) ({ long?.invoke() }) else null,
                        accept = { it == Axis.X },
                        onDrag = { _, d ->
                            var dx = d.x
                            if (dx > 0 && right == null) dx *= 0.12f
                            if (dx < 0 && left == null) dx *= 0.12f
                            scope.launch { x.snapTo(dx) }
                        },
                        // A swipe that was taken away does nothing to the song.
                        onCancel = { scope.launch { x.animateTo(0f, motion.moveTween(260)) } },
                        onEnd = { _, vel ->
                            val dx = x.value
                            val w = width
                            scope.launch {
                                when {
                                    right != null && (dx > w * 0.3f || (dx > 50.dp.toPx() && vel.x > 500.dp.toPx())) -> {
                                        right?.invoke()
                                        steps?.did(Step.SwipeSong)
                                        x.animateTo(0f, motion.moveTween(260))
                                    }
                                    left != null && (dx < -w * 0.35f || (dx < -50.dp.toPx() && vel.x < -500.dp.toPx())) -> {
                                        // Taken now, as the finger lets go: the row's song at that moment.
                                        val remove = left
                                        x.animateTo(-w, motion.moveTween(200, FastOutLinearInEasing))
                                        delay(20)
                                        remove?.invoke()
                                        x.snapTo(0f)
                                    }
                                    else -> x.animateTo(0f, motion.moveTween(260))
                                }
                            }
                        },
                    )
                },
            propagateMinConstraints = true,
            content = content,
        )
    }
}
