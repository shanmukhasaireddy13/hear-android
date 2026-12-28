package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.ui.glass.GlassSwitch
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.material.MaterialSwitch
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.ui.material.MenuRowGap
import io.github.grapedjuice.ytmrs.ui.material.MenuRowShape
import io.github.grapedjuice.ytmrs.ui.material.materialToggle
import io.github.grapedjuice.ytmrs.ui.material.morphing

/** The on/off switch: 51 x 31, the accent when on, with a white thumb. Its shadow keeps the thumb apart from a light accent. */
@Composable
fun Switch(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    when (LocalSpec.current.style) {
        LookStyle.Glass -> return GlassSwitch(on, label, onChange)
        LookStyle.Material -> return MaterialSwitch(on, label, onChange)
        else -> {}
    }
    val motion = LocalMotion.current
    val knob by animateFloatAsState(if (on) 1f else 0f, motion.moveTween(220), label = "switch")
    val rtl = rightToLeft()
    Box(
        Modifier.size(width = 60.dp, height = 48.dp)
            .clickable(role = Role.Switch, onClickLabel = label) { onChange(!on) }
            .semantics {
                contentDescription = label
                toggleableState = ToggleableState(on)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 51.dp, height = 31.dp).background(if (on) Ytm.accent else Ytm.ov2, RoundedCornerShape(16.dp))) {
            Box(
                Modifier.padding(start = 2.dp, top = 2.dp).size(27.dp)
                    .graphicsLayer { translationX = Sideways.along(knob * 20.dp.toPx(), rtl) }
                    .dropShadow(CircleShape, Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.25f), offset = DpOffset(0.dp, 2.dp)))
                    .background(Color.White, CircleShape),
            )
        }
    }
}

/** Three bars that bounce while playing (still when paused or with Reduce motion). */
@Composable
fun EqBars(playing: Boolean, color: Color) {
    val motion = LocalMotion.current
    Row(Modifier.size(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        if (playing && !motion.still) {
            val clock = rememberEqClock()
            listOf(900, 700, 1100).forEach { ms ->
                // Read as it is drawn: a frame of it lays out nothing.
                Box(Modifier.weight(1f).fillMaxHeight().drawBehind {
                    val tall = size.height * eqBar(clock.longValue, motion.move(ms))
                    drawRoundRect(color, Offset(0f, size.height - tall), Size(size.width, tall), CornerRadius(1.dp.toPx()))
                })
            }
        } else {
            listOf(0.5f, 0.9f, 0.35f).forEach { h -> Box(Modifier.weight(1f).fillMaxHeight(h).background(color, RoundedCornerShape(1.dp))) }
        }
    }
}

/** Whether the rows are in one of a menu's groups ([MenuGroup]), with a line between them. */
private val LocalMenuGroup = staticCompositionLocalOf { false }

@Composable
internal fun MenuItem(icon: ImageVector, label: String, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val grouped = LocalMenuGroup.current
    val spot = rememberMenuSpot(enabled, onClick)
    val light by spot.light()
    val line = Ytm.line
    val soft = Ytm.accentSoft
    // In the Material You look each row of a group is a surface of its own, with room in place of the line.
    val material = LocalSpec.current.style == LookStyle.Material
    val apart = grouped && material
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (material) 52.dp else 48.dp).onPlaced { spot.at = it }
            .then(if (apart) Modifier.clip(MenuRowShape).background(Ytm.surface) else Modifier)
            .drawBehind {
                // The line is over the row's top edge, so the group's own edge cuts off its first row's.
                val from = 54.dp.toPx()
                if (grouped && !apart) drawRect(line, Offset(from, -1.dp.toPx()), Size(size.width - from, 1.dp.toPx()))
                if (light > 0f) drawRect(soft, alpha = light)
            }
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = if (grouped) 16.dp else 20.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = lerp(Ytm.dim, Ytm.accentText, light), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(if (grouped) 16.dp else 18.dp))
        Text(label, color = Ytm.text, fontSize = if (material) 16.sp else 15.sp, fontWeight = if (material) FontWeight.Normal else FontWeight.Medium, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Rows that belong together, on a pane of their own. One whose rows all turned out empty takes no room. */
@Composable
internal fun MenuGroup(content: @Composable ColumnScope.() -> Unit) {
    val material = LocalSpec.current.style == LookStyle.Material
    CompositionLocalProvider(LocalMenuGroup provides true) {
        Column(
            Modifier.fillMaxWidth()
                .layout { measurable, c ->
                    val p = measurable.measure(c)
                    layout(p.width, if (p.height == 0) 0 else p.height + 10.dp.roundToPx()) { p.place(0, 0) }
                }
                .padding(horizontal = 16.dp).clip(Ytm.corners.panel(22)).then(if (material) Modifier else Modifier.background(Ytm.surface)),
            verticalArrangement = if (material) Arrangement.spacedBy(MenuRowGap) else Arrangement.Top,
            content = content,
        )
    }
}

/** The largest size from [most] down to [least], in half steps, that [fits]; [least] when none does. */
internal fun fittingSize(most: Float, least: Float, fits: (Float) -> Boolean): Float {
    var size = most
    while (size > least && !fits(size)) size -= 0.5f
    return size.coerceAtLeast(least)
}

/** The round buttons on top of a menu, in equal columns. */
@Composable
internal fun MenuTop(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 14.dp), content = content)
}

