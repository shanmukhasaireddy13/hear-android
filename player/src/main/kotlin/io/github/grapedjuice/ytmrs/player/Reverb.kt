package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** How long the reverb rings: about a second, two and three. Saved by [key], the desktop's. */
enum class RoomSize(val key: String) {
    Room("room"),
    Hall("hall"),
    BigHall("big_hall");

    companion object {
        fun fromKey(key: String?): RoomSize = entries.firstOrNull { it.key == key } ?: Room
    }
}

/** What the UI wants of the reverb, read by the playback thread: the amount (0 to 100) and the room, in one number so a frame never sees half a change. */
class ReverbParams {
    @Volatile private var bits = 0

    fun set(amount: Int, room: RoomSize) {
        bits = amount.coerceIn(0, 100) or (room.ordinal shl 8)
    }

    internal fun bits(): Int = bits
}

/**
 * Reverb, after the equalizer: the plate of J. Dattorro's "Effect Design, Part 1" (1997), as the
 * desktop app has it (`audio/reverb.rs`). A short pre-delay, four all-passes that smear the song
 * into a wash, then a loop of two halves feeding each other, each with a delay whose length
 * drifts slowly, so the tail shimmers instead of ringing at fixed pitches, a damping low-pass and
 * a decay. The two sides are read from different places in the loop, so the room is wide. What it
 * adds loses its lows: a reverb's lows are mud.
 *
 * One belongs to one player's sound. Turning it up or down, or changing the room, glides over
 * [RAMP_MS]. At 0% it is [idle] once its mix is down, and frames pass as they are. A seek or a new
 * song lets the last one ring out, as a room would. Only the front pair of a surround stream gets it.
 */
class Reverb(private val params: ReverbParams, rate: Int) {
    private val rate = rate.coerceAtLeast(1).toFloat()

    /** How far the mix glides per frame. */
    private val step = MAX_WET / max(this.rate * RAMP_MS / 1000f, 1f)
    private var bits = 0

    /** The mix it is gliding to, 0 to [MAX_WET], and where it is. */
    private var want = 0f
    internal var mix = 0f
        private set
    private var room = shape(RoomSize.Room)

    /** Made with the rest, before any music: nothing is allocated while it plays. */
    private val plate: Plate

    init {
        read()
        // A stream opened mid-song starts at the setting, not gliding to it.
        mix = want
        plate = Plate(this.rate, room)
    }

    /** Off and done, with no new setting waiting: frames need not come here. */
    val idle: Boolean get() = mix == 0f && want == 0f && params.bits() == bits

    private fun read() {
        bits = params.bits()
        want = (bits and 0xff).coerceAtMost(100) / 100f * MAX_WET
        // Going off, what still rings does so in the room it was in.
        if (want > 0f) room = shape(RoomSize.entries.getOrElse(bits shr 8) { RoomSize.Room })
    }

    private fun shape(size: RoomSize): Shape = when (size) {
        RoomSize.Room -> Shape(0.2f, 0.45f, (8f / 1000f * rate).toInt(), 0.57f)
        RoomSize.Hall -> Shape(0.44f, 0.32f, (22f / 1000f * rate).toInt(), 0.6f)
        RoomSize.BigHall -> Shape(0.64f, 0.26f, (MAX_PRE_MS / 1000f * rate).toInt(), 0.62f)
    }

    /** Adds the room to a frame. False when it is off: the frame is as it came. */
    fun process(frame: FloatArray): Boolean {
        if (params.bits() != bits) read()
        if (mix != want) {
            mix = if (mix < want) min(mix + step, want) else max(mix - step, want)
            // Silent now: the next time it is turned on, nothing of this song is left in it.
            if (mix == 0f) plate.clear()
        }
        if (mix == 0f || frame.isEmpty()) return false
        val l = frame[0]
        val r = if (frame.size > 1) frame[1] else l
        plate.run((l + r) * 0.5f + NOT_DENORMAL, room)
        val dry = 1f - DRY_DIP * mix / MAX_WET
        if (frame.size == 1) {
            frame[0] = l * dry + mix * (plate.left + plate.right) * 0.5f
        } else {
            frame[0] = l * dry + mix * plate.left
            frame[1] = r * dry + mix * plate.right
        }
        return true
    }

    /** What makes a room sound its size. */
    private class Shape(
        /** What the loop keeps, taken twice in each half: how long it rings. */
        val decay: Float,
        /** How soon the highs die out: sooner in a small room. */
        val damping: Float,
        /** How long before the room answers, in frames. */
        val pre: Int,
        /** Its level, so that no room is louder than another. */
        val gain: Float,
    )

