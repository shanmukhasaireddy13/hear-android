package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.resolveAsTypeface
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LyricsAlign
import io.github.grapedjuice.ytmrs.ui.LyricsLook
import io.github.grapedjuice.ytmrs.ui.LyricsMotion
import io.github.grapedjuice.ytmrs.ui.LyricsOptions
import io.github.grapedjuice.ytmrs.ui.LyricsTiming
import io.github.grapedjuice.ytmrs.ui.SongLyrics
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.np.PText
import io.github.grapedjuice.ytmrs.ui.translationOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How lyrics in [language] look and move by the person's [options], in lines [width] wide: the pane without its margins. */
@Composable
internal fun rememberLyricsStyle(width: Dp, options: LyricsOptions, language: String?): LyricsStyle {
    val density = LocalDensity.current
    val motion = LocalMotion.current
    val fonts = LocalFontFamilyResolver.current
    val weight = LyricsLook.WEIGHTS[options.weight]
    val faces = remember(fonts, weight) {
        fun face(at: Int) = fonts.resolveAsTypeface(LyricsFont, FontWeight(at)).value
        LyricsFaces(main = face(weight), small = face(600), plain = face(400), background = face(if (options.weight == LyricsOptions().weight) 600 else weight))
    }
    val room = width.coerceAtLeast(1.dp)
    return LyricsStyle(
        em = LyricSize.text(room.value, options.scale, density.fontScale) * density.density,
        dp = density.density,
        width = with(density) { room.toPx() },
        align = when (options.align) {
            LyricsAlign.Left -> RowAlign.Left
            LyricsAlign.Center -> RowAlign.Center
            LyricsAlign.Right -> RowAlign.Right
        },
        spacing = LyricsLook.SPACINGS[options.spacing],
        faces = faces,
        language = language,
        moves = options.motion != LyricsMotion.Fade && !motion.still,
        snaps = motion.still,
        glows = !motion.lite && Ytm.litGlow.alpha > 0f,
        lite = motion.lite,
    )
}

/** The colors of the lyrics in the look in use. */
@Composable
internal fun rememberLyricsInk(): LyricsInk {
    val text = PText
    val lit = Ytm.lit
    val glow = Ytm.litGlow
    val light = Ytm.light
    return remember(text, lit, glow, light) { LyricsInk(text.toArgb(), lit.toArgb(), glow.toArgb(), light) }
}

/** All that a layout of lyrics is made from. */
internal data class LaidWant(
    val song: String,
    val lyrics: Lyrics,
    val sync: LyricsSync,
    val style: LyricsStyle,
    val romanization: Boolean,
    /** The language of the translation under the lines; null for none. */
    val translation: String?,
    /** The credits' words, in the app's language, which can change while a layout is kept; and each part of the second one with its page. */
    val writers: String?,
    val links: List<Pair<String, String?>>,
) {
    fun credits(): CreditTexts? = if (writers == null && links.isEmpty()) null else CreditTexts(writers, links.map { (words, url) -> CreditText(words, url) })
}

@Composable
@ReadOnlyComposable
private fun wanted(song: SongLyrics, lyrics: Lyrics, sync: LyricsSync, style: LyricsStyle): LaidWant {
    val credits = creditTexts(lyrics)
    return LaidWant(
        song.track.id, lyrics, sync, style, song.shown.romanization, if (song.shown.translation) song.shown.target else null,
        credits?.writers, credits?.links.orEmpty().map { it.words to it.url },
    )
}

/** A layout and what it was made from. */
internal class Laid(val want: LaidWant, val lyrics: LaidLyrics)

/** Makes the layouts, one at a time, and keeps the last: what Now Playing had made is there when the Lyrics page opens. */
internal object LaidKept {
    private var last: Laid? = null

    /** What is [want]ed, made on this thread unless it is there already. [before] is what is shown now, whose words are used again. */
    @Synchronized
    fun get(want: LaidWant, before: LaidLyrics? = null): Laid {
        last?.let { if (it.want == want) return it }
        val old = before ?: last?.takeIf { it.want.song == want.song && it.want.sync == want.sync && it.want.lyrics.provider == want.lyrics.provider }?.lyrics
        val lang = want.translation
        val laid = LineShaper(want.style).shape(
            want.lyrics, want.sync, want.romanization,
            translation = { line -> if (lang == null) null else translationOf(line, lang) },
            credits = want.credits(), before = old,
        )
        return Laid(want, laid).also { last = it }
    }
}

/**
 * The [song]'s lyrics laid out in [style]; null for those without times. At once the first time, so that they are all
 * there before the page fades in. After that a change is laid out in the background, with the last layout up meanwhile.
 */
@Composable
internal fun rememberLaid(song: SongLyrics, sync: LyricsSync, style: LyricsStyle): LaidLyrics? {
    val lyrics = song.lyrics
    if (lyrics == null || sync == LyricsSync.None) return null
    val want = wanted(song, lyrics, sync, style)
    var laid by remember(song.track.id, lyrics.provider, sync) { mutableStateOf(LaidKept.get(want)) }
    LaunchedEffect(want) {
        val up = laid
        if (up.want != want) laid = withContext(Dispatchers.Default) { LaidKept.get(want, up.lyrics) }
    }
    return laid.lyrics
}

/** Has the [song]'s lyrics laid out in the background for a Lyrics page [width] wide, so that it opens without a wait. */
@Composable
internal fun LyricsAhead(song: SongLyrics?, width: Dp) {
    val lyrics = song?.lyrics
    if (song == null || lyrics == null) return
    val sync = LyricsTiming.shownSync(lyrics, song.shown.wordSync)
    if (sync == LyricsSync.None) return
    val style = rememberLyricsStyle(width - LyricDp.MARGIN.dp * 2, song.shown, lyrics.language)
    val want = wanted(song, lyrics, sync, style)
    LaunchedEffect(want) { withContext(Dispatchers.Default) { LaidKept.get(want) } }
}
