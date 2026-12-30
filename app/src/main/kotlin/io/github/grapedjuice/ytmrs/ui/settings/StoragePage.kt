package io.github.grapedjuice.ytmrs.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil3.SingletonImageLoader
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.DownloadFormat
import io.github.grapedjuice.ytmrs.player.SmartDownloads
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.pluralString
import io.github.grapedjuice.ytmrs.ui.stopSmartDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings › Downloads and storage. */
internal val storageSection = SettingsSection(
    page = SettingsPage.Storage,
    group = R.string.nav_library,
    icon = Icons.Download,
    title = R.string.set_storage,
    detail = { stringResource(R.string.set_storage_detail) },
    words = "cache images lyrics clear downloads offline wifi aac opus download quality liked songs smart automatic",
) { StoragePage(it) }

@Composable
private fun StoragePage(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var images by remember { mutableStateOf<Long?>(null) }
    var lyrics by remember { mutableStateOf<Long?>(null) }
    var downloads by remember { mutableStateOf<Long?>(null) }
    var round by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val entries by ui.offline.index.entries.collectAsState()
    val prefs = model.services.playbackPrefs
    val wifiOnly by prefs.wifiOnly.collectAsState()
    val format by prefs.downloadFormat.collectAsState()
    val dlQuality by prefs.downloadQuality.collectAsState()
    val dlLiked by prefs.downloadLiked.collectAsState()
    val smart by prefs.smartDownloads.collectAsState()
    val smartCount by prefs.smartDownloadsCount.collectAsState()
    LaunchedEffect(round) {
        images = withContext(Dispatchers.IO) { SingletonImageLoader.get(context).diskCache?.size ?: 0L } + model.coverClips.bytes()
        lyrics = model.lyrics.cacheBytes()
    }
    // Again once removed files are gone from the disk (that lands after the list changes).
    val removed by ui.offline.removed.collectAsState()
    LaunchedEffect(round, entries, removed) { downloads = withContext(Dispatchers.IO) { ui.offline.bytes() } }
    fun size(b: Long?) = b?.let { Formatter.formatShortFileSize(context, it) } ?: "…"
    Column {
        Group(stringResource(R.string.grp_downloads)) {
            val n = entries.size
            Opt(stringResource(R.string.downloads_storage), stringResource(R.string.downloads_storage_detail, listOf(pluralString(R.plurals.songs_count, n, n), size(downloads)).joinToString(" · "))) {
                SheetButton(stringResource(R.string.remove_all_downloads), filled = false, enabled = n > 0 || (downloads ?: 0L) > 0L) {
                    ui.ask(
                        ConfirmAsk(ui.string(R.string.remove_all_downloads_title), ui.string(R.string.remove_all_downloads_body), ui.string(R.string.remove_all_downloads)) {
                            ui.offline.removeAll()
                            round++
                            ui.toast(ui.string(R.string.toast_downloads_removed))
                        },
                    )
                }
            }
            Divider()
            Toggle(stringResource(R.string.download_wifi_only), stringResource(R.string.download_wifi_only_detail), wifiOnly) { prefs.setWifiOnly(it) }
            Divider()
            Opt(stringResource(R.string.download_format), stringResource(R.string.download_format_detail)) {
                Segmented(listOf(stringResource(R.string.format_aac), stringResource(R.string.format_opus)), format.ordinal) { prefs.setDownloadFormat(DownloadFormat.entries[it]) }
            }
            Divider()
            Opt(stringResource(R.string.download_quality), stringResource(R.string.download_quality_detail)) {
                Segmented(QUALITY_ORDER.map { qualityLabel(it) }, QUALITY_ORDER.indexOf(dlQuality)) { prefs.setDownloadQuality(QUALITY_ORDER[it]) }
            }
            Divider()
            Toggle(stringResource(R.string.download_liked), stringResource(R.string.download_liked_detail), dlLiked) {
                prefs.setDownloadLiked(it)
                if (it) ui.toast(ui.string(R.string.toast_kept_downloaded))
            }
            Divider()
            Toggle(stringResource(R.string.smart_downloads), stringResource(R.string.smart_downloads_detail), smart) {
                if (it) prefs.setSmartDownloads(true) else ui.stopSmartDownloads(prefs)
            }
            if (smart) {
                Divider()
                Opt(stringResource(R.string.smart_downloads_count), stringResource(R.string.smart_downloads_count_detail)) {
                    Segmented(SmartDownloads.COUNTS.map { "$it" }, SmartDownloads.COUNTS.indexOf(smartCount)) { prefs.setSmartDownloadsCount(SmartDownloads.COUNTS[it]) }
                }
            }
        }
        Note(stringResource(R.string.downloads_note))
        Group(stringResource(R.string.grp_cache)) {
            Opt(stringResource(R.string.image_cache), stringResource(R.string.image_cache_detail, size(images))) {
                SheetButton(stringResource(R.string.clear), filled = false, enabled = (images ?: 0L) > 0L) {
                    scope.launch {
                        val loader = SingletonImageLoader.get(context)
                        loader.memoryCache?.clear()
                        withContext(Dispatchers.IO) { loader.diskCache?.clear() }
                        model.coverClips.clear()
                        round++
                        ui.toast(ui.string(R.string.toast_cache_cleared))
                    }
                }
            }
            Divider()
            Opt(stringResource(R.string.lyrics_cache), stringResource(R.string.lyrics_cache_detail, size(lyrics))) {
                SheetButton(stringResource(R.string.clear), filled = false, enabled = (lyrics ?: 0L) > 0L) {
                    scope.launch {
                        model.lyrics.clearCache()
                        round++
                        ui.toast(ui.string(R.string.toast_cache_cleared))
                    }
                }
            }
        }
    }
}
