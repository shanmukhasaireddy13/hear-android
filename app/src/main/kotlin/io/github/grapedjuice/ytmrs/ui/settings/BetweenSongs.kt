package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.Between
import io.github.grapedjuice.ytmrs.player.FadeStyle
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.LineSlider
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.tight
import kotlin.math.roundToInt

/** Settings › Playback: how one song runs into the next. */
@Composable
internal fun BetweenSongsGroup(model: AppModel) {
    val prefs = model.services.playingPrefs
    val between by prefs.between.collectAsState()
    val secs by prefs.fadeSecs.collectAsState()
    val style by prefs.fadeStyle.collectAsState()
    val skips by prefs.fadeSkips.collectAsState()
    val gapless by prefs.gapless.collectAsState()
    Group(stringResource(R.string.grp_between_songs)) {
        val detail = when (between) {
            Between.Off -> R.string.between_off_detail
            Between.Fade -> R.string.between_fade_detail
            Between.Crossfade -> R.string.between_crossfade_detail
        }
        Opt(stringResource(R.string.between_songs), stringResource(detail)) {
            Segmented(
                listOf(stringResource(R.string.off), stringResource(R.string.between_fade), stringResource(R.string.between_crossfade)), between.ordinal,
            ) { prefs.setBetween(Between.entries[it]) }
        }
        if (between != Between.Off) {
            Divider()
            FadeLength(secs) { prefs.setFadeSecs(it) }
            Divider()
            Opt(stringResource(R.string.fade_style), stringResource(R.string.fade_style_detail)) {
                Segmented(listOf(stringResource(R.string.fade_linear), stringResource(R.string.fade_smooth)), style.ordinal) { prefs.setFadeStyle(FadeStyle.entries[it]) }
            }
        }
        if (between == Between.Crossfade) {
            Divider()
            Toggle(stringResource(R.string.crossfade_skips), stringResource(R.string.crossfade_skips_detail), skips) { prefs.setFadeSkips(it) }
        }
        Divider()
        // Fading, there is no gap to leave.
        Toggle(stringResource(R.string.gapless), stringResource(R.string.gapless_detail), gapless || between != Between.Off, enabled = between == Between.Off) { prefs.setGapless(it) }
    }
}

/** How long a fade is: the number, and the line to drag. */
@Composable
private fun FadeLength(secs: Int, onChange: (Int) -> Unit) {
    val label = stringResource(R.string.fade_length)
    val text = stringResource(R.string.fade_secs, secs)
    Column(Modifier.found(stringResource(R.string.fade_length)).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
            Text(text, color = Ytm.text, style = tight(15.sp, FontWeight.Bold).copy(fontFeatureSettings = "tnum"))
        }
        LineSlider(
            secs.toFloat(), MIN_SECS, MAX_SECS, 1f, MIN_SECS, enabled = true, label = label, valueText = text, ring = Ytm.surface,
        ) { onChange(it.roundToInt()) }
    }
}

private const val MIN_SECS = 1f
private const val MAX_SECS = 12f
