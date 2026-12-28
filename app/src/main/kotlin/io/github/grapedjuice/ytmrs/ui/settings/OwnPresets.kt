package io.github.grapedjuice.ytmrs.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.EqPreset
import io.github.grapedjuice.ytmrs.player.EqPresets
import io.github.grapedjuice.ytmrs.player.SoundPrefs
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.NameAsk
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.shareText

/** One's own equalizer presets: a tap puts one in, its menu renames, shares or deletes it, and under them the ways to get one. */
@Composable
internal fun OwnPresets(model: AppModel) {
    val ui = LocalUi.current
    val playback = model.services.playbackPrefs
    val sound = model.services.soundPrefs
    val presets by sound.presets.collectAsState()
    val gains by playback.eqGains.collectAsState()
    val on by playback.eqOn.collectAsState()
    Group(stringResource(R.string.grp_own_presets)) {
        for (p in presets) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Radio(p.name, null, on && p.gains == gains, enabled = true) {
                        playback.setEqGains(p.gains)
                        playback.setEqOn(true)
                    }
                }
                IconButton(Icons.MoreV, stringResource(R.string.preset_more, p.name), { ui.openChoice(presetMenu(ui, sound, p)) }, modifier = Modifier.padding(end = 4.dp))
            }
            Divider()
        }
        NavRow(Icons.Plus, stringResource(R.string.save_preset), stringResource(R.string.save_preset_detail), chevron = false) {
            save(ui, sound, EqPreset("", gains))
        }
        Divider()
        NavRow(Icons.Copy, stringResource(R.string.paste_preset), stringResource(R.string.paste_preset_detail), chevron = false) {
            val text = ui.context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ui.context)
            val preset = text?.let { EqPresets.read(it.toString()) }
            if (preset == null) {
                ui.toast(ui.string(R.string.paste_preset_none))
            } else {
                save(ui, sound, preset) {
                    playback.setEqGains(preset.gains)
                    playback.setEqOn(true)
                }
            }
        }
    }
}

/** Asks for a name, and keeps [preset] under it. */
private fun save(ui: Ui, sound: SoundPrefs, preset: EqPreset, then: () -> Unit = {}) {
    ui.askName(
        NameAsk(ui.string(R.string.save_preset), preset.name, ui.string(R.string.save), hint = R.string.preset_name) { name ->
            sound.setPresets(EqPresets.save(sound.presets.value, preset.copy(name = name)))
            then()
            ui.toast(ui.string(R.string.preset_saved, name))
        },
    )
}

private fun presetMenu(ui: Ui, sound: SoundPrefs, preset: EqPreset): ChoiceMenu {
    val rename = {
        ui.askName(
            NameAsk(ui.string(R.string.rename_preset), preset.name, ui.string(R.string.rename), hint = R.string.preset_name) { name ->
                val next = EqPresets.rename(sound.presets.value, preset.name, name)
                if (next == sound.presets.value && name != preset.name) ui.toast(ui.string(R.string.preset_name_taken)) else sound.setPresets(next)
            },
        )
    }
    val copy = {
        ui.context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, EqPresets.write(preset)))
        ui.toast(ui.string(R.string.preset_copied))
    }
    val delete = {
        val before = sound.presets.value
        sound.setPresets(EqPresets.remove(before, preset.name))
        ui.toast(ui.string(R.string.preset_deleted, preset.name)) { sound.setPresets(before) }
    }
    val acts = listOf(
        R.string.rename to rename,
        R.string.share to { ui.shareText(preset.name, EqPresets.write(preset)) },
        R.string.copy_as_text to copy,
        R.string.delete_preset to delete,
    )
    return ChoiceMenu(preset.name, acts.map { Choice(ui.string(it.first)) }) { acts[it].second() }
}
