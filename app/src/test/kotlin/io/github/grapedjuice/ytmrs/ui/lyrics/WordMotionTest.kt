package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordMotionTest {
    private val look = WordLook()

    private fun word(start: Double, dur: Double) = LaidWord(
        "word", start, dur, background = false, group = 0, at = 0, rtl = false, letters = true, units = emptyArray(), waves = DoubleArray(0),
        w = 100f, h = 60f,
    )

    /** What the last word drawn left behind must not show through. */
    private fun dirty() {
        look.opacity = 9f
        look.start = 9f
        look.end = 9f
        look.glow = 9f
    }

    private fun MotionCase.sameLook() {
        same("opacity", float("opacity"), look.opacity)
        same("start", float("start"), look.start)
        same("end", float("end"), look.end)
        same("glowEm", float("glowEm"), look.glow)
    }

    @Test
    fun theNumbersAreTheDesktops() = MotionCases.constants(
        "fadeOut" to LyricSeconds.EXIT, "lineFade" to LyricSeconds.LINE_FADE, "lineStagger" to LyricSeconds.STAGGER,
        "longWordSecs" to LyricSeconds.LONG_WORD, "longGroupLetters" to LyricShare.LONG_GROUP,
        "waveCrestEm" to LyricEm.LIFT, "waveSettleEm" to LyricEm.SETTLE, "waveSecs" to LyricSeconds.FLOAT, "waveEmphasis" to LyricShare.SWELL,
        "wobbleSecs" to LyricSeconds.POP, "glowEm" to LyricEm.GLOW, "glowRatio" to LyricShare.GLOW_LENGTH, "glowMinSecs" to LyricSeconds.GLOW_LEAST,
    )

    @Test
    fun aWordLightsAsOnTheDesktop() = MotionCases.each("wordLook") {
        val light = LineLight()
        light.t = 10.0 + double("e")
        light.start = 9.0
        light.selected = !has("sung") || flag("sung")
        light.on = light.selected
        dirty()
        wordLook(word(10.0, double("dur")), light, look)
        sameLook()
    }

    @Test
    fun aWordFadesAsOnTheDesktopOnceItsLineIsOver() = MotionCases.each("exitLook") {
        val light = LineLight()
        light.t = 20.0
        light.exitFor = double("since")
        light.exitAt = 10.0 + double("exitE")
        dirty()
        wordLook(word(10.0, double("dur")), light, look)
        sameLook()
    }

    @Test
    fun theGlowShrinksAsOnTheDesktop() = MotionCases.each("glowRadius") {
        same("radius", double("radius"), glowRadius(double("e"), double("dur"), float("from")).toDouble())
    }

    @Test
    fun lettersFloatWhenTheyDoOnTheDesktop() = MotionCases.each("letterWaves") {
        val waves = letterWaves(int("n"), double("dur"))
        val delay = list("delay").doubles()
        val length = list("length").doubles()
        equal("numbers", 2 * delay.size, waves.size)
        for (i in delay.indices) {
            same("delay of letter $i", delay[i], waves[2 * i])
            same("length of letter $i", length[i], waves[2 * i + 1])
        }
    }

    @Test
    fun lettersFloatAsHighAsOnTheDesktop() = MotionCases.each("letterFloat") {
        val pose = LetterPose()
        val lift = list("liftEm").doubles()
        val scale = list("scale").doubles()
        list("e").doubles().forEachIndexed { i, e ->
            letterFloat(e, double("delay"), double("length"), flag("long"), pose)
            same("lift at $e", lift[i], pose.lift.toDouble())
            same("scale at $e", scale[i], pose.scale.toDouble())
        }
    }

    @Test
    fun wordsPopAsOnTheDesktop() = MotionCases.each("wobble") {
        val pop = GroupPop()
        pop.shift = 9f
        pop.width = 9f
        groupPop(double("e"), pop)
        same("shift", float("shiftEm"), pop.shift)
        same("width", float("scaleX"), pop.width)
    }

    /** Float, swell and pop, put together as the drawing does: up and larger from the letter's middle, then the group's pop. */
    @Test
    fun lettersAreWhereTheyAreOnTheDesktop() = MotionCases.each("letterPlaces") {
        val t = double("t")
        val title = json.getValue("name").toString()
        val pose = LetterPose()
        val pop = GroupPop()
        list("words").forEachIndexed { w, element ->
            val word = element.jsonObject
            val letters = word.getValue("letters").jsonArray
            val waves = letterWaves(letters.size, word.number("dur"))
            val group = word.getValue("group").jsonArray.floats()
            val mid = (group[0] + group[1]) / 2f
            // The font of the cases is made up, and so is which of their words don't float or pop: ScriptRules tells that apart.
            val floats = t >= LINE_START && !title.contains("no float")
            val pops = !title.contains("too long to pop")
            letters.forEachIndexed { i, letterElement ->
                val letter = letterElement.jsonObject
                val box = letter.getValue("rest").jsonArray.floats()
                if (floats) {
                    letterFloat(t - word.number("start"), waves[2 * i], waves[2 * i + 1], word.number("dur") > LyricSeconds.LONG_WORD, pose)
                    val x = letter.number("middle").toFloat()
                    val y = (box[1] + box[3]) / 2f
                    box[0] = x + (box[0] - x) * pose.scale
                    box[2] = x + (box[2] - x) * pose.scale
                    box[1] = y + (box[1] - y) * pose.scale - pose.lift
                    box[3] = y + (box[3] - y) * pose.scale - pose.lift
                }
                if (pops) {
                    groupPop(t - word.number("groupStart"), pop)
                    box[0] = mid + (box[0] - mid) * pop.width + pop.shift
                    box[2] = mid + (box[2] - mid) * pop.width + pop.shift
                }
                val expected = letter.getValue("now").jsonArray.floats()
                for (side in 0 until 4) same("word $w, letter $i, side $side", expected[side], box[side])
            }
        }
    }

    @Test
    fun aWordIsBusyFromJustBeforeItUntilItsGlowIsGone() {
        val word = WordTime(10.0, 0.5)
        assertFalse(wordBusy(word, 9.49))
        assertTrue(wordBusy(word, 9.5))
        // 0.8 for the light, 1.2 for the glow, and one more.
        assertTrue(wordBusy(word, 12.99))
        assertFalse(wordBusy(word, 13.01))
        assertFalse(wordBusy(WordTime(10.0, 0.0), 12.21))
        assertEquals(true, wordBusy(WordTime(10.0, 2.0), 16.59))
    }

    private companion object {
        const val LINE_START = 10.0
    }
}
