package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.sources.AddError
import io.github.grapedjuice.ytmrs.innertube.sources.SourceNotAdded
import io.github.grapedjuice.ytmrs.innertube.sources.SourceQuality
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.innertube.sources.onHomeNetwork
import io.github.grapedjuice.ytmrs.player.sources.Sources
import io.github.grapedjuice.ytmrs.player.sources.WaitingSource
import io.github.grapedjuice.ytmrs.player.sources.edited
import io.github.grapedjuice.ytmrs.player.sources.moved
import io.github.grapedjuice.ytmrs.player.sources.with
import io.github.grapedjuice.ytmrs.player.sources.without
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalNetwork
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.MenuItem
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.Switch
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.rememberLocalNetwork
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Settings › Sources. */
internal val sourcesSection = SettingsSection(
    page = SettingsPage.Sources,
    group = R.string.nav_library,
    icon = Icons.Disc,
    title = R.string.sources,
    detail = { sourcesDetail(it) },
    hint = { sourcesWaiting(it) },
    words = "audio sources source own add-on address server lossless flac alac hi-res download from sources playback",
) { SourcesPage(it) }

/** The names of the sources that are asked. */
@Composable
private fun sourcesDetail(model: AppModel): String {
    val list by model.services.sources.list.list.collectAsState()
    val on = list.filter { it.enabled }
    return sourcesWaiting(model) ?: when {
        list.isEmpty() -> stringResource(R.string.sources_row_none)
        on.isEmpty() -> stringResource(R.string.sources_row_off)
        else -> on.joinToString { it.name }
    }
}

/** The sources that need their address again, if there are any. */
@Composable
private fun sourcesWaiting(model: AppModel): String? {
    val waiting by model.services.sources.list.waiting.collectAsState()
    return if (waiting.isEmpty()) null else stringResource(R.string.sources_row_waiting, waiting.joinToString { it.name })
}

/** What to say about an address that can't be added. */
internal fun AddError.text(): Int = when (this) {
    AddError.BadAddress -> R.string.sources_bad_address
    AddError.Insecure -> R.string.sources_insecure
    AddError.Unreachable -> R.string.sources_unreachable
    AddError.NotASource -> R.string.sources_not_one
    AddError.NoSearch -> R.string.sources_no_search
    AddError.Declined -> R.string.sources_declined
    AddError.AlreadyAdded -> R.string.sources_already
}

/** Changes the list as [edit] says, and says so when it couldn't be saved. [saved] runs once it is. */
private fun Ui.changeSources(sources: Sources, saved: () -> Unit = {}, edit: (List<UserSource>) -> List<UserSource>) {
    scope.launch { if (sources.list.change(edit)) saved() else toast(string(R.string.sources_not_saved)) }
}

/** The user's own audio sources, in the order they are asked, and a field to add one by its address. */
@Composable
private fun SourcesPage(model: AppModel) {
    val sources = model.services.sources
    val list by sources.list.list.collectAsState()
    val waiting by sources.list.waiting.collectAsState()
    val downloads by sources.prefs.downloads.collectAsState()
    val mobile by sources.prefs.mobileData.collectAsState()
    val network = rememberLocalNetwork()
    Column {
        if (waiting.isNotEmpty()) WaitingSources(sources, network, waiting)
        if (list.isEmpty()) {
            if (waiting.isEmpty()) Note(stringResource(R.string.sources_none))
        } else {
            Group(stringResource(R.string.sources)) {
                SourceRows(sources, list)
                if (!network.allowed && list.any { it.enabled && it.onHomeNetwork }) {
                    Divider()
                    NavRow(Icons.Shield, stringResource(R.string.sources_allow_network), stringResource(R.string.sources_allow_network_detail)) { network.ask() }
                }
            }
            Note(stringResource(R.string.sources_order))
            Group(stringResource(R.string.sources_use)) {
                Toggle(stringResource(R.string.sources_download), stringResource(R.string.sources_download_detail), downloads) { sources.prefs.setDownloads(it) }
                Divider()
                Toggle(stringResource(R.string.sources_mobile), stringResource(R.string.sources_mobile_detail), mobile) { sources.prefs.setMobileData(it) }
            }
        }
        AddSource(sources, network)
    }
}

