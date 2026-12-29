package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.settings.Segmented as LookSegmented
import kotlinx.coroutines.delay

/** The options sheet: size, romanization and translation, timing, source, sync, alignment, screen on. Every change applies at once. */
@Composable
fun LyricsOptionsSheet(ui: Ui, state: PlayerState) {
    val queue by ui.player.queue.collectAsState()
    val song = rememberSongLyrics(ui, queue) ?: return
    val o = song.options
    val lyr = ui.lyrics
    val id = song.track.id
    val lyrics = song.lyrics
    val order by lyr.sources.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = sheetBottom())) {
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lyrics_options), color = Ytm.text, style = sheetHeading(19), modifier = Modifier.weight(1f))
            IconButton(Icons.Check, stringResource(R.string.done), onClick = ui::closeSheet, size = 40.dp, iconSize = 22.dp)
        }
        // Text size: A− and A+ around five steps.
        OptionRow(stringResource(R.string.text_size)) {
            SmallButton(stringResource(R.string.smaller), "A−", enabled = o.size > 0) { lyr.setOptions { it.copy(size = it.size - 1) } }
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (j in 0 until 5) {
                    Box(Modifier.width(8.dp).height((8 + 3 * j).dp).clip(RoundedCornerShape(3.dp)).background(if (j <= o.size) Ytm.accent else Ytm.text.copy(alpha = 0.2f)))
                }
            }
            SmallButton(stringResource(R.string.larger), "A+", enabled = o.size < LyricsOptions.SIZES.lastIndex) { lyr.setOptions { it.copy(size = it.size + 1) } }
        }
        val hasRoman = lyrics?.lines?.any { !it.romanization.isNullOrBlank() } == true
        val canTranslate = lyrics != null
        if (hasRoman || canTranslate) {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasRoman) Chip(stringResource(R.string.romanization), o.romanization) { lyr.setOptions { it.copy(romanization = !it.romanization) } }
                if (canTranslate) Chip(stringResource(R.string.translation), o.translation) { lyr.setOptions { it.copy(translation = !it.translation) } }
            }
        }
        // Timing: the title and its note on the left, the nudge on the right.
        if (lyrics != null && lyrics.sync != LyricsSync.None) {
            val offset = song.prefs.offsetFor(lyrics.provider)
            val max = LyricsTiming.MAX_SONG_OFFSET_MS
            // Read when a held button repeats, so each step goes on from the last.
            fun nudge(steps: Int) = lyr.setOffset(id, lyrics.provider, LyricsTiming.nudge(lyr.songs.value[id]?.offsetFor(lyrics.provider) ?: 0, steps, max))
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(stringResource(R.string.timing_offset), color = Ytm.text, style = tight(14.5.sp, FontWeight.SemiBold))
                    Text(stringResource(R.string.lyrics_offset_note), color = Ytm.dim, fontSize = 12.5.sp, modifier = Modifier.padding(top = 2.dp))
                }
                SmallButton(stringResource(R.string.earlier), "−", enabled = offset > -max, repeat = true) { nudge(-1) }
                // A tap on the number puts it back to 0.
                Text(
                    LyricsTiming.offsetLabel(offset), color = Ytm.text, textAlign = TextAlign.Center,
                    style = tight(15.sp, FontWeight.Bold).copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.clip(Ytm.corners.thumb(10))
                        .clickable(enabled = offset != 0, onClickLabel = stringResource(R.string.lyrics_offset_reset), role = Role.Button) { lyr.setOffset(id, lyrics.provider, 0) }
                        .widthIn(min = 60.dp).padding(horizontal = 6.dp, vertical = 12.dp),
                )
                SmallButton(stringResource(R.string.later), "+", enabled = offset < max, repeat = true) { nudge(1) }
            }
        }
        // Sync and alignment side by side. Sync stays in place, off, when the song has only line timing.
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(2f)) {
                SmallLabel(stringResource(R.string.sync_label))
                Segmented(
                    listOf(stringResource(R.string.sync_pick_word) to true, stringResource(R.string.sync_pick_line) to false),
                    o.wordSync && lyrics?.sync == LyricsSync.Word,
                    enabled = lyrics?.sync == LyricsSync.Word,
                ) { v -> lyr.setOptions { it.copy(wordSync = v) } }
            }
            Column(Modifier.weight(3f)) { AlignmentPick(o) { v -> lyr.setOptions { it.copy(align = v) } } }
        }
        FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.keep_screen_on), o.keepScreenOn) { lyr.setOptions { it.copy(keepScreenOn = !it.keepScreenOn) } }
            // Weight, spacing and movement, on a sheet of their own so the lyrics show above it.
            val press = remember { MutableInteractionSource() }
            Row(
                Modifier.heightIn(min = 34.dp).sheetChip(Ytm.corners.button(17), on = false, press).clickable(press, indication = null, role = Role.Button) { ui.openSheet { LyricsLookSheet(ui) } }.padding(start = 14.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.lyrics_look), color = Ytm.dim, style = tight(13.sp, FontWeight.SemiBold))
                Icon(Icons.ChevronRight, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(16.dp))
            }
        }
        // Source.
        val set = (song.load as? Load.Ready)?.value
        val sources = set?.let { order.available(it) }.orEmpty()
        val around = Modifier.padding(top = 12.dp, bottom = 4.dp)
        if (LocalSpec.current.style == LookStyle.Material) SheetGroupTitle(stringResource(R.string.source), around) else Text(
            stringResource(R.string.source).uppercase(java.util.Locale.US), color = Ytm.dim, style = tight(12.sp, FontWeight.Bold),
            letterSpacing = 0.06.em, modifier = around,
        )
        if (sources.isNotEmpty()) {
            for (s in sources) {
                val on = lyrics?.provider == s.provider
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(Ytm.corners.thumb(12)).clickable { lyr.setSource(id, s.provider) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(20.dp).border(2.dp, if (on) Ytm.accent else Ytm.dim, CircleShape), contentAlignment = Alignment.Center) {
                        if (on) Box(Modifier.size(9.dp).clip(CircleShape).background(Ytm.accent))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(sourceName(s.provider, s.sync, sources.count { it.provider.family() == s.provider.family() } > 1), color = Ytm.text, style = tight(14.5.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
                    SyncBadge(s.sync, s.provider, Ytm.text)
                }
            }
        }
        // All of the text, other lyrics than the sources found, and the way back from them.
        val openFile = rememberLyricsFile(ui, song.track) { ui.useLyrics(id, it) }
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (lyrics != null) Pill(Icons.Copy, stringResource(R.string.lyrics_copy_all)) { ui.copyLyrics(LyricsShare.text(lyrics.lines.map { shownText(it) })) }
            Pill(Icons.Search, stringResource(R.string.lyrics_search)) { ui.openLyricsSearch(song.track) }
            Pill(LyricsIcons.File, stringResource(R.string.lyrics_open_file), onClick = openFile)
            if (set?.chosen == true) {
                Pill(Icons.Refresh, stringResource(R.string.lyrics_use_sources)) {
                    val undo = lyr.useSources(id)
                    ui.toast(ui.string(R.string.lyrics_back_to_sources), undo)
                }
            }
        }
        if (lyrics != null) Text(stringResource(R.string.lyrics_pick_note), color = Ytm.dim, fontSize = 12.5.sp, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
    }
}

