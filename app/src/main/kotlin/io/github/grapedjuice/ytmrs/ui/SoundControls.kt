package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.show
import io.github.grapedjuice.ytmrs.player.Normalization
import io.github.grapedjuice.ytmrs.player.QuickSound
import io.github.grapedjuice.ytmrs.player.RoomSize
import io.github.grapedjuice.ytmrs.player.TempoSound
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.soundKey
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.settings.Segmented
import io.github.grapedjuice.ytmrs.ui.settings.Toggle
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

/** The reverb: how much of it and, once there is any, the room. As Settings and Now Playing's sheet both show it ([ring]: the color it sits on). */
@Composable
internal fun ReverbControls(enabled: Boolean, ring: Color) {
    val sound = YtmServices.get(LocalContext.current).soundPrefs
    val amount by sound.reverb.collectAsState()
    val room by sound.room.collectAsState()
    Column(Modifier.padding(horizontal = 14.dp)) {
        Stepped(
            amount.toFloat(), 0f, 100f, 5f, 0f, enabled, stringResource(R.string.reverb),
            if (amount == 0) stringResource(R.string.off) else stringResource(R.string.percent, amount),
            stringResource(R.string.less_reverb), stringResource(R.string.more_reverb), ring,
        ) { sound.setReverb(it.roundToInt()) }
        if (enabled && amount > 0) {
            Box(Modifier.padding(top = 2.dp, bottom = 12.dp)) {
                Segmented(listOf(stringResource(R.string.room_room), stringResource(R.string.room_hall), stringResource(R.string.room_big_hall)), room.ordinal) {
                    sound.setRoom(RoomSize.entries[it])
                }
            }
        }
    }
}

/** The left/right balance. */
@Composable
internal fun BalanceControl(ring: Color) {
    val sound = YtmServices.get(LocalContext.current).soundPrefs
    val balance by sound.balance.collectAsState()
    Column(Modifier.padding(horizontal = 14.dp)) {
        Stepped(
            balance.toFloat(), -100f, 100f, 5f, 0f, true, stringResource(R.string.balance),
            when {
                balance == 0 -> stringResource(R.string.balance_center)
                balance < 0 -> stringResource(R.string.balance_left, -balance)
                else -> stringResource(R.string.balance_right, balance)
            },
            stringResource(R.string.more_left), stringResource(R.string.more_right), ring,
        ) { sound.setBalance(it.roundToInt()) }
    }
}

/** In a song's info: how far normalization turns it up or down. Nothing while it is off, or before YouTube has said how loud the song is. */
@Composable
internal fun LoudnessInfo(ui: Ui, track: Track) {
    val services = YtmServices.get(LocalContext.current)
    val norm by services.playbackPrefs.normalization.collectAsState()
    val state by ui.player.state.collectAsState()
    val loudness = services.loudness[track.id]
    if (norm == Normalization.Off || (loudness == null && state.mediaId != track.id)) return
    // To a tenth of a dB, as it is shown.
    val tenths = (norm.db(loudness) * 10f).roundToInt()
    val db = NumberFormat.getNumberInstance().format(abs(tenths) / 10.0)
    InfoLabel(stringResource(R.string.normalization))
    Text(
        when {
            tenths > 0 -> stringResource(R.string.turned_up, db)
            tenths < 0 -> stringResource(R.string.turned_down, db)
            loudness == null -> stringResource(R.string.loudness_unknown)
            else -> stringResource(R.string.loudness_level)
        },
        color = Ytm.text, fontSize = 14.5.sp,
    )
}

/** "Remember for this song": the song that plays keeps the sound that is in, and what it is changed to while it plays. */
@Composable
internal fun RememberSong(ui: Ui) {
    val services = YtmServices.get(LocalContext.current)
    val memory = services.soundMemory
    val own by memory.own.collectAsState()
    val inUse by services.playbackPrefs.tempoOn.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    val queue by ui.player.queue.collectAsState()
    val track = queue.current?.item?.toTrack() ?: return
    // An episode's is its show's, which keeps its speed by itself.
    val show = track.show?.name
    val title = stringResource(if (show != null) R.string.remember_podcast else R.string.remember_song)
    val detail = stringResource(if (show != null) R.string.remember_podcast_detail else R.string.remember_song_detail, show ?: track.title)
    Toggle(title, detail, own) { on ->
        if (on) {
            memory.remember(track, tempoInUse = inUse && !jam.active)
        } else {
            val gone = memory.forget(setOf(track.soundKey))
            if (gone.isNotEmpty()) ui.toast(ui.plural(R.plurals.song_sounds_forgotten, 1, 1)) { memory.putBack(gone) }
        }
    }
}

/** The one-tap sounds: a tap puts one in, another takes it out again. Night goes with any of them, and in a jam. */
@Composable
internal fun QuickSounds(enabled: Boolean) {
    val services = YtmServices.get(LocalContext.current)
    val prefs = services.playbackPrefs
    val sound = services.soundPrefs
    val speed by prefs.speed.collectAsState()
    val keepPitch by prefs.keepPitch.collectAsState()
    val transpose by prefs.transpose.collectAsState()
    val reverb by sound.reverb.collectAsState()
    val room by sound.room.collectAsState()
    val night by sound.night.collectAsState()
    val now = QuickSound.of(TempoSound(speed, keepPitch, transpose, reverb, room))
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (q in QuickSound.entries) {
            SoundChip(stringResource(if (q == QuickSound.SlowedReverb) R.string.slowed_reverb else R.string.sped_up), enabled && now == q, enabled) { services.soundMemory.quick(q) }
        }
        SoundChip(stringResource(R.string.night), night, true) { sound.setNight(!night) }
    }
}

/** A chip to switch on and off: 34 high in a 48 touch area, a check when on. */
@Composable
private fun SoundChip(label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val fg = if (on) Ytm.chipSelFg else Ytm.text
    val press = remember { MutableInteractionSource() }
    // Material's filter chip: an outline until it is on.
    val material = LocalSpec.current.style == LookStyle.Material
    val shape = Ytm.corners.button(if (material) 8 else 17)
    val back = if (on) Ytm.chipSelBg else if (material) Color.Transparent else Ytm.surface2
    Box(
        Modifier.minTouchTarget().toggleable(on, press, indication = null, enabled = enabled, role = Role.Switch) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.38f }.heightIn(min = 34.dp).clip(shape)
                .background(back).then(if (material && !on) Modifier.border(1.dp, Ytm.line2, shape) else Modifier).indication(press, LocalIndication.current).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (on) {
                Icon(Icons.Check, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, color = fg, style = tight(13.sp, FontWeight.SemiBold))
        }
    }
}
