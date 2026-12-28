package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FadesTest {
    private val join = SongJoin(secs = 5, current = FadeSide(3, "a", 200_000), next = FadeSide(4, "b", 180_000))

    @Test fun `both curves run from silence to full`() {
        for (style in FadeStyle.entries) {
            assertEquals(0f, Fades.curve(style, 0f))
            assertEquals(0.5f, Fades.curve(style, 0.5f), 1e-6f)
            assertEquals(1f, Fades.curve(style, 1f))
            assertEquals(0f, Fades.curve(style, -1f))
            assertEquals(1f, Fades.curve(style, 2f))
            var last = 0f
            for (i in 1..100) {
                val v = Fades.curve(style, i / 100f)
                assertTrue(v > last, "$style goes up all the way")
                last = v
            }
        }
    }

    @Test fun `the two songs always add up to one`() {
        for (style in FadeStyle.entries) for (i in 0..100) {
            assertEquals(1f, Fades.curve(style, i / 100f) + Fades.curve(style, 1f - i / 100f), 1e-5f)
        }
    }

    @Test fun `smooth starts and ends slower`() {
        assertTrue(Fades.curve(FadeStyle.Smooth, 0.1f) < Fades.curve(FadeStyle.Linear, 0.1f))
        assertTrue(Fades.curve(FadeStyle.Smooth, 0.9f) > Fades.curve(FadeStyle.Linear, 0.9f))
    }

    @Test fun `the length is what the listener hears`() {
        assertEquals(5_000, Fades.length(join))
        assertEquals(7_500, Fades.length(join.copy(speed = 1.5f)))
        assertEquals(12_000, Fades.lengthMs(99, 1f))
        assertEquals(0, Fades.length(join.copy(secs = 0)))
    }

    @Test fun `nothing fades where the music stops or stays`() {
        assertEquals(0, Fades.length(join.copy(next = null)))
        assertEquals(0, Fades.length(join.copy(jam = true)))
        assertEquals(0, Fades.length(join.copy(stopsAtEnd = true)))
        assertEquals(0, Fades.length(join.copy(repeatOne = true)))
        assertEquals(0, Fades.length(join.copy(looping = true)))
        assertEquals(0, Fades.length(join.copy(next = join.current)), "one song on repeat")
    }

    @Test fun `autoplay's songs only count while it is on`() {
        val auto = join.copy(next = FadeSide(4, "b", 180_000, auto = true))
        assertEquals(5_000, Fades.length(auto))
        assertEquals(0, Fades.length(auto.copy(autoplay = false)))
    }

    @Test fun `an album in order runs together`() {
        val album = join.copy(next = FadeSide(4, "a", 180_000))
        assertEquals(0, Fades.length(album))
        assertEquals(5_000, Fades.length(album.copy(shuffled = true)))
        assertEquals(5_000, Fades.length(album.copy(next = FadeSide(6, "a", 180_000))), "not the next track")
        val none = SongJoin(5, FadeSide(3, null, 200_000), FadeSide(4, null, 180_000))
        assertEquals(5_000, Fades.length(none), "songs of no known album are not of the same one")
    }

    @Test fun `short songs are left alone`() {
        assertEquals(0, Fades.length(join.copy(current = FadeSide(3, "a", 10_000))))
        assertEquals(5_000, Fades.length(join.copy(current = FadeSide(3, "a", 10_001))))
        assertEquals(0, Fades.length(join.copy(current = FadeSide(3, "a", 0))), "nothing is known of its end")
        assertEquals(0, Fades.length(join.copy(next = FadeSide(4, "b", 9_000))))
        assertEquals(5_000, Fades.length(join.copy(next = FadeSide(4, "b", 0))), "the next one's length may not be known yet")
    }

    @Test fun `alone, a song fades at its ends only`() {
        fun at(ms: Long, fadeIn: Long = 4_000, fadeOut: Long = 4_000) = Fades.alone(FadeStyle.Linear, ms, 100_000, fadeIn, fadeOut)
        assertEquals(0f, at(0))
        assertEquals(0.5f, at(2_000), 1e-6f)
        assertEquals(1f, at(4_000))
        assertEquals(1f, at(50_000))
        assertEquals(1f, at(96_000))
        assertEquals(0.25f, at(99_000), 1e-6f)
        assertEquals(0f, at(100_000))
        assertEquals(1f, at(0, fadeIn = 0), "played from the start by hand, it starts at full volume")
        assertEquals(1f, at(100_000, fadeOut = 0))
    }
}
