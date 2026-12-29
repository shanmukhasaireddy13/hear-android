package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.BlurredCover
import io.github.grapedjuice.ytmrs.ui.CoverArt
import io.github.grapedjuice.ytmrs.ui.LocalCoverArt
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookBackground
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsCard
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.PickBar
import io.github.grapedjuice.ytmrs.ui.Picking
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.YtmTheme
import io.github.grapedjuice.ytmrs.ui.coverArt
import io.github.grapedjuice.ytmrs.ui.middlePixels
import io.github.grapedjuice.ytmrs.ui.np.NowPlayingBackdrop
import io.github.grapedjuice.ytmrs.ui.specOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/** The picture that shared lyrics are sent as, with a made-up song: behind its lines is what Now Playing has, and they are in the Lyrics screen's type. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// One pixel is one dp.
@Config(qualifiers = "w360dp-h640dp-mdpi")
class LyricsCardTest : OfflineScreens() {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** A made-up cover: a low sun between a violet sky and a green sea. */
    private val cover: Bitmap by lazy {
        val side = 320f
        Bitmap.createBitmap(side.toInt(), side.toInt(), Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            val sky = intArrayOf(0xFF5B2A86.toInt(), 0xFFE8505B.toInt(), 0xFF0E6D64.toInt())
            canvas.drawRect(0f, 0f, side, side, Paint().apply { shader = LinearGradient(0f, 0f, 0f, side, sky, null, Shader.TileMode.CLAMP) })
            canvas.drawCircle(200f, 150f, 60f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC857.toInt() })
        }
    }

    /** What the app draws with in [look] while the song with the made-up cover plays. */
    private inner class Worn(look: Look) {
        val spec = specOf(look, systemDark = true)
        val tokens = Palette.tokens(Palette.fromPixels(middlePixels(cover)), spec)
        val art: BlurredCover? = coverArt(cover, spec).player
    }

    /** The picture. */
    private fun card(worn: Worn, art: BlurredCover? = worn.art, tokens: Tokens = worn.tokens, lines: List<String> = LINES, weight: Int = 800, cover: Bitmap? = this.cover): Bitmap =
        LyricsCard.draw(context, lines, TITLE, ARTIST, cover, tokens, art, weight)

    /** The color so far across and down, 0 to 1. */
    private fun Bitmap.at(x: Float, y: Float): Int = getPixel((x * width).toInt().coerceAtMost(width - 1), (y * height).toInt().coerceAtMost(height - 1))

    private fun parts(argb: Int) = listOf(argb shr 16 and 0xFF, argb shr 8 and 0xFF, argb and 0xFF)

    /** How far apart two colors are in the part that differs most, of 255. */
    private fun apart(a: Int, b: Int): Int = parts(a).zip(parts(b)).maxOf { (x, y) -> abs(x - y) }

    // ------------------------------------------------------------------ what is behind the lines

    /** Down both margins, where nothing is written, the picture has the colors of Now Playing's own backdrop. [flat]: one color all the way. */
    private fun isNowPlayings(look: Look, there: Boolean = true, flat: Boolean = false) {
        val worn = Worn(look)
        val art = worn.art.takeIf { there }
        screen.setContent {
            CompositionLocalProvider(LocalSpec provides worn.spec, LocalCoverArt provides CoverArt(player = art)) {
                YtmTheme(worn.tokens) { NowPlayingBackdrop(Ytm.theme, moving = false) }
            }
        }
        val player = screen.drawn()
        val picture = card(worn, art)
        for (y in listOf(0.002f, 0.2f, 0.4f, 0.6f, 0.8f, 0.998f)) for (x in listOf(0.04f, 0.96f)) {
            val want = parts(player.at(x, y))
            val got = parts(picture.at(x, y))
            assertTrue("$look at $x, $y: wanted $want, got $got", apart(player.at(x, y), picture.at(x, y)) <= 4)
        }
        if (flat) assertTrue("one color", apart(picture.at(0.04f, 0.002f), picture.at(0.96f, 0.998f)) <= 1)
    }

    @Test
    fun inAeriItIsOneFlatColor() = isNowPlayings(Look(), flat = false)

    @Test
    fun inMaterialItIsAFlatSurface() = isNowPlayings(Look(style = LookStyle.Material), flat = true)

    @Test
    fun inLightMaterialItIsAFlatSurface() = isNowPlayings(Look(LookMode.Light, LookStyle.Material), flat = true)

    @Test
    fun inGlassItIsTheBlurredCover() = isNowPlayings(Look(style = LookStyle.Glass))

    @Test
    fun inLightGlassItIsTheBlurredCover() = isNowPlayings(Look(LookMode.Light, LookStyle.Glass))

    @Test
    fun inGlassWithoutTheCoverYetItIsAsNowPlayingIsThen() = isNowPlayings(Look(style = LookStyle.Glass), there = false)

    @Test
    fun aBlurredCoverPickedInAeriIsThere() = isNowPlayings(Look(background = LookBackground.Cover))

    @Test
    fun aFadePickedInAeriIsThere() = isNowPlayings(Look(background = LookBackground.Fade))

    @Test
    fun theBlurredCoverIsSeen() {
        for (mode in listOf(LookMode.Dark, LookMode.Light)) {
            val worn = Worn(Look(mode, LookStyle.Glass))
            val with = card(worn)
            val without = card(worn, art = null)
            assertTrue("$mode", (1..9).maxOf { apart(with.at(0.04f, it / 10f), without.at(0.04f, it / 10f)) } > 12)
        }
    }

    @Test
    fun aCoverMadeForLightPagesIsNotOnDarkOnes() {
        val dark = Worn(Look(style = LookStyle.Glass))
        val light = Worn(Look(LookMode.Light, LookStyle.Glass))
        assertTrue(card(dark, art = light.art).sameAs(card(dark, art = null)))
    }

    /** The lights stand where the screen's shape puts them, so they are not compared point by point; the dark corners over them are. */
    @Test
    fun driftingLightsKeepTheirDarkCorners() {
        val worn = Worn(Look(background = LookBackground.Drifting))
        val with = parts(card(worn).at(0.01f, 0.998f)).sum()
        val without = parts(card(worn, tokens = worn.tokens.copy(npEdge = Color.Transparent)).at(0.01f, 0.998f)).sum()
        assertTrue("$with of $without", without > 20 && with < without * 0.9f)
    }

    // ------------------------------------------------------------------ the letters

    private fun font(id: Int): Typeface = ResourcesCompat.getFont(context, id)!!

    /** How wide the letters of [text] are in [face] at the size a short line is drawn in, from edge to edge. */
    private fun wide(text: String, face: Typeface): Int {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 76f
            typeface = face
        }
        return Rect().also { paint.getTextBounds(text, 0, text.length, it) }.width()
    }

    /** The same in a picture with this one line, which is in its middle. */
    private fun drawnWide(look: Look, text: String, weight: Int = 800): Int {
        val picture = card(Worn(look), art = null, lines = listOf(text), weight = weight)
        var first = Int.MAX_VALUE
        var last = -1
        for (y in 500..700) {
            val behind = picture.getPixel(10, y)
            for (x in 0 until picture.width) if (apart(picture.getPixel(x, y), behind) > 60) {
                first = minOf(first, x)
                last = maxOf(last, x)
            }
        }
        assertTrue("there are letters", last > first)
        return last - first + 1
    }

    @Test
    fun theLinesAreInInterExtraBoldInEveryLook() {
        val text = "Harbor lanterns"
        val want = wide(text, font(R.font.inter_extrabold))
        // What it could be instead is not as wide, so the width tells.
        for (other in listOf(font(R.font.inter_semibold), Typeface.create(Typeface.DEFAULT, Typeface.BOLD), Typeface.create(Typeface.DEFAULT, 800, false))) {
            assertTrue("${wide(text, other)} and $want", abs(wide(text, other) - want) > 8)
        }
        for (look in LOOKS.values) assertEquals("$look", want.toFloat(), drawnWide(look, text).toFloat(), 3f)
    }

    @Test
    fun theyHaveTheWeightThatIsPicked() {
        val text = "Harbor lanterns"
        for ((weight, id) in listOf(500 to R.font.inter_medium, 700 to R.font.inter_semibold, 800 to R.font.inter_extrabold)) {
            assertEquals("$weight", wide(text, font(id)).toFloat(), drawnWide(Look(), text, weight).toFloat(), 3f)
        }
    }

    @Test
    fun lettersInterLacksComeFromThePhone() {
        assertTrue(drawnWide(Look(), "港") > 30)
        // The boxes that stand for missing letters would be the same.
        val worn = Worn(Look())
        assertFalse(card(worn, lines = listOf("港")).sameAs(card(worn, lines = listOf("夜"))))
    }

    // ------------------------------------------------------------------ the bar it is made from

    private val song = Track("made-up", TITLE, listOf(Link(ARTIST, "UC1")))

    /** The picking bar's close button in [style]: how far in its circle begins, and how wide that is. A tap lands in more than is drawn, so this goes by the words, 4 after it. */
    private fun close(style: LookStyle): Pair<Float, Float> {
        app(signedIn = false, downloads = false)
        val picking = Picking().apply { lines = listOf(0) }
        show(style) { PickBar(LocalUi.current, picking, song, LINES) }
        val button = screen.onNodeWithContentDescription("Stop picking lines").fetchSemanticsNode()
        val middle = button.positionInRoot.x + button.size.width / 2f
        val half = screen.onNodeWithText("1 of 5 lines").fetchSemanticsNode().positionInRoot.x - 4f - middle
        return middle - half to half * 2
    }

    @Test
    fun aCircleOfGlassIsAsLargeAsTheOthers() = assertEquals(16f to 40f, close(LookStyle.Glass))

    @Test
    fun inAeriTheCloseButtonStaysAsItWas() = assertEquals(10f to 44f, close(LookStyle.Aeri))

    /** How far apart two pictures are, over all of them. */
    private fun off(a: Bitmap, b: Bitmap): Double = (0 until a.height).sumOf { y -> (0 until a.width).sumOf { x -> apart(a.getPixel(x, y), b.getPixel(x, y)) } }.toDouble() / (a.width * a.height)

    /** From Share in the bar to the picture it shows, which has the blurred cover on screen and the weight that is picked. */
    @Test
    fun whatIsOnScreenIsInThePicture() {
        // The lightest of the three.
        context.getSharedPreferences("lyrics", Context.MODE_PRIVATE).edit().putInt("weight", 0).commit()
        app(signedIn = false, downloads = false)
        until("The options were not read") { model.lyrics.options.value.weight == 0 }
        val worn = Worn(Look(style = LookStyle.Glass))
        val picking = Picking().apply { lines = listOf(0, 2) }
        lateinit var tokens: Tokens
        show(LookStyle.Glass) {
            val ui = LocalUi.current
            tokens = Ytm.theme.to
            // The sheet comes in the bar's place, so that there is one Share at a time.
            val sheet = ui.customs.lastOrNull()
            if (sheet != null) {
                Column { sheet.content(this, Modifier) }
            } else {
                CompositionLocalProvider(LocalCoverArt provides CoverArt(player = worn.art)) { PickBar(ui, picking, song, LINES) }
            }
        }
        screen.onNodeWithText(string(R.string.share)).performClick()
        val lines = listOf(LINES[0], LINES[2])
        val words = lines.joinToString("\n")
        until("The picture was not made") {
            screen.mainClock.advanceTimeByFrame()
            screen.onAllNodesWithContentDescription(words).fetchSemanticsNodes().isNotEmpty()
        }
        val shown = screen.onNodeWithContentDescription(words).captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        fun offFrom(art: BlurredCover?, weight: Int) =
            off(shown, Bitmap.createScaledBitmap(card(worn, art, tokens, lines, weight, cover = null), shown.width, shown.height, true))
        val right = offFrom(worn.art, 500)
        for ((what, other) in listOf("no blurred cover" to offFrom(null, 500), "another weight" to offFrom(worn.art, 700))) {
            assertTrue("$what: $right, $other", right < other / 2)
        }
    }

    // ------------------------------------------------------------------ to look at

    @Test
    fun pictures() {
        for ((name, look) in LOOKS) {
            val file = File("build/outputs/roborazzi/$PICTURE$name.png")
            file.parentFile!!.mkdirs()
            FileOutputStream(file).use { card(Worn(look)).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private companion object {
        /** What the pictures' names begin with. */
        const val PICTURE = "lyrics_card_"

        const val TITLE = "Lanterns Out Late"
        const val ARTIST = "The Paper Harbor"

        val LINES = listOf("Lanterns out late on the harbor wall", "Paper boats folding the moon in two", "Hold the tide until the morning")

        val LOOKS = linkedMapOf(
            "aeri" to Look(),
            "material" to Look(style = LookStyle.Material),
            "glass" to Look(style = LookStyle.Glass),
            "glass_light" to Look(LookMode.Light, LookStyle.Glass),
        )
    }
}
