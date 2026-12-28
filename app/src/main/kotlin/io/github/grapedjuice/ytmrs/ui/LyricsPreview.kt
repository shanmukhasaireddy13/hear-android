package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.player.PlayerState
import kotlinx.coroutines.delay
import io.github.grapedjuice.ytmrs.ui.np.pText

/** How tall [LyricsPreview] is laid out now, and how tall with its room open: the two differ by what is closed of it. */
internal val PreviewShown = HorizontalAlignmentLine(::maxOf)
internal val PreviewWhole = HorizontalAlignmentLine(::maxOf)

/**
 * The line being sung, small, under the title in Now Playing; a tap opens the Lyrics
 * screen. It changes when the line does (checked a few times a second while playing).
 *
 * Its room stays while a song's lyrics load (and between sung lines), so nothing above or
 * below it moves on a track change: the old line fades out and the new one fades in, in
 * place. Only once it is known the song has no lyrics does the room close, smoothly.
 */
@Composable
fun LyricsPreview(ui: Ui, state: PlayerState, song: SongLyrics?) {
    val lyrics = song?.lyrics
    val offset = song?.offsetMs ?: 0
    var line by remember(lyrics) { mutableStateOf(lyrics?.let { previewLine(it, ui.player.positionMs(), offset) }) }
    val off = song?.options?.nowPlayingLine == false
    val run = state.isPlaying && ui.npAwake
    LaunchedEffect(lyrics, run, state.mediaId, state.jumps, offset, off) {
        if (lyrics == null || off) {
            line = null
            return@LaunchedEffect
        }
        line = previewLine(lyrics, ui.player.positionMs(), offset)
        while (run) {
            delay(250)
            line = previewLine(lyrics, ui.player.positionMs(), offset)
        }
    }
    // Switched off, or no lyrics for certain: nothing playing, or the fetch is done (or failed) without any.
    val none = song == null || !song.options.nowPlayingLine || (song.load !is Load.Loading && lyrics == null)
    // The last line shown, kept while the next one loads so it can fade out where it is.
    val last = remember { arrayOf("") }
    line?.let { last[0] = it }
    val motion = LocalMotion.current
    val textAlpha by animateFloatAsState(if (line != null) 1f else 0f, motion.fadeTween(200, ColorEase), label = "previewText")
    val room by animateFloatAsState(if (none) 0f else 1f, motion.moveTween(300), label = "previewRoom")
    Row(
        Modifier
            // Its height opens and closes with [room]; the row is laid out whole and clipped. It says both
            // heights, also while closed, so that what is laid out around it can go by the whole one.
            .layout { m, c ->
                val p = m.measure(c)
                val h = (p.height * room).roundToInt()
                layout(p.width, h, mapOf(PreviewShown to h, PreviewWhole to p.height)) { if (room > 0f) p.place(0, 0) }
            }
            .clipToBounds()
            .graphicsLayer { alpha = textAlpha }
            .padding(top = 8.dp).clip(Ytm.corners.thumb(10))
            .clickable(enabled = line != null, onClickLabel = stringResource(R.string.lyrics)) { ui.openLyrics() }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Mic, contentDescription = null, tint = pText(0.8f), modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(line ?: last[0], color = pText(0.8f), style = tight(13.5.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun previewLine(lyrics: Lyrics, playerMs: Long, offset: Int): String? {
    if (lyrics.sync == LyricsSync.None) return lyrics.lines.firstOrNull { it.text.isNotBlank() }?.let { LyricsTiming.lineText(it) }
    val i = LyricsTiming.lineAt(lyrics.lines, LyricsTiming.position(playerMs, offset))
    val l = lyrics.lines.getOrNull(i.coerceAtLeast(0)) ?: return null
    return if (l.instrumental || l.text.isBlank()) null else LyricsTiming.lineText(l)
}
