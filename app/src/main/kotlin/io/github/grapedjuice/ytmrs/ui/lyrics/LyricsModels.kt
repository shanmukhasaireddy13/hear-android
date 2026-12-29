package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.Immutable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * What the Lyrics page is made of, and every number of its look, which is the desktop's.
 *
 * Units: an em is the size of the line's own text ([LyricsStyle.em], in px), also for the small text under it
 * unless it says "of its own size". Times are seconds, places px, brightness a share from 0 to 1.
 * "Song time" is where the lyrics are, their lead included; "wall time" is the frame's, and runs on in a pause.
 */

// ---------------------------------------------------------------- numbers

/** Times, in seconds. */
internal object LyricSeconds {
    /** Word by word lyrics are shown this far ahead of what is heard. */
    const val WORD_LEAD = 0.150

    /** The same for lyrics timed by the line. */
    const val LINE_LEAD = 0.115

    /** The page goes by a time this far ahead of the song time. */
    const val SCROLL_LEAD = 0.5

    /** A line counts for the page's place this long before it starts, by the page's own time. */
    const val SCROLL_EARLY = 0.54

    /** A line this close to its end no longer holds the page when another one is sung too. */
    const val ENDING = 0.5

    /** While the song plays a line is made ready this long before it starts. It is not lit until it does. */
    const val SELECT_EARLY = 2.0

    /** A line stays lit this long past its end when no other follows at once. */
    const val END_SLACK = 0.05

    /** Song and wall time further apart than this between two frames: the song jumped. */
    const val JUMP = 0.5

    /** The lit words fade out over this once their line is over (wall time). */
    const val EXIT = 0.5

    /** A line grows over this from its start (song time), and shrinks over it once it is over (wall time). */
    const val SCALE = 0.166

    /** Words of a line without times for them light this far apart. */
    const val STAGGER = 0.05

    /** Such a word comes up over this. */
    const val LINE_FADE = 0.33

    /** A letter's float, from rest to crest to where it settles. */
    const val FLOAT = 0.9

    /** The sideways pop of a word. */
    const val POP = 1.0

    /** A word held longer than this swells as it floats. */
    const val LONG_WORD = 1.5

    /** The glow lasts at least this. */
    const val GLOW_LEAST = 1.2

    /** Romanization and translation fade in over this, from a little above (wall time). */
    const val DECO_IN = 0.35

    /** Lines slide to their new places over this when what is under them changes (wall time). */
    const val SHIFT = 0.35

    /** The credits brighten over this, evenly (wall time). */
    const val CREDITS = 0.2275

    /** A move of the page is forgotten after this. Only for lines far out of view does one take longer. */
    const val MOVE_KEPT = 2.0

    /** The note of a break lights over this from its start. */
    const val NOTE_IN = 0.15

    /** The wave in it goes down and up once in this. */
    const val NOTE_WAVE = 1.25

    /** After a scroll by hand the page follows again once this has passed (wall time). The phone's own. */
    const val RESUME = 5.0

    /** The least between two frames while only words change: about 60 a second, as on the desktop. */
    const val FRAME = 0.0155

    /** The same with fewer effects. The phone's own. */
    const val FRAME_LITE = 0.031
}

/** Lengths, in em. */
internal object LyricEm {
    /** The height of a row of the line, and of background vocals too. */
    const val ROW = 1.333f

    /** The room inside a line's block above and below its text, at the usual spacing. */
    const val PAD = 2f / 3f

    /** From the edge of a line's block to its text. */
    const val INSET = 0.25f

    /** Background vocals: the size of their text. */
    const val BACKGROUND = 0.75f

    /** The room above background vocals. */
    const val BACKGROUND_GAP = 0.1f

    /** The room above the romanization and above the translation. */
    const val DECO_GAP = 1f / 6f

    /** The size of the romanization. */
    const val ROMAN = 1.6f / 3f

    /** The size of the translation. */
    const val TRANSLATION = 2f / 3f

    /** The pill around the romanization: from its outline to the text, at the sides. */
    const val PILL_X = 0.25f

