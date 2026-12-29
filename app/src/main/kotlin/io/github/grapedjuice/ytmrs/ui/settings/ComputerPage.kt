package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.sources.onThisPhone
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkException
import io.github.grapedjuice.ytmrs.link.LinkFail
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.FoundComputer
import io.github.grapedjuice.ytmrs.player.link.LinkNow
import io.github.grapedjuice.ytmrs.player.link.LinkSession
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.BusyRing
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalNetwork
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.PlaceIcons
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.computerLine
import io.github.grapedjuice.ytmrs.ui.computerTrouble
import io.github.grapedjuice.ytmrs.ui.openPlayOn
import io.github.grapedjuice.ytmrs.ui.pluralString
import io.github.grapedjuice.ytmrs.ui.rememberLocalNetwork
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.uiFont
import io.github.grapedjuice.ytmrs.ui.unreachable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Settings › Computer. */
internal val computerSection = SettingsSection(
    page = SettingsPage.Computer,
    group = R.string.grp_connect,
    icon = PlaceIcons.Computer,
    title = R.string.link_page,
    detail = { computerDetail(it) },
    words = "connections connect hear link computer desktop pc pair sync remote control",
    shown = ::hasLink,
) { ComputerPage(it) }

/** The names of the paired computers. */
@Composable
private fun computerDetail(model: AppModel): String {
    val now by model.services.link.now.collectAsState()
    return now.computers.joinToString { it.computer.name }.ifEmpty { stringResource(R.string.link_row) }
}

/** The paired computers, and pairing with one. */
@Composable
private fun ComputerPage(model: AppModel) {
    val link = model.services.link
    val now by link.now.collectAsState()
    val network = rememberLocalNetwork()
    // Those that could not be reached are tried again: someone is looking.
    LaunchedEffect(network.allowed) { link.look() }
    Column {
        Note(stringResource(R.string.link_page_note))
        for (c in now.computers) key(c.computer.id) { ComputerGroup(model, c) }
        if (now.computers.isNotEmpty()) Note(stringResource(R.string.link_syncs_note))
        PairGroup(link, now, network)
    }
}

/** One paired computer: how it stands, what is kept the same, sharing the settings, the sources and the history with it, and forgetting it. */
@Composable
private fun ComputerGroup(model: AppModel, c: ComputerState) {
    val ui = LocalUi.current
    val link = model.services.link
    val id = c.computer.id
    val name = c.computer.name
    val addresses = c.computer.addresses
    val sources by model.services.sources.list.list.collectAsState()
    val keep by model.services.listening.keep.collectAsState()
    Group(name) {
        val status = if (c.on) R.string.link_connected else if (c.trying) R.string.link_connecting else R.string.link_off
        val trouble = computerTrouble(c).takeIf { !c.on && !c.trying }
        Service(stringResource(status), if (c.on) computerLine(c) else trouble ?: addresses.joinToString()) {
            when {
                c.on -> SheetButton(stringResource(R.string.play_on), filled = true, enabled = true) { ui.openPlayOn() }
                c.trying -> {}
                c.trouble == LinkFail.Unpaired -> SheetButton(stringResource(R.string.link_pair_do), filled = true, enabled = true) { ui.openPairing(name, id, addresses) }
                else -> SheetButton(stringResource(R.string.link_try_again), filled = false, enabled = true) { link.look() }
            }
        }
        val kinds = KINDS.filter { (cap, _) -> cap in c.caps }.map { (_, text) -> stringResource(text) }
        if (kinds.isNotEmpty()) {
            Divider()
            Service(stringResource(R.string.link_in_sync), kinds.joinToString(", ").replaceFirstChar { it.uppercase() }) {
                if (c.on) SheetButton(stringResource(R.string.link_sync_now), filled = false, enabled = true) { link.syncNow() }
            }
        }
        Divider()
        Box(Modifier.found(stringResource(R.string.find_share_settings))) {
            Toggle(
                stringResource(R.string.link_share_settings, name),
                listOfNotNull(
                    stringResource(R.string.link_share_settings_detail),
                    when {
                        !c.computer.shareSettings -> stringResource(R.string.link_share_settings_off, name)
                        c.on && LinkCaps.SETTINGS !in c.caps -> stringResource(R.string.link_share_settings_there, name)
                        else -> null
                    },
                ).joinToString(" "),
                c.computer.shareSettings,
            ) { link.shareSettings(id, it) }
        }
        Divider()
        val left = sources.count { onThisPhone(it.url) }
        val words = listOfNotNull(
            stringResource(R.string.link_share_sources_detail, name),
            when {
                !c.computer.shareSources -> stringResource(R.string.link_share_sources_off, name)
                c.on && LinkCaps.SOURCES !in c.caps -> stringResource(R.string.link_share_sources_there, name)
                else -> null
            },
            if (left > 0) pluralString(R.plurals.link_share_sources_left_out, left, left) else null,
        )
        Box(Modifier.found(stringResource(R.string.find_share_sources))) {
            Toggle(stringResource(R.string.link_share_sources, name), words.joinToString(" "), c.computer.shareSources) { link.shareSources(id, it) }
        }
        Divider()
        Box(Modifier.found(stringResource(R.string.find_share_plays))) {
            Toggle(
                stringResource(R.string.link_share_plays, name),
                listOfNotNull(
                    stringResource(R.string.link_share_plays_detail, name),
                    when {
                        !keep -> stringResource(R.string.link_share_plays_keep_off)
                        !c.computer.sharePlays -> stringResource(R.string.link_share_plays_off, name)
                        c.on && LinkCaps.PLAYS !in c.caps -> stringResource(R.string.link_share_plays_there, name)
                        else -> null
                    },
                ).joinToString(" "),
                c.computer.sharePlays,
            ) { link.sharePlays(id, it) }
        }
        Divider()
        NavRow(Icons.Trash, stringResource(R.string.link_forget), null, chevron = false) {
            ui.ask(ConfirmAsk(ui.string(R.string.link_forget_ask, name), ui.string(R.string.link_forget_body, name), ui.string(R.string.link_forget)) { link.forget(id) })
        }
    }
}

