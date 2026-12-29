package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.Normalization
import io.github.grapedjuice.ytmrs.player.Quality
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.np.SoundIcons

/** Settings › Audio quality. */
internal val audioQualitySection = SettingsSection(
    page = SettingsPage.AudioQuality,
    group = R.string.grp_sound,
    icon = SoundIcons.Quality,
    title = R.string.audio_quality,
    detail = { stringResource(R.string.set_quality_detail) },
    words = "sound playback audio quality high premium 256 data saver mobile data normalization volume",
) { AudioQualityPage(it) }

/** The quality choices, best first. */
internal val QUALITY_ORDER = listOf(Quality.High, Quality.Standard, Quality.Saver)

@Composable
internal fun qualityLabel(q: Quality): String = stringResource(
    when (q) {
        Quality.High -> R.string.quality_high
        Quality.Standard -> R.string.quality_standard
        Quality.Saver -> R.string.quality_saver
    },
)

@Composable
private fun AudioQualityPage(model: AppModel) {
    val prefs = model.services.playbackPrefs
    val ui = LocalUi.current
    val quality by prefs.quality.collectAsState()
    val mobile by prefs.mobileQuality.collectAsState()
    val norm by prefs.normalization.collectAsState()
    val musicPremium by prefs.musicPremium.collectAsState()
    val account by model.account.state.collectAsState()
    val labels = QUALITY_ORDER.map { it to qualityLabel(it) }.toMap()
    Column {
        Group(stringResource(R.string.grp_sound)) {
            Opt(stringResource(R.string.audio_quality), stringResource(R.string.audio_quality_detail)) {
                Segmented(QUALITY_ORDER.map { qualityLabel(it) }, QUALITY_ORDER.indexOf(quality)) { prefs.setQuality(QUALITY_ORDER[it]) }
            }
            Divider()
            if (account is AccountState.SignedIn) {
                Toggle(stringResource(R.string.music_premium), stringResource(R.string.music_premium_detail), musicPremium) { prefs.setMusicPremium(it) }
                Divider()
            }
            NavRow(Icons.Sliders, stringResource(R.string.audio_quality_mobile), mobile?.let { qualityLabel(it) } ?: stringResource(R.string.quality_same_as_wifi)) {
                val options = listOf<Quality?>(null) + QUALITY_ORDER
                ui.openChoice(
                    ChoiceMenu(
                        ui.string(R.string.audio_quality_mobile),
                        options.map { q -> Choice(q?.let { labels.getValue(it) } ?: ui.string(R.string.quality_same_as_wifi), null, q == mobile) },
                    ) { prefs.setMobileQuality(options[it]) },
                )
            }
            Divider()
            Opt(stringResource(R.string.normalization), stringResource(R.string.normalization_detail)) {
                Segmented(listOf(stringResource(R.string.off), stringResource(R.string.norm_normal), stringResource(R.string.norm_quiet)), norm.ordinal) { prefs.setNormalization(Normalization.entries[it]) }
            }
        }
    }
}
