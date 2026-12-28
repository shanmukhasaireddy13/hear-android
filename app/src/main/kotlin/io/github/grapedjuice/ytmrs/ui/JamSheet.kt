package io.github.grapedjuice.ytmrs.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.jam.JamCodes
import io.github.grapedjuice.ytmrs.jam.JamOrder
import io.github.grapedjuice.ytmrs.jam.JamReason
import io.github.grapedjuice.ytmrs.jam.JamRules
import io.github.grapedjuice.ytmrs.player.JamNote
import io.github.grapedjuice.ytmrs.player.JamState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The most a name may be: the relay cuts it there too. */
private const val NAME_MAX = 32
private const val PREFS = "jam"
private const val NAME_KEY = "jam_name"

/** The name typed before, read from disk. */
private suspend fun storedJamName(context: Context): String = withContext(Dispatchers.IO) {
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(NAME_KEY, "").orEmpty()
}

/** The name others in the jam see: the one [typed], else the account's, else Guest. */
private fun jamName(context: Context, typed: String, accountName: String?): String =
    listOf(typed, accountName).map { it?.trim().orEmpty() }.firstOrNull { it.isNotEmpty() } ?: context.getString(R.string.jam_guest)

/** A reason from the room, in the app's words. */
fun jamReasonText(ui: Ui, r: JamReason): String = when (r) {
    JamReason.HostEnded -> ui.string(R.string.jam_host_ended)
    JamReason.ConnectionLost -> ui.string(R.string.jam_connection_lost)
    JamReason.NotFound -> ui.string(R.string.jam_not_found)
    JamReason.Taken -> ui.string(R.string.jam_code_taken)
    JamReason.Full -> ui.string(R.string.jam_full)
    JamReason.HostOnlyPlayback -> ui.string(R.string.jam_host_only_playback)
    JamReason.AddingOff -> ui.string(R.string.jam_adding_off)
    JamReason.HostOnly -> ui.string(R.string.jam_host_only)
    JamReason.SlowDown -> ui.string(R.string.jam_slow_down)
    is JamReason.Text -> r.text
}

/** A jam toast's words. */
fun jamNoteText(ui: Ui, n: JamNote): String = when (n) {
    is JamNote.Reason -> jamReasonText(ui, n.reason)
    JamNote.Started -> ui.string(R.string.jam_started)
    JamNote.Joined -> ui.string(R.string.jam_joined)
    JamNote.BecameHost -> ui.string(R.string.jam_became_host)
    JamNote.Added -> ui.string(R.string.jam_added)
    JamNote.Next -> ui.string(R.string.jam_next)
    JamNote.PlayingNow -> ui.string(R.string.jam_playing_now)
    JamNote.AddOne -> ui.string(R.string.jam_add_one)
    JamNote.HostOnlyQueue -> ui.string(R.string.jam_host_only_queue)
    JamNote.HostOnlyShuffle -> ui.string(R.string.jam_host_only_shuffle)
    JamNote.UploadNotShared -> ui.string(R.string.jam_upload_not_shared)
    JamNote.Casting -> ui.string(R.string.cast_no_jam)
    is JamNote.QueueLimit -> ui.string(R.string.jam_queue_limit, n.count)
    is JamNote.ExplicitSkipped -> ui.string(R.string.jam_explicit_skipped, n.name)
    is JamNote.GuestAdded -> ui.string(R.string.jam_guest_added, n.name, n.title)
    is JamNote.GuestQueuedNext -> ui.string(R.string.jam_guest_queued_next, n.name, n.title)
    is JamNote.GuestPlayed -> ui.string(R.string.jam_guest_played, n.name, n.title)
}

/** Listen together: start or join a jam, or the room you are in. */
@Composable
fun JamSheet(ui: Ui) {
    val jam = ui.player.jam
    val s by jam.state.collectAsState()
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.nav_listen_together))
        if (s.active) Room(ui, s) else Lobby(ui, s)
    }
}