/** What syncs, by the capability that both have for it. */
private val KINDS = listOf(
    LinkCaps.SOUND to R.string.link_kind_sound,
    LinkCaps.HIDDEN to R.string.link_kind_hidden,
    LinkCaps.SOURCES to R.string.link_kind_sources,
    LinkCaps.PLAYS to R.string.link_kind_plays,
    LinkCaps.SETTINGS to R.string.link_kind_settings,
)

/** The computers that say they are there, and a field for the address of one that isn't found. */
@Composable
private fun PairGroup(link: LinkSession, now: LinkNow, network: LocalNetwork) {
    Group(stringResource(R.string.link_pair)) {
        if (network.allowed) {
            FoundComputers(link, now)
        } else {
            NavRow(Icons.Shield, stringResource(R.string.sources_allow_network), stringResource(R.string.link_allow_detail)) { network.ask() }
        }
        Divider()
        TypedAddress(network)
    }
}

@Composable
private fun FoundComputers(link: LinkSession, now: LinkNow) {
    val ui = LocalUi.current
    val owner = LocalLifecycleOwner.current
    var found by remember { mutableStateOf<List<FoundComputer>>(emptyList()) }
    var waited by remember { mutableStateOf(false) }
    // Only while the page is in view: the search keeps the Wi-Fi awake.
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            waited = false
            launch {
                delay(NONE_FOUND_MS)
                waited = true
            }
            link.found.collect { found = it }
        }
    }
    // Those that are paired have a group of their own.
    val new = found.filter { now.of(it.id) == null }
    new.forEachIndexed { i, c ->
        if (i > 0) Divider()
        NavRow(PlaceIcons.Computer, c.name, c.addresses.joinToString()) { ui.openPairing(c.name, c.id, c.addresses) }
    }
    if (new.isEmpty()) {
        val text = if (!waited) R.string.link_looking else if (now.computers.isEmpty()) R.string.link_none_found else R.string.link_no_other_found
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!waited) {
                BusyRing(Ytm.accentText)
                Spacer(Modifier.width(12.dp))
            }
            Text(stringResource(text), color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.4.em)
        }
    }
}

/** For a computer that isn't found: networks that keep devices apart often let an address through. */
@Composable
private fun TypedAddress(network: LocalNetwork) {
    val ui = LocalUi.current
    val focus = LocalFocusManager.current
    val address = rememberTextFieldState()
    var wrong by remember { mutableStateOf(false) }
    // It waits for Android's permission.
    var waiting by remember { mutableStateOf(false) }

    fun next() {
        val at = LinkAddress.parse(address.text.toString())
        wrong = at == null
        if (at == null) return
        focus.clearFocus()
        waiting = !network.allowed
        if (network.allowed) ui.openPairing(null, null, listOf(at)) else network.ask()
    }
    LaunchedEffect(network.allowed) { if (network.allowed && waiting) next() }

    val label = stringResource(R.string.link_address)
    Column(Modifier.aboveKeyboard().fillMaxWidth().padding(14.dp)) {
        Text(label, color = Ytm.dim, style = tight(12.5.sp, FontWeight.SemiBold), modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).fieldBox(high = 48.dp, side = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (address.text.isEmpty()) Text("192.168.1.20", color = Ytm.faint, fontSize = 14.sp, maxLines = 1)
                BasicTextField(
                    state = address,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 14.5.sp),
                    cursorBrush = SolidColor(Ytm.accent),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    onKeyboardAction = { next() },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                )
            }
            Spacer(Modifier.width(10.dp))
            SheetButton(stringResource(R.string.link_pair_do), filled = true, enabled = address.text.isNotBlank()) { next() }
        }
        if (wrong) PairTrouble(stringResource(R.string.link_address_wrong), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp))
    }
}

