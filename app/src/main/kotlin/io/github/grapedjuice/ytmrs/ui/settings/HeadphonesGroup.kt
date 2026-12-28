package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.Crossfeed
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.BalanceControl
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Settings › Equalizer: what each ear gets: crossfeed, mono and the balance. */
@Composable
internal fun HeadphonesGroup(model: AppModel) {
    val sound = model.services.soundPrefs
    val crossfeed by sound.crossfeed.collectAsState()
    val mono by sound.mono.collectAsState()
    Group(stringResource(R.string.grp_headphones)) {
        Opt(stringResource(R.string.crossfeed), stringResource(R.string.crossfeed_detail)) {
            Segmented(
                listOf(stringResource(R.string.off), stringResource(R.string.crossfeed_light), stringResource(R.string.crossfeed_medium), stringResource(R.string.crossfeed_strong)),
                crossfeed.ordinal,
            ) { sound.setCrossfeed(Crossfeed.entries[it]) }
        }
        Divider()
        Toggle(stringResource(R.string.mono_audio), stringResource(R.string.mono_audio_detail), mono) { sound.setMono(it) }
        Divider()
        Column(Modifier.found(stringResource(R.string.balance))) {
            Spacer(Modifier.height(12.dp))
            BalanceControl(Ytm.surface)
            ControlDetail(stringResource(R.string.balance_detail), enabled = true)
        }
    }
}
