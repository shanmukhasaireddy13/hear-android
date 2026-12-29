package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.ui.family
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The credits of [lyrics] in words. Its writers are who wrote the song and, in a row under them, who the lyrics are
 * from. Unison's credit is apart, for its links: its terms ask every app for them.
 */
@Composable
@ReadOnlyComposable
internal fun creditTexts(lyrics: Lyrics): CreditTexts? {
    val names = lyrics.songwriters
    val written = when (names.size) {
        0 -> null
        1 -> stringResource(R.string.lyrics_written_by, names[0])
        else -> stringResource(R.string.lyrics_written_by_several, names.dropLast(1).joinToString(", "), names.last())
    }
    val credit = lyrics.credit
    val from = if (credit != null) null else source(lyrics)
    val links: List<CreditText> = if (credit == null) {
        emptyList()
    } else {
        buildList {
            add(CreditText(stringResource(R.string.lyrics_from_unison), credit.songUrl))
            credit.submitterName?.let {
                add(CreditText(" · ", null))
                add(CreditText(stringResource(R.string.lyrics_submitted_by, it), credit.submitterUrl))
            }
        }
    }
    val writers = listOfNotNull(written, from).joinToString("\n").ifEmpty { null }
    return if (writers == null && links.isEmpty()) null else CreditTexts(writers, links)
}

/** Who the lyrics are from, in the source's own words where it has some. */
@Composable
@ReadOnlyComposable
private fun source(lyrics: Lyrics): String = when (lyrics.provider) {
    LyricsProvider.UnisonRich, LyricsProvider.UnisonWord, LyricsProvider.UnisonSynced, LyricsProvider.UnisonPlain -> stringResource(R.string.lyrics_from_unison)
    LyricsProvider.OriginalRetimed -> stringResource(R.string.lyrics_from_original, stringResource(R.string.source_lrclib))
    LyricsProvider.LocalSynced, LyricsProvider.LocalPlain -> stringResource(R.string.lyrics_from_file)
    else -> lyrics.source ?: stringResource(R.string.lyrics_from, stringResource(lyrics.provider.family()))
}

/** Opens a credit's page. Nothing happens on a phone without a browser. */
internal fun UriHandler.open(url: String) {
    try {
        openUri(url)
    } catch (_: IllegalArgumentException) {
        // No app opens web pages.
    }
}

/** The credits after the last line. They brighten once it is over, by the [stage]. */
@Composable
internal fun LyricsCredits(
    credits: LaidCredits, stage: LyricsStage, pages: LyricsPages, painter: QuadPainter, style: LyricsStyle, ink: LyricsInk,
    modifier: Modifier = Modifier,
) {
    val writers = credits.writers
    Box(
        modifier.exactly(ceil(style.width).toInt(), credits.height.roundToInt())
            .then(if (writers == null) Modifier else Modifier.semantics { text = AnnotatedString(writers.body.layout.text.toString()) })
            .drawBehind {
                if (writers != null) painter.still(drawContext.canvas.nativeCanvas, writers, pages, ink.text, ink.share(stage.creditsShare), 0f)
            },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        for (link in credits.links) CreditLink(link, stage, pages, painter, style, ink)
    }
}

/** A part of the credit under the writers. As bright as they are, with a line under it, while a finger is on it. */
@Composable
private fun CreditLink(link: LaidLink, stage: LyricsStage, pages: LyricsPages, painter: QuadPainter, style: LyricsStyle, ink: LyricsInk) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val opener = LocalUriHandler.current
    val still = link.text
    val x = still.x.roundToInt()
    val y = still.y.roundToInt()
    val url = link.credit.url
    Box(
        Modifier.absoluteOffset { IntOffset(x, y) }
            // Taps land in 48 dp around it: what a finger can touch is never smaller.
            .exactly(ceil(still.body.width).toInt(), ceil(still.body.height).toInt())
            .then(
                if (url == null) {
                    Modifier
                } else {
                    Modifier.clickable(press, indication = null, role = Role.Button) { opener.open(url) }.semantics { text = AnnotatedString(link.credit.words) }
                },
            )
            .drawBehind {
                val share = ink.share(stage.creditsShare)
                val strength = if (pressed) share else share * LyricAlpha.UNISON
                translate(-x.toFloat(), -y.toFloat()) {
                    painter.still(drawContext.canvas.nativeCanvas, still, pages, ink.text, strength, 0f)
                }
                if (pressed) {
                    val base = still.body.height
                    drawLine(Color(ink.text), Offset(0f, base), Offset(still.body.width, base), style.dp, alpha = share)
                }
            },
    )
}
