package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.cast.CastDevice
import io.github.grapedjuice.ytmrs.cast.CastProtocol
import io.github.grapedjuice.ytmrs.cast.CastVolume
import io.github.grapedjuice.ytmrs.cast.LinkProblem
import io.github.grapedjuice.ytmrs.player.CastNote
import io.github.grapedjuice.ytmrs.player.CastState
import io.github.grapedjuice.ytmrs.player.Casting
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val Ui.casting: Casting get() = YtmServices.get(context).casting

/** The speakers and TVs on the Wi-Fi, in the "Play on" sheet. */
internal val speakersGroup = PlayOnGroup(
    at = { ui ->
        val state by ui.casting.state.collectAsState()
        (state as? CastState.On)?.device?.name
    },
    bringBack = { ui -> ui.casting.stop() },
    rows = { ui -> Speakers(ui) },
)

/**
 * They are looked for only while this is on screen, and once Android allows it. The one in use
 * has its volume under it.
 */
@Composable
private fun Speakers(ui: Ui) {
    val casting = ui.casting
    val network = rememberLocalNetwork()
    val state by casting.state.collectAsState()
    val found by casting.devices.collectAsState()
    val volume by casting.volume.collectAsState()
    val current = state.device
    PlaceTitle(stringResource(R.string.cast_devices), looking = network.allowed)
    if (!network.allowed) {
        PlaceNote(stringResource(R.string.cast_allow_detail))
        MenuItem(Icons.Shield, stringResource(R.string.cast_allow)) { network.ask() }
        return
    }
    LifecycleStartEffect(casting) {
        casting.look()
        onStopOrDispose { casting.stopLooking() }
    }
    val devices = remember(found, current) { withCurrent(found, current) }
    if (devices.isEmpty()) {
        var waited by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(NONE_FOUND_MS)
            waited = true
        }
        PlaceNote(stringResource(if (waited) R.string.cast_none else R.string.cast_looking))
    }
    for (device in devices) key(device.protocol, device.id) {
        val picked = current != null && device.isSame(current)
        val on = picked && state is CastState.On
        val busy = picked && !on
        PlaceRow(deviceIcon(device), device.name, if (busy) stringResource(R.string.cast_connecting) else deviceDetail(device), on, busy) {
            // A second tap gives up connecting.
            if (busy) casting.stop() else ui.player.castTo(device)
        }
        val level = volume
        if (on && level != null) SpeakerVolume(level) { casting.setVolume(it) }
    }
}

/** The speaker's own volume, which the phone's volume keys change too. */
@Composable
private fun SpeakerVolume(level: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(PlaceIcons.Volume, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        LineSlider(
            level.toFloat(), 0f, CastVolume.MAX.toFloat(), 1f, 0f, enabled = true,
            stringResource(R.string.cast_volume), stringResource(R.string.cast_volume_percent, level), ring = Ytm.menu, modifier = Modifier.weight(1f),
        ) { onChange(it.roundToInt()) }
    }
}

/** [found], and [current] at its top while the search does not have it: what the music plays on is always listed. */
internal fun withCurrent(found: List<CastDevice>, current: CastDevice?): List<CastDevice> =
    if (current == null || found.any { it.isSame(current) }) found else listOf(current) + found

private fun CastDevice.isSame(other: CastDevice): Boolean = protocol == other.protocol && id == other.id

private fun deviceIcon(device: CastDevice): ImageVector = when {
    device.audioOnly -> PlaceIcons.Speaker
    // A DLNA device does not say whether it has a screen.
    device.protocol == CastProtocol.DLNA -> PlaceIcons.Cast
    else -> PlaceIcons.Tv
}

/** The model it says it is, or else how it is played on. */
internal fun deviceDetail(device: CastDevice): String = device.model?.takeIf { it.isNotBlank() && it != device.name } ?: when (device.protocol) {
    CastProtocol.DLNA -> "DLNA"
    CastProtocol.FCAST -> "FCast"
    CastProtocol.CHROMECAST -> "Chromecast"
}

/** A toast about casting, in words. */
internal fun castNoteText(ui: Ui, note: CastNote): String = when (note) {
    CastNote.NoWifi -> ui.string(R.string.cast_no_wifi)
    CastNote.InJam -> ui.string(R.string.cast_in_jam)
    is CastNote.Failed -> ui.string(
        when (note.problem) {
            LinkProblem.UNREACHABLE -> R.string.cast_unreachable
            LinkProblem.NOT_A_RECEIVER -> R.string.cast_not_a_receiver
            LinkProblem.HUNG_UP, LinkProblem.STOPPED_ANSWERING, LinkProblem.LOST -> R.string.cast_failed
        },
        note.name,
    )
    is CastNote.Lost -> ui.string(R.string.cast_lost, note.name)
    is CastNote.Idle -> ui.string(R.string.cast_idle, note.name)
}

/** How long the search goes on before the sheet says that nothing was found (it goes on looking). */
private const val NONE_FOUND_MS = 6_000L
