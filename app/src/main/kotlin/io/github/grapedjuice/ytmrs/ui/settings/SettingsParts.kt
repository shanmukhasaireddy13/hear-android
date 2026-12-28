package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Switch
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.GlassSegmented
import io.github.grapedjuice.ytmrs.ui.material.LocalGroupGaps
import io.github.grapedjuice.ytmrs.ui.material.MaterialGap
import io.github.grapedjuice.ytmrs.ui.material.MaterialPanel
import io.github.grapedjuice.ytmrs.ui.material.MaterialRadioMark
import io.github.grapedjuice.ytmrs.ui.material.MaterialSegmented
import io.github.grapedjuice.ytmrs.ui.sheetField
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.uiFont

/** Whether this is the Material You look. */
@Composable
private fun inMaterial(): Boolean = LocalSpec.current.style == LookStyle.Material

/** A row's name, and the words under it at [size]: Material's are larger and lighter. */
@Composable
private fun rowTitle(): TextStyle = if (inMaterial()) tight(16.sp, FontWeight.Normal) else tight(15.sp, FontWeight.SemiBold)

@Composable
private fun rowDetail(size: TextUnit = 12.5.sp): TextUnit = if (inMaterial()) 13.5.sp else size

/** What a text field stands in: round, on the overlay color, at least [high], its text [side] in. */
@Composable
internal fun Modifier.fieldBox(high: Dp, side: Dp): Modifier =
    sheetField(Ytm.corners.button(high / 2), high, side)

/** The search field at the top of Settings: 46 high, round. */
@Composable
internal fun SearchBox(state: androidx.compose.foundation.text.input.TextFieldState, hint: Int) {
    val material = inMaterial()
    val words = if (material) 16.sp else 15.sp
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth().height(if (material) 56.dp else 46.dp).clip(Ytm.corners.button(if (material) 28 else 23))
            .background(Ytm.surface).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(if (material) 24.dp else 18.dp))
        Spacer(Modifier.width(if (material) 16.dp else 10.dp))
        val placeholder = stringResource(hint)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (state.text.isEmpty()) Text(stringResource(hint), color = Ytm.dim, fontSize = words, maxLines = 1)
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = words),
                cursorBrush = SolidColor(Ytm.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                // The placeholder is drawn, not part of the field: TalkBack hears it this way.
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
            )
        }
        if (state.text.isNotEmpty()) IconButton(Icons.Close, stringResource(R.string.clear_search), { state.clearText() }, size = 38.dp, iconSize = 18.dp)
    }
}

/** A group: its heading (12, extra bold, accent, spaced capitals) over a rounded box. */
@Composable
internal fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
        if (inMaterial()) {
            Text(title, color = Ytm.accentText, style = tight(14.sp, FontWeight.SemiBold), modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        } else {
            Text(
                title.uppercase(), color = Ytm.accentText, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.08.em,
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
            )
        }
        Panel(Modifier.found(title), content)
    }
}

/** The rounded box a group's rows are in. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (inMaterial()) return MaterialPanel(modifier, content)
    Column(modifier.fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface), content = content)
}

/** Between two rows of a group: a line, and in the Material You look a gap. */
@Composable
internal fun Divider() {
    val gaps = LocalGroupGaps.current
    if (gaps != null) return MaterialGap(gaps)
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ytm.line))
}

/** A row that opens something: an icon in a soft square, title and detail, a chevron. With a [hint] there is a dot before the chevron, which TalkBack says as the hint. */
@Composable
internal fun NavRow(icon: ImageVector, title: String, detail: String?, chevron: Boolean = true, trailing: ImageVector? = null, hint: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.found(title).fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val material = inMaterial()
        Box(Modifier.size(36.dp).clip(if (material) CircleShape else Ytm.corners.thumb(14)).background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (material) Ytm.chipSelFg else Ytm.accentText, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ytm.text, style = rowTitle())
            if (!detail.isNullOrEmpty()) Text(detail, color = Ytm.dim, fontSize = rowDetail(), lineHeight = 1.35.em)
        }
        if (hint != null) {
            Box(Modifier.padding(horizontal = 8.dp).size(8.dp).clip(CircleShape).background(Ytm.accent).semantics { contentDescription = hint })
        }
        val end = trailing ?: if (chevron) Icons.ChevronRight else null
        if (end != null) Icon(end, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(20.dp))
    }
}

