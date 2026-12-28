package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals

class GapPartTest {
    @Test fun `there is a pause only with gapless off and nothing else between songs`() {
        assertEquals(GapPart.GAP_MS, GapPart.gap(gapless = false, Between.Off, jam = false))
        assertEquals(0, GapPart.gap(gapless = true, Between.Off, jam = false))
        assertEquals(0, GapPart.gap(gapless = false, Between.Fade, jam = false))
        assertEquals(0, GapPart.gap(gapless = false, Between.Crossfade, jam = false))
        assertEquals(0, GapPart.gap(gapless = false, Between.Off, jam = true))
    }
}