/** The rest of the look: weight, spacing, movement, far lines, and whether the controls go. It applies as it is picked. */
@Composable
private fun LyricsLookSheet(ui: Ui) {
    val o by ui.lyrics.options.collectAsState()
    val set = ui.lyrics::setOptions
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = sheetBottom())) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lyrics_look), color = Ytm.text, style = sheetHeading(19), modifier = Modifier.weight(1f))
            IconButton(Icons.Check, stringResource(R.string.done), onClick = ui::closeSheet, size = 40.dp, iconSize = 22.dp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                SmallLabel(stringResource(R.string.lyrics_weight))
                Segmented(lyricsWeights().mapIndexed { i, l -> l to i }, o.weight) { v -> set { it.copy(weight = v) } }
            }
            Column { AlignmentPick(o) { v -> set { it.copy(align = v) } } }
            Column {
                SmallLabel(stringResource(R.string.lyrics_spacing))
                Segmented(lyricsSpacings().mapIndexed { i, l -> l to i }, o.spacing) { v -> set { it.copy(spacing = v) } }
            }
            Column {
                SmallLabel(stringResource(R.string.lyrics_motion))
                Segmented(lyricsMotions().mapIndexed { i, l -> l to LyricsLook.MOTIONS[i] }, LyricsLook.offered(o.motion)) { v -> set { it.copy(motion = v) } }
            }
            FlowRow(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(stringResource(R.string.lyrics_dim_far), o.dimFar) { set { it.copy(dimFar = !it.dimFar) } }
                Chip(stringResource(R.string.lyrics_hide_controls), o.hideControls) { set { it.copy(hideControls = !it.hideControls) } }
            }
        }
    }
}

