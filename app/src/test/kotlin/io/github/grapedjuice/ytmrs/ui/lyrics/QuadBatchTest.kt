package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.floor

class QuadBatchTest {
    private fun ramp(lo: Float, hi: Float, fromRight: Boolean = false) = Ramp().also {
        it.lo = lo
        it.hi = hi
        it.fromRight = fromRight
    }

    private fun QuadBatch.lefts() = (0 until count).map { vertices[it * 8] }

    private fun QuadBatch.rights() = (0 until count).map { vertices[it * 8 + 2] }

    private fun QuadBatch.strengths() = (0 until count).map { colors[it * 4] ushr 24 to (colors[it * 4 + 1] ushr 24) }

    // ---------------------------------------------------------------- against the desktop

    @Test
    fun theLightOverALetter() = MotionCases.each("litRamp") {
        val box = list("box").floats()
        val word = list("word").floats()
        val look = WordLook().also {
            it.start = float("start")
            it.end = float("end")
        }
        val ramp = Ramp()
        litRamp(box[0], box[1] - box[0], int("i"), int("n"), word[0], word[1] - word[0], look, flag("byLetter"), flag("rtl"), 1f, ramp)
        same("lo", float("lo"), ramp.lo)
        same("hi", float("hi"), ramp.hi)
        equal("fromRight", flag("fromRight"), ramp.fromRight)
        val light = list("light").floats()
        list("x").floats().forEachIndexed { i, x -> same("light at $x", light[i], ramp.at(x)) }
    }

    /** Float, swell and pop in their order. The line starts at 10. */
    @Test
    fun whereLettersStand() = MotionCases.each("letterPlaces") {
        val t = double("t")
        val pose = LetterPose()
        val pop = GroupPop()
        val words = list("words").map { it.jsonObject }
        for (word in words) {
            val text = word.getValue("text").jsonPrimitive.content
            val letters = word.getValue("letters").jsonArray.map { it.jsonObject }
            val group = word.getValue("group").jsonArray.floats()
            val dur = word.number("dur")
            val waves = letterWaves(letters.size, dur)
            val together = words.filter { it.number("groupStart") == word.number("groupStart") }.sumOf { it.getValue("letters").jsonArray.size }
            groupPop(if (together > LyricShare.LONG_GROUP) -1.0 else t - word.number("groupStart"), pop)
            for ((i, letter) in letters.withIndex()) {
                pose.lift = 0f
                pose.scale = 1f
                if (t >= 10.0 && movesByLetter(text)) letterFloat(t - word.number("start"), waves[2 * i], waves[2 * i + 1], dur > LyricSeconds.LONG_WORD, pose)
                val box = letter.getValue("rest").jsonArray.floats()
                moveLetter(box, 0, letter.number("middle").toFloat(), pose, (group[0] + group[1]) / 2, pop, 1f)
                val now = letter.getValue("now").jsonArray.floats()
                for (side in 0..3) same("$text, letter $i, side $side", now[side], box[side])
            }
        }
    }

    // ---------------------------------------------------------------- cuts and colors

    @Test
    fun aLetterIsCutWhereItsLightStartsAndEnds() {
        val batch = QuadBatch(1)
        batch.add(10f, 2f, 30f, 8f, 100f, 50f, 140f, 66f, WHITE, 1f, ramp(15f, 25f))
        // What is past the end is clear, and left out.
        assertEquals(listOf(10f, 15f), batch.lefts())
        assertEquals(listOf(15f, 25f), batch.rights())
        assertEquals(listOf(255 to 255, 255 to 0), batch.strengths())
        assertEquals(110f, batch.textures[2], 0f)
        assertEquals(130f, batch.textures[8 + 2], 0f)
        assertEquals(listOf(10f, 2f, 15f, 2f, 15f, 8f, 10f, 8f), batch.vertices.take(8))
        assertEquals(listOf(100f, 50f, 110f, 50f, 110f, 66f, 100f, 66f), batch.textures.take(8))
        assertEquals(listOf(0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7), batch.indices.take(12).map { it.toInt() })
    }

    @Test
    fun fromTheRightTheClearPartIsOnTheLeft() {
        val batch = QuadBatch()
        batch.add(10f, 0f, 30f, 8f, 0f, 0f, 20f, 8f, WHITE, 1f, ramp(15f, 25f, fromRight = true))
        assertEquals(listOf(15f, 25f), batch.lefts())
        assertEquals(listOf(25f, 30f), batch.rights())
        assertEquals(listOf(0 to 255, 255 to 255), batch.strengths())
    }

    @Test
    fun anEdgeThatStartsBeforeALetterIsCutOnce() {
        val batch = QuadBatch()
        batch.add(10f, 0f, 30f, 8f, 0f, 0f, 20f, 8f, WHITE, 1f, ramp(0f, 20f))
        assertEquals(listOf(10f), batch.lefts())
        assertEquals(listOf(20f), batch.rights())
        assertEquals(listOf(128 to 0), batch.strengths())
    }

    @Test
    fun whatIsClearIsLeftOut() {
        val batch = QuadBatch()
        batch.add(10f, 0f, 30f, 8f, 0f, 0f, 20f, 8f, WHITE, 1f, ramp(-5f, 10f))
        batch.add(10f, 0f, 30f, 8f, 0f, 0f, 20f, 8f, WHITE, 0f, Ramp())
        batch.add(10f, 0f, 10f, 8f, 0f, 0f, 20f, 8f, WHITE, 1f, Ramp())
        assertEquals(0, batch.count)
    }