@Composable
private fun Lobby(ui: Ui, s: JamState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = rememberTextFieldState()
    // The name kept from last time, once it is read: not over one typed meanwhile, and only a change is written.
    var nameRead by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(name) {
        var kept = storedJamName(context)
        if (!nameRead && name.text.isEmpty() && kept.isNotEmpty()) name.setTextAndPlaceCursorAtEnd(kept)
        nameRead = true
        snapshotFlow { name.text.toString().trim() }.collect {
            if (it == kept) return@collect
            kept = it
            withContext(Dispatchers.IO) { context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(NAME_KEY, it) } }
        }
    }
    // With the kept name still being read, it is waited for.
    val withName = { go: (String) -> Unit ->
        scope.launch {
            val typed = name.text.toString().ifBlank { if (nameRead) "" else storedJamName(context) }
            go(jamName(context, typed, ui.accountName))
        }
        Unit
    }
    val code = rememberTextFieldState(ui.jamCode)
    // A link opened while the sheet is up fills the field in.
    LaunchedEffect(ui.jamCode) {
        if (code.text.toString() != ui.jamCode) code.edit { replace(0, length, ui.jamCode) }
    }
    LaunchedEffect(code) {
        snapshotFlow { code.text.toString() }.collect {
            if (it != ui.jamCode) {
                ui.jamCode = it
                ui.player.jam.clearError()
            }
        }
    }
    val join = {
        withName { ui.player.joinJam(code.text.toString(), it) }
    }
    Text(
        stringResource(R.string.jam_intro), color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.4.em,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
    )
    JamGroup(stringResource(R.string.jam_start)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.jam_name), color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
                Text(stringResource(R.string.jam_name_desc), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
            }
            Spacer(Modifier.width(10.dp))
            Field(
                Modifier.width(150.dp), hint = ui.accountName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.jam_guest), empty = name.text.isEmpty(),
            ) {
                BasicTextField(
                    state = name,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 14.5.sp),
                    cursorBrush = SolidColor(Ytm.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    inputTransformation = { if (length > NAME_MAX) revertAllChanges() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Line()
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.jam_host_session), color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
                Text(stringResource(R.string.jam_host_desc), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
            }
            Spacer(Modifier.width(10.dp))
            JamButton(stringResource(R.string.jam_start_button), Icons.Users, filled = true) {
                withName { ui.player.startJam(it) }
            }
        }
    }
    JamGroup(stringResource(R.string.jam_join_session)) {
        Text(
            stringResource(R.string.jam_join_desc), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(Modifier.weight(1f), hint = stringResource(R.string.jam_code_hint), empty = code.text.isEmpty(), height = 44) {
                BasicTextField(
                    state = code,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.08.em),
                    cursorBrush = SolidColor(Ytm.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                    onKeyboardAction = { join() },
                    // Room for the JM form and a dash or two; anything else is not part of a code.
                    inputTransformation = { if (length > 12 || asCharSequence().any { !it.isLetterOrDigit() && it != '-' && it != ' ' }) revertAllChanges() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(10.dp))
            JamButton(stringResource(R.string.jam_join_button), null, filled = true, onClick = join)
        }
        val error = when {
            s.codeLength -> stringResource(R.string.jam_code_length)
            s.error != null -> jamReasonText(ui, s.error!!)
            else -> null
        }
        if (error != null) {
            Text(error, color = Ytm.error, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
        }
    }
}

@Composable
private fun Room(ui: Ui, s: JamState) {
    val context = LocalContext.current
    val jam = ui.player.jam
    val code = s.code.orEmpty()
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp).fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Text(stringResource(if (s.host) R.string.jam_share_code else R.string.jam_you_joined), color = Ytm.dim, fontSize = 13.5.sp)
        Text(
            code.toCharArray().joinToString(" "), color = Ytm.text, style = tight(36.sp, FontWeight.ExtraBold),
            modifier = Modifier.padding(top = 4.dp),
        )
        val status = when {
            !s.welcomed -> stringResource(R.string.jam_connecting)
            s.reconnecting -> stringResource(R.string.jam_reconnecting)
            else -> null
        }
        if (status != null) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                EqBars(true, Ytm.accentText)
                Spacer(Modifier.width(8.dp))
                Text(status, color = Ytm.dim, fontSize = 13.5.sp)
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JamButton(stringResource(R.string.jam_copy_link), Icons.Link, filled = true) {
                copy(context, JamCodes.shareLink(code))
                ui.toast(ui.string(R.string.jam_link_copied))
            }
            JamButton(stringResource(R.string.share), Icons.Share, filled = false) {
                ui.shareLink(ui.string(R.string.nav_listen_together), JamCodes.shareLink(code))
            }
            JamButton(stringResource(R.string.jam_copy_code), Icons.Copy, filled = false) {
                copy(context, code)
                ui.toast(ui.string(R.string.jam_code_copied))
            }
        }
    }

    JamGroup(stringResource(R.string.jam_playback)) {
        if (s.host) {
            JamToggle(stringResource(R.string.jam_allow_add), stringResource(R.string.jam_allow_add_desc), s.queue) { jam.setControl(s.control, it) }
            Line()
            if (s.queue) {
                JamToggle(stringResource(R.string.jam_allow_play_now), stringResource(R.string.jam_allow_play_now_desc), s.playNow) { jam.setPlayNow(it) }
                Line()
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text(stringResource(R.string.jam_guest_waiting), color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
                    Text(stringResource(R.string.jam_guest_waiting_desc), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (cap in JamRules.GUEST_WAITING_CHOICES) {
                            Chip(cap?.toString() ?: stringResource(R.string.jam_guest_waiting_unlimited), s.guestWaiting == cap) { jam.setGuestWaiting(cap) }
                        }
                    }
                }
                Line()
            }
            JamToggle(stringResource(R.string.jam_allow_control), stringResource(R.string.jam_allow_control_desc), s.control) { jam.setControl(it, s.queue) }
            Line()
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                OrderChips(ui, s)
            }
        } else {
            val desc = when {
                s.queue && s.control -> R.string.jam_guest_can_do_both
                s.queue -> R.string.jam_guest_can_add
                s.control -> R.string.jam_guest_can_control
                else -> R.string.jam_host_controls
            }
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(stringResource(R.string.jam_follow_host), color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
                Text(stringResource(desc), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
            }
        }
        Line()
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (s.host) R.string.jam_end else R.string.jam_leave), color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
                Text(stringResource(if (s.host) R.string.jam_end_desc else R.string.jam_leave_desc), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
            }
            Spacer(Modifier.width(10.dp))
            JamButton(stringResource(if (s.host) R.string.jam_end_button else R.string.jam_leave_button), Icons.LogOut, filled = false) { jam.leave() }
        }
    }

    JamGroup(stringResource(R.string.jam_people), stringResource(R.string.jam_listening_count, s.members.size)) {
        Spacer(Modifier.height(4.dp))
        for (m in s.members) {
            val isHost = m.id == s.hostId
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (isHost) Icons.Crown else Icons.Headphones, contentDescription = null, tint = if (isHost) Ytm.accentText else Ytm.dim, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    if (m.id == s.you) stringResource(R.string.jam_you, m.name) else m.name,
                    color = Ytm.text, style = tight(14.5.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isHost) Text(stringResource(R.string.jam_host), color = Ytm.dim, fontSize = 12.5.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * The host's order for the jam's queue: As added or By listener, and Shuffle once. Shown in
 * the Jam sheet and above Up next.
 */
@Composable
fun OrderChips(ui: Ui, s: JamState, modifier: Modifier = Modifier) {
    val jam = ui.player.jam
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Chip(stringResource(R.string.jam_order_added), s.order == JamOrder.Added) { jam.setOrder(JamOrder.Added) }
        Chip(stringResource(R.string.jam_order_by_listener), s.order == JamOrder.ByListener) { jam.setOrder(JamOrder.ByListener) }
        Chip(stringResource(R.string.jam_shuffle_once), false, Icons.ShuffleL) { jam.shuffleOnce() }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.height(34.dp).sheetChip(Ytm.corners.button(17), on, press)
            .clickable(press, indication = null, onClick = onClick).padding(start = if (icon != null) 10.dp else 13.dp, end = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = if (on) Ytm.chipSelFg else Ytm.text
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(null, text))
}

/** A group: its heading (accent, spaced capitals; a dim note on the right) over a rounded box. */
@Composable
private fun JamGroup(title: String, note: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SheetGroupTitle(title, Modifier.weight(1f))
            if (note != null) Text(note, color = Ytm.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface), content = content)
    }
}

@Composable
private fun Line() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ytm.line))
}

@Composable
private fun JamToggle(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch, onValueChange = onChange)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
            Text(detail, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
        }
        Box(Modifier.clearAndSetSemantics {}) { Switch(on, title, onChange) }
    }
}

/** A text field's pill: the surface color, the hint while empty. */
@Composable
private fun Field(modifier: Modifier, hint: String, empty: Boolean, height: Int = 40, field: @Composable () -> Unit) {
    Box(
        modifier.height(height.dp).sheetField(Ytm.corners.button((height / 2).dp), high = height.dp, side = 14.dp, boxed = true),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (empty) Text(hint, color = Ytm.faint, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        field()
    }
}

/** A pill button with an optional icon: the accent when [filled]. */
@Composable
private fun JamButton(label: String, icon: ImageVector?, filled: Boolean, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.height(40.dp).sheetAction(Ytm.corners.button(20), filled, press)
            .clickable(press, indication = null, onClick = onClick).padding(start = if (icon != null) 12.dp else 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = actionInk(filled)
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = fg, style = tight(13.5.sp, FontWeight.Bold), maxLines = 1)
    }
}