    /** The same above and below. */
    const val PILL_Y = 0.25f / 3f

    /** The radius of the pill's corners. */
    const val PILL_RADIUS = 1f / 3f

    /** Romanization and translation come in from this far above their place, in em of their own size. */
    const val DECO_RISE = 0.4f

    /** The least width of a space, in em of its text's own size. */
    const val SPACE = 0.25f

    /** The radius of the glow as a word lights: always of the line's em, for small words too. Its deviation is half of it. */
    const val GLOW = 0.8f / 3f

    /** How high a letter floats at its crest, in em of its own size. */
    const val LIFT = 0.05f

    /** How high it stays while its line is sung, in em of its own size. */
    const val SETTLE = 0.02f

    /** How far a word pops to the side, in em of its own size. */
    const val POP = 0.05f

    /** The writers' names. At least [LyricDp.WRITERS_LEAST]. */
    const val WRITERS = 0.4f

    /** The box of a break's note: square, [NOTE_UNITS] of the note's own units across. */
    const val NOTE = 1f

    /** The note's box is this far left of where the text of a line on the left starts, and as far past it on the right. */
    const val NOTE_OUT = 1f / 6f

    /** The deviation of the glow around the filled part of the note. */
    const val NOTE_GLOW = 5f / 24f

    /** The faded band at each end of the view. */
    const val EDGE = 1.6f
}

/** Lengths, in dp. */
internal object LyricDp {
    /** At each side of the lyrics with the phone upright. */
    const val MARGIN = 16f

    /** The least and the most the text's size is before the size setting. */
    const val TEXT_LEAST = 22f
    const val TEXT_MOST = 48f

    /** The pill's outline. Its box is this much larger than its padding on every side, and the line is drawn inside that. */
    const val PILL_LINE = 1f

    /** The soft edge of the sweep ends this much further on. */
    const val SWEEP_PAST = 1f

    const val WRITERS_LEAST = 12f
    const val UNISON_LEAST = 11f

    /** Plain lyrics: the least and the most of their size. */
    const val PLAIN_LEAST = 18f
    const val PLAIN_MOST = 31.68f

    /** Plain lyrics: the note over them, and the room under it: the desktop's 14 and the 6 it has after every row. */
    const val PLAIN_NOTE = 13f
    const val PLAIN_NOTE_GAP = 20f

    /** Plain lyrics: the room between two lines, besides [LyricShare.PLAIN_GAP]. */
    const val PLAIN_GAP = 6f

    /** Plain lyrics: over the credit, and its size, and the room at the very end. */
    const val PLAIN_CREDIT_GAP = 14f
    const val PLAIN_CREDIT = 11.5f
    const val PLAIN_END = 80f

    /** Lines this far out of the view are not drawn. */
    const val OUT_OF_VIEW = 40f

    /** The page doesn't move for less than this. */
    const val LEAST_MOVE = 2f

    /** Nor does a line slide for less than this. */
    const val LEAST_SHIFT = 0.5f
}

/** Brightness, from 0 to 1. */
internal object LyricAlpha {
    /** Words not sung yet, and whole lines not being sung. */
    const val UNSUNG = 0.30f

    /** Unsung background vocals, times [UNSUNG]. */
    const val BACKGROUND = 0.78f

    /** Romanization without times of its own, on every line. */
    const val ROMAN = 0.60f

    /** Translation, on every line. */
    const val TRANSLATION = 0.60f

    /** The pill's fill and its outline, on every line. */
    const val PILL_FILL = 0.05f
    const val PILL_LINE = 0.10f

    /** The writers before the last line is over, and from then on. */
    const val CREDITS_REST = 0.20f
    const val CREDITS = 0.85f

    /** The credit under the writers, times theirs. */
    const val UNISON = 0.60f

    /** The glow around the filled part of a break's note, times the fill's. */
    const val NOTE_GLOW = 0.60f

    /** Plain lyrics. */
    const val PLAIN = 0.85f