/** The sources a backup brought back without their address, and a field to type one in: under the first of them, or the one tapped. */
@Composable
private fun WaitingSources(sources: Sources, network: LocalNetwork, waiting: List<WaitingSource>) {
    val ui = LocalUi.current
    var picked by remember { mutableStateOf<WaitingSource?>(null) }
    val open = picked?.takeIf { it in waiting } ?: waiting.first()
    Group(stringResource(R.string.sources_waiting)) {
        waiting.forEachIndexed { i, w ->
            key(w) {
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 56.dp)
                            .then(if (w == open) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.sources_address_of, w.name), role = Role.Button) { picked = w })
                            .padding(start = 18.dp, end = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(w.name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (w.host.isNotEmpty() && w.host != w.name) Text(w.host, color = Ytm.dim, style = tight(12.5.sp, FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(Icons.Close, stringResource(R.string.sources_remove_name, w.name), {
                        ui.scope.launch {
                            sources.list.changeWaiting { it - w }
                            ui.toast(ui.string(R.string.sources_removed, w.name)) { ui.scope.launch { sources.list.changeWaiting { it + w } } }
                        }
                    }, iconSize = 20.dp)
                }
                if (w == open) AddressField(sources, network, stringResource(R.string.sources_address_of, w.name), w, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp))
            }
        }
    }
    Note(stringResource(R.string.sources_waiting_note))
}

/** The list: drag a source by its grip to move it, switch it off to leave it out, tap it for the rest. */
@Composable
private fun SourceRows(sources: Sources, saved: List<UserSource>) {
    val ui = LocalUi.current
    // The page's own copy, so a row dropped in its new place is there at once.
    var list by remember { mutableStateOf(saved) }
    LaunchedEffect(saved) { list = saved }
    fun move(url: String, by: Int) {
        if (by == 0) return
        list = list.moved(url, by)
        ui.scope.launch {
            if (!sources.list.change { it.moved(url, by) }) {
                list = sources.list.list.value
                ui.toast(ui.string(R.string.sources_not_saved))
            }
        }
    }
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    // Which row is lifted, how far it has moved, and its way into its new place.
    var lifted by remember { mutableIntStateOf(-1) }
    var dy by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableFloatStateOf(0f) }
    val settle = remember { Animatable(0f) }
    val last by rememberUpdatedState(list.lastIndex)
    fun target(): Int = if (lifted >= 0 && rowPx > 0f) (lifted + (dy / rowPx).roundToInt()).coerceIn(0, last.coerceAtLeast(0)) else lifted
    list.forEachIndexed { i, source ->
        key(source.mark) {
            val to = target()
            val shift = when {
                lifted < 0 || i == lifted -> 0f
                to > lifted && i in (lifted + 1)..to -> -rowPx
                to < lifted && i in to until lifted -> rowPx
                else -> 0f
            }
            // At rest every row is where the list puts it, so nothing slides once a move is done.
            val slid by animateFloatAsState(shift, if (lifted < 0) motion.moveTween(0) else motion.moveTween(220), label = "userSourceShift")
            SourceRow(
                source, lifted = i == lifted, first = i == 0, last = i == list.lastIndex,
                modifier = Modifier.onSizeChanged { rowPx = it.height.toFloat() }.zIndex(if (i == lifted) 1f else 0f)
                    .graphicsLayer { translationY = if (i == lifted) dy + settle.value else if (lifted < 0) 0f else slid },
                grip = Modifier.pointerInput(source.mark, i) {
                    detectDragGestures(
                        onDragStart = {
                            lifted = i
                            dy = 0f
                        },
                        onDrag = { c, d ->
                            c.consume()
                            dy += d.y
                        },
                        onDragEnd = {
                            val from = lifted
                            val end = target()
                            scope.launch {
                                settle.animateTo((end - from) * rowPx - dy, motion.moveTween(220))
                                lifted = -1
                                dy = 0f
                                move(source.url, end - from)
                                settle.snapTo(0f)
                            }
                        },
                        onDragCancel = {
                            lifted = -1
                            dy = 0f
                        },
                    )
                },
                onMove = { by -> move(source.url, by) },
                onOpen = { ui.openSheet { SourceSheet(ui, sources, source.url) } },
                onChange = { on -> ui.changeSources(sources) { l -> l.edited(source.url) { it.copy(enabled = on) } } },
            )
        }
    }
}

