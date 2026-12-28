package io.github.grapedjuice.ytmrs.ui.transfer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.transfer.Candidate
import io.github.grapedjuice.ytmrs.player.transfer.Decision
import io.github.grapedjuice.ytmrs.player.transfer.Doubt
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.ui.Cover
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.MenuItem
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.np.formatTime
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.tight

private fun line(t: Track): String = listOf(t.title, t.artistLine).filter { it.isNotEmpty() }.joinToString(" · ")

/** A song that isn't certain: as the list has it, and what goes in the playlist for it (so far). */
@Composable
internal fun DoubtRow(d: Doubt, onClick: () -> Unit) {
    val decision = d.answer.decision
    val chosen = (decision as? Decision.Use)?.track
    val likeliest = d.answer.match?.track
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover((chosen ?: likeliest)?.thumbs.orEmpty(), 46.dp, Modifier.size(46.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                listOf(d.song.title, d.song.artistLine).filter { it.isNotEmpty() }.joinToString(" · "),
                color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    chosen != null -> line(chosen)
                    decision == Decision.LeaveOut -> stringResource(R.string.import_left_out)
                    likeliest != null -> stringResource(R.string.import_maybe, line(likeliest))
                    else -> stringResource(R.string.import_nothing_close)
                },
                color = Ytm.dim, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        val (icon, tint) = when (decision) {
            is Decision.Use -> Icons.Check to Ytm.accentText
            Decision.LeaveOut -> Icons.Ban to Ytm.dim
            null -> Icons.ChevronRight to Ytm.faint
        }
        // The line above says the same in words.
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** What a doubtful song may be, to pick one from, or to leave it out. */
@Composable
internal fun DoubtSheet(ui: Ui, importer: Importer, d: Doubt) {
    val decision = d.answer.decision
    val picked = (decision as? Decision.Use)?.track?.id
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(d.song.title)
        val about = listOfNotNull(d.song.artistLine.ifEmpty { null }, d.song.album, d.song.duration?.let { formatTime(it * 1000L) })
        if (about.isNotEmpty()) Text(about.joinToString(" · "), color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
        // Without another look at it, the likeliest result is all there is.
        val offered = d.answer.candidates.ifEmpty { listOfNotNull(d.answer.match?.let { Candidate(it.track, false) }) }
        for (c in offered) {
            CandidateRow(c, c.track.id == picked) {
                importer.decide(d.place, Decision.Use(c.track))
                ui.closeSheet()
            }
        }
        MenuItem(Icons.Ban, stringResource(R.string.import_leave_out)) {
            importer.decide(d.place, Decision.LeaveOut)
            ui.closeSheet()
        }
    }
}

@Composable
private fun CandidateRow(c: Candidate, on: Boolean, onClick: () -> Unit) {
    val t = c.track
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = on }.padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(t.thumbs, 44.dp, Modifier.size(44.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    if (c.video) stringResource(R.string.import_video) else null, t.artistLine.ifEmpty { null }, t.album?.name, t.duration?.let { formatTime(it * 1000L) },
                ).joinToString(" · "),
                color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (on) {
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Check, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(22.dp))
        }
    }
}