    /** A delay line: what went in `n` samples ago comes out. Its size is a power of two, so going round it is a mask. */
    private class Line(val len: Int, spare: Int = 0) {
        private val buf = FloatArray((len + spare + 1).let { n -> if (Integer.bitCount(n) == 1) n else Integer.highestOneBit(n) shl 1 })
        private val mask = buf.size - 1
        private var at = 0

        fun push(v: Float) {
            at = (at - 1) and mask
            buf[at] = v
        }

        /** [n] samples back, 0 being the last pushed. */
        fun get(n: Int): Float = buf[(at + n) and mask]

        /** Between two samples, for a length that drifts. */
        fun getFrac(n: Float): Float {
            val i = n.toInt()
            return lerp(get(i), get(i + 1), n - i)
        }

        /** A delay as long as the line. */
        fun last(): Float = get(len - 1)

        fun clear() = buf.fill(0f)
    }

    /** Smears what goes through without coloring it: an all-pass. */
    private class Diffuser(len: Int, spare: Int, private val g: Float) {
        val line = Line(len, spare)

        fun run(x: Float): Float = smear(x, line.last())

        /** [swing]: how much longer it is now, in samples. */
        fun runDrifting(x: Float, swing: Float): Float = smear(x, line.getFrac((line.len - 1) + swing))

        private fun smear(x: Float, delayed: Float): Float {
            val w = x - g * delayed
            line.push(w)
            return delayed + g * w
        }
    }

    /** One of the loop's two halves: its drifting all-pass, delay, second all-pass and delay. */
    private class Half(index: Int, len: (Int) -> Int, private val swing: Float, rate: Float) {
        private val drift = Diffuser(len(HALVES[index][0]), (swing * 2f).toInt() + 2, -0.7f)
        val first = Line(len(HALVES[index][1]))
        val second = Diffuser(len(HALVES[index][2]), 0, 0.5f)
        val last = Line(len(HALVES[index][3]))
        private var damped = 0f

        // The drift's sine, turned a little each frame (a quarter turn apart between the halves).
        private val turnSin = sin(2.0 * PI * DRIFT_HZ[index] / rate)
        private val turnCos = cos(2.0 * PI * DRIFT_HZ[index] / rate)
        private var s = if (index == 0) 0.0 else 1.0
        private var c = if (index == 0) 1.0 else 0.0

        fun run(x: Float, decay: Float, damping: Float) {
            val next = s * turnCos + c * turnSin
            c = c * turnCos - s * turnSin
            s = next
            // Read before it is pushed to, as [Line.last] is.
            val delayed = first.last()
            first.push(drift.runDrifting(x, swing * (1f + s.toFloat())))
            damped += (1f - damping) * (delayed - damped)
            last.push(second.run(damped * decay))
        }

        /** A place Dattorro reads the loop from: stages 1 and 3 are the delays, 2 the second all-pass. */
        fun stage(n: Int): Line = when (n) {
            1 -> first
            2 -> second.line
            else -> last
        }

        fun clear() {
            drift.line.clear()
            first.clear()
            second.line.clear()
            last.clear()
            damped = 0f
        }
    }

    private class Plate(rate: Float, private var room: Shape) {
        private val scale = rate / PLATE_RATE
        private fun len(n: Int): Int = (n * scale).roundToInt().coerceAtLeast(1)

        private val pre = Line((MAX_PRE_MS / 1000f * rate).toInt() + 1)

        /** The room it is changing to, [room] once it is there, and how far along that is. */
        private var next = room
        private var fade = 0f
        private val fadeStep = 1f / max(rate * RAMP_MS / 1000f, 1f)
        private var band = 0f
        private val diffusers = Array(DIFFUSERS.size) { Diffuser(len(DIFFUSERS[it]), 0, DIFFUSION[it]) }
        private val halves = Array(2) { Half(it, ::len, (DRIFT * scale).toFloat(), rate) }

        // Where each side is read from: the line, how far back and the sign, flattened.
        private val tapLine = Array(2) { side -> Array(TAPS[side].size) { t -> halves[TAPS[side][t][0]].stage(TAPS[side][t][1]) } }
        private val tapBack = Array(2) { side -> IntArray(TAPS[side].size) { t -> (TAPS[side][t][2] * scale).toInt() } }
        private val tapSign = Array(2) { side -> FloatArray(TAPS[side].size) { t -> TAPS[side][t][3].toFloat() } }