@Composable
private fun AlignmentPick(o: LyricsOptions, onPick: (LyricsAlign) -> Unit) {
    SmallLabel(stringResource(R.string.alignment_label))
    Segmented(lyricsAligns().mapIndexed { i, l -> l to LyricsAlign.entries[i] }, o.align, onPick = onPick)
}

// The choices' names, in their order; Settings shows the same ones.
@Composable
internal fun lyricsAligns(): List<String> = listOf(R.string.align_left, R.string.align_center, R.string.align_right).map { stringResource(it) }

@Composable
internal fun lyricsWeights(): List<String> = listOf(R.string.lyrics_weight_medium, R.string.lyrics_weight_bold, R.string.lyrics_weight_heavy).map { stringResource(it) }

@Composable
internal fun lyricsSpacings(): List<String> = listOf(R.string.lyrics_spacing_tight, R.string.lyrics_spacing_normal, R.string.lyrics_spacing_wide).map { stringResource(it) }

@Composable
internal fun lyricsMotions(): List<String> = LyricsLook.MOTIONS.map { stringResource(if (it == LyricsMotion.Fade) R.string.lyrics_motion_fade else R.string.lyrics_motion_glide) }

/** A source's name; with the kind of timing after it when the same site gives more than one. */
@Composable
private fun sourceName(provider: LyricsProvider, sync: LyricsSync, shared: Boolean): String {
    val name = stringResource(provider.family())
    if (!shared) return name
    return stringResource(
        when (sync) {
            LyricsSync.Word -> if (provider.syllable) R.string.source_syllable else R.string.source_word
            LyricsSync.Line -> R.string.source_synced
            LyricsSync.None -> R.string.source_plain
        },
        name,
    )
}

@Composable
private fun SmallLabel(text: String) {
    Text(text, color = Ytm.dim, style = tight(12.sp, FontWeight.SemiBold), modifier = Modifier.padding(bottom = 6.dp))
}

internal fun LyricsProvider.family(): Int = when (this) {
    LyricsProvider.BetterRich, LyricsProvider.BetterSynced -> R.string.source_better_lyrics
    LyricsProvider.UnisonRich, LyricsProvider.UnisonWord, LyricsProvider.UnisonSynced, LyricsProvider.UnisonPlain -> R.string.source_unison
    LyricsProvider.BiniRich, LyricsProvider.BiniSynced -> R.string.source_bini_lyrics
    LyricsProvider.PortatoRich -> R.string.source_portato
    LyricsProvider.LegatoSynced -> R.string.source_legato
    LyricsProvider.OriginalRetimed -> R.string.source_original
    LyricsProvider.LrclibSynced, LyricsProvider.LrclibPlain -> R.string.source_lrclib
    LyricsProvider.YoutubeSynced, LyricsProvider.YoutubePlain -> R.string.source_youtube
    LyricsProvider.NeteaseWord, LyricsProvider.NeteaseSynced, LyricsProvider.NeteasePlain -> R.string.source_netease
    LyricsProvider.LocalSynced, LyricsProvider.LocalPlain -> R.string.source_file
}

