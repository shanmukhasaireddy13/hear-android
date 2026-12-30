package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ytm
import java.text.NumberFormat

/** Settings › About. */
internal val aboutSection = SettingsSection(
    page = SettingsPage.About,
    group = R.string.grp_app,
    icon = Icons.Info,
    title = R.string.set_about,
    detail = { stringResource(R.string.set_about_detail, BuildConfig.VERSION_NAME) },
    words = "version license hear about",
) { AboutPage(it) }

@Composable
private fun AboutPage(model: AppModel) {
    val ui = LocalUi.current
    val updates = model.services.updates
    val downloads by updates.downloads.collectAsState()
    LaunchedEffect(updates) { updates.countDownloads() }
    Column {
        Group(stringResource(R.string.app_name)) {
            NavRow(Icons.Info, stringResource(R.string.version), BuildConfig.VERSION_NAME, chevron = false) {}
            Divider()
            NavRow(Icons.Shield, stringResource(R.string.license), stringResource(R.string.license_name)) {
                ui.go(Route.Settings(SettingsPage.Licenses))
            }
        }
        Note(stringResource(R.string.about_note))
        DownloadCounter(downloads)
    }
}

/** The last thing on the page: the app icon, its name and its download count, null while it is counted. */
@Composable
internal fun DownloadCounter(downloads: Long?) {
    val locale = LocalConfiguration.current.locales[0]
    val text = if (downloads == null) {
        stringResource(R.string.counting_downloads)
    } else {
        val count = downloads.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        pluralStringResource(R.plurals.downloads_and_counting, count, NumberFormat.getIntegerInstance(locale).format(downloads))
    }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(48.dp).scale(1.35f))
        Text(stringResource(R.string.app_name), color = Ytm.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(text, color = Ytm.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}
