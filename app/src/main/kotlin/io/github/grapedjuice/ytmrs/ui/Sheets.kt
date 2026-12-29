package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.ui.glass.TOAST
import io.github.grapedjuice.ytmrs.ui.glass.glass
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * A bottom sheet in the app's own look: the menu color, 28 corners, a short handle, a
 * dimmed scrim. It follows the finger and settles on a critically damped spring from the
 * release velocity. A [tall] sheet (Up next) reaches nearly to the top and opens at 44%,
 * with a stop there and at full height; a short one sizes to its content.
 * [content] gets the modifier that makes its header draggable too. One that only [asks] something is a
 * box in the middle of the screen in the Material You and Liquid Glass looks ([AskBox]).
 */
@Composable
fun BottomSheet(
    open: Boolean,
    onDismiss: () -> Unit,
    tall: Boolean = false,
    asks: Boolean = false,
    content: @Composable ColumnScope.(dragArea: Modifier) -> Unit,
) {
    if (asks && LocalSpec.current.style != LookStyle.Aeri) return AskBox(open, onDismiss, content)
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(Float.MAX_VALUE) }
    var height by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(open) }
    val scrim by animateFloatAsState(if (open) 1f else 0f, motion.fadeTween(250, ColorEase), label = "scrim")
    if (open) shown = true
    if (!shown && scrim == 0f) return

    BackHandler(enabled = open, onBack = onDismiss)

    val spring = if (tall) motion.spring(420f, 0.92f, 0.5f) else motion.spring(420f, 1f, 0.5f)
    fun rest() = if (tall) height * 0.44f else 0f
    // The finger's speed when a drag let the sheet go, so it leaves at that speed.
    var releaseVelocity by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open, height) {
        if (height == 0f) return@LaunchedEffect
        if (open) {
            if (offset.value > height) offset.snapTo(height + 30f)
            offset.animateTo(rest(), spring)
        } else {
            val v = releaseVelocity
            releaseVelocity = 0f
            // With Reduce motion it stays put and fades out with the scrim.
            if (!motion.still || v != 0f) offset.animateTo(height + 30f, spring, v)
            shown = false
        }
    }
    val dismiss = { v: Float ->
        releaseVelocity = v
        onDismiss()
    }
    val drag = Modifier.pointerInput(tall) {
        var y0 = 0f
        axisDrags(
            accept = { it == Axis.Y },
            onStart = { y0 = offset.value },
            onDrag = { _, d ->
                var y = y0 + d.y
                if (y < 0) y *= if (tall) 0.3f else 0.25f
                scope.launch { offset.snapTo(y) }
            },
            onEnd = { _, v ->
                if (tall) {
                    val projected = offset.value + v.y * 0.18f
                    val stops = listOf(0f, height * 0.44f, height + 30f)
                    val best = stops.minBy { kotlin.math.abs(it - projected) }
                    if (best > height) dismiss(v.y) else scope.launch { offset.animateTo(best, spring, v.y) }
                } else if (offset.value > 140.dp.toPx() || v.y > 500.dp.toPx()) {
                    dismiss(v.y)
                } else {
                    scope.launch { offset.animateTo(0f, spring, v.y) }
                }
            },
        )
    }

    // A tall sheet of glass is solid while it is on its way or under a finger: it would blur nearly the
    // whole screen anew on every frame. Once it rests at a stop, what is under it fades in.
    val openNow by rememberUpdatedState(open)
    val atRest = remember { derivedStateOf { openNow && height > 0f && (offset.value == 0f || offset.value == height * 0.44f) } }
    val seen = remember { Animatable(0f) }
    // With Reduce motion it does not slide.
    val solidMoving = tall && !motion.still
    if (solidMoving) {
        LaunchedEffect(motion) {
            snapshotFlow { atRest.value }.collectLatest { if (it) seen.animateTo(1f, motion.fadeTween(180, ColorEase)) else seen.snapTo(0f) }
        }
    }
    val clear: () -> Float = remember(solidMoving) { { if (!solidMoving) 1f else if (atRest.value) seen.value else 0f } }

    Box(Modifier.fillMaxSize()) {
        // The scrim: dims what is under the sheet and closes it when tapped.
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = scrim }
                .background(Color.Black.copy(alpha = sheetScrim()))
                .then(if (open) Modifier.clickable(interactionSource = null, indication = null, onClick = onDismiss) else Modifier),
        )
        val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp
        val shape = sheetShape(tall)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sheetMod = if (tall) Modifier.height(maxHeight - top) else Modifier.heightIn(max = maxHeight * 0.92f)
            Column(
                Modifier.align(Alignment.BottomCenter).sheetWidth(tall).then(sheetMod)
                    .onSizeChanged { height = it.height.toFloat() }
                    .graphicsLayer {
                        translationY = offset.value.coerceAtMost(height + 60f)
                        // Reduce motion: the sheet does not slide; it fades with its scrim.
                        if (motion.still) alpha = scrim
                    }
                    .sheetFace(shape, tall, clear),
            ) {
                SheetGround {
                    SheetHandle(drag)
                    content(drag)
                }
            }
        }
    }
}

/** The bottom inset a sheet's content leaves under itself (the gesture area plus 6). */
@Composable
fun sheetBottom(): Dp = if (LocalAskBox.current) 22.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(16.dp) + 6.dp

/** How long a toast stays, before any accessibility setting lengthens it. */
internal const val TOAST_MS = 4100L

/** The least time a toast with Undo stays while an accessibility service is on. */
internal const val TOAST_ACTION_A11Y_MS = 10_000L

