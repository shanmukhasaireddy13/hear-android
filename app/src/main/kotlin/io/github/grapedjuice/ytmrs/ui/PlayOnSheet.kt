package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R

/** The sheet's icons. */
internal object PlaceIcons {
    val Phone = icon("place_phone", "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01")
    val Speaker = icon("place_speaker", "M6 2h12a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 6h.01", "M8 14a4 4 0 1 0 8 0a4 4 0 1 0 -8 0")
    val Tv = icon("place_tv", "M4 7h16a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z", "M17 2l-5 5-5-5")
    val Cast = icon("place_cast", "M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6", "M2 12a9 9 0 0 1 8 8", "M2 16a5 5 0 0 1 4 4", "M2 20h.01")
    val Computer = icon("place_computer", "M4 3h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8 21h8", "M12 17v4")
    val Volume = icon("place_volume", "M11 5L6.5 8.5H3a1 1 0 0 0-1 1v5a1 1 0 0 0 1 1h3.5L11 19z", "M15.5 9a4.5 4.5 0 0 1 0 6", "M18.5 6a9 9 0 0 1 0 12")
}

/**
 * One kind of place the music can play at other than this phone: the speakers and TVs on the
 * Wi-Fi, the computers it is paired with. The "Play on" sheet shows the rows of each under This
 * phone, and Now Playing's button names the place in use. A feature adds its own to
 * [playOnGroups], one line (the [PlayOnGroup] in the feature's file).
 */
internal class PlayOnGroup(
    /** The name of the place of this kind the music plays at now, or null when it plays at none of them. */
    val at: @Composable (Ui) -> String?,
    /** Brings the music from there back to this phone. */
    val bringBack: (Ui) -> Unit,
    /** Its part of the sheet, there only while the sheet is open: a [PlaceTitle] and a [PlaceRow] for each place. */
    val rows: @Composable (Ui) -> Unit,
)

private val playOnGroups: List<PlayOnGroup> = listOf(
    computersGroup,
    speakersGroup,
)

/** Where the music plays when it is not this phone, and the kind of place it is. */
@Composable
private fun elsewhere(ui: Ui): Pair<PlayOnGroup, String>? =
    playOnGroups.mapNotNull { group -> group.at(ui)?.let { group to it } }.firstOrNull()

/** The name of the place the music plays at, or null while it is this phone. */
@Composable
internal fun playsElsewhere(ui: Ui): String? = elsewhere(ui)?.second

/** Opens the sheet that says where the music plays, and moves it. */
internal fun Ui.openPlayOn() {
    val ui = this
    openSheet { PlayOnSheet(ui) }
}

/** This phone (and what is connected to it), then every kind of place there is. Picking one moves the music there. */
@Composable
private fun PlayOnSheet(ui: Ui) {
    val context = LocalContext.current
    val away = elsewhere(ui)
    val output = rememberOutputName()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.play_on))
        PlaceRow(PlaceIcons.Phone, stringResource(R.string.this_phone), output, on = away == null) {
            if (away != null) away.first.bringBack(ui) else ui.closeSheet()
        }
        // The phone's own outputs are Android's to switch, in its own window.
        if (away == null) {
            MenuItem(Icons.Headphones, stringResource(R.string.play_on_bluetooth), trailing = { Icon(Icons.External, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(18.dp)) }) {
                ui.closeSheet()
                openOutputSwitcher(context)
            }
        }
        for (group in playOnGroups) group.rows(ui)
    }
}

/** The heading over one kind of place, with a small ring beside it while more of them are looked for. */
@Composable
internal fun PlaceTitle(text: String, looking: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        SheetGroupTitle(text, Modifier.weight(1f, fill = false).semantics { heading() })
        if (looking) {
            Spacer(Modifier.width(10.dp))
            BusyRing(Ytm.accentText, 12.dp, 1.5.dp)
        }
    }
}

/** A place: what it is, its name, a line about it, and a check while the music plays there ([on]), or a ring while it is being connected to ([busy]). */
@Composable
internal fun PlaceRow(icon: ImageVector, name: String, detail: String?, on: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).sheetRow(on).selectable(selected = on, role = Role.RadioButton, onClick = onClick).padding(horizontal = sheetRowPad(), vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (on) Ytm.accentText else Ytm.dim, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrEmpty()) Text(detail, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (busy || on) Spacer(Modifier.width(12.dp))
        if (busy) {
            BusyRing(Ytm.accentText, 20.dp)
        } else if (on) {
            Icon(Icons.Check, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(22.dp))
        }
    }
}

/** A line of explanation in the sheet, under a [PlaceTitle]. */
@Composable
internal fun PlaceNote(text: String) {
    Text(text, color = Ytm.dim, fontSize = 13.sp, lineHeight = 1.4.em, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
}