/** An option with its words and a control under them (a segmented row, a button). */
@Composable
internal fun Opt(title: String, detail: String?, control: @Composable () -> Unit) {
    Column(Modifier.found(title).fillMaxWidth().padding(14.dp)) {
        Text(title, color = Ytm.text, style = rowTitle(), modifier = Modifier.padding(bottom = 2.dp))
        if (!detail.isNullOrEmpty()) Text(detail, color = Ytm.dim, fontSize = rowDetail(), lineHeight = 1.4.em, modifier = Modifier.padding(bottom = 10.dp))
        control()
    }
}

/** An on/off option: its words, and the switch. The whole row toggles it. */
@Composable
internal fun Toggle(title: String, detail: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        // The whole row is the switch, so TalkBack says its name and whether it is on.
        Modifier.found(title).fillMaxWidth().heightIn(min = 56.dp).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ytm.text, style = rowTitle())
            if (!detail.isNullOrEmpty()) Text(detail, color = Ytm.dim, fontSize = rowDetail(), lineHeight = 1.35.em)
        }
        Box(Modifier.clearAndSetSemantics {}) { Switch(on, title) { if (enabled) onChange(it) } }
    }
}

/** A choice of a few: equal buttons on the overlay color, the chosen one in the chip colors. Those in [disabled] are dimmed and can't be picked. */
@Composable
internal fun Segmented(labels: List<String>, selected: Int, disabled: Set<Int> = emptySet(), onPick: (Int) -> Unit) {
    when (LocalSpec.current.style) {
        LookStyle.Glass -> return GlassSegmented(labels, selected, disabled, onPick)
        LookStyle.Material -> return MaterialSegmented(labels, selected, disabled, onPick)
        else -> {}
    }
    Row(Modifier.fillMaxWidth().clip(Ytm.corners.panel(16)).background(Ytm.surface2).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Box(
                Modifier.weight(1f).height(38.dp).clip(Ytm.corners.panel(12)).background(if (on) Ytm.chipSelBg else Color.Transparent)
                    .selectable(selected = on, enabled = i !in disabled, role = Role.RadioButton) { onPick(i) }
                    .graphicsLayer { alpha = if (i in disabled) 0.38f else 1f },
                contentAlignment = Alignment.Center,
            ) {
                Text(l, color = if (on) Ytm.chipSelFg else Ytm.dim, style = tight(13.sp, FontWeight.SemiBold), maxLines = 1)
            }
        }
    }
}

/** A service's name and what it does or who it is connected as, with its button beside them. */
@Composable
internal fun Service(title: String, detail: String, button: @Composable () -> Unit) {
    Row(Modifier.found(title).fillMaxWidth().heightIn(min = 64.dp).padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Ytm.text, style = rowTitle())
            Text(detail, color = Ytm.dim, fontSize = rowDetail(), lineHeight = 1.35.em)
        }
        button()
    }
}

/** A radio row: a 22 ring, the accent dot inside when chosen. */
@Composable
internal fun Radio(title: String, detail: String?, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.found(title).fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { selected = on }.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val material = inMaterial()
        if (material) {
            MaterialRadioMark(on, enabled)
        } else {
            Box(Modifier.size(22.dp).border(2.dp, if (on) Ytm.accent else Ytm.dim, CircleShape), contentAlignment = Alignment.Center) {
                if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(Ytm.accent))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ytm.text, fontSize = if (material) 16.sp else 14.5.sp, fontWeight = if (material) FontWeight.Normal else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrEmpty()) Text(detail, color = Ytm.dim, fontSize = rowDetail(12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A control's words, under it. */
@Composable
internal fun ControlDetail(text: String, enabled: Boolean) {
    Text(
        text, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp).graphicsLayer { alpha = if (enabled) 1f else 0.38f },
    )
}

/** A dim line of explanation under a group. */
@Composable
internal fun Note(text: String) {
    Text(text, color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.4.em, modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 18.dp))
}