/**
 * How long a toast stays: [recommended] is the system's time for it (the user's "time to take
 * action" setting, or [TOAST_MS]); one with an action stays at least [TOAST_ACTION_A11Y_MS]
 * while an accessibility service ([a11yOn]) is on, so there is time to reach Undo.
 */
internal fun toastTimeoutMs(recommended: Long, hasAction: Boolean, a11yOn: Boolean): Long =
    if (hasAction && a11yOn) maxOf(recommended, TOAST_ACTION_A11Y_MS) else recommended

/** [toastTimeoutMs] for this device's accessibility settings. */
internal fun toastTimeoutMs(context: Context, hasAction: Boolean): Long {
    val am = context.getSystemService(AccessibilityManager::class.java) ?: return TOAST_MS
    val recommended = if (Build.VERSION.SDK_INT >= 29) {
        val flags = AccessibilityManager.FLAG_CONTENT_TEXT or (if (hasAction) AccessibilityManager.FLAG_CONTENT_CONTROLS else 0)
        am.getRecommendedTimeoutMillis(TOAST_MS.toInt(), flags).toLong()
    } else {
        TOAST_MS
    }
    return toastTimeoutMs(recommended, hasAction, am.isEnabled)
}

/** A running value in a toast (the volume) is read out once it has not changed for this long. */
internal const val TOAST_SAID_MS = 500L

/**
 * The toast: fades and rises in over 250 ms, stays 4.1 s (longer when the accessibility
 * settings ask for it, see [toastTimeoutMs]), fades out over 400 ms. Screen readers announce
 * it as it appears. [bottom] is how far above the screen's bottom edge it sits. In the Material You
 * look it has the colors and the small corners of a snackbar.
 *
 * While a running value changes (see [Toasts.running]) the popup stays, its time starting over
 * with each change; screen readers read the newest value when the changes pause.
 */
@Composable
fun ToastHost(ui: Ui, bottom: Dp) {
    ToastPopup(ui.toast, bottom, overSheet = ui.sheet != Sheet.None, dismiss = ui::dismissToast)
}

/** [ToastHost]'s drawing of [t]; [dismiss] gets its id once it is done with. */
@Composable
internal fun ToastPopup(t: ToastMessage?, bottom: Dp, overSheet: Boolean, dismiss: (Long) -> Unit) {
    if (t == null) return
    val motion = LocalMotion.current
    val context = LocalContext.current
    val shown = remember(t.popup) { Animatable(0f) }
    LaunchedEffect(t.id) {
        shown.animateTo(1f, motion.fadeTween(250, Settle))
        delay(toastTimeoutMs(context, t.act != null))
        shown.animateTo(0f, motion.fadeTween(400, Settle))
        dismiss(t.id)
    }
    var said by remember(t.popup) { mutableStateOf(t.text) }
    LaunchedEffect(t.id) {
        if (said != t.text) {
            delay(TOAST_SAID_MS)
            said = t.text
        }
    }
    val material = LocalSpec.current.style == LookStyle.Material
    val colors = MaterialTheme.colorScheme
    val shape = Ytm.corners.panel(if (material) 5 else 16)
    val glass = isGlass()
    val bottomAnim by animateFloatAsState(bottom.value, motion.moveTween(300), label = "toastBottom")
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.padding(start = 14.dp, end = 14.dp, bottom = bottomAnim.dp).fillMaxWidth().heightIn(min = 50.dp)
                .graphicsLayer {
                    alpha = shown.value
                    translationY = (1f - shown.value) * 16.dp.toPx()
                    val s = 0.98f + 0.02f * shown.value
                    scaleX = s
                    scaleY = s
                }
                .then(if (glass) Modifier else Modifier.dropShadow(shape, Shadow(radius = 24.dp, color = Ytm.shadow(0.4f), offset = DpOffset(0.dp, 8.dp))))
                .blockPointers()
                .then(
                    if (glass) {
                        // A sheet is not in the picture under it: over one it shows hardly anything.
                        Modifier.glass(Ytm.corners.bar(20), strength = if (overSheet) 0.94f else TOAST) { it.toastBg }
                    } else {
                        Modifier.clip(shape).background(if (material) colors.inverseSurface else Ytm.toastBg)
                    },
                )
                .then(if (t.topic == null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A running value is read from this box, not from the text in it: the box is the live
            // region that owns the words, and they change only when the value has stopped.
            val words = said
            Box(
                Modifier.weight(1f).padding(vertical = 8.dp).then(
                    if (t.topic == null) {
                        Modifier
                    } else {
                        Modifier.clearAndSetSemantics {
                            liveRegion = LiveRegionMode.Polite
                            text = AnnotatedString(words)
                        }
                    },
                ),
                propagateMinConstraints = true,
            ) {
                Text(
                    t.text, color = if (material) colors.inverseOnSurface else Ytm.toastText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            val act = t.act
            if (act != null) {
                Spacer(Modifier.width(10.dp))
                // 48 to touch; the press shows on that, inside the 50 toast.
                Box(
                    Modifier.heightIn(min = 48.dp).clip(Ytm.corners.panel(8))
                        .clickable(role = Role.Button) {
                            act()
                            dismiss(t.id)
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(t.label), color = if (material) colors.inversePrimary else if (glass && Ytm.light) Ytm.accentText else Ytm.accentOnDark, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** A sheet's title line (Sleep timer, Lyrics). */
@Composable
fun SheetTitle(text: String) {
    if (LocalSpec.current.style == LookStyle.Material) {
        Text(text, color = Ytm.text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp))
        return
    }
    Text(
        text, color = Ytm.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
    )
}
