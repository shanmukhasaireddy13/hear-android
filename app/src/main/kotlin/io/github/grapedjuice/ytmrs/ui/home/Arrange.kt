package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Cover
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalContentFilter
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.RemoveRed
import io.github.grapedjuice.ytmrs.ui.Reorder
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.material.materialRows
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.tight

/** The marks in the small round buttons, bold enough to read at 14. */
private val HideMark = icon("arrange_hide", "M5 12h14", width = 3f)
private val ShowMark = icon("arrange_show", "M5 12h14", "M12 5v14", width = 3f)

private val RowHeight = 62.dp

/** Opens Arrange Home: every row of Home, to move, hide and bring back, while Home follows along behind it. */
internal fun Ui.openArrange(model: AppModel) = openSheet { drag -> ArrangeSheet(model, drag) }

@Composable
private fun ColumnScope.ArrangeSheet(model: AppModel, drag: Modifier) {
    Text(
        stringResource(R.string.arrange_home), color = Ytm.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em,
        modifier = drag.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 2.dp),
    )
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) { ArrangeList(model) }
}

/** What Home has now, hidden rows too, in the listener's order. */
@Composable
private fun arrangedParts(model: AppModel, setup: HomeSetup): List<HomePart> {
    val ui = LocalUi.current
    val home by model.home.collectAsState()
    val own by model.ownRows.own.collectAsState()
    val top by model.topSongs.top.collectAsState()
    val library by model.library.remote.collectAsState()
    val player by ui.player.state.collectAsState()
    val filter = LocalContentFilter.current
    val page = (home as? Load.Ready)?.value
    val loaded = player.mediaId != null
    return remember(page, own, top, library.artists, setup, filter, loaded) {
        val followed: List<Card> = filter.cards((library.artists as? Load.Ready)?.value.orEmpty())
        val main = page?.chips?.none { it.selected } ?: true
        val all = HomeParts.of(page?.let { HomeLayout(filter.home(it)) }, main, setup, own.by(filter), if (main) top.by(filter) else TopSongs(), followed, loaded) { ui.string(it) }
        HomeParts.arranged(all, setup.order)
    }
}

/**
 * Home's rows, to move by their grips and hide with the red button, and the hidden ones under
 * them, to bring back with the other one. The one list there is of them: Arrange Home shows it,
 * and so does Settings. Each change counts at once.
 */
@Composable
internal fun ArrangeList(model: AppModel) {
    val prefs = model.library.home
    val setup by prefs.setup.collectAsState()
    val parts = arrangedParts(model, setup)
    val shown = parts.filterNot { setup.hides(it.name) }
    val now by rememberUpdatedState(parts to shown)
    val drag = remember { Reorder() }
    val motion = LocalMotion.current
    val rowPx = with(LocalDensity.current) { RowHeight.toPx() }
    // Rows that came or went under the finger: it has let go of the one it held.
    LaunchedEffect(shown.map { it.key }) {
        drag.lifted = -1
        drag.dy = 0f
    }
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    Text(stringResource(R.string.arrange_hint), color = Ytm.dim, fontSize = 13.sp, lineHeight = 1.35.em, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp))
    Rows {
        if (shown.isEmpty()) {
            Text(
                stringResource(if (parts.isEmpty()) R.string.sections_none else R.string.sections_all_hidden),
                color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.padding(16.dp),
            )
        }
        val count = shown.size
        val target by remember(rowPx, count) { derivedStateOf { if (count == 0) -1 else drag.target(rowPx, count) } }
        shown.forEachIndexed { i, p ->
            key(p.key) {
                val lifted = i == drag.lifted
                val shift = when {
                    drag.lifted < 0 || lifted -> 0f
                    target > drag.lifted && i in (drag.lifted + 1)..target -> -rowPx
                    target < drag.lifted && i in target until drag.lifted -> rowPx
                    else -> 0f
                }
                // Dropped, the rows are in their new places already: nothing is left to slide.
                val moved by animateFloatAsState(shift, if (drag.lifted >= 0) motion.moveTween(220) else snap(), label = "partShift")
                val place = stringResource(R.string.arrange_place, p.title, i + 1, shown.size)
                ArrangeRow(
                    p.title, p.art, on = true, line = i > 0,
                    Modifier.zIndex(if (lifted) 5f else 0f)
                        // It stays among the rows, however far the finger goes.
                        .graphicsLayer { translationY = if (lifted) drag.dy.coerceIn(-i * rowPx, (shown.lastIndex - i) * rowPx) else moved }
                        // Over the others: they don't show through.
                        .then(if (lifted) Modifier.background(Ytm.menu).background(Ytm.surface) else Modifier),
                    onToggle = { prefs.hide(p.name, p.title, true) },
                ) {
                    Box(
                        Modifier.size(width = 48.dp, height = RowHeight)
                            .semantics {
                                contentDescription = place
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(up) { prefs.move(now.first, p.key, i - 1); true }.takeIf { i > 0 },
                                    CustomAccessibilityAction(down) { prefs.move(now.first, p.key, i + 1); true }.takeIf { i < shown.lastIndex },
                                )
                            }
                            .pointerInput(p.key) {
                                detectVerticalDragGestures(
                                    onDragStart = { drag.dy = 0f; drag.lifted = now.second.indexOfFirst { it.key == p.key } },
                                    onVerticalDrag = { c, d -> c.consume(); drag.dy += d },
                                    onDragEnd = {
                                        val from = drag.lifted
                                        val to = if (now.second.isEmpty()) -1 else drag.target(rowPx, now.second.size)
                                        drag.lifted = -1
                                        drag.dy = 0f
                                        if (from >= 0 && to != from) prefs.move(now.first, p.key, to)
                                    },
                                    onDragCancel = { drag.lifted = -1; drag.dy = 0f },
                                )
                            }
                            .padding(end = 11.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) { Icon(Icons.Grip, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(22.dp)) }
                }
            }
        }
    }
    if (setup.hidden.isNotEmpty()) {
        Text(stringResource(R.string.sections_hidden), color = Ytm.dim, style = tight(13.sp, FontWeight.Bold), modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 8.dp))
        Rows {
            // One YouTube Music isn't sending today has no cover, and can be brought back all the same.
            setup.hidden.forEachIndexed { i, (name, title) ->
                key(name) {
                    val art = parts.firstOrNull { it.name == name }?.art.orEmpty()
                    ArrangeRow(title, art, on = false, line = i > 0, onToggle = { prefs.hide(name, title, false) })
                }
            }
        }
    }
}