    /** On a light page this share of what is missing to full strength is added: the same share of dark ink is harder to read. The phone's own. */
    const val LIGHT_PAGE = 0.22f
}

/** Shares and factors without a unit. */
internal object LyricShare {
    /** A line not being sung is drawn at this size, from its own side. */
    const val REST_SCALE = 0.95f

    /** The middle of the line being sung is held this far down the view. */
    const val ANCHOR = 0.37f

    /** The same while the options are open under it. The phone's own. */
    const val ANCHOR_SHEET = 0.20f

    /** The faded band is at most this much of the view's height. */
    const val EDGE_MOST = 0.15f

    /** The sweep: it runs this much of the word ahead of it, over this many times its length. */
    const val SWEEP_LEAD = 0.1
    const val SWEEP_LENGTH = 1.6

    /** Where the soft edge starts and ends, in widths of the word, at the start and at the end of the sweep. */
    const val EDGE_START_FROM = -0.2f
    const val EDGE_START_TO = 1.4f
    const val EDGE_END_FROM = -0.1f
    const val EDGE_END_TO = 1.5f

    /** The glow lasts this many times the word, but at least [LyricSeconds.GLOW_LEAST]. */
    const val GLOW_LENGTH = 1.2

    /** The part of a letter's float that goes up. */
    const val CREST = 0.4f

    /** How large a letter of a held word is at its crest. */
    const val SWELL = 1.11f

    /** How wide a word is at the height of its pop. */
    const val POP_WIDTH = 1.025f

    /** The pop is at its height at this part of the eased time, and over at that one. */
    const val POP_UP = 0.125f
    const val POP_DOWN = 0.75f

    /** The size of the credit under the writers' names, times theirs, and the room above it. */
    const val UNISON = 0.7f
    const val UNISON_GAP = 0.4f

    /** Text is as wide as this many of its size, more or less: a pane this many ems wide. */
    const val COLUMNS = 12f
    const val PLAIN_COLUMNS = 14f

    /** The room under a line of plain lyrics, of its size. */
    const val PLAIN_GAP = 0.25f

    /** The phone's text size counts up to this: text this large grows no further with it in the system's own curve either. */
    const val FONT_SCALE_MOST = 1.3f

    /** A word of more letters than this doesn't pop and may break between its pieces. */
    const val LONG_GROUP = 20
}

/** The strengths a word's glow is blurred at ahead of time, as shares of the full radius. Sharper ones follow in [GLOW_SHARES]. */
internal val GLOW_STEPS = floatArrayOf(1f, 0.8f, 0.6f, 0.4f, 0.2f)

/** The note of a break: its shape, in a box of [NOTE_UNITS] each way. */
internal const val NOTE_PATH =
    "M10 21q-1.65 0-2.825-1.175T6 17t1.175-2.825T10 13q.575 0 1.063.138t.937.412V4q0-.425.288-.712T13 3h4q.425 0 .713.288T18 4v2q0 .425-.288.713T17 7h-3v10q0 1.65-1.175 2.825T10 21"
internal const val NOTE_UNITS = 24f

/** How large the text is, in dp. */
internal object LyricSize {
    /**
     * Timed lyrics on a pane [width] dp wide without its margins: a twelfth of it, within bounds, times the
     * person's [setting] and the phone's [fontScale]. Whole.
     */
    fun text(width: Float, setting: Float, fontScale: Float): Float {
        val fits = (width / LyricShare.COLUMNS).coerceIn(LyricDp.TEXT_LEAST, LyricDp.TEXT_MOST)
        return (fits * setting * scale(fontScale)).roundToInt().coerceAtLeast(1).toFloat()
    }

    /** Lyrics without times. */
    fun plain(width: Float, setting: Float, fontScale: Float): Float =
        max(min(LyricDp.PLAIN_MOST, width / LyricShare.PLAIN_COLUMNS), LyricDp.PLAIN_LEAST) * setting * scale(fontScale)

    private fun scale(fontScale: Float) = min(fontScale, LyricShare.FONT_SCALE_MOST)
}

