package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.player.releases.NewRelease
import kotlinx.coroutines.delay

/** What the daily check found from the artists the account follows, newest first. */
@Composable
internal fun FollowedReleasesPage(model: AppModel) {
    val releases = model.services.releases
    val found by releases.found.collectAsState()
    val filter = LocalContentFilter.current
    val cards = remember(found, filter) { found?.map { it.asCard() }?.filter(filter::offers) }
    // Seen here, they need no notification any more.
    LaunchedEffect(found) { if (!found.isNullOrEmpty()) releases.looked() }
    val arrival = rememberArrival(cards != null)
    TitledPage(stringResource(R.string.followed_releases), null) {
        when {
            cards == null -> skeletonItem { GridSkeleton() }
            cards.isEmpty() -> item(key = "empty") { NoSongs(Icons.Disc, stringResource(R.string.no_releases_yet), stringResource(R.string.followed_releases_empty), R.string.find_artists) }
            else -> cardGrid(cards, "n", arrival)
        }
    }
}

private fun NewRelease.asCard() = Card(title, line, thumbs, Target.Album(id), round = false, links = listOf(artist), kind = ItemKind.Album, detail = line)

/** Opens [FollowedReleasesPage] for the notification, and sees to it that the daily check is set up again after the phone restarted. */
@Composable
internal fun OpenReleases(model: AppModel, ui: Ui) {
    LaunchedEffect(Unit) {
        model.openReleases.collect { open ->
            if (!open) return@collect
            model.openReleases.value = false
            if (ui.nav.top.route != Route.FollowedReleases) {
                ui.go(Route.FollowedReleases)
            } else {
                ui.closeAll()
                if (ui.nowPlayingOpen) ui.closeNowPlaying()
            }
        }
    }
    LaunchedEffect(Unit) {
        // The start of the app has better things to do first.
        delay(ARM_AFTER_MS)
        model.services.releases.arm()
    }
}

private const val ARM_AFTER_MS = 5000L
