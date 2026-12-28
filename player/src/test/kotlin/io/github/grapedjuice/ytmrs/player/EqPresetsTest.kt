package io.github.grapedjuice.ytmrs.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EqPresetsTest {
    private val mine = EqPreset("Mine", listOf(6f, 5f, 4f, 2.5f, 0f, 0f, -1.5f, 0f, 3f, -12f))
    private val flat = List(EqMath.COUNT) { 0f }

    @Test
    fun savedRenamedAndRemoved() {
        var list = EqPresets.save(emptyList(), mine)
        list = EqPresets.save(list, EqPreset("  Car \n stereo ", flat))
        assertEquals(listOf("Mine", "Car stereo"), list.map { it.name })
        // The same name again: that one changes, where it is.
        list = EqPresets.save(list, EqPreset("mine", flat))
        assertEquals(listOf("mine" to flat, "Car stereo" to flat), list.map { it.name to it.gains })
        assertEquals(list, EqPresets.save(list, EqPreset("  ", flat)))
        // Another one's name is taken; its own in other letters is not.
        assertEquals(list, EqPresets.rename(list, "mine", "car stereo"))
        assertEquals(listOf("MINE", "Car stereo"), EqPresets.rename(list, "mine", "MINE").map { it.name })
        assertEquals(listOf("Car stereo"), EqPresets.remove(list, "mine").map { it.name })
        assertEquals(EqPresets.MAX, (0..EqPresets.MAX + 5).fold(emptyList<EqPreset>()) { l, i -> EqPresets.save(l, EqPreset("$i", flat)) }.size)
    }

    @Test
    fun theListIsReadBack() {
        val list = listOf(mine, EqPreset("Quote \" and ä", flat))
        assertEquals(list, EqPresets.decode(EqPresets.encode(list)))
        assertEquals(emptyList(), EqPresets.decode(null))
        assertEquals(emptyList(), EqPresets.decode("{not json"))
        assertEquals(emptyList(), EqPresets.decode("""[{"name":"Short","gains":[1,2]},{"gains":[0,0,0,0,0,0,0,0,0,0]}]"""))
        assertEquals(12f, EqPresets.decode("""[{"name":"Loud","gains":[99,0,0,0,0,0,0,0,0,0]}]""")[0].gains[0])
    }

    @Test
    fun aPresetSurvivesBeingText() {
        val text = EqPresets.write(mine)
        assertEquals("Mine\nGraphicEQ: 31.25 6; 62.5 5; 125 4; 250 2.5; 500 0; 1000 0; 2000 -1.5; 4000 0; 8000 3; 16000 -12", text)
        assertEquals(mine, EqPresets.read(text))
        assertEquals(mine, EqPresets.read("\r\n" + text.replace("\n", "\r\n") + "\r\n"))
    }

    @Test
    fun otherEqualizersTextIsRead() {
        // Two points an octave either side of 1 kHz: halfway between at 1 kHz, level outside.
        val g = assertNotNull(EqPresets.read("GraphicEQ: 500 -4; 2000 4")).gains
        assertEquals(listOf(-4f, -4f, -4f, -4f, -4f, 0f, 4f, 4f, 4f, 4f), g)
        val filters = assertNotNull(EqPresets.read("My headphones\nPreamp: -6 dB\nFilter 1: ON PK Fc 1000 Hz Gain 6.0 dB Q 1.41\nFilter 2: ON LSC Fc 40 Hz Gain 3 dB Q 0.7"))
        assertEquals("My headphones", filters.name)
        assertTrue(abs(filters.gains[5] - 6f) < 0.11f)
        assertTrue(filters.gains[0] > 1.5f)
        assertEquals(listOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f), EqPresets.read("1, 2, 3, 4, 5, 6, 7, 8, 9, 10")?.gains)
        assertEquals("", EqPresets.read("1,2,3,4,5,6,7,8,9,10")?.name)
        assertNull(EqPresets.read("Just a sentence someone copied."))
        assertNull(EqPresets.read(""))
        assertNull(EqPresets.read("GraphicEQ: none"))
    }
}