// ---------------------------------------------------------------- the look, as set

/** Where a line sits in the width. */
internal enum class RowAlign { Left, Center, Right }

/** The typefaces of the lyrics. */
@Immutable
internal data class LyricsFaces(
    /** The lines, at the weight the person picked. */
    val main: Typeface,
    /** SemiBold: romanization, translation, and background vocals. */
    val small: Typeface,
    /** Regular: the credits. */
    val plain: Typeface,
    /** Background vocals: [small], unless the person picked a weight, which counts for them too. */
    val background: Typeface = small,
)

/**
 * How the lyrics are laid out and moved on this pane. Two that are equal give the same layout.
 * All in px, from the numbers above.
 */
@Immutable
internal data class LyricsStyle(
    /** The size of the lines' text, in px. */
    val em: Float,
    /** One dp, in px. */
    val dp: Float,
    /** How wide a line's block is: the pane without its margins, in px. */
    val width: Float,
    /** Where lines go that no singer puts elsewhere. */
    val align: RowAlign,
    /** The room above and below a line, times the usual. */
    val spacing: Float,
    val faces: LyricsFaces,
    /** The lyrics' language, for the shapes of letters several languages share. */
    val language: String?,
    /** Letters float and swell, words pop, a line grows, and the page's lines move each at their own pace. */
    val moves: Boolean = true,
    /** The page jumps to its place instead of moving there. */
    val snaps: Boolean = false,
    /** Lit words glow. */
    val glows: Boolean = true,
    /** Fewer frames while only words change. */
    val lite: Boolean = false,
) {
    /** The height of a row of the line's own text. */
    val row: Float get() = em * LyricEm.ROW

    /** The room above and below the text inside a line's block. */
    val pad: Float get() = em * LyricEm.PAD * spacing

    /** From the block's left edge to the text. */
    val inset: Float get() = em * LyricEm.INSET

    /** The most a row takes. */
    val rowWidth: Float get() = max(width - em * 0.5f, 40f * dp)
}

/** The colors of the lyrics, as ARGB. */
@Immutable
internal data class LyricsInk(
    /** Unsung words, romanization, translation, the pill and the credits; opaque, dimmed by [LyricAlpha]. */
    val text: Int,
    /** Sung words, opaque. */
    val lit: Int,
    /** Their glow, its strength in it. Clear for none. */
    val glow: Int,
    /** Dark ink on a light page. */
    val lightPage: Boolean,
) {
    /** The strength to draw [text] at for [share]: more on a light page. */
    fun share(share: Float): Float = if (lightPage) share + (1f - share) * LyricAlpha.LIGHT_PAGE else share
}

// ---------------------------------------------------------------- the song's lines in time

/** When a word is sung, in seconds of the song. No length: it is only known when it starts. */
internal class WordTime(val start: Double, val dur: Double)

/** When a line is sung, and its words with where they are in it. Knows nothing of drawing. */
internal class LineTime(
    val start: Double,
    val dur: Double,
    /** A break nobody sings over. */
    val instrumental: Boolean = false,
    /** Every word that lights: the line's, background vocals' and timed romanization's. */
    val words: List<WordTime> = emptyList(),
    /** The start of each of the main voice's words that has a length, in the line's order. Empty for lyrics timed by the line. */
    val sungAt: DoubleArray = DoubleArray(0),
    /** How far under the top of the line's block each word of [sungAt] is, in px. */
    val sungY: FloatArray = FloatArray(0),
) {
    val end: Double get() = start + dur
}

// ---------------------------------------------------------------- text, from words to letters

/** A piece of a line without a space in it, or a run of spaces ([space], without a time). */
internal class LyricToken(
    val text: String,
    val start: Double,
    val dur: Double,
    val background: Boolean = false,
    val space: Boolean = false,
)

/**
 * The smallest piece that moves by itself: a letter as it is read, with its accents, or what the font draws
 * as one (a ligature). From [from] until [until] in its word's text.
 */
