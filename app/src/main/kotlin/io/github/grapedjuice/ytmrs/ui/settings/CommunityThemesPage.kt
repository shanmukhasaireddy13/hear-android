package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.SettingsPage

/** Settings › Theme › Community themes. */
internal val communityThemesSection = SettingsSection(
    page = SettingsPage.CommunityThemes,
    group = null,
    icon = PaletteIcon,
    title = R.string.community_themes,
) { CommunityThemesPage() }

/** Nothing yet but the word that there will be. */
@Composable
private fun CommunityThemesPage() {
    EmptyPage(PaletteIcon, stringResource(R.string.coming_soon), stringResource(R.string.community_themes_line))
}
