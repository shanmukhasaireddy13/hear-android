package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track

/**
 * "Add to playlist": New playlist first, then the playlists songs can go into (the phone's, or
 * the account's while signed in). A tap adds to that one; the circles at the rows' ends pick
 * several first.
 */
@Composable
fun AddToPlaylistSheet(ui: Ui, tracks: List<Track>) {
    val local by ui.library.playlists.all.collectAsState()
    val remote by ui.library.remote.collectAsState()
    val choices = remember(local, remote) { ui.library.choices() }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val add = { to: List<PlaylistChoice> ->
        ui.closeSheet()
        ui.addToChoices(to, tracks)
        ui.addDone()
    }
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(if (tracks.size > 1) pluralString(R.plurals.add_n_songs_title, tracks.size, tracks.size) else stringResource(R.string.add_to_playlist))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            MenuItem(Icons.Plus, stringResource(R.string.new_playlist)) {
                ui.closeSheet()
                ui.newPlaylist(tracks)
                ui.addDone()
            }
            Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(Ytm.line))
            if (ui.library.signedIn && remote.playlists is Load.Loading) Loading()
            if (choices.isEmpty() && !(ui.library.signedIn && remote.playlists is Load.Loading)) {
                Text(
                    stringResource(R.string.no_playlists_yet), color = Ytm.dim, fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
            for (p in choices) {
                val on = p.id in picked
                val pick = { picked = if (on) picked - p.id else picked + p.id }
                MenuItem(Icons.ListMusic, p.name, trailing = { PlaylistPick(p.name, on, pick) }) { if (picked.isEmpty()) add(listOf(p)) else pick() }
            }
        }
        if (picked.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), horizontalArrangement = Arrangement.End) {
                SheetButton(pluralString(R.plurals.add_to_n_playlists, picked.size, picked.size), filled = true, enabled = true) { add(choices.filter { it.id in picked }) }
            }
        }
    }
}

/** The circle at a playlist's end: picks it, for the songs to go into several at once. */
@Composable
private fun PlaylistPick(name: String, on: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.pick_playlist, name)
    Box(
        Modifier.minTouchTarget().clip(CircleShape).toggleable(on, role = Role.Checkbox, onValueChange = { onClick() }).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { PickMark(on) }
}

/** A sheet with one text field: a playlist's name or a link. Done (or the keyboard's Done) saves it. */
@Composable
fun NameSheet(ui: Ui, ask: NameAsk) {
    val context = LocalContext.current
    val state = rememberTextFieldState(ask.initial)
    val focus = remember { FocusRequester() }
    LaunchedEffect(ask) {
        state.setTextAndSelectAll(ask.initial)
        focus.requestFocus()
    }
    val cleaned = if (ask.isUrl) state.text.toString().trim().take(ask.maxLength) else PlaylistOps.cleanName(state.text.toString())
    val ok = cleaned.isNotEmpty()
    val done = {
        if (ok) {
            ui.closeSheet()
            ask.done(cleaned)
        }
    }
    Column(Modifier.imePadding().padding(bottom = sheetBottom())) {
        SheetTitle(ask.title)
        Box(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().sheetField(Ytm.corners.button(25), high = 50.dp, side = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 15.sp),
                cursorBrush = SolidColor(Ytm.accent),
                keyboardOptions = KeyboardOptions(
                    capitalization = if (ask.isUrl) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
                    keyboardType = if (ask.isUrl) KeyboardType.Uri else KeyboardType.Text,
                    autoCorrectEnabled = !ask.isUrl,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { done() },
                inputTransformation = { if (length > ask.maxLength) replace(ask.maxLength, length, "") },
                decorator = { inner ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        if (state.text.isEmpty()) Text(stringResource(ask.hint), color = Ytm.dim, fontSize = 15.sp, maxLines = 1)
                        inner()
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ask.isUrl) {
                SheetButton(stringResource(R.string.import_paste), filled = false, enabled = true) {
                    val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.primaryClip
                        ?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                    if (clip.isNotEmpty()) {
                        state.edit { replace(0, length, clip.take(ask.maxLength)) }
                    } else {
                        ui.toast(ui.string(R.string.import_clipboard_empty))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { ui.closeSheet() }
            SheetButton(ask.confirm, filled = true, enabled = ok) { done() }
        }
    }
}

/** A sheet's pill button: the accent when [filled], else the surface. [spoken] is what a screen reader says, where [label] alone says too little. */
@Composable
fun SheetButton(label: String, filled: Boolean, enabled: Boolean, spoken: String? = null, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.heightIn(min = 44.dp).sheetAction(Ytm.corners.button(22), filled, press, enabled)
            .clickable(press, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = actionInk(filled, enabled), style = tight(14.5.sp, FontWeight.Bold),
            modifier = if (spoken == null) Modifier else Modifier.semantics { contentDescription = spoken },
        )
    }
}

/** A row in a sheet with a check on the chosen one (a language, a channel). */
@Composable
fun CheckRow(label: String, detail: String?, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).sheetRow(on).clickable(onClick = onClick).padding(horizontal = sheetRowPad(), vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrEmpty()) Text(detail, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (on) {
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Check, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(22.dp))
        }
    }
}

/** A list to pick one from; the chosen one has a check. Opens scrolled to it. */
@Composable
fun ChoiceSheet(ui: Ui, menu: ChoiceMenu) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (menu.options.indexOfFirst { it.on } - 2).coerceAtLeast(0))
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(menu.title)
        androidx.compose.foundation.lazy.LazyColumn(state = list) {
            items(menu.options.size) { i ->
                val o = menu.options[i]
                CheckRow(o.label, o.detail, o.on) {
                    ui.closeSheet()
                    menu.pick(i)
                }
            }
        }
    }
}

/** A question before something big or final: its title, what happens, Cancel (or the other answer) and the action. */
@Composable
fun ConfirmSheet(ui: Ui, ask: ConfirmAsk) {
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(ask.title)
        Text(ask.body, color = Ytm.dim, fontSize = 14.5.sp, modifier = Modifier.padding(horizontal = 20.dp))
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            SheetButton(ask.other?.first ?: stringResource(R.string.cancel), filled = false, enabled = true) {
                ui.closeSheet()
                ask.other?.second?.invoke()
            }
            SheetButton(ask.confirm, filled = true, enabled = true) {
                ui.closeSheet()
                ask.run()
            }
        }
    }
}
