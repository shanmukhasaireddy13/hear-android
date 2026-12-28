package io.github.grapedjuice.ytmrs.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R

/**
 * A page or list with nothing in it: a large faint [icon], what there is none of, a [line] about
 * how it fills, and, where there is something to do about it, one button ([action]).
 */
@Composable
internal fun EmptyPage(icon: ImageVector, title: String, line: String? = null, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 250.dp).padding(horizontal = 32.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(remember(icon) { icon.thin() }, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = Ytm.text, fontSize = 17.sp, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.02).em), lineHeight = 1.25.em, textAlign = TextAlign.Center)
        if (line != null) {
            Text(line, color = Ytm.dim, fontSize = 15.sp, lineHeight = 1.35.em, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp).widthIn(max = 260.dp))
        }
        if (action != null) {
            Spacer(Modifier.height(14.dp))
            // Drawn 42 tall (taller with large text), tapped in 48; the press shows on the drawn pill only.
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier.minTouchTarget().clickable(interactionSource = press, indication = null, role = Role.Button, onClick = onAction),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.heightIn(min = 42.dp).accentBox(Ytm.corners.button(21), press)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(action, color = Ytm.onAccent, style = tight(14.sp, lookWeight(FontWeight.ExtraBold)), maxLines = 1)
                }
            }
        }
    }
}

/** The icon with thinner lines: as large as an [EmptyPage] has it, its own would be heavy. */
private fun ImageVector.thin(): ImageVector {
    val b = ImageVector.Builder(name, defaultWidth, defaultHeight, viewportWidth, viewportHeight)
    for (p in root) {
        if (p !is VectorPath) continue
        b.addPath(
            p.pathData, p.pathFillType, p.name, p.fill, p.fillAlpha, p.stroke, p.strokeAlpha,
            strokeLineWidth = if (p.stroke != null) 1.4f else 0f, strokeLineCap = p.strokeLineCap, strokeLineJoin = p.strokeLineJoin,
        )
    }
    return b.build()
}

/**
 * An [EmptyPage] for where songs, albums and the like go once they are found: its button, named
 * [find], opens Search (none offline, where Search finds nothing).
 */
@Composable
internal fun NoSongs(icon: ImageVector, title: String, line: String? = null, @StringRes find: Int = R.string.find_songs) {
    val ui = LocalUi.current
    val online by ui.offline.online.collectAsState()
    EmptyPage(icon, title, line, action = if (online) stringResource(find) else null) { ui.nav.select(Tab.Search) }
}

/** An [EmptyPage] for words typed on a page that nothing there matches, as [line] says: its button empties the field. */
@Composable
internal fun NothingFound(line: String, onClear: () -> Unit) =
    EmptyPage(Icons.Search, stringResource(R.string.no_matches), line, action = stringResource(R.string.clear_search), onAction = onClear)
