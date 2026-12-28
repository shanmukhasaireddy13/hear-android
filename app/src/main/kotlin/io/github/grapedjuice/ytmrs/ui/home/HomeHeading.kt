package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.lookSpacing
import io.github.grapedjuice.ytmrs.ui.lookWeight
import io.github.grapedjuice.ytmrs.ui.tight

/** What a heading's 48 to touch take over and under its words, in place of empty room. */
internal val HEADING_ROOM = 8.dp

/** The arrow after a heading, a little bolder than the app's other icons. */
private val HeadingArrow = icon("heading_arrow", "M9.5 6l6 6-6 6", width = 2.5f)

/**
 * A section's heading on Home. All of it is one button that opens everything in the section
 * ([onOpen]); a long press brings up Arrange Home ([onArrange]). [side]: words at its other end,
 * with the arrow after them.
 */
@Composable
internal fun HomeHeading(title: String, modifier: Modifier, onArrange: () -> Unit, size: TextUnit = 21.sp, side: String? = null, onOpen: () -> Unit) {
    Row(
        modifier.fillMaxWidth()
            .combinedClickable(
                onClickLabel = stringResource(R.string.see_all), role = Role.Button, onLongClickLabel = stringResource(R.string.arrange_home),
                onLongClick = onArrange, hapticFeedbackEnabled = false, onClick = onOpen,
            )
            .heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, color = Ytm.text, fontSize = size, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.03).em), lineHeight = 1.15.em,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = side != null),
        )
        if (side == null) {
            Spacer(Modifier.width(4.dp))
            Icon(HeadingArrow, contentDescription = null, tint = Ytm.faint, modifier = Modifier.size(18.dp))
        } else {
            Text(side, color = Ytm.dim, style = tight(13.sp, FontWeight.SemiBold), maxLines = 1, modifier = Modifier.padding(start = 10.dp))
            Spacer(Modifier.width(2.dp))
            Icon(Icons.ChevronRight, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(16.dp))
        }
    }
}