@Composable
private fun SourceRow(
    source: UserSource,
    lifted: Boolean,
    first: Boolean,
    last: Boolean,
    modifier: Modifier,
    grip: Modifier,
    onMove: (Int) -> Unit,
    onOpen: () -> Unit,
    onChange: (Boolean) -> Unit,
) {
    val up = stringResource(R.string.sources_up)
    val down = stringResource(R.string.sources_down)
    val drag = stringResource(R.string.drag_to_reorder)
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (lifted) Ytm.menu else Color.Transparent).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            grip.size(48.dp).semantics {
                contentDescription = "$drag, ${source.name}"
                customActions = buildList {
                    if (!first) add(CustomAccessibilityAction(up) { onMove(-1); true })
                    if (!last) add(CustomAccessibilityAction(down) { onMove(1); true })
                }
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Grip, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(22.dp)) }
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClickLabel = stringResource(R.string.sources_options, source.name), role = Role.Button, onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).graphicsLayer { alpha = if (source.enabled) 1f else 0.5f }) {
                Text(source.name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(source.host, color = Ytm.dim, style = tight(12.5.sp, FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.MoreV, contentDescription = null, tint = Ytm.faint, modifier = Modifier.padding(horizontal = 6.dp).size(20.dp))
        }
        Switch(source.enabled, source.name, onChange)
    }
}

/** How a test of a source went. */
private sealed interface Tried {
    data object Not : Tried
    data object Going : Tried
    data object Answered : Tried
    data class Failed(val text: Int) : Tried
}

/** An entry of the list of a source's qualities: without a [label] it is the source's own choice. [value] is kept when it is picked. */
internal data class QualityOption(val label: String?, val value: String?, val on: Boolean)

/** What there is to pick from [qualities] with [saved] picked before. One that says which is its default has its own choice among them. */
internal fun qualityOptions(qualities: List<SourceQuality>, saved: String?): List<QualityOption> {
    val picked = qualities.firstOrNull { it.value == saved } ?: qualities.firstOrNull { it.default }
    // The source's own choice stays that, should it change its mind.
    val options = qualities.map { QualityOption(it.label, it.value.takeUnless { _ -> it.default }, on = it == picked) }
    return if (qualities.any { it.default }) options else listOf(QualityOption(null, null, on = picked == null)) + options
}

/** One source: whether downloads may come from it, the quality it is asked for where it has several, a test of it, and taking it away. The source is the one at [url], as the list has it now. */
@Composable
private fun SourceSheet(ui: Ui, sources: Sources, url: String) {
    val list by sources.list.list.collectAsState()
    // What it was last, for the moment the sheet slides out after Remove.
    var source by remember { mutableStateOf(sources.list.list.value.firstOrNull { it.url == url }) }
    LaunchedEffect(list) { list.firstOrNull { it.url == url }?.let { source = it } }
    val s = source ?: return
    val scope = rememberCoroutineScope()
    val network = rememberLocalNetwork()
    var tried by remember { mutableStateOf<Tried>(Tried.Not) }
    var qualities by remember { mutableStateOf(emptyList<SourceQuality>()) }
    LaunchedEffect(url) { qualities = sources.qualities(s) }
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(s.name)
        Text(s.host, color = Ytm.dim, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
        Column(Modifier.padding(horizontal = 6.dp)) {
            Toggle(stringResource(R.string.sources_allow_downloads), stringResource(R.string.sources_allow_downloads_detail), s.allowDownloads) { on ->
                ui.changeSources(sources) { l -> l.edited(url) { it.copy(allowDownloads = on) } }
            }
            if (qualities.size > 1) {
                val options = qualityOptions(qualities, s.quality)
                val own = stringResource(R.string.sources_quality_default)
                NavRow(Icons.Sliders, stringResource(R.string.audio_quality), options.first { it.on }.label ?: own) {
                    ui.openChoice(
                        ChoiceMenu(ui.string(R.string.audio_quality), options.map { Choice(it.label ?: own, on = it.on) }) { i ->
                            ui.changeSources(sources) { l -> l.edited(url) { it.copy(quality = options[i].value) } }
                        },
                    )
                }
            }
            val said = when (val t = tried) {
                Tried.Not -> stringResource(R.string.sources_test_detail)
                Tried.Going -> stringResource(R.string.sources_checking)
                Tried.Answered -> stringResource(R.string.sources_answered)
                is Tried.Failed -> stringResource(t.text)
            }
            Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Service(stringResource(R.string.sources_test), said) {
                    SheetButton(stringResource(R.string.sources_test), filled = false, enabled = tried != Tried.Going) {
                        if (s.onHomeNetwork && !network.allowed) {
                            tried = Tried.Failed(R.string.sources_needs_network)
                            network.ask()
                            return@SheetButton
                        }
                        tried = Tried.Going
                        scope.launch {
                            tried = try {
                                sources.test(s)
                                Tried.Answered
                            } catch (e: SourceNotAdded) {
                                Tried.Failed(if (e.why == AddError.Unreachable && e.atHome && !network.allowed) R.string.sources_needs_network else e.why.text())
                            }
                        }
                    }
                }
            }
        }
        MenuItem(Icons.Trash, stringResource(R.string.remove)) {
            ui.closeSheet()
            val at = sources.list.list.value.indexOfFirst { it.url == url }
            ui.changeSources(sources, saved = {
                ui.toast(ui.string(R.string.sources_removed, s.name)) { ui.changeSources(sources) { it.with(s, at.coerceAtLeast(0)) } }
            }) { it.without(url) }
        }
    }
}