@Composable
private fun PairTrouble(text: String, modifier: Modifier) {
    Text(text, color = Ytm.error, fontSize = 13.sp, lineHeight = 1.35.em, modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** Asks for the code the computer at [addresses] shows, and pairs with it. [name] and [id] are null when only an address is known. */
private fun Ui.openPairing(name: String?, id: String?, addresses: List<LinkAddress>) {
    val ui = this
    openSheet { PairSheet(ui, name, id, addresses) }
}

@Composable
private fun PairSheet(ui: Ui, name: String?, id: String?, addresses: List<LinkAddress>) {
    val scope = rememberCoroutineScope()
    // Kept nowhere: it is gone with the sheet.
    val code = remember { TextFieldState() }
    val focus = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<LinkException?>(null) }

    fun pair() {
        val typed = code.text.toString()
        if (busy || typed.length != CODE) return
        busy = true
        trouble = null
        scope.launch {
            try {
                val computer = ui.player.link.pair(id, addresses, typed)
                ui.closeSheet()
                ui.toast(ui.string(R.string.link_paired, computer.name))
            } catch (e: LinkException) {
                trouble = e
                // The next one typed is another one.
                if (e.why == LinkFail.WrongCode || e.why == LinkFail.Tries || e.why == LinkFail.NoCode) code.clearText()
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        // The last digit is all there is to wait for.
        snapshotFlow { code.text.length }.collect { if (it == CODE) pair() }
    }

    Column(Modifier.imePadding().padding(bottom = sheetBottom())) {
        SheetTitle(if (name != null) stringResource(R.string.link_pair_with, name) else stringResource(R.string.link_pair))
        Text(
            if (name != null) stringResource(R.string.link_type_code, name) else stringResource(R.string.link_type_code_there),
            color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.4.em, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        )
        val label = stringResource(R.string.link_code)
        Box(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().fieldBox(high = 56.dp, side = 20.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (code.text.isEmpty()) Text("000000", color = Ytm.faint, fontSize = 22.sp, letterSpacing = 0.25.em, maxLines = 1)
            BasicTextField(
                state = code,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 22.sp, letterSpacing = 0.25.em),
                cursorBrush = SolidColor(Ytm.accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                onKeyboardAction = { pair() },
                // One that is pasted may have a space in it.
                inputTransformation = {
                    val digits = asCharSequence().filter { it in '0'..'9' }.take(CODE).toString()
                    if (digits != asCharSequence().toString()) replace(0, length, digits)
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
            )
        }
        trouble?.let { PairTrouble(pairTrouble(it, name ?: addresses.joinToString()), Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { ui.closeSheet() }
            SheetButton(stringResource(if (busy) R.string.link_pairing else R.string.link_pair_do), filled = true, enabled = code.text.length == CODE && !busy) { pair() }
        }
    }
}

/** Why pairing with [name] came to nothing. */
@Composable
private fun pairTrouble(e: LinkException, name: String): String = when (e.why) {
    LinkFail.Unreachable, LinkFail.Vpn -> unreachable(name, e.why, e.tried)
    LinkFail.NoCode -> stringResource(R.string.link_no_code, name)
    LinkFail.Tries -> stringResource(R.string.link_tries, name)
    LinkFail.WrongCode -> stringResource(R.string.link_wrong_code)
    LinkFail.Busy -> stringResource(R.string.link_busy, name)
    LinkFail.NotSaved -> stringResource(R.string.link_not_saved)
    LinkFail.Unpaired, LinkFail.NotProven, LinkFail.Lost -> stringResource(R.string.link_not_paired, name)
}

/** How many digits a code has. */
private const val CODE = 6

/** How long the search goes on before the page says that nothing was found (it goes on looking). */
private const val NONE_FOUND_MS = 8_000L
