package io.github.grapedjuice.ytmrs.ui.steps

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StepRulesTest {
    private class Thing(val at: Rect)

    /** A page of a 400 by 800 screen, between a header of 80 and bars of 140. */
    private val page = Rect(0f, 80f, 400f, 660f)

    private fun choose(things: List<Thing>, current: Thing? = null) = StepRules.choose(things, page, current) { it.at }

    @Test
    fun whatIsLeftIsReadBack() {
        val left = listOf(Step.SwipeSong, Step.Lyrics)
        assertEquals(left, StepRules.read(StepRules.write(left)))
        assertEquals(Step.entries.toList(), StepRules.read(StepRules.write(Step.entries)))
        assertEquals(emptyList<Step>(), StepRules.read(StepRules.write(emptyList())))
    }

    /** A step that a later version no longer has. */
    @Test
    fun anUnknownStepIsLeftOut() {
        assertEquals(listOf(Step.Hold), StepRules.read("Dance,Hold"))
    }

    @Test
    fun theyAreCountedByHowManyAreDone() {
        assertEquals(1, StepRules.number(Step.entries))
        assertEquals(2, StepRules.number(Step.entries - Step.Hold))
        assertEquals(5, StepRules.number(listOf(Step.Play)))
    }

    @Test
    fun theTopmostOneThatIsAllThereIsPointedAt() {
        val underHeader = Thing(Rect(0f, 60f, 400f, 124f))
        val second = Thing(Rect(0f, 188f, 400f, 252f))
        val first = Thing(Rect(0f, 124f, 400f, 188f))
        val behindBars = Thing(Rect(0f, 620f, 400f, 684f))
        assertSame(first, choose(listOf(second, underHeader, first, behindBars)))
        assertNull(choose(listOf(underHeader, behindBars)))
    }

    /** The next page of a pager, or a card scrolled off to the side. */
    @Test
    fun whatIsOffToTheSideDoesNotCount() {
        assertNull(choose(listOf(Thing(Rect(400f, 124f, 800f, 188f)), Thing(Rect(-20f, 124f, 28f, 172f)))))
    }

    /** Never placed. */
    @Test
    fun whatHasNoSizeDoesNotCount() {
        assertNull(choose(listOf(Thing(Rect(0f, 100f, 0f, 100f)))))
    }

    @Test
    fun theOnePointedAtIsKept() {
        val first = Thing(Rect(0f, 124f, 400f, 188f))
        val second = Thing(Rect(0f, 188f, 400f, 252f))
        assertSame(second, choose(listOf(first, second), current = second))
        val gone = Thing(Rect(0f, 20f, 400f, 84f))
        assertSame(first, choose(listOf(first, second, gone), current = gone))
    }

    @Test
    fun theHoleStaysOffTheEdges() {
        assertEquals(Rect(92f, 192f, 156f, 256f), StepRules.hole(Rect(100f, 200f, 148f, 248f), 8f, 4f, 400f, 800f))
        assertEquals(Rect(4f, 116f, 396f, 196f), StepRules.hole(Rect(0f, 124f, 400f, 188f), 8f, 4f, 400f, 800f))
    }

    @Test
    fun theCardGoesWhereThereIsMoreRoom() {
        assertEquals(220, StepRules.cardTop(Rect(4f, 120f, 396f, 200f), card = 110, top = 40, bottom = 760, gap = 20))
        assertEquals(470, StepRules.cardTop(Rect(4f, 600f, 396f, 680f), card = 110, top = 40, bottom = 760, gap = 20))
    }

    /** Large text on a small screen, around something tall. */
    @Test
    fun theCardNeverLeavesTheScreen() {
        assertEquals(40, StepRules.cardTop(Rect(4f, 150f, 396f, 700f), card = 110, top = 40, bottom = 760, gap = 20))
        assertEquals(560, StepRules.cardTop(Rect(4f, 100f, 396f, 600f), card = 200, top = 40, bottom = 760, gap = 20))
    }
}
