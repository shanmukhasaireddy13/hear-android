package io.github.grapedjuice.ytmrs.ui.np

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.Sleep
import io.github.grapedjuice.ytmrs.player.YtmServices
import androidx.compose.foundation.layout.RowScope
import io.github.grapedjuice.ytmrs.ui.ColorEase
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.MenuItem
import io.github.grapedjuice.ytmrs.ui.PlaceIcons
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.fittingSize
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.playerGlass
import io.github.grapedjuice.ytmrs.ui.material.connected
import io.github.grapedjuice.ytmrs.ui.openPlayOn
import io.github.grapedjuice.ytmrs.ui.playsElsewhere
import io.github.grapedjuice.ytmrs.ui.rememberOutputName
import io.github.grapedjuice.ytmrs.ui.steps.Spot
import io.github.grapedjuice.ytmrs.ui.steps.stepSpot
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.delay

/** What the actions are worked out from. */
internal class NpScene(
    val ui: Ui,
    val queue: QueueView,
    /** Nothing is loaded. */
    val empty: Boolean,
    /** A computer's player is shown: what is about the phone's own has no place then. */
    val away: Boolean,
)

/**
 * How an action looks right now, and what it does. In the row [on] lights it in the accent, and a
 * [badge] over 0 is counted on its icon; in the menu [words] say how it is set.
 */
internal class NpButton(
    val icon: ImageVector,
    val label: String,
    val on: Boolean = false,
    val badge: Int = 0,
    val enabled: Boolean = true,
    val words: String? = null,
    /** The [label] is a device's own name, which may be long: that is cut before the row's other labels get too small. */
    val named: Boolean = false,
    /** What a tap does, for screen readers, where the [label] is a name. */
    val tap: String? = null,
    /** What the first steps know it as. */
    val spot: Spot? = null,
    val onClick: () -> Unit,
)

/** One of Now Playing's actions. [button] is null while it has no place there. */
internal class NpAction(val button: @Composable (NpScene) -> NpButton?)

// With nothing playing there are no lyrics and no queue to show: those two are dimmed.
internal val lyricsAction = NpAction { scene ->
    val ui = scene.ui
    NpButton(Icons.Mic, stringResource(R.string.lyrics), enabled = !scene.empty, spot = Spot.LyricsButton) { ui.openLyrics() }
}

internal val upNextAction = NpAction { scene ->
    val ui = scene.ui
    val added = scene.queue.user.size
    val jam by ui.player.jam.state.collectAsState()
    NpButton(Icons.ListMusic, stringResource(R.string.up_next), badge = if (jam.active || scene.away) 0 else added, enabled = !scene.empty) { ui.show(Sheet.Queue) }
}

// Where the music plays: a speaker, TV or computer, the headphones, or this phone. Opens the sheet that moves it.
internal val outputAction = NpAction { scene ->
    val ui = scene.ui
    val away = playsElsewhere(ui)
    val output = rememberOutputName()
    NpButton(
        if (away != null) PlaceIcons.Cast else Icons.Headphones, away ?: output ?: stringResource(R.string.this_phone),
        on = away != null || output != null, named = away != null || output != null, tap = stringResource(R.string.play_on),
    ) { ui.openPlayOn() }
}

internal val sleepAction = NpAction { scene ->
    if (scene.away) return@NpAction null
    val ui = scene.ui
    val sleep by ui.player.sleep.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    NpButton(Icons.Moon, stringResource(R.string.sleep_timer), words = sleepWords(sleep)) {
        if (jam.active) ui.toast(ui.string(R.string.jam_sleep_off)) else ui.show(Sheet.Sleep)
    }
}

// In a jam it says how many are listening.
internal val jamAction = NpAction { scene ->
    if (scene.away) return@NpAction null
    val ui = scene.ui
    val jam by ui.player.jam.state.collectAsState()
    val words = when {
        !jam.active -> null
        jam.members.isEmpty() -> stringResource(R.string.jam_in_a_jam)
        else -> stringResource(R.string.jam_listening_count, jam.members.size)
    }
    NpButton(Icons.Users, stringResource(R.string.jam), words = words) { ui.openJam() }
}

/** The minutes the sleep timer has left, or that it waits for the end of the song; null while it is off. */
@Composable
private fun sleepWords(sleep: Sleep): String? {
    val timer = YtmServices.get(LocalContext.current).sleepTimer
    var left by remember(sleep) { mutableStateOf(timer.minutesLeft()) }
    LaunchedEffect(sleep) {
        while (sleep is Sleep.After) {
            delay(1000)
            left = timer.minutesLeft()
        }
    }
    return when (sleep) {
        Sleep.Off -> null
        Sleep.EndOfSong -> stringResource(R.string.sleep_end_short)
        is Sleep.After -> stringResource(R.string.sleep_min_short, (left ?: 0).coerceAtLeast(1))
    }
}

/** The row under the transport: what most people use, always these three. */
internal val rowActions: List<NpAction> = listOf(lyricsAction, upNextAction, outputAction)

/**
 * The player's own actions, on top of the menu its three dots open, in order. A feature adds its own
 * here, one line (an [NpAction] in the feature's file).
 */
internal val menuActions: List<NpAction> = listOf(sleepAction, jamAction, soundAction, commentsAction)

/** What can be on while only the player's menu shows it. */
internal enum class Running(@param:StringRes val words: Int) {
    Sleep(R.string.sleep_timer_on),
    Jam(R.string.jam_in_a_jam),

    /** The song has a sound of its own. */
    Sound(R.string.own_sound),
}

/**
 * What the accent dot on the player's menu button stands for; no dot with nothing in it. With nothing
 * playing ([empty]) that menu doesn't open, and for a computer's player ([away]) it has none of these.
 */