        // Each side's low cut: its last input and output.
        private val cutIn = FloatArray(2)
        private val cutOut = FloatArray(2)
        private val cutA = exp(-2.0 * PI * WET_LOW_CUT / rate).toFloat()

        /** What the room adds to each side, from [run]. */
        var left = 0f
            private set
        var right = 0f
            private set

        /** Another room fades in over [RAMP_MS], pre-delay and all; one asked for meanwhile waits its turn, so nothing ever jumps. */
        fun run(input: Float, want: Shape) {
            if (room !== next) {
                fade += fadeStep
                if (fade >= 1f) {
                    room = next
                    fade = 0f
                }
            } else if (room !== want) {
                next = want
            }
            val a = room
            val b = next
            val t = fade
            val decay = lerp(a.decay, b.decay, t)
            val damping = lerp(a.damping, b.damping, t)
            val gain = lerp(a.gain, b.gain, t)

            pre.push(input)
            band += BANDWIDTH * (lerp(pre.get(a.pre), pre.get(b.pre), t) - band)
            var x = band
            for (d in diffusers) x = d.run(x)
            // Each half takes the song and what the other half sent round last time.
            val back0 = halves[1].last.last() * decay
            val back1 = halves[0].last.last() * decay
            halves[0].run(x + back0, decay, damping)
            halves[1].run(x + back1, decay, damping)
            left = side(0) * gain
            right = side(1) * gain
        }

        private fun side(side: Int): Float {
            var o = 0f
            val lines = tapLine[side]
            val backs = tapBack[side]
            val signs = tapSign[side]
            for (i in lines.indices) o += signs[i] * lines[i].get(backs[i])
            // The cut would let the tail down into denormals again.
            cutOut[side] = cutA * (cutOut[side] + o - cutIn[side]) + NOT_DENORMAL
            cutIn[side] = o
            return cutOut[side]
        }

        fun clear() {
            pre.clear()
            band = 0f
            for (d in diffusers) d.line.clear()
            for (h in halves) h.clear()
            cutIn.fill(0f)
            cutOut.fill(0f)
            room = next
            fade = 0f
        }
    }

    internal companion object {
        /** The rate Dattorro gave the plate's lengths for, and those lengths, in samples. */
        private const val PLATE_RATE = 29_761.0
        private val DIFFUSERS = intArrayOf(142, 107, 379, 277)
        private val DIFFUSION = floatArrayOf(0.75f, 0.75f, 0.625f, 0.625f)
        private val HALVES = arrayOf(intArrayOf(672, 4453, 1800, 3720), intArrayOf(908, 4217, 2656, 3163))

        /** How far the drifting all-passes swing (samples at [PLATE_RATE]), and how fast (Hz): the two differ, so they don't drift together. */
        private const val DRIFT = 12.0
        private val DRIFT_HZ = doubleArrayOf(0.53, 0.71)

        /** Where each side is read from: half, stage, samples back, sign. */
        private val TAPS = arrayOf(
            arrayOf(
                intArrayOf(1, 1, 266, 1), intArrayOf(1, 1, 2974, 1), intArrayOf(1, 2, 1913, -1), intArrayOf(1, 3, 1996, 1),
                intArrayOf(0, 1, 1990, -1), intArrayOf(0, 2, 187, -1), intArrayOf(0, 3, 1066, -1),
            ),
            arrayOf(
                intArrayOf(0, 1, 353, 1), intArrayOf(0, 1, 3627, 1), intArrayOf(0, 2, 1228, -1), intArrayOf(0, 3, 2673, 1),
                intArrayOf(1, 1, 2111, -1), intArrayOf(1, 2, 335, -1), intArrayOf(1, 3, 121, -1),
            ),
        )

        /** A one-pole low-pass on what goes in: bright, but the harshest highs stay out. */
        private const val BANDWIDTH = 0.72f

        /** What the room adds loses what is below this, in Hz. */
        private const val WET_LOW_CUT = 180.0

        /** The longest pre-delay, a big hall's. */
        private const val MAX_PRE_MS = 38f

        /** Keeps a dying tail out of denormals, which are slow: far below hearing. */
        private const val NOT_DENORMAL = 1e-20f

        /** The reverb's level at 100%, and how far the song itself comes down there. The limiter catches what they add up to past full scale. */
        internal const val MAX_WET = 0.6f
        internal const val DRY_DIP = 0.25f

        /** How long turning it up or down takes, or changing the room: long enough to let a tail go without a click. */
        private const val RAMP_MS = 50f

        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}