internal class LyricUnit(
    val from: Int,
    val until: Int,
    /** Its left edge from the word's, in px. */
    val x: Float,
    /** Its advance, in px. */
    val w: Float,
    /** It has colors of its own (an emoji), which stay. */
    val colored: Boolean = false,
)

/** A word, or a syllable of one, with its place in its [WordRows], in px from their top left. */
internal class LaidWord(
    val text: String,
    val start: Double,
    /** 0 for lyrics timed by the line. */
    val dur: Double,
    val background: Boolean,
    /** The index of its group. */
    val group: Int,
    /** Where its text starts in its group's. */
    val at: Int,
    /** Read, and swept, from the right. */
    val rtl: Boolean,
    /** Its letters float, and light, one by one. Else it is one piece. */
    val letters: Boolean,
    /** Its letters; one for the whole word without [letters]. In the order they are read. */
    val units: Array<LyricUnit>,
    /** For each of [units], when its float starts, from the word's start, and how long it takes: two numbers each. Empty without [letters]. */
    val waves: DoubleArray,
    val w: Float,
    val h: Float,
) {
    /** Set while the rows are laid out, and not after. */
    var x: Float = 0f
    var y: Float = 0f

    /** The whole word fades in, for want of a length. */
    val whole: Boolean get() = dur <= 0.0

    /** Held long enough to swell. */
    val long: Boolean get() = dur > LyricSeconds.LONG_WORD
}

/** Words without a space between them (syllables, mostly): they stay on one row, and pop as one. */
internal class LaidGroup(
    /** The text of its words, joined: what they are shaped in. */
    val text: String,
    /** Its words are those from [first] until [until]. The first one's time is the pop's. */
    val first: Int,
    val until: Int,
    /** The middle of all of them, in px: they widen from it. */
    val mid: Float,
    /** Not too long to pop. */
    val pops: Boolean,
)

/** Words in rows, in the order they are sung. */
internal class WordRows(
    val words: Array<LaidWord>,
    val groups: Array<LaidGroup>,
    val rows: Int,
    /** The widest row. */
    val width: Float,
    /** 0 without words. */
    val height: Float,
)

/** A font at a size, as the text is measured and drawn. Nobody changes [paint]: copy it to do so. */
internal class LyricFont(
    val paint: TextPaint,
    /** Its size in px. */
    val size: Float,
    /** From the top of its text to the baseline, in px. */
    val ascent: Float,
    /** The height of its text: what a row of small text takes. */
    val height: Float,
)

/** Words that light, ready to be drawn, with where they go in their line's block. Pictures of them are kept by [body]. */
internal class LaidText(val body: LaidWords, val x: Float, val y: Float)

/** The words of a [LaidText] and their font. The same one is kept while neither its text nor the style changes. */
internal class LaidWords(val rows: WordRows, val font: LyricFont)

/** Text that doesn't light, ready to be drawn, with where it goes in its block. */
internal class LaidStill(val body: StillText, val x: Float, val y: Float)

/** The text of a [LaidStill], its rows set to its side. As wide as the widest of them. */
internal class StillText(val layout: StaticLayout, val font: LyricFont, val width: Float, val height: Float)

/** The romanization and the pill around it, in px of the line's block. The outline is drawn inside this box. */
internal class LaidPill(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val radius: Float,
    /** Romanization with times of its own, lit word by word... */
    val words: LaidText?,
    /** ...or without. */
    val still: LaidStill?,
) {
    /** The size of its text, in px. */
    val size: Float get() = words?.body?.font?.size ?: still?.body?.font?.size ?: 0f
}

/** A break's note: the left and top of its square box in the line's block, and its side, in px. */
internal class LaidNote(val x: Float, val y: Float, val side: Float)

/**
 * A line with all that belongs to it. Everything is in px from the top left of its block, which is
 * [LyricsStyle.width] wide and has the room above and below the text in it. Its size at rest is
 * [LyricShare.REST_SCALE], from the middle of the edge at its side.
 */