/** The field to add a source that isn't here yet. */
@Composable
private fun AddSource(sources: Sources, network: LocalNetwork) {
    Group(stringResource(R.string.sources_add)) {
        AddressField(sources, network, stringResource(R.string.sources_address), null, Modifier.padding(14.dp))
    }
    Note(stringResource(R.string.sources_add_note))
}

/**
 * The field for a source's address, the one of [back] when that waits for it. Add asks the address
 * whether a source is there, then asks the person before it joins the list. What is typed can hold
 * a token, so it is kept nowhere: it is gone with the page.
 */
@Composable
private fun AddressField(sources: Sources, network: LocalNetwork, label: String, back: WaitingSource?, modifier: Modifier) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val address = remember { TextFieldState() }
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<Int?>(null) }
    // The address that waits for Android's permission.
    var waiting by remember { mutableStateOf<String?>(null) }

    fun ask() {
        waiting = address.text.toString()
        trouble = R.string.sources_needs_network
        network.ask()
    }

    fun add() {
        val typed = address.text.toString()
        if (busy || typed.isBlank()) return
        // The keyboard would cover what it asks next.
        focus.clearFocus()
        if (!network.allowed && onHomeNetwork(typed)) return ask()
        busy = true
        trouble = null
        waiting = null
        scope.launch {
            try {
                val found = sources.check(typed)
                ui.ask(
                    ConfirmAsk(ui.string(R.string.sources_confirm), ui.string(R.string.sources_confirm_body, found.name, found.host), ui.string(R.string.sources_confirm_do)) {
                        ui.scope.launch {
                            if (sources.list.add(found, back)) {
                                address.clearText()
                                ui.toast(ui.string(R.string.sources_added, found.name, found.host))
                            } else {
                                ui.toast(ui.string(R.string.sources_not_saved))
                            }
                        }
                    },
                )
            } catch (e: SourceNotAdded) {
                // Its name didn't show that it's at home: only its address did.
                if (e.why == AddError.Unreachable && e.atHome && !network.allowed) ask() else trouble = e.why.text()
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(network.allowed) { if (network.allowed && waiting != null && waiting == address.text.toString()) add() }

    Column(Modifier.aboveKeyboard().then(modifier).fillMaxWidth()) {
        // Under the name of the source it is for, that says enough.
        if (back == null) Text(label, color = Ytm.dim, style = tight(12.5.sp, FontWeight.SemiBold), modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).fieldBox(high = 48.dp, side = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (address.text.isEmpty()) Text("https://", color = Ytm.faint, fontSize = 14.sp, maxLines = 1)
                BasicTextField(
                    state = address,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 14.5.sp),
                    cursorBrush = SolidColor(Ytm.accent),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    onKeyboardAction = { add() },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                )
            }
            Spacer(Modifier.width(10.dp))
            SheetButton(stringResource(if (busy) R.string.sources_checking else R.string.sources_add_button), filled = true, enabled = address.text.isNotBlank() && !busy) { add() }
        }
        trouble?.let {
            Text(
                stringResource(it), color = Ytm.error, fontSize = 13.sp, lineHeight = 1.35.em,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