/** A small button with an icon, 40 high, among others of its kind; taps land in 48. */
@Composable
private fun Pill(icon: ImageVector, label: String, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(Modifier.minTouchTarget().clickable(press, indication = null, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = 40.dp).sheetAction(Ytm.corners.button(20), filled = false, press).padding(start = 13.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = actionInk(filled = false), modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, color = actionInk(filled = false), style = tight(13.5.sp, FontWeight.SemiBold))
        }
    }
}

@Composable
private fun OptionRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ytm.text, style = tight(15.sp, FontWeight.Medium), modifier = Modifier.weight(1f))
        content()
    }
}

/** A round button with a sign on it. With [repeat], holding it goes on: slowly at first, then fast. */
@Composable
internal fun SmallButton(label: String, glyph: String, enabled: Boolean, repeat: Boolean = false, onClick: () -> Unit) {
    // Drawn 36 wide; taps land in a 48 box around it, and the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    // Letting go of a button that repeated is not one more step.
    val repeated = remember { booleanArrayOf(false) }
    if (repeat) {
        val held by press.collectIsPressedAsState()
        val step by rememberUpdatedState(onClick)
        val can by rememberUpdatedState(enabled)
        LaunchedEffect(held) {
            // Set back once let go (after the tap has been told of it), so the next tap counts.
            repeated[0] = false
            if (!held) return@LaunchedEffect
            delay(450)
            repeated[0] = true
            var n = 0
            while (can) {
                step()
                delay(if (n++ < 12) 110L else 35L)
            }
        }
    }
    Box(
        Modifier.size(36.dp).minTouchTarget()
            .clickable(press, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button) { if (repeated[0]) repeated[0] = false else onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).graphicsLayer { alpha = if (enabled) 1f else 0.38f }.sheetAction(CircleShape, filled = false, press),
            contentAlignment = Alignment.Center,
        ) {
            Text(glyph, color = actionInk(filled = false), style = tight(14.sp, FontWeight.ExtraBold))
        }
    }
}

/** A toggle chip: 34 high, a check when on. */
@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.heightIn(min = 34.dp).sheetChip(Ytm.corners.button(17), on, press).clickable(press, indication = null, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = if (on) Ytm.chipSelFg else Ytm.dim
        if (on) {
            Icon(Icons.Check, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = fg, style = tight(13.sp, FontWeight.SemiBold))
    }
}

/** Two or more choices in one rounded track; the chosen one is lit. */
@Composable
private fun <T> Segmented(choices: List<Pair<String, T>>, value: T, enabled: Boolean = true, onPick: (T) -> Unit) {
    if (LocalSpec.current.style != LookStyle.Aeri) {
        // Off, it is one thing to a screen reader, which says so.
        val off = if (enabled) Modifier else Modifier.clearAndSetSemantics {
            contentDescription = choices.joinToString { it.first }
            disabled()
        }
        Box(Modifier.fillMaxWidth().then(off).graphicsLayer { alpha = if (enabled) 1f else 0.38f }) {
            LookSegmented(choices.map { it.first }, choices.indexOfFirst { it.second == value }.coerceAtLeast(0)) { if (enabled) onPick(choices[it].second) }
            if (!enabled) Box(Modifier.matchParentSize().blockPointers())
        }
        return
    }
    Row(Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.38f }.clip(Ytm.corners.panel(16)).background(Ytm.ov2).padding(4.dp)) {
        for ((label, v) in choices) {
            val on = v == value && enabled
            Box(
                Modifier.weight(1f).heightIn(min = 32.dp).clip(Ytm.corners.panel(12)).background(if (on) Ytm.chipSelBg else Color.Transparent)
                    .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onPick(v) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) Ytm.chipSelFg else Ytm.dim, style = tight(12.5.sp, FontWeight.SemiBold))
            }
        }
    }
}
