package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.HeadphoneCurves
import io.github.grapedjuice.ytmrs.player.HeadphonePick
import io.github.grapedjuice.ytmrs.player.Headphones
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LineBones
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.NothingFound
import io.github.grapedjuice.ytmrs.ui.PanelBones
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.rememberOutputName
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings › Equalizer › Headphone presets: opened from the equalizer. */
internal val headphonesSection = SettingsSection(
    page = SettingsPage.Headphones,
    group = null,
    icon = Icons.Headphones,
    title = R.string.headphone_presets,
) { HeadphonesPage(it) }

/** The models there is a curve for: found by name, the connected headphones first. The list is fetched when this opens. */
@Composable
private fun HeadphonesPage(model: AppModel) {
    val ui = LocalUi.current
    val services = model.services
    val scope = rememberCoroutineScope()
    val find = rememberTextFieldState()
    val connected = rememberOutputName()
    val pick by services.soundPrefs.headphones.collectAsState()
    val gains by services.playbackPrefs.eqGains.collectAsState()
    var all by remember { mutableStateOf<List<Headphones>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf<List<Headphones>>(emptyList()) }
    var busy by remember { mutableStateOf<Headphones?>(null) }
    val query = find.text.toString().trim()
    LaunchedEffect(tries) {
        failed = false
        all = services.headphoneCurves.all()
        failed = all == null
    }
    LaunchedEffect(all, query, connected) {
        val list = all ?: return@LaunchedEffect
        // Not at every key while someone types.
        if (query.isNotEmpty()) delay(120)
        shown = withContext(Dispatchers.Default) { HeadphoneCurves.search(list, query.ifEmpty { connected?.let { HeadphoneCurves.modelIn(it) }.orEmpty() }) }
    }
    Column {
        SearchBox(find, R.string.search_headphones)
        val list = all
        when {
            list == null && failed -> EmptyPage(Icons.Headphones, stringResource(R.string.headphones_unreachable), stringResource(R.string.headphones_unreachable_line), action = stringResource(R.string.retry)) { tries++ }
            list == null -> Skeleton { PanelBones(titled = true) { repeat(4) { i -> LineBones(i, Modifier.padding(vertical = 13.dp)) } } }
            shown.isEmpty() && query.isEmpty() -> Said(stringResource(R.string.headphones_count, NumberFormat.getIntegerInstance().format(list.size)))
            shown.isEmpty() -> NothingFound(stringResource(R.string.headphones_none)) { find.clearText() }
            else -> Group(if (query.isEmpty()) stringResource(R.string.connected_now) else stringResource(R.string.grp_headphones)) {
                shown.forEachIndexed { i, h ->
                    if (i > 0) Divider()
                    val on = pick?.let { it.name == h.name && it.by == h.by && it.gains == gains } == true
                    Radio(h.name, if (busy == h) stringResource(R.string.headphones_fetching) else stringResource(R.string.measured_by, h.by), on, enabled = busy == null) {
                        busy = h
                        scope.launch {
                            val sliders = services.headphoneCurves.sliders(h)
                            busy = null
                            if (sliders == null) {
                                ui.toast(ui.string(R.string.headphones_no_curve))
                            } else {
                                services.soundPrefs.setHeadphones(HeadphonePick(h.name, h.by, sliders))
                                services.playbackPrefs.setEqGains(sliders)
                                services.playbackPrefs.setEqOn(true)
                                ui.toast(ui.string(R.string.headphones_set, h.name))
                            }
                        }
                    }
                }
            }
        }
        Note(stringResource(R.string.headphones_note))
    }
}

@Composable
private fun Said(text: String) {
    Text(text, color = Ytm.dim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(start = 30.dp, end = 30.dp, top = 14.dp, bottom = 18.dp))
}
