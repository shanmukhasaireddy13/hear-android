package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Route

/** Settings › Filters and language › New releases: the daily look at the artists the account follows, and what it found. */
@Composable
internal fun ReleasesGroup(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val releases = model.services.releases
    val on by releases.on.collectAsState()
    val found by releases.found.collectAsState()
    val account by model.account.state.collectAsState()
    val signedOut = account is AccountState.SignedOut
    Group(stringResource(R.string.new_releases)) {
        Toggle(
            stringResource(R.string.tell_releases),
            stringResource(if (signedOut) R.string.tell_releases_signed_out else R.string.tell_releases_detail),
            on, enabled = on || !signedOut,
        ) {
            releases.setOn(it)
            if (it && !NotificationManagerCompat.from(context).areNotificationsEnabled()) ui.toast(ui.string(R.string.releases_notices_off))
        }
        val n = found?.size ?: 0
        if (on || n > 0) {
            Divider()
            NavRow(Icons.Disc, stringResource(R.string.found_lately), if (n > 0) pluralStringResource(R.plurals.found_releases, n, n) else stringResource(R.string.found_lately_none)) {
                ui.go(Route.FollowedReleases)
            }
        }
    }
}
