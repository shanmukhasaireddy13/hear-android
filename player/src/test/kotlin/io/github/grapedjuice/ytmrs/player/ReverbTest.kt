package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReverbTest {
    private val rate = 48_000

    private fun params(amount: Int, room: RoomSize) = ReverbParams().apply { set(amount, room) }

    /** What a click into both sides leaves behind, a frame at a time: left, right, left, ... */
    private fun click(amount: Int, room: RoomSize, frames: Int, rate: Int = this.rate): FloatArray {
        val r = Reverb(params(amount, room), rate)
        val out = FloatArray(frames * 2)
        val frame = FloatArray(2)
        for (n in 0 until frames) {
            frame.fill(if (n == 0) 1f else 0f)
            r.process(frame)
            out[n * 2] = frame[0]
            out[n * 2 + 1] = frame[1]
        }
        return out
    }

    private fun energy(a: FloatArray, from: Int, to: Int): Double {
        var e = 0.0
        for (i in from * 2 until to * 2) e += a[i].toDouble() * a[i]
        return e
    }

    @Test
    fun offLeavesFramesAlone() {
        val r = Reverb(params(0, RoomSize.Hall), rate)
        assertTrue(r.idle)
        val frame = floatArrayOf(0.3f, -0.7f)
        assertFalse(r.process(frame))
        assertContentEquals(floatArrayOf(0.3f, -0.7f), frame)
    }

    @Test
    fun aClickRingsOnLongerInABiggerRoom() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val (room, hall, big) = RoomSize.entries.map { energy(click(100, it, rate * 2, rate), rate, rate * 2) }
            assertTrue(room > 0 && room < hall && hall < big, "at $rate: $room $hall $big")
        }
    }

    /** A second, two and three until the ring is 60 dB down, give or take. */
    @Test
    fun aRoomRingsForAboutASecondAHallTwoABigHallThree() {
        for ((room, seconds) in RoomSize.entries.zip(listOf(0.7..1.5, 1.4..2.6, 2.3..4.0))) {
            val a = click(100, room, rate * 6)
            // The time from where it is 5 dB down to where it is 35 dB down, twice over (as a room is measured).
            var left = energy(a, 1, rate * 6)
            val all = left
            var from = 0
            var to = 0
            for (n in 1 until rate * 6) {
                left -= a[n * 2].toDouble() * a[n * 2] + a[n * 2 + 1].toDouble() * a[n * 2 + 1]
                if (from == 0 && left < all * 0.3162) from = n
                if (to == 0 && left < all * 0.0003162) to = n
            }
            val t60 = 2.0 * (to - from) / rate
            assertTrue(t60 in seconds, "$room rings for $t60 s")
        }
    }

    @Test
    fun turnedOffItGlidesOutThenIsIdleAndEmpty() {
        val p = params(50, RoomSize.Hall)
        val r = Reverb(p, rate)
        val frame = FloatArray(2)
        fun music(n: Int) = sin(n * 0.37f) * 0.5f
        for (n in 0 until 4800) {
            frame[0] = music(n)
            frame[1] = music(n + 1)
            r.process(frame)
        }
        p.set(0, RoomSize.Hall)
        assertFalse(r.idle)
        var frames = 0
        while (true) {
            frame.fill(0f)
            if (!r.process(frame)) break
            frames++
            assertTrue(frames < 4800)
        }
        // Half the way at 50%: 25 ms.
        assertTrue(frames in 1150..1250, "$frames")
        assertTrue(r.idle)
        // Turned on again, nothing of the last song is left in it.
        p.set(100, RoomSize.Hall)
        var last = 0f
        for (n in 0 until rate) {
            frame.fill(0f)
            r.process(frame)
            last = max(last, abs(frame[0]))
        }
        assertTrue(last < 1e-12f, "$last came out of silence")
    }

    @Test
    fun changesGlide() {
        val p = params(0, RoomSize.Room)
        val r = Reverb(p, rate)
        val frame = FloatArray(2)
        val settings = listOf(100 to RoomSize.Room, 100 to RoomSize.BigHall, 30 to RoomSize.Hall, 0 to RoomSize.Room, 100 to RoomSize.Hall)
        var last = 0f
        var n = 0
        for ((amount, room) in settings) {
            p.set(amount, room)
            repeat(rate / 2) {
                // A low tone moves at most 0.0066 a sample.
                val s = sin(2.0 * PI * 100 * n++ / rate).toFloat() * 0.5f
                frame.fill(s)
                r.process(frame)
                assertTrue(abs(frame[0] - last) < 0.03f, "a jump from $last to ${frame[0]} at $n")
                last = frame[0]
            }
        }
    }

    @Test
    fun itAddsWidthAndNoMud() {
        val a = click(100, RoomSize.Hall, rate)
        // The two sides are not the same.
        var same = 0.0
        var l = 0.0
        var r = 0.0
        for (n in 1 until rate) {
            same += a[n * 2] * a[n * 2 + 1]
            l += a[n * 2] * a[n * 2]
            r += a[n * 2 + 1] * a[n * 2 + 1]
        }
        assertTrue(abs(same / sqrt(l * r)) < 0.3)
        // Level with each other.
        assertTrue(l / r in 0.6..1.6, "${l / r}")
        // What it adds is weaker at 40 Hz than at 1 kHz.
        fun at(hz: Double): Double {
            var re = 0.0
            var im = 0.0
            for (n in 1 until rate) {
                re += a[n * 2] * cos(2.0 * PI * hz * n / rate)
                im += a[n * 2] * sin(2.0 * PI * hz * n / rate)
            }
            return re * re + im * im
        }
        val low = (0 until 20).sumOf { at(30.0 + it) }
        val mid = (0 until 20).sumOf { at(990.0 + it) }
        assertTrue(low < mid * 0.25, "$low $mid")
    }

    @Test
    fun oneChannelGetsItToo() {
        val r = Reverb(params(100, RoomSize.Room), rate)
        val frame = FloatArray(1)
        var after = 0f
        for (n in 0 until rate) {
            frame[0] = if (n == 0) 1f else 0f
            assertTrue(r.process(frame))
            assertTrue(frame[0].isFinite())
            if (n > 1000) after = max(after, abs(frame[0]))
        }
        assertTrue(after > 0.001f)
    }
}
