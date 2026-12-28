package io.github.grapedjuice.ytmrs.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.update.ReleaseNotes
import io.github.grapedjuice.ytmrs.innertube.update.UpdateChannel
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import io.github.grapedjuice.ytmrs.player.UpdateState
import io.github.grapedjuice.ytmrs.player.Updates
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.NotesPage
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Settings › Updates. */
internal val updatesSection = SettingsSection(
    page = SettingsPage.Updates,
    group = R.string.grp_app,
    icon = Icons.Refresh,
    title = R.string.grp_updates,
    detail = { newUpdate(it) ?: stringResource(R.string.version_is, it.services.updates.version) },
    hint = { newUpdate(it) },
    words = "version about update updates check automatic download wifi test builds nightly beta preview channel stable alpha skip what's new install",
) { UpdatesGroup(it) }

/** The newer version, if there is one. */
@Composable
private fun newUpdate(model: AppModel): String? {
    val update by model.services.updates.state.collectAsState()
    return updateLine(LocalUi.current, update)
}

/**
 * Settings › Updates: where updating stands with its one next step, the newer
 * version's notes, skipping it, and the switches.
 */
@Composable
private fun UpdatesGroup(model: AppModel) {
    val updates = model.services.updates
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by updates.state.collectAsState()
    val auto by updates.auto.collectAsState()
    val wifiOnly by updates.wifiOnly.collectAsState()
    val channel by updates.channel.collectAsState()
    // What happens shows here, so no notification comes meanwhile.
    LifecycleStartEffect(updates) {
        updates.watching = true
        onStopOrDispose { updates.watching = false }
    }
    // Back from Android's page for allowing the app to install apps: it goes on by itself.
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!updates.needsAllowing()) updates.install()
    }
    fun install() {
        if (!updates.needsAllowing()) return updates.install()
        try {
            allow.launch(updates.allowPage())
        } catch (_: ActivityNotFoundException) {
            // No such page here: Android's installer asks in its own window.
            updates.install()
        }
    }
    // Update now: downloads it, then installs it if the person is still here and no music plays.
    fun updateNow() {
        updates.download()
        scope.launch {
            val end = updates.state.first { it !is UpdateState.Downloading }
            if (end is UpdateState.Ready && updates.watching && !ui.player.state.value.playWhenReady) install()
        }
    }
    Group(stringResource(R.string.grp_updates)) {
        val s = state
        val new = s.update
        Service(
            if (new != null) stringResource(R.string.update_name, new.version) else stringResource(R.string.check_for_updates),
            updateStatus(context, s, updates.version),
        ) {
            when {
                s is UpdateState.Available -> SheetButton(stringResource(R.string.update_now), filled = true, enabled = true) { updateNow() }
                s is UpdateState.Downloading -> SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { updates.cancelDownload() }
                s is UpdateState.Ready || s is UpdateState.Installing ->
                    SheetButton(stringResource(R.string.update_install), filled = true, enabled = s !is UpdateState.Installing || s.asked) {
                        if (ui.player.state.value.playWhenReady) {
                            ui.ask(ConfirmAsk(ui.string(R.string.update_install_title), ui.string(R.string.update_install_body), ui.string(R.string.update_install)) { install() })
                        } else {
                            install()
                        }
                    }
                s is UpdateState.Failed && new != null && !s.problem.lasting && s.problem != UpdateProblem.Gone ->
                    SheetButton(stringResource(R.string.retry), filled = false, enabled = true) { updateNow() }
                else -> SheetButton(stringResource(R.string.check_now), filled = false, enabled = s != UpdateState.Checking) { updates.check() }
            }
        }
        if (s is UpdateState.Downloading) DownloadBar(if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else 0f)
        if (new != null) {
            if (new.notes.isNotBlank()) {
                Divider()
                NavRow(Icons.Info, stringResource(R.string.whats_new), null) {
                    ui.openNotes(NotesPage(ui.string(R.string.whats_new_in, new.version), ReleaseNotes.plain(new.notes)))
                }
            }
            if (s !is UpdateState.Installing) {
                Divider()
                NavRow(Icons.Ban, stringResource(R.string.skip_version), null, chevron = false) {
                    updates.skip()
                    ui.toast(ui.string(R.string.toast_version_skipped, new.version))
                }
            }
        }
        Divider()
        Toggle(stringResource(R.string.automatic_updates), stringResource(R.string.automatic_updates_detail), auto) { updates.setAuto(it) }
        Divider()
        Toggle(stringResource(R.string.update_wifi_only), stringResource(R.string.update_wifi_only_detail), wifiOnly, enabled = auto) { updates.setWifiOnly(it) }
        Divider()
        Opt(stringResource(R.string.update_channel), stringResource(R.string.update_channel_detail)) {
            Segmented(
                UpdateChannel.entries.map { stringResource(channelName(it)) }, channel.ordinal,
                disabled = if (Updates.STABLE_AVAILABLE) emptySet() else setOf(UpdateChannel.Stable.ordinal),
            ) { updates.setChannel(UpdateChannel.entries[it]) }
        }
    }
}