internal class LaidLine(
    val index: Int,
    val time: LineTime,
    val align: RowAlign,
    /** In whole px, so that lines at rest are on them. */
    val height: Float,
    val main: LaidText? = null,
    val background: LaidText? = null,
    val roman: LaidPill? = null,
    val translation: LaidStill? = null,
    /** Only for a break. */
    val note: LaidNote? = null,
    /** The left and right of all that is seen of it, for the mark of a picked line. */
    val left: Float = 0f,
    val right: Float = 0f,
    /** What a screen reader says: the line, its romanization and its translation, a row each. Empty for a break. */
    val spoken: String = "",
)

/** The credits in words: who wrote the song, and the parts of the credit under them. */
internal class CreditTexts(val writers: String?, val links: List<CreditText>)

/** A part of a credit, and where a tap on it goes, if anywhere. */
internal class CreditText(val words: String, val url: String?)

/** A [CreditText] in its place. */
internal class LaidLink(val text: LaidStill, val credit: CreditText)

/** Who wrote the song and who the lyrics are from, after the last line, in px of a block as wide as a line's. */
internal class LaidCredits(
    val align: RowAlign,
    val height: Float,
    val writers: LaidStill?,
    val links: List<LaidLink>,
)

/** All the lines of a song, laid out for one [style]. Never changed. */
internal class LaidLyrics(
    val style: LyricsStyle,
    val lines: List<LaidLine>,
    val credits: LaidCredits?,
    /** Word by word; else by the line. */
    val wordTimed: Boolean,
) {
    val times: List<LineTime> = lines.map { it.time }

    /** The height of every line, and of the credits last when there are any. */
    val heights: FloatArray = FloatArray(lines.size + if (credits != null) 1 else 0) { lines.getOrNull(it)?.height ?: credits!!.height }
}

// ---------------------------------------------------------------- one frame

/*
 * What is worked out anew each frame. These are filled in, not made, so that a frame allocates nothing.
 */

/** How a letter stands this frame. */
internal class LetterPose {
    /** Above its place, in em of its own size. */
    var lift = 0f

    /** Its size, from its own middle. */
    var scale = 1f
}

/** How a group stands this frame. */
internal class GroupPop {
    /** To the right of its place, in em of its own size. */
    var shift = 0f

    /** Its width, from its middle. */
    var width = 1f
}

/** How much of a word is lit this frame. */
internal class WordLook {
    /** Of the lit words over the unsung ones. 0: nothing to draw. */
    var opacity = 0f

    /** Where the soft edge starts and ends, in widths of the word: all is lit before it, nothing after. */
    var start = LyricShare.EDGE_START_FROM
    var end = LyricShare.EDGE_END_FROM

    /** The radius of the glow, in em of the line. 0 for none. */
    var glow = 0f
}

/** How a break's note stands this frame. */
internal class NoteLook {
    /** Of the filled part. */
    var opacity = 0f

    /** How far down the wave is, in units of the note. */
    var travel = 0f

    /** How high its crests are, 1 being their own height. */
    var flatten = 0f

    /** Between its two shapes, 0 to 1. */
    var morph = 0f
}

/** How a line stands this frame. The stage writes it; drawing only reads it. */
internal class LineLight {
    /** Song time. */
    var t = 0.0

    /** When the line starts, in song time. */
    var start = 0.0

    /** Being sung, or about to be within [LyricSeconds.SELECT_EARLY]. */
    var selected = false

    /** Being sung. */
    var on = false

    /** Seconds since the line was over, while what was lit fades; less than 0 when nothing does. */
    var exitFor = -1.0

    /** The song time it was over at: words not started by then never lit. */
    var exitAt = 0.0

    /** Its size. */
    var scale = LyricShare.REST_SCALE

    /** How far its romanization and its translation have come in, 0 to 1, eased. */
    var roman = 1f
    var translation = 1f

    /** Letters float and words pop. */
    var moves = true

    /** Fading out. */
    val leaving: Boolean get() = exitFor >= 0.0

    /** Its words light and move by the song time. */
    val live: Boolean get() = selected && !leaving
}