/** A rounded box of rows, which grows and shrinks as rows come and go. */
@Composable
private fun Rows(content: @Composable ColumnScope.() -> Unit) {
    val motion = LocalMotion.current
    val box = if (LocalSpec.current.style == LookStyle.Material) Modifier.materialRows(RowHeight) else Modifier.clip(Ytm.corners.panel(24)).background(Ytm.surface)
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().then(box).animateContentSize(motion.moveTween(220)),
        content = content,
    )
}

/** A row of Home: the button that hides it, or brings it back when it is not [on], its first cover, its title and its [grip]. */
@Composable
private fun ArrangeRow(title: String, art: List<Thumb>, on: Boolean, line: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit, grip: (@Composable () -> Unit)? = null) {
    Box(modifier.fillMaxWidth().height(RowHeight)) {
        if (line && LocalSpec.current.style != LookStyle.Material) Box(Modifier.padding(start = 104.dp).fillMaxWidth().height(1.dp).background(Ytm.line))
        Row(Modifier.fillMaxSize().padding(start = 16.dp, end = if (grip == null) 16.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Toggle(on, stringResource(if (on) R.string.arrange_hide else R.string.arrange_show, title), onToggle)
            Spacer(Modifier.width(12.dp))
            Cover(art, 40.dp, Modifier.size(40.dp).alpha(if (on) 1f else 0.55f), Ytm.corners.thumb(10))
            Spacer(Modifier.width(12.dp))
            Text(
                title, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).alpha(if (on) 1f else 0.55f),
            )
            grip?.invoke()
        }
    }
}

/** The round button at a row's start: a red minus, or a plus on the accent; on Material's containers in its look. Drawn 24, 48 to touch. */
@Composable
private fun Toggle(on: Boolean, label: String, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val scheme = if (LocalSpec.current.style == LookStyle.Material) MaterialTheme.colorScheme else null
    val back = if (on) scheme?.errorContainer ?: RemoveRed else scheme?.primary ?: Ytm.accent
    val mark = if (on) scheme?.onErrorContainer ?: Color.White else scheme?.onPrimary ?: Ytm.onAccent
    Box(
        Modifier.size(24.dp).minTouchTarget().clickable(press, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(back).indication(press, LocalIndication.current), contentAlignment = Alignment.Center) {
            Icon(if (on) HideMark else ShowMark, contentDescription = label, tint = mark, modifier = Modifier.size(14.dp))
        }
    }
}