/**
 * One of a menu's round buttons: a 46 circle with its word under it. All of its column takes the
 * touch. [description] is what a screen reader says, when the word alone says too little.
 */
@Composable
internal fun MenuRound(icon: ImageVector, label: String, enabled: Boolean = true, description: String = label, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val spot = rememberMenuSpot(enabled, onClick)
    val light by spot.light()
    val soft = Ytm.accentSoft
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).onPlaced { spot.at = it }
            .clickable(press, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val look = LocalSpec.current.style
        val face = when (look) {
            LookStyle.Aeri -> Modifier.size(46.dp).clip(CircleShape).background(Ytm.surface2)
            // As wide as its column has room for.
            LookStyle.Material -> Modifier.padding(horizontal = 4.dp).fillMaxWidth().height(48.dp).clip(morphing(press, rest = 24.dp, held = 12.dp)).background(Ytm.chipSelBg)
            LookStyle.Glass -> Modifier.size(46.dp).glassPane(CircleShape, press) { it.surface2 }
        }
        val ink = if (look == LookStyle.Material) Ytm.chipSelFg else Ytm.text
        Box(
            face.drawBehind { if (light > 0f) drawRect(soft, alpha = light) }
                .then(if (look == LookStyle.Glass) Modifier else Modifier.indication(press, LocalIndication.current)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = lerp(ink, Ytm.accentText, light), modifier = Modifier.size(23.dp))
        }
        val style = LocalTextStyle.current.merge(fontSize = 12.5.sp, lineHeight = 1.2.em, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        val measurer = rememberTextMeasurer()
        BoxWithConstraints(Modifier.padding(start = 3.dp, top = 6.dp, end = 3.dp).clearAndSetSemantics {}, contentAlignment = Alignment.TopCenter) {
            // Two lines, and none of them ends inside a word: large text shrinks for that.
            val room = constraints.maxWidth
            val size = remember(label, style, room, measurer) {
                val words = label.split(' ')
                fittingSize(most = 12.5f, least = 7f) { s ->
                    val sized = style.copy(fontSize = s.sp)
                    words.all { measurer.measure(it, sized, softWrap = false, maxLines = 1).size.width < room } &&
                        !measurer.measure(label, sized, maxLines = 2, constraints = Constraints(maxWidth = room)).hasVisualOverflow
                }
            }
            Text(label, color = Ytm.text, style = style.copy(fontSize = size.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Like and Dislike: two equal buttons; the chosen one turns light. */
@Composable
internal fun MenuToggle(icon: ImageVector, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val spot = rememberMenuSpot(true, onClick)
    val light by spot.light()
    val soft = Ytm.accentSoft
    val press = remember { MutableInteractionSource() }
    val look = LocalSpec.current.style
    val base = modifier.heightIn(min = 48.dp).onPlaced { spot.at = it }
    val face = when (look) {
        LookStyle.Aeri -> base.clip(Ytm.corners.panel(16)).background(if (on) Ytm.chipSelBg else Ytm.surface2)
        LookStyle.Material -> base.materialToggle(on, press)
        LookStyle.Glass -> base.glassPane(CircleShape, press) { if (on) it.chipSelBg else it.surface2 }
    }
    Row(
        face.drawBehind { if (light > 0f) drawRect(soft, alpha = light) }
            .clickable(press, indication = if (look == LookStyle.Aeri) LocalIndication.current else null, onClick = onClick)
            .semantics { stateDescription = if (on) label else "" },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = if (on) Ytm.chipSelFg else Ytm.text
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * A menu: what it is for on top (its cover or drawn [art], [title] and [subtitle]), then [content]. A finger
 * held down in it can slide along and let go on its choice ([slideToChoose]) while it is [open].
 */
@Composable
internal fun MenuFrame(
    thumbs: List<Thumb>,
    round: Boolean,
    title: String,
    subtitle: String,
    open: () -> Boolean,
    art: (@Composable (Modifier) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val touch = remember { MenuTouch() }
    Column(Modifier.slideToChoose(touch, scroll, open).verticalScroll(scroll).padding(bottom = sheetBottom())) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val shape = if (round) CircleShape else Ytm.corners.thumb(12)
            if (art != null) art(Modifier.size(56.dp).clip(shape)) else Cover(thumbs, 56.dp, Modifier.size(56.dp), shape)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Ytm.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) Text(subtitle, color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        CompositionLocalProvider(LocalMenuTouch provides touch) { content() }
    }
}

/** The menu of an album, a playlist or an artist: its header, its round buttons, then its other actions in groups. */
@Composable
internal fun ActionsMenu(ui: Ui, menu: ActionMenu) {
    MenuFrame(menu.thumbs, menu.round, menu.title, menu.subtitle, open = { ui.sheet == Sheet.Actions }, art = menu.art) {
        val parts = menu.actions.groupBy { it.part }
        fun choose(a: Action) {
            ui.closeSheet()
            a.run()
        }
        val top = parts[MenuPart.Top].orEmpty()
        if (top.isNotEmpty()) {
            MenuTop {
                for (a in top) Box(Modifier.weight(1f)) { MenuRound(a.icon, a.label, enabled = a.enabled) { choose(a) } }
            }
        }
        for (part in MenuPart.groups) {
            val rows = parts[part].orEmpty()
            if (rows.isNotEmpty()) {
                MenuGroup {
                    for (a in rows) MenuItem(a.icon, a.label, enabled = a.enabled) { choose(a) }
                }
            }
        }
    }
}
