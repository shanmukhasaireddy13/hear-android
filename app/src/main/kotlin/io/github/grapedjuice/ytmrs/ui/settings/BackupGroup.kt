package io.github.grapedjuice.ytmrs.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.BackupError
import io.github.grapedjuice.ytmrs.player.BackupInfo
import io.github.grapedjuice.ytmrs.player.BackupProblem
import io.github.grapedjuice.ytmrs.player.Backups
import io.github.grapedjuice.ytmrs.player.CheckedBackup
import io.github.grapedjuice.ytmrs.player.RestoreOutcome
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.launch
import java.text.NumberFormat

/** What a zip may be called by the app that has it. */
private val ZIPS = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

/** Settings › Backup. */
internal val backupSection = SettingsSection(
    page = SettingsPage.Backup,
    group = R.string.nav_library,
    icon = Icons.Drive,
    title = R.string.grp_backup,
    detail = { stringResource(R.string.set_backup_detail) },
    words = "your data backup restore export import file folder weekly",
) { BackupGroup() }

/** Settings › Backup: saving one, restoring one and undoing that, and the weekly one. */
@Composable
private fun BackupGroup() {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backups = remember { Backups.get(context) }
    val auto by backups.auto.collectAsState()
    val undoable by backups.undoable.collectAsState()
    var busy by remember { mutableStateOf(false) }

    /** One thing at a time; what goes wrong is said. */
    fun doing(what: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                what()
            } catch (e: BackupError) {
                ui.toast(ui.string(problemText(e.problem)))
            } finally {
                busy = false
            }
        }
    }
    // Kept while the picker is up, which may end the activity under it.
    var withSignIns by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { to ->
        if (to != null) doing {
            backups.save(to, withSignIns)
            ui.toast(ui.string(R.string.toast_backup_saved))
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { from ->
        if (from != null) doing {
            val found = backups.open(from)
            ui.openSheet { RestoreSheet(ui, found) }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) backups.automaticTo(tree) }

    Group(stringResource(R.string.grp_backup)) {
        NavRow(Icons.Upload, stringResource(R.string.backup_save), stringResource(R.string.backup_save_detail)) {
            ui.openSheet {
                SaveSheet(ui) { signIns ->
                    withSignIns = signIns
                    pick(ui, save, backups.suggestedName())
                }
            }
        }
        Divider()
        NavRow(Icons.Download, stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_detail)) { pick(ui, open, ZIPS) }
        undoable?.let { at ->
            Divider()
            val whenMade = time(context, at)
            NavRow(Icons.Refresh, stringResource(R.string.backup_undo), stringResource(R.string.backup_undo_detail, whenMade), chevron = false) {
                ui.ask(ConfirmAsk(ui.string(R.string.backup_undo_title), ui.string(R.string.backup_undo_body, whenMade), ui.string(R.string.undo)) {
                    doing { goBack(ui, backups) }
                })
            }
        }
        Divider()
        Toggle(stringResource(R.string.backup_auto), stringResource(R.string.backup_auto_detail), auto.on) { on ->
            if (on && auto.folder == null) pick(ui, folder, null) else backups.setAutomatic(on)
        }
        if (auto.on) {
            Divider()
            val name = auto.folder?.takeIf { it.isNotEmpty() } ?: stringResource(R.string.backup_folder)
            val problem = auto.problem
            val status = when {
                problem != null -> stringResource(R.string.backup_auto_failed, stringResource(problemText(problem)))
                auto.lastMs > 0 -> stringResource(R.string.backup_last, time(context, auto.lastMs))
                else -> stringResource(R.string.backup_none_yet)
            }
            Service(name, status) { SheetButton(stringResource(R.string.backup_now), filled = false, enabled = true) { backups.backUpNow() } }
            Divider()
            NavRow(Icons.Drive, stringResource(R.string.backup_change_folder), null) { pick(ui, folder, null) }
        }
    }
}

/** Opens Android's picker, or says that there is none. */
internal fun <I> pick(ui: Ui, picker: ManagedActivityResultLauncher<I, Uri?>, input: I) {
    try {
        picker.launch(input)
    } catch (_: ActivityNotFoundException) {
        ui.toast(ui.string(R.string.backup_no_picker))
    }
}

private fun problemText(p: BackupProblem): Int = when (p) {
    BackupProblem.NotABackup -> R.string.backup_not_one
    BackupProblem.Newer -> R.string.backup_newer
    BackupProblem.Damaged -> R.string.backup_damaged
    BackupProblem.TooBig -> R.string.backup_too_big
    BackupProblem.Unreachable -> R.string.backup_unreachable
    BackupProblem.SignIns -> R.string.backup_no_sign_ins
}

