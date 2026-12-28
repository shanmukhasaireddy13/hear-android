package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.NotificationButton
import io.github.grapedjuice.ytmrs.player.NotificationPrefs
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Reorder
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.Switch
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.tight

/** Settings › Playback's "Notification" group: which buttons the notification has, and their order. */
@Composable
internal fun NotificationGroup(model: AppModel) {
    val ui = LocalUi.current
    val prefs = model.services.notificationPrefs
    val order by prefs.buttons.collectAsState()
    Group(stringResource(R.string.grp_notification)) {
        val names = order.shown.map { stringResource(name(it)) }
        NavRow(Icons.Bell, stringResource(R.string.notification_buttons), names.joinToString(", ").ifEmpty { stringResource(R.string.notification_buttons_none) }) {
            ui.openSheet { NotificationButtonsSheet(prefs) }
        }
    }
}

private fun name(b: NotificationButton): Int = when (b) {
    NotificationButton.Like -> R.string.like
    NotificationButton.Shuffle -> R.string.shuffle
    NotificationButton.Repeat -> R.string.repeat
    NotificationButton.Radio -> R.string.notification_radio
    NotificationButton.Close -> R.string.close
}

private fun icon(b: NotificationButton): ImageVector = when (b) {
    NotificationButton.Like -> Icons.Heart
    NotificationButton.Shuffle -> Icons.ShuffleL
    NotificationButton.Repeat -> Icons.Repeat
    NotificationButton.Radio -> Icons.Radio
    NotificationButton.Close -> Icons.Close
}

private val RowHeight = 56.dp

/** The five buttons, each with a switch and a grip to move it by. */
@Composable
private fun NotificationButtonsSheet(prefs: NotificationPrefs) {
    val order by prefs.buttons.collectAsState()
    val now by rememberUpdatedState(order)
    val drag = remember { Reorder() }
    val motion = LocalMotion.current
    val rowPx = with(LocalDensity.current) { RowHeight.toPx() }
    val up = stringResource(R.string.notification_button_up)
    val down = stringResource(R.string.notification_button_down)
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.notification_buttons))
        Text(
            stringResource(R.string.notification_buttons_note), color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.35.em,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp),
        )
        order.all.forEachIndexed { i, b ->
            key(b) {
                val target = drag.target(rowPx, order.all.size)
                val lifted = i == drag.lifted
                val shift = when {
                    drag.lifted < 0 || lifted -> 0f
                    target > drag.lifted && i in (drag.lifted + 1)..target -> -rowPx
                    target < drag.lifted && i in target until drag.lifted -> rowPx
                    else -> 0f
                }
                // Dropped, the rows are in their new places already: nothing is left to slide.
                val moved by animateFloatAsState(shift, if (drag.lifted >= 0) motion.moveTween(220) else snap(), label = "buttonShift")
                val label = stringResource(name(b))
                val place = stringResource(R.string.notification_button_place, label, i + 1, order.all.size)
                Row(
                    Modifier.fillMaxWidth().height(RowHeight).zIndex(if (lifted) 5f else 0f)
                        .graphicsLayer { translationY = if (lifted) drag.dy else moved }
                        .padding(start = 8.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(48.dp)
                            .semantics {
                                contentDescription = place
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(up) { prefs.set(now.move(i, i - 1)); true }.takeIf { i > 0 },
                                    CustomAccessibilityAction(down) { prefs.set(now.move(i, i + 1)); true }.takeIf { i < order.all.lastIndex },
                                )
                            }
                            .pointerInput(b) {
                                detectVerticalDragGestures(
                                    onDragStart = { drag.lifted = now.all.indexOf(b); drag.dy = 0f },
                                    onVerticalDrag = { c, d -> c.consume(); drag.dy += d },
                                    onDragEnd = {
                                        val from = drag.lifted
                                        val to = drag.target(rowPx, now.all.size)
                                        drag.lifted = -1
                                        drag.dy = 0f
                                        if (from >= 0 && to != from) prefs.set(now.move(from, to))
                                    },
                                    onDragCancel = { drag.lifted = -1; drag.dy = 0f },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Grip, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(20.dp)) }
                    Icon(icon(b), contentDescription = null, tint = Ytm.text, modifier = Modifier.size(21.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(label, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Switch(b !in order.off, label) { prefs.set(now.with(b, it)) }
                }
            }
        }
    }
}