    @Test
    fun strengthGoesIntoTheAlphaOnly() {
        val batch = QuadBatch()
        batch.add(0f, 0f, 20f, 8f, 0f, 0f, 20f, 8f, 0x80123456.toInt(), 0.5f, Ramp())
        assertEquals(0x40123456, batch.colors[0])
        batch.add(0f, 0f, 20f, 8f, 0f, 0f, 20f, 8f, WHITE, LyricAlpha.UNSUNG, Ramp())
        assertEquals(LyricAlpha.UNSUNG, (batch.colors[4] ushr 24) / 255f, 0.5f / 255 + 0.0001f)
    }

    @Test
    fun aBatchGrowsAndKeepsWhatIsInIt() {
        val batch = QuadBatch(1)
        repeat(100) { batch.add(it.toFloat(), 0f, it + 1f, 8f, 0f, 0f, 1f, 8f, WHITE, 1f, Ramp()) }
        assertEquals(List(100) { it.toFloat() }, batch.lefts())
        assertEquals(99 * 4 + 3, batch.indices[99 * 6 + 5].toInt())
        val arrays = batch.vertices
        batch.clear()
        repeat(100) { batch.add(it.toFloat(), 0f, it + 1f, 8f, 0f, 0f, 1f, 8f, WHITE, 1f, Ramp()) }
        assertTrue("The arrays stay from frame to frame", arrays === batch.vertices)
    }

    // ---------------------------------------------------------------- the glow

    /** The light of a glow is what blurring an evenly filled word, lit so far, gives. */
    @Test
    fun theLightOfAGlowIsBlurredAsItsLettersAre() {
        val left = 40f
        val right = 140f
        for (sigma in listOf(3f, 12f)) {
            for (ramp in listOf(ramp(30f, 41f), ramp(60f, 71f), ramp(20f, 90f), ramp(135f, 160f), ramp(60f, 71f, fromRight = true), ramp(135f, 160f, fromRight = true))) {
                for (x in 20..160 step 7) {
                    var lit = 0.0
                    var all = 0.0
                    for (i in 0 until 2000) {
                        val u = left + (right - left) * (i + 0.5f) / 2000
                        val weight = exp(-((u - x) * (u - x) / (2 * sigma * sigma)).toDouble())
                        all += weight
                        lit += weight * ramp.at(u)
                    }
                    // Further out nothing is left of the glow.
                    if (x < left - 2.5f * sigma || x > right + 2.5f * sigma) continue
                    assertEquals("$sigma, ${ramp.lo} to ${ramp.hi}, at $x", (lit / all).toFloat(), softLight(x.toFloat(), sigma, left, right, ramp), 0.005f)
                }
            }
        }
        assertEquals(1f, softLight(90f, 5f, left, right, Ramp()), 0f)
    }

    @Test
    fun aGlowsTwoStrengthsAreAsWideAsItIs() {
        val out = FloatArray(4)
        for (r in listOf(1f, 0.97f, 0.8f, 0.7f, 0.5f, 0.33f, 0.2f, 0.12f, 0.07f, 0.02f, 0f)) {
            glowMix(r, out)
            assertEquals("$r", 1f, out[2] + out[3], 0.0001f)
            val a = GLOW_SHARES[out[0].toInt()]
            val b = GLOW_SHARES[out[1].toInt()]
            assertEquals("$r", r * r, a * a * out[2] + b * b * out[3], 0.0001f)
        }
        // All of it is the letters themselves in the end.
        glowMix(0f, out)
        assertEquals(GLOW_SHARES.lastIndex, out[1].toInt())
        assertEquals(1f, out[3], 0f)
    }

    /** Kept smaller and smoothed as it is drawn, a blur comes out as one at full size does. */
    @Test
    fun aSmallerBlurLooksTheSame() {
        val w = 160
        val h = 120
        // An H, with the room of the widest blur around it.
        val letter = FloatArray(w * h) { i ->
            val x = i % w - 60
            val y = i / w - 60
            if (x in 0..39 && y in 0..11 && (x !in 12..27 || y in 4..7)) 1f else 0f
        }
        val ink = Ink().apply {
            left = 60
            top = 60
            right = 100
            bottom = 72
        }
        for (sigma in listOf(0.6f, 1.2f, 1.5f, 3f, 5f, 8f, 15f)) {
            val f = GlowBlur.shrink(sigma)
            val room = GlowBlur.room(sigma)
            val small = GlowBlur.of(letter, w, ink, sigma)
            val smallW = GlowBlur.size(40, sigma)
            val smallH = GlowBlur.size(12, sigma)
            assertEquals(smallW * smallH, small.size)
            val whole = letter.copyOf()
            GlowBlur.blur(whole, w, h, sigma)
            fun at(x: Int, y: Int) = if (x in 0 until smallW && y in 0 until smallH) small[y * smallW + x] else 0f
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val u = (x - 60 + room + 0.5f) / f - 0.5f
                    val v = (y - 60 + room + 0.5f) / f - 0.5f
                    val i = floor(u).toInt()
                    val j = floor(v).toInt()
                    val top = mix(at(i, j), at(i + 1, j), u - i)
                    val bottom = mix(at(i, j + 1), at(i + 1, j + 1), u - i)
                    assertEquals("$sigma at $x, $y", whole[y * w + x], mix(top, bottom, v - j), 0.03f)
                }
            }
            // The room is enough: nothing worth a step of a color is left at its end.
            for (x in 0 until smallW) assertTrue(at(x, 0) < 0.5f / 255)
            for (y in 0 until smallH) assertTrue(at(0, y) < 0.5f / 255)
        }
    }

    private companion object {
        const val WHITE = -1
    }
}