private fun channelName(channel: UpdateChannel): Int = when (channel) {
    UpdateChannel.Stable -> R.string.update_channel_stable
    UpdateChannel.Nightly -> R.string.update_channel_nightly
}

/** The newer version, if there is one, for the Updates row of the Settings list. */
private fun updateLine(ui: Ui, s: UpdateState): String? =
    s.update?.let { ui.string(if (s is UpdateState.Ready) R.string.update_ready_named else R.string.update_available, it.version) }

/** The notification about a downloaded update was tapped: Settings › Updates opens, where it waits. */
@Composable
internal fun OpenUpdates(model: AppModel, ui: Ui) {
    LaunchedEffect(Unit) {
        model.openUpdates.collect { open ->
            if (!open) return@collect
            model.openUpdates.value = false
            val page = Route.Settings(SettingsPage.Updates)
            if (ui.nav.top.route != page) {
                ui.go(page)
            } else {
                ui.closeAll()
                if (ui.nowPlayingOpen) ui.closeNowPlaying()
            }
        }
    }
}

/** Where updating stands, in words. */
private fun updateStatus(context: Context, s: UpdateState, version: String): String {
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    return when (s) {
        UpdateState.Idle -> context.getString(R.string.version_is, version)
        UpdateState.Checking -> context.getString(R.string.checking_for_updates)
        UpdateState.UpToDate -> context.getString(R.string.up_to_date, version)
        is UpdateState.Available ->
            if (s.update.size > 0) context.getString(R.string.update_to_download, size(s.update.size)) else context.getString(R.string.update_out)
        is UpdateState.Downloading ->
            if (s.total > 0) context.getString(R.string.update_downloading, size(s.done), size(s.total)) else context.getString(R.string.update_downloading_unknown, size(s.done))
        is UpdateState.Ready -> context.getString(R.string.update_ready)
        is UpdateState.Installing -> context.getString(if (s.asked) R.string.update_confirm else R.string.update_installing)
        is UpdateState.Limited -> context.resources.getQuantityString(R.plurals.update_rate_limited, s.minutes, s.minutes)
        is UpdateState.Failed -> context.getString(problemText(s))
    }
}

private fun problemText(s: UpdateState.Failed): Int = when (s.problem) {
    UpdateProblem.Offline -> if (s.update == null) R.string.update_failed_offline else R.string.update_problem_offline
    UpdateProblem.Check -> R.string.update_failed
    UpdateProblem.Download -> R.string.update_problem_download
    UpdateProblem.Gone -> R.string.update_problem_gone
    UpdateProblem.Elsewhere -> R.string.update_problem_elsewhere
    UpdateProblem.Space -> R.string.update_problem_space
    UpdateProblem.NoChecksum -> R.string.update_problem_no_checksum
    UpdateProblem.Checksum -> R.string.update_problem_checksum
    UpdateProblem.Damaged -> R.string.update_problem_damaged
    UpdateProblem.OtherApp -> R.string.update_problem_other_app
    UpdateProblem.OtherKey -> R.string.update_problem_other_key
    UpdateProblem.NotNewer -> R.string.update_problem_not_newer
    UpdateProblem.Incompatible -> R.string.update_problem_incompatible
    UpdateProblem.Blocked -> R.string.update_problem_blocked
    UpdateProblem.Install -> R.string.update_problem_install
}

/** How far the download is: a thin bar under its row. */
@Composable
private fun DownloadBar(done: Float) {
    val label = stringResource(R.string.update_progress)
    Box(
        Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ytm.surface2)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(done, 0f..1f)
            },
    ) {
        Box(Modifier.fillMaxWidth(done).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ytm.accent))
    }
}

/** A text to read (a version's notes), which can be selected and copied. */
@Composable
internal fun NotesSheet(ui: Ui, notes: NotesPage) {
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(notes.title)
        SelectionContainer(Modifier.weight(1f, fill = false)) {
            Text(
                notes.text, color = Ytm.text, fontSize = 14.5.sp, lineHeight = 1.45.em,
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp), horizontalArrangement = Arrangement.End) {
            SheetButton(stringResource(R.string.done), filled = true, enabled = true) { ui.closeSheet() }
        }
    }
}