private fun time(context: Context, ms: Long): String =
    DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

@Composable
private fun Words(text: String, strong: Boolean = false) {
    Text(
        text, color = if (strong) Ytm.text else Ytm.dim, style = tight(14.sp, if (strong) FontWeight.SemiBold else FontWeight.Normal).copy(lineHeight = 1.4.em),
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
    )
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
    ) { content() }
}

/** What a backup holds, and whether the sign-ins go in it. */
@Composable
private fun SaveSheet(ui: Ui, save: (signIns: Boolean) -> Unit) {
    var signIns by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.backup_save))
        Words(stringResource(R.string.backup_what))
        Column(Modifier.padding(horizontal = 6.dp)) {
            Toggle(stringResource(R.string.backup_sign_ins), stringResource(R.string.backup_sign_ins_detail), signIns) { signIns = it }
        }
        if (signIns) Words(stringResource(R.string.backup_sign_ins_warning), strong = true)
        Buttons {
            SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { ui.closeSheet() }
            SheetButton(stringResource(R.string.backup_choose_place), filled = true, enabled = true) {
                ui.closeSheet()
                save(signIns)
            }
        }
    }
}

/** What the picked backup has in it, before it takes the place of anything. */
@Composable
private fun RestoreSheet(ui: Ui, backup: CheckedBackup) {
    val context = LocalContext.current
    val backups = remember { Backups.get(context) }
    var going by remember { mutableStateOf(false) }
    DisposableEffect(backup) { onDispose { if (!going) backups.drop(backup) } }
    val info = backup.info
    // As many sources as there are, the buttons stay within reach.
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.restore_title))
        Words(stringResource(R.string.restore_made, time(context, info.madeMs), info.version))
        Words(contents(ui, info), strong = true)
        Words(stringResource(R.string.restore_body))
        if (info.signIns) Words(stringResource(R.string.restore_signs_in))
        if (info.addsSources.isNotEmpty()) Words(stringResource(R.string.restore_adds_sources, info.addsSources.joinToString()))
        if (info.withoutAddress.isNotEmpty()) Words(stringResource(R.string.restore_sources, info.withoutAddress.joinToString()))
        Buttons {
            SheetButton(stringResource(R.string.cancel), filled = false, enabled = !going) { ui.closeSheet() }
            SheetButton(stringResource(R.string.restore_do), filled = true, enabled = !going) {
                going = true
                // Goes on if the sheet is closed meanwhile.
                ui.scope.launch {
                    try {
                        backups.restore(backup)
                        backups.restart()
                    } catch (e: BackupError) {
                        ui.closeSheet()
                        ui.toast(ui.string(problemText(e.problem)))
                    }
                }
            }
        }
    }
}

private fun contents(ui: Ui, info: BackupInfo): String {
    val n = NumberFormat.getIntegerInstance()
    return listOf(
        ui.plural(R.plurals.plays_count, info.plays, n.format(info.plays)),
        ui.plural(R.plurals.backup_liked, info.liked, n.format(info.liked)),
        ui.plural(R.plurals.backup_playlists, info.playlists, n.format(info.playlists)),
    ).joinToString(" · ")
}

/** Goes back to before the last restore, which starts the app again, or says that it can't be done now. */
private suspend fun goBack(ui: Ui, backups: Backups) {
    if (backups.undo()) backups.restart() else ui.toast(ui.string(R.string.toast_restore_not_undone))
}

/** Says how the restore went, once the app is up again after it. Also sets the weekly backup up where there is none. */
@Composable
internal fun BackupNotices(ui: Ui) {
    val context = LocalContext.current
    LaunchedEffect(ui) {
        val backups = Backups.get(context)
        val outcome = Backups.outcome.value ?: return@LaunchedEffect
        Backups.outcome.value = null
        val undo = { ui.scope.launch { goBack(ui, backups) }; Unit }
        when (outcome) {
            RestoreOutcome.Restored -> ui.toast(ui.string(R.string.toast_restored), undo)
            RestoreOutcome.WithoutSignIns -> ui.toast(ui.string(R.string.toast_restored_no_sign_ins), undo)
            RestoreOutcome.Undone -> ui.toast(ui.string(R.string.toast_restore_undone))
            RestoreOutcome.Failed -> ui.toast(ui.string(R.string.toast_restore_failed))
            RestoreOutcome.HalfBack -> ui.toast(ui.string(R.string.toast_restore_half_back), undo)
        }
    }
}
