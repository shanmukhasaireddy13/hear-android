package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.SignInActivity
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.StopReason
import io.github.grapedjuice.ytmrs.ui.recognize.OpenRecognize
import io.github.grapedjuice.ytmrs.ui.settings.BackupNotices
import io.github.grapedjuice.ytmrs.ui.settings.OpenUpdates
import io.github.grapedjuice.ytmrs.ui.transfer.ExportPicker
import io.github.grapedjuice.ytmrs.ui.transfer.ImportNotices

/**
 * Something to say in a toast, from anywhere that has the [AppModel]: emit it to
 * [AppModel.notices]. [undo], when set, is offered as Undo. A list, a page or a menu that has
 * the [Ui] at hand calls [Ui.toast] instead.
 */
class Notice private constructor(
    private val text: String?,
    @param:StringRes private val id: Int,
    private val args: Array<out Any>,
    val topic: String?,
    val undo: (() -> Unit)?,
) {
    constructor(text: String, undo: (() -> Unit)? = null) : this(text, 0, emptyArray(), null, undo)

    /**
     * [topic], when set, makes this a running value: while a toast of the same topic is up, its
     * words change in place. A notice with a topic is shown without Undo: one passed as [undo] is dropped.
     */
    constructor(@StringRes id: Int, vararg args: Any, topic: String? = null, undo: (() -> Unit)? = null) : this(null, id, args, topic, undo)

    /** The toast's words. */
    internal fun words(context: Context): String = text ?: context.getString(id, *args)
}

/** What the listener is told when playback stopped by itself. Offline, it starts again by itself. */
@StringRes
internal fun stopWords(reason: StopReason): Int = when (reason) {
    StopReason.Offline -> R.string.playback_offline
    StopReason.SignIn -> R.string.playback_sign_in
    StopReason.NotForAccount -> R.string.playback_not_for_account
    StopReason.Upload -> R.string.upload_failed
    StopReason.Songs -> R.string.playback_failed
}

/** The button beside [stopWords], when there is something to do about it: Sign in. */
@StringRes
internal fun stopButton(reason: StopReason): Int? = if (reason == StopReason.SignIn) R.string.sign_in else null

/** The sheets kept open when the activity is made again: they show nothing but the player's own state. */
private val KEPT_SHEETS = setOf(Sheet.Queue, Sheet.Sleep, Sheet.LyricsOptions)

/**
 * What the app does in answer to something other than a tap, for as long as it is on screen:
 * toasts for what the models have to say, links from other apps, and what stays open when the
 * activity is made again.
 */
