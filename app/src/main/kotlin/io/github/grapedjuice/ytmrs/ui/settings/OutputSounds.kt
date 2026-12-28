package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.Output
import io.github.grapedjuice.ytmrs.player.SoundMemory
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.tight

/** The speaker, a wire and each Bluetooth device can keep an equalizer: a switch for the one in use, and the others that do. */
@Composable
internal fun OutputSounds(model: AppModel) {
    val ui = LocalUi.current
    val services = model.services
    val memory = services.soundMemory
    DisposableEffect(services) {
        services.outputs.follow()
        onDispose { services.outputs.unfollow() }
    }
    val here by memory.output.collectAsState()
    val kept by memory.outputs.collectAsState()
    val songsOwn by memory.own.collectAsState()
    val now = here
    val others = kept.filter { it.output.key != now?.key }
    if (now == null && others.isEmpty()) return
    Group(stringResource(R.string.grp_outputs)) {
        if (now != null) {
            Toggle(
                stringResource(R.string.keep_for_output),
                stringResource(if (songsOwn) R.string.keep_for_output_song else R.string.keep_for_output_detail, outputName(now)),
                kept.any { it.output.key == now.key },
            ) { on -> if (on) memory.keepForOutput() else forget(ui, memory, now) }
        }
        others.forEachIndexed { i, o ->
            if (i > 0 || now != null) Divider()
            OutputRow(outputName(o.output), if (o.eq.on) eqPresetName(o.eq.gains) else stringResource(R.string.equalizer_off)) { forget(ui, memory, o.output) }
        }
    }
}

private fun nameOf(output: Output): Int? = when (output.key) {
    Output.Speaker.key -> R.string.output_speaker
    Output.Wired.key -> R.string.output_wired
    else -> null
}

@Composable
private fun outputName(output: Output): String = nameOf(output)?.let { stringResource(it) } ?: output.name.orEmpty()

private fun forget(ui: Ui, memory: SoundMemory, output: Output) {
    val gone = memory.forgetOutput(output.key) ?: return
    val name = nameOf(output)?.let { ui.string(it) } ?: output.name.orEmpty()
    ui.toast(ui.string(R.string.output_forgotten, name)) { memory.putBackOutput(gone) }
}

@Composable
private fun OutputRow(name: String, eq: String, onForget: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(eq, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(Icons.Close, stringResource(R.string.forget_song, name), onForget, iconSize = 20.dp)
    }
}