internal fun running(sleep: Boolean, jam: Boolean, ownSound: Boolean, empty: Boolean, away: Boolean): List<Running> =
    if (empty || away) emptyList() else listOfNotNull(Running.Sleep.takeIf { sleep }, Running.Jam.takeIf { jam }, Running.Sound.takeIf { ownSound })

/** Between the row's columns, and at the sides in each. */
private val COLUMN_GAP = 6.dp
private val COLUMN_PAD = 4.dp

/**
 * The one size, in sp, of all the row's labels: as large as [fits] lets every one of them be. The
 * [names] of devices count only while that shrinks the others a little; past that they are cut.
 */
internal fun labelSize(words: List<String>, names: List<String>, fits: (text: String, size: Float) -> Boolean): Float {
    val all = words + names
    val size = fittingSize(most = 11.5f, least = 10f) { s -> all.all { fits(it, s) } }
    if (all.all { fits(it, size) }) return size
    return fittingSize(most = 11.5f, least = 7f) { s -> words.all { fits(it, s) } }
}

/**
 * Where what is seen of [Actions] begins, for a look whose buttons have no box: the top of its icons. The mic's
 * head, the highest of them, is one of the icon's 24 units down.
 */
internal val ActionsInk = HorizontalAlignmentLine(::minOf)
private val ICON_SIZE = 21.dp

/** The row under the transport: [rowActions] in equal columns. */
@Composable
internal fun Actions(ui: Ui, queue: QueueView, empty: Boolean, away: Boolean = false) {
    val scene = remember(ui, queue, empty, away) { NpScene(ui, queue, empty, away) }
    val buttons = rowActions.mapNotNull { it.button(scene) }
    val material = LocalSpec.current.style == LookStyle.Material
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // What a label has of its column, a pixel less for rounding.
        val room = with(density) { (constraints.maxWidth - COLUMN_GAP.roundToPx() * (buttons.size - 1)) / buttons.size - COLUMN_PAD.roundToPx() * 2 - 1 }
        val (names, words) = buttons.partition { it.named }.let { (n, w) -> n.map { it.label } to w.map { it.label } }
        val size = remember(names, words, room, measurer, uiFont) {
            labelSize(words, names) { text, s -> measurer.measure(text, tight(s.sp, FontWeight.SemiBold), softWrap = false, maxLines = 1).size.width <= room }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP)) {
            buttons.forEachIndexed { i, b -> ActionButton(b, size, connected(i, buttons.size).takeIf { material }) }
        }
    }
}

/** The rows of [menuActions], for the menu of [track], the song that played when it was opened. */
@Composable
internal fun PlayerMenuRows(ui: Ui, track: Track) {
    val state by ui.player.state.collectAsState()
    // The queue as it was then: the next song may begin with the menu open, and the comments stay this one's.
    val queue = remember(track) { ui.player.queue.value }
    val scene = NpScene(ui, queue, empty = state.mediaId == null, away = state.computer != null)
    val buttons = menuActions.mapNotNull { it.button(scene) }
    for (b in buttons) {
        val words = b.words
        MenuItem(b.icon, b.label, enabled = b.enabled, trailing = if (words != null) ({ MenuWords(words) }) else null) {
            ui.closeSheet()
            b.onClick()
        }
    }
}

/** How something is set, at the end of its row. */
@Composable
private fun MenuWords(words: String) {
    Text(
        words, color = Ytm.dim, style = tight(14.sp, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"),
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp).widthIn(max = 160.dp),
    )
}

/** One of the row. With a [box] it stands on one of that shape, tonal while it is [NpButton.on]; without, on nothing until it is pressed. */
@Composable
private fun RowScope.ActionButton(b: NpButton, size: Float, box: Shape?) {
    val motion = LocalMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.95f else 1f, motion.moveTween(160), label = "actPress")
    val bg by animateFloatAsState(if (pressed) 1f else 0f, motion.fadeTween(200, ColorEase), label = "actBg")
    val glass = isGlass()
    // On glass the small words need all the ink there is; the icon says that it is on.
    val color = if (glass) PText else if (box != null && b.on) Ytm.chipSelFg else if (b.on) Ytm.accentText else PDim
    Column(
        Modifier.weight(1f).then(if (b.spot != null) Modifier.stepSpot(b.spot) else Modifier).heightIn(min = 48.dp)
            .graphicsLayer {
                // Glass gives way by itself.
                if (!glass) { scaleX = press; scaleY = press }
                if (!b.enabled) alpha = 0.4f
            }
            .then(
                if (glass) Modifier.playerGlass(Ytm.corners.panel(16), source)
                else Modifier.clip(box ?: Ytm.corners.panel(16)).background(if (box == null) PChip.copy(alpha = PChip.alpha * bg) else if (b.on) Ytm.chipSelBg else Ytm.chipBg),
            )
            .clickable(source, indication = if (box != null) LocalIndication.current else null, enabled = b.enabled, onClickLabel = b.tap, role = Role.Button, onClick = b.onClick)
            .padding(horizontal = COLUMN_PAD),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val bare = box == null && !glass
        Box(
            if (!bare) Modifier else Modifier.layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                layout(p.width, p.height, mapOf(ActionsInk to (ICON_SIZE / 24).roundToPx())) { p.place(0, 0) }
            },
        ) {
            Icon(b.icon, contentDescription = null, tint = if (box != null && b.on) Ytm.chipSelFg else if (b.on) Ytm.accentText else PText, modifier = Modifier.size(ICON_SIZE))
            if (b.badge > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-5).dp).heightIn(min = 15.dp).clip(RoundedCornerShape(8.dp))
                        .background(Ytm.accent).padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(b.badge.toString(), color = Ytm.onAccent, style = tight(10.sp, FontWeight.ExtraBold))
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(b.label, color = color, style = tight(size.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