@Composable
internal fun AppEffects(model: AppModel, player: PlayerController, ui: Ui) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // A queue brought in from another device says so, and that Play carries on.
    LaunchedEffect(player) {
        player.pickedUp.collect { ui.toast(ui.string(R.string.toast_picked_up, it.title)) }
    }

    // Playback that stopped by itself says why, once: not again when the app is opened again or the
    // activity is made again. While nobody looks it waits, and is dropped if it plays on by then.
    LaunchedEffect(Unit) {
        val stops = model.services.stops
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            stops.untold.filterNotNull().collect {
                stops.told(it)
                val words = ui.string(stopWords(it.reason))
                val button = stopButton(it.reason)
                if (button == null) ui.toast(words) else ui.toast(words, button) { context.startActivity(Intent(context, SignInActivity::class.java)) }
            }
        }
    }

    // Offline: keep user on their current screen (pull-down video banner shows at top).
    // Back online: briefly confirm and refresh Home feed without interrupting playback.
    LaunchedEffect(Unit) {
        var wasOffline = false
        model.services.online.collect { isOnline ->
            if (!isOnline) {
                if (!wasOffline) {
                    wasOffline = true
                    model.services.songCache.open()
                }
            } else if (wasOffline) {
                wasOffline = false
                // Silent refresh so HearPullMark does not appear under the reconnect video.
                model.refreshHome(showIndicator = false)
            }
        }
    }

    // What the account has to say (signed out by Google, a sign-in that did not take).
    LaunchedEffect(Unit) { model.account.notes.collect { ui.toast(ui.string(it)) } }
    // Last.fm and ListenBrainz connecting (or not).
    LaunchedEffect(Unit) { model.connections.notes.collect { ui.toast(it) } }
    // Whatever any other part of the app has to say.
    LaunchedEffect(Unit) { ui.toasts.follow(model.notices, ui.context) }

    // Something was played in place of a queue with songs the person had added: it can come back.
    LaunchedEffect(Unit) {
        val last = model.services.lastQueue
        last.replaced.collect { ui.toast(ui.string(R.string.toast_queue_replaced), { last.putBack() }) }
    }

    // A part of a music video that isn't music was skipped: said, with the way back.
    LaunchedEffect(Unit) {
        val skips = model.services.partSkips
        skips.skipped.collect { ui.toast(ui.string(R.string.toast_part_skipped), { skips.undo(it) }) }
    }

    // The paired computers: music that would not move, a connection that is gone. While Now Playing
    // shows one of them, the volume keys are for it.
    LaunchedEffect(Unit) { player.link.news.collect { ui.toast(linkNewsText(ui, it)) } }
    LaunchedEffect(Unit) { snapshotFlow { ui.nowPlayingOpen }.collect { player.link.volumeKeys = it } }

    // Listen together: what the room has to say, a link's code for the Jam sheet, and the
    // account's name for others to see when none is typed.
    LaunchedEffect(Unit) { player.jam.notes.collect { ui.toast(jamNoteText(ui, it)) } }
    // Playing on a speaker or TV: one that can't be reached, or went away.
    LaunchedEffect(Unit) { model.services.casting.notes.collect { ui.toast(castNoteText(ui, it)) } }
    LaunchedEffect(Unit) {
        model.jamLink.collect { code ->
            if (code != null) {
                model.jamLink.value = null
                ui.openJam(code)
            }
        }
    }
    // A link from another app (opened, or shared to the app): a song plays, a page opens.
    LaunchedEffect(Unit) {
        model.openLink.collect { text ->
            if (text != null) {
                model.openLink.value = null
                ui.openLink(text)
            }
        }
    }
    // The notification about a downloaded update: its page opens.
    OpenUpdates(model, ui)
    // The notification about new releases: the page with them opens.
    OpenReleases(model, ui)
    // A shortcut on the app's icon.
    OpenShortcuts(model, ui)
    // The Quick Settings tile that recognizes a song.
    OpenRecognize(model, ui)
    // How restoring a backup went: the app has started again for it.
    BackupNotices(ui)
    // The clip that plays in place of the cover in Now Playing.
    FollowCoverClips(model, player, ui)
    // Importing playlists goes on, and says when it needs an answer or is done.
    ImportNotices(model, ui)
    // Where a playlist is saved to as a file.
    ExportPicker(model, ui)
    LaunchedEffect(Unit) {
        model.account.state.collect { ui.accountName = (it as? AccountState.SignedIn)?.info?.name }
    }

    // Now Playing, Lyrics and the sheets that need nothing else (Up next, the sleep timer, the
    // lyrics options) stay open when the activity is made again. Menus close: their actions can't be kept.
    var npSaved by rememberSaveable { mutableStateOf(false) }
    var lyricsSaved by rememberSaveable { mutableStateOf(false) }
    var sheetSaved by rememberSaveable { mutableStateOf(Sheet.None) }
    LaunchedEffect(ui) {
        if (npSaved) ui.np.snapTo(1f)
        if (npSaved && lyricsSaved) ui.lyr.snapTo(1f)
        if (sheetSaved != Sheet.None) ui.show(sheetSaved)
        launch { snapshotFlow { ui.lyricsOpen }.collect { lyricsSaved = it } }
        launch { snapshotFlow { ui.sheet }.collect { sheetSaved = if (it in KEPT_SHEETS) it else Sheet.None } }
        snapshotFlow { ui.nowPlayingOpen }.collect { npSaved = it }
    }
}
