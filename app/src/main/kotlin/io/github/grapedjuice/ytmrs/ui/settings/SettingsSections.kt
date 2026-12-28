package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ui

/**
 * A page of Settings and its row in the Settings list. The page's own file makes it, and
 * [sections] lists it.
 */
internal class SettingsSection(
    /** Which page this is, or null for a row that opens something else ([open]). */
    val page: SettingsPage?,
    /** The heading (a string) its row is under in the Settings list; null for a page opened from somewhere else, which has no row. */
    val group: Int?,
    val icon: ImageVector,
    val title: Int,
    /** The line under the title when a search in Settings finds the page; the list shows the title alone. */
    val detail: @Composable (AppModel) -> String = { "" },
    /** What a search in Settings finds the row by, besides its title and detail: lowercase words for everything on the page. */
    val words: String = "",
    /** What waits on the page to be seen to: a dot on its row, which TalkBack says in these words. Null while there is nothing. */
    val hint: @Composable (AppModel) -> String? = { null },
    /** False while the phone can't do what is on the page. */
    val shown: (AppModel) -> Boolean = { true },
    /** What a tap on the row does. */
    val open: (Ui) -> Unit = { ui -> if (page != null) ui.go(Route.Settings(page)) },
    /** The page under its title, in one column of [Group]s. */
    val content: @Composable (AppModel) -> Unit = {},
)

/** Listen together's row: it opens the Jam sheet. */
private val jamSection = SettingsSection(
    page = null,
    group = R.string.grp_connect,
    icon = Icons.Users,
    title = R.string.nav_listen_together,
    detail = {
        val jam by LocalUi.current.player.jam.state.collectAsState()
        if (jam.active) stringResource(R.string.jam_listening_count, jam.members.size) else stringResource(R.string.set_jam_detail)
    },
    words = "jam listen together friends room code host guest",
    open = { it.openJam() },
)

/** The way to the page that brings playlists in from other services. */
private val importSection = SettingsSection(
    page = null,
    group = R.string.nav_library,
    icon = Icons.PlaylistAdd,
    title = R.string.import_playlists,
    detail = { stringResource(R.string.import_detail) },
    words = "your data import playlists spotify apple music csv m3u transfer move file",
    open = { it.go(Route.Import) },
)

/**
 * Every page of Settings. The list shows the rows in this order, under their headings, and a
 * heading comes where its first row does.
 */
internal val sections: List<SettingsSection> = listOf(
    accountSection,

    audioQualitySection,
    equalizerSection,
    headphonesSection,
    speedSection,
    songSoundsSection,
    playbackSection,
    lyricsSection,
    lyricsSourcesSection,

    importSection,
    storageSection,
    sourcesSection,
    historySection,
    backupSection,

    homeSectionsSection,
    hiddenSection,
    contentSection,

    themeSection,
    communityThemesSection,
    motionSection,

    jamSection,
    computerSection,
    connectionsSection,

    updatesSection,
    aboutSection,
    licensesSection,
)
