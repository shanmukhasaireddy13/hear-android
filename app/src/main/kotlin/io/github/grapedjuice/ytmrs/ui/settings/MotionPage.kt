package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Effects
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Settings › Motion. */
internal val motionSection = SettingsSection(
    page = SettingsPage.Motion,
    group = R.string.grp_look,
    icon = Icons.Zap,
    title = R.string.set_motion,
    detail = { stringResource(R.string.set_motion_detail) },
    words = "animation speed reduce motion effects battery",
) { MotionPage(it) }

/** Animation speed, as the duration scale: 1×, 2× (half as long), 4×, Off. */
private val SPEEDS = listOf(1f, 0.5f, 0.25f, 0f)

@Composable
private fun MotionPage(model: AppModel) {
    val prefs = model.motionPrefs
    val s by prefs.settings.collectAsState()
    val motion = LocalMotion.current
    Column {
        Group(stringResource(R.string.grp_motion)) {
            Opt(stringResource(R.string.animation_speed), stringResource(R.string.animation_speed_detail)) {
                val sel = SPEEDS.indexOfFirst { it == s.scale }.coerceAtLeast(0)
                Segmented(listOf(1, 2, 4).map { stringResource(R.string.speed_times, it) } + stringResource(R.string.off), sel) { prefs.setScale(SPEEDS[it]) }
            }
            Divider()
            Toggle(stringResource(R.string.reduce_motion), stringResource(R.string.reduce_motion_detail), s.reduce) { prefs.setReduceMotion(it) }
            Divider()
            Opt(stringResource(R.string.effects), stringResource(R.string.effects_detail)) {
                Segmented(listOf(stringResource(R.string.effects_auto), stringResource(R.string.effects_full), stringResource(R.string.effects_lite)), s.effects.ordinal) { prefs.setEffects(Effects.entries[it]) }
                if (s.effects == Effects.Auto) {
                    Text(
                        stringResource(if (motion.lite) R.string.effects_auto_lite else R.string.effects_auto_full),
                        color = Ytm.dim, fontSize = 12.5.sp, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}
