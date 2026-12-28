package io.github.grapedjuice.ytmrs.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.ListPrefs
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.ContentPrefs
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage

/** Settings › Filters and language. */
internal val contentSection = SettingsSection(
    page = SettingsPage.Content,
    group = R.string.grp_content,
    icon = Icons.Languages,
    title = R.string.set_content,
    detail = { stringResource(R.string.set_content_detail) },
    words = "content region explicit restricted hide music videos shorts disliked dim new releases notification follow followed subscribed artists language country region share links youtube copy podcasts podcast episodes shows",
) { ContentPage(it) }

@Composable
private fun ContentPage(model: AppModel) {
    val ui = LocalUi.current
    val content = model.contentPrefs
    val prefs = model.services.playbackPrefs
    val lists = model.services.lists
    val hide by prefs.hideExplicit.collectAsState()
    val restricted by content.restricted.collectAsState()
    val podcasts by content.podcasts.collectAsState()
    val language by content.language.collectAsState()
    val country by content.country.collectAsState()
    val sys = remember { content.system() }
    val phone = stringResource(R.string.phone_default)
    Column {
        Group(stringResource(R.string.grp_filters)) {
            Toggle(stringResource(R.string.hide_explicit), stringResource(R.string.hide_explicit_detail), hide) { prefs.setHideExplicit(it) }
            Divider()
            Toggle(stringResource(R.string.restricted_mode), stringResource(R.string.restricted_mode_detail), restricted) { content.setRestricted(it) }
        }
        Group(stringResource(R.string.grp_lists)) {
            ListToggle(lists.playSongs, R.string.play_songs, R.string.play_songs_detail)
            Divider()
            ListToggle(lists.hideVideos, R.string.hide_videos, R.string.hide_videos_detail)
            Divider()
            ListToggle(lists.hideShorts, R.string.hide_shorts, R.string.hide_shorts_detail)
            Divider()
            ListToggle(lists.dimDisliked, R.string.dim_disliked, R.string.dim_disliked_detail)
            Divider()
            Toggle(stringResource(R.string.show_podcasts), stringResource(R.string.show_podcasts_detail), podcasts) { content.setPodcasts(it) }
        }
        ReleasesGroup(model)
        Group(stringResource(R.string.grp_region)) {
            NavRow(Icons.Languages, stringResource(R.string.content_language), if (language.isEmpty()) "$phone · ${languageName(sys.hl)}" else languageName(language)) {
                val codes = listOf("") + ContentPrefs.LANGUAGES
                ui.openChoice(
                    ChoiceMenu(ui.string(R.string.content_language), codes.map { c -> Choice(if (c.isEmpty()) phone else languageName(c), if (c.isEmpty()) languageName(sys.hl) else null, c == language) }) { content.setLanguage(codes[it]) },
                )
            }
            Divider()
            NavRow(Icons.Languages, stringResource(R.string.content_country), if (country.isEmpty()) "$phone · ${countryName(sys.gl)}" else countryName(country)) {
                val codes = listOf("") + ContentPrefs.COUNTRIES.sortedBy { countryName(it) }
                ui.openChoice(
                    ChoiceMenu(ui.string(R.string.content_country), codes.map { c -> Choice(if (c.isEmpty()) phone else countryName(c), if (c.isEmpty()) countryName(sys.gl) else null, c == country) }) { content.setCountry(codes[it]) },
                )
            }
        }
        Note(stringResource(R.string.region_note))
        Group(stringResource(R.string.grp_sharing)) {
            val ytLinks by prefs.youtubeLinks.collectAsState()
            Toggle(stringResource(R.string.youtube_links), stringResource(R.string.youtube_links_detail), ytLinks) { prefs.setYoutubeLinks(it) }
        }
    }
}

/** One of [ListPrefs]'s switches. */
@Composable
private fun ListToggle(switch: ListPrefs.Switch, @StringRes title: Int, @StringRes detail: Int) {
    val on by switch.on.collectAsState()
    Toggle(stringResource(title), stringResource(detail), on) { switch.set(it) }
}

/** A YouTube Music language code's name, in that language ("Deutsch", "日本語"). */
internal fun languageName(code: String): String {
    val tag = when (code) {
        "iw" -> "he"
        "es-419" -> "es-MX"
        else -> code
    }
    val l = java.util.Locale.forLanguageTag(tag)
    return l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }.ifEmpty { code }
}

private fun countryName(code: String): String = java.util.Locale.Builder().setRegion(code).build().displayCountry.ifEmpty { code }
