package io.github.grapedjuice.ytmrs.player

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * The 10-band graphic equalizer's math, the same as the desktop app's (`audio/eq.rs`): peaking
 * filters an octave apart, each band's own gain picked so the curve they make together meets
 * every slider, and how far to turn everything down so the curve's loudest point stays under
 * full scale. Pure, so it is tested without a player.
 */
object EqMath {
    /** Band centers in Hz, an octave apart. */
    val BANDS = floatArrayOf(31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    const val COUNT = 10
    const val MAX_DB = 12f

    /** Ready-made curves, in band order. Their names are the UI's (by [Preset]). */
    enum class Preset(val gains: FloatArray) {
        Flat(FloatArray(COUNT)),
        BassBoost(floatArrayOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f)),
        TrebleBoost(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0.5f, 2f, 4f, 5f, 6f)),
        Vocal(floatArrayOf(-2f, -2f, -1f, 0f, 2f, 3f, 3f, 2f, 0f, -1f)),
        Rock(floatArrayOf(4f, 3f, 2f, 0f, -1f, -1f, 1f, 2f, 3f, 4f)),
        Pop(floatArrayOf(-1f, 1f, 2f, 3f, 2f, 0f, -1f, -1f, 1f, 1f)),
        Electronic(floatArrayOf(5f, 4f, 1f, 0f, -2f, 0f, 1f, 2f, 4f, 5f)),
        Acoustic(floatArrayOf(3f, 3f, 2f, 1f, 1f, 1f, 2f, 3f, 2f, 2f)),
        Classical(floatArrayOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, 1f, 2f, 3f)),

        /** Ears lose bass and treble first as it gets quieter: this puts them back. */
        LateNight(floatArrayOf(5f, 4f, 2f, 0f, 0f, 0f, 0f, 1f, 3f, 4f)),
    }

    /** The preset these gains are, if any. */
    fun presetOf(gains: FloatArray): Preset? = Preset.entries.firstOrNull { it.gains.contentEquals(gains) }

    /**
     * About 1.4 octaves wide. Neighbors overlap, which [fit] makes up for: wider and the curve
     * cannot zigzag between neighbors, narrower and it ripples between bands.
     */
    private const val Q = 1.0

    /** Normalized biquad coefficients (a0 = 1). */
    class Coefs(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        /** |H|² at the frequency [phi] is of, in the form that stays accurate down low. */
        fun power(phi: Double): Double {
            fun half(b0: Double, b1: Double, b2: Double) = (b0 + b1 + b2).pow(2) - phi * (b0 * b1 + b1 * b2 + 4.0 * b0 * b2) + phi * phi * b0 * b2
            return half(b0, b1, b2) / half(1.0, a1, a2)
        }
    }

    val IDENTITY = Coefs(1.0, 0.0, 0.0, 0.0, 0.0)

    /** How many bands this rate holds: one at or above 0.45 × the rate would go unstable. */
    fun bandsAt(rate: Double): Int = BANDS.count { it.toDouble() < rate * 0.45 }

    /** The peaking filter for band [i] at [db] (the Audio EQ Cookbook's, in its width-in-octaves form). */
    fun design(i: Int, db: Float, rate: Double): Coefs {
        if (i >= bandsAt(rate)) return IDENTITY
        val a = 10.0.pow(db.toDouble() / 40.0)
        val w0 = 2.0 * PI * BANDS[i].toDouble() / rate
        val s = sin(w0)
        val c = cos(w0)
        // Widens the bands near the top, which come out squeezed otherwise and leave a dip between 8 and 16 kHz.
        val alpha = s * sinh(asinh(1.0 / (2.0 * Q)) * w0 / s)
        val a0 = 1.0 + alpha / a
        return Coefs((1.0 + alpha * a) / a0, -2.0 * c / a0, (1.0 - alpha * a) / a0, -2.0 * c / a0, (1.0 - alpha / a) / a0)
    }

    fun designAll(gains: FloatArray, rate: Double): Array<Coefs> = Array(COUNT) { design(it, gains[it], rate) }

    /** 4 sin²(w/2) at [f] Hz, which is all [Coefs.power] needs of the frequency. */
    fun phi(f: Double, rate: Double): Double {
        val s = sin(PI * f / rate)
        return 4.0 * s * s
    }

    /** The curve these filters make together at [f] Hz, in dB. */
    fun curveDb(coefs: Array<Coefs>, f: Double, rate: Double): Double {
        val p = phi(f, rate)
        var product = 1.0
        for (c in coefs) product *= c.power(p)
        return 10.0 * log10(product)
    }

    /**
     * The gain each band gets of its own. Neighbors spill into each other, so setting each to
     * its slider would land the curve off the sliders; these are picked so the curve meets every
     * slider, and halfway between two lies about halfway between them (least squares).
     */
    fun fit(sliders: FloatArray, rate: Double): FloatArray {
        val prototypeDb = 17.0
        // Meeting the sliders counts for more than the points between them.
        val sliderWeight = 30.0
        // A sharp swing, like -12 between two +12s, takes a band about 27 dB of its own.
        val cap = 3.0 * MAX_DB
        val n = bandsAt(rate)
        if (sliders.all { it == 0f } || n == 0) return FloatArray(COUNT)
        // Each band's center, and the point halfway (on a log scale) to the next.
        fun point(k: Int): Pair<Double, Double> {
            val i = k / 2
            val j = (k + 1) / 2
            return sqrt(BANDS[i].toDouble() * BANDS[j].toDouble()) to (sliders[i] + sliders[j]).toDouble() / 2.0
        }
        // How much a band moves the curve per dB of its own gain is measured at a typical gain
        // first, then again at about the gain it came out with, twice: the shape changes a little.
        val at = DoubleArray(COUNT) { prototypeDb }
        val out = FloatArray(COUNT)
        repeat(3) {
            // The normal equations (BᵀB) x = Bᵀt, B being the per-dB effects.
            val a = Array(COUNT) { DoubleArray(COUNT) }
            val b = DoubleArray(COUNT)
            val coefs = Array(COUNT) { m -> design(m, at[m].toFloat(), rate) }
            for (k in 0 until 2 * n - 1) {
                val (f, t) = point(k)
                val w = if (k % 2 == 0) sliderWeight else 1.0
                val p = phi(f, rate)
                val row = DoubleArray(COUNT) { m -> if (m < n) 10.0 * log10(coefs[m].power(p)) / at[m] else 0.0 }
                for (i in 0 until n) {
                    b[i] += w * row[i] * t
                    for (j in 0 until n) a[i][j] += w * row[i] * row[j]
                }
            }
            val x = solve(a, b, n)
            for (m in 0 until n) {
                out[m] = x[m].coerceIn(-cap, cap).toFloat()
                // Cuts are boosts mirrored, so the shape only depends on how big the gain is.
                at[m] = abs(x[m]).coerceIn(1.0, cap)
            }
        }
        return out
    }

    /** `a x = b` for the first [n] rows, by elimination with partial pivoting. */
    private fun solve(a: Array<DoubleArray>, b: DoubleArray, n: Int): DoubleArray {
        for (c in 0 until n) {
            var p = c
            for (i in c + 1 until n) if (abs(a[i][c]) >= abs(a[p][c])) p = i
            val ta = a[c]; a[c] = a[p]; a[p] = ta
            val tb = b[c]; b[c] = b[p]; b[p] = tb
            for (r in c + 1 until n) {
                val k = a[r][c] / a[c][c]
                for (j in c until n) a[r][j] -= k * a[c][j]
                b[r] -= k * b[c]
            }
        }
        val x = DoubleArray(COUNT)
        for (c in n - 1 downTo 0) {
            var sum = 0.0
            for (j in c + 1 until n) sum += a[c][j] * x[j]
            x[c] = (b[c] - sum) / a[c][c]
        }
        return x
    }

    /** The curve the sliders make, in dB by frequency (at 48 kHz; it barely differs at 44.1). */
    fun response(sliders: FloatArray): (Float) -> Float {
        val coefs = designAll(fit(sliders, 48_000.0), 48_000.0)
        return { f -> curveDb(coefs, f.toDouble(), 48_000.0).toFloat() }
    }

    /**
     * How far to turn everything down at [rate] so the loudest point of the curve the filters
     * at [gains] make stays under 0 dB, for a steady tone. (Sudden sounds can still ring a
     * little past it.)
     */
    fun headroomDb(gains: FloatArray, rate: Double): Float {
        val coefs = designAll(gains, rate)
        fun db(f: Double) = curveDb(coefs, f, rate)
        // ~1/20 octave apart from 10 Hz to Nyquist, then each rise found to its top between its
        // neighbors: near Nyquist a band can peak sharper than the spacing.
        val grid = DoubleArray(241) { k -> 10.0 * (rate / 20.0).pow(k / 240.0) }
        fun around(k: Int): Double {
            var lo = grid[max(k - 1, 0)]
            var hi = grid[min(k + 1, 240)]
            repeat(40) {
                val a = lo + (hi - lo) / 3.0
                val b = hi - (hi - lo) / 3.0
                if (db(a) < db(b)) lo = a else hi = b
            }
            return max(db(lo), db(grid[k]))
        }
        val dbs = DoubleArray(241) { db(grid[it]) }
        var peak = max(db(0.0), 0.0)
        for (k in 0..240) {
            peak = max(peak, dbs[k])
            // Rising into it on the left, so a flat stretch is searched once, not at every point.
            if ((k == 0 || dbs[k - 1] < dbs[k]) && (k == 240 || dbs[k + 1] <= dbs[k])) peak = max(peak, around(k))
        }
        // A little over, to be safe.
        return if (peak > 0.0) -(peak + 0.1).toFloat() else 0f
    }

    /** Ten comma-separated dB values (how the bands are saved), or null when the text is not that. */
    fun parseGains(text: String?): List<Float>? {
        val parts = text?.split(',') ?: return null
        if (parts.size != COUNT) return null
        val g = parts.map { it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() } ?: return null }
        return g.map { it.coerceIn(-MAX_DB, MAX_DB) }
    }

    /** [a] to [b] by [t], landing on [b] exactly. */
    fun lerp(a: Float, b: Float, t: Float): Float = if (t >= 1f) b else a + (b - a) * t

    /** A band's slider value from a drag: half-dB steps within ±[MAX_DB]. */
    fun snap(db: Float): Float = ((db * 2f).roundToInt() / 2f).coerceIn(-MAX_DB, MAX_DB)
}

/** What the UI wants, read by the playback thread without a lock. */
class EqParams {
    @Volatile private var on = false
    private val gains = AtomicIntegerArray(EqMath.COUNT)

    /** Turn everything down by the curve's highest boost. */
    @Volatile private var noClip = false

    /** Bumped after the rest is written, for the playback thread to notice. */
    private val version = AtomicInteger()

    init {
        for (i in 0 until EqMath.COUNT) gains.set(i, 0f.toRawBits())
    }

    fun set(on: Boolean, gains: FloatArray, noClip: Boolean) {
        this.on = on
        for (i in 0 until EqMath.COUNT) this.gains.set(i, (gains.getOrNull(i) ?: 0f).coerceIn(-EqMath.MAX_DB, EqMath.MAX_DB).toRawBits())
        this.noClip = noClip
        version.incrementAndGet()
    }

    internal fun version(): Int = version.get()
    internal fun on(): Boolean = on
    internal fun noClip(): Boolean = noClip
    internal fun gain(i: Int): Float = Float.fromBits(gains.get(i))
}

/**
 * The equalizer itself, owned by the playback thread: one sample at a time, interleaved,
 * channel 0 first. Gains glide to new settings rather than jump, so moving a slider does not
 * click, and with every band at 0 dB the samples pass through untouched.
 */
class Eq(private val params: EqParams, rate: Int, channels: Int) {
    private val rate = rate.coerceAtLeast(1).toDouble()

    /** Frames per block. */
    internal val block: Int = (rate / BLOCKS_PER_SEC).roundToInt().coerceAtLeast(1)
    private var seen = 0

    // A change glides from `from` to `target`, `step` of `steps` blocks along: the level goes
    // down to `floor` over the first `down`, the filters move over the next `moving`, then after
    // SETTLE the level goes up to `targetPre`.
    private var from = FloatArray(EqMath.COUNT)
    private var fromPre = 0f
    private var target = FloatArray(EqMath.COUNT)
    private var targetPre = 0f
    private var floor = 0f
    private var down = 0
    private var moving = 0
    internal var step = 0
        private set
    internal var steps = 0
        private set
    internal val gains = FloatArray(EqMath.COUNT)
    internal var pre = 0f
        private set

    /** [pre] as a factor, which it ramps to by [preRamp] a frame over a block: a step per block would buzz. */
    private var preGain = 1.0
    private var preRamp = 0.0
    private val coefs = Array(EqMath.COUNT) { EqMath.IDENTITY }

    /** Per channel, per band: the filter's two delays. */
    private val state = Array(channels.coerceAtLeast(1)) { DoubleArray(EqMath.COUNT * 2) }
    private var frame = 0

    /** False while every gain is 0 dB and the filters have rung out: samples pass as they are. */
    var active = false
        private set

    /** Not [active], with no new setting waiting: samples need not come here. */
    val idle: Boolean get() = !active && params.version() == seen

    init {
        // A stream opened mid-song starts at the settings, not gliding up to them.
        read()
        step = steps
        target.copyInto(gains)
        pre = targetPre
        preGain = 10.0.pow(pre / 20.0)
        for (i in 0 until EqMath.COUNT) coefs[i] = EqMath.design(i, gains[i], this.rate)
        active = gains.any { it != 0f } || pre != 0f
    }

    /** Takes the settings, and starts gliding to them from wherever things are now. */
    private fun read() {
        seen = params.version()
        val on = params.on()
        val sliders = FloatArray(EqMath.COUNT) { if (on) params.gain(it) else 0f }
        // Turning it off still glides with room made, back up to flat's 0 dB.
        val noClip = params.noClip()
        target = EqMath.fit(sliders, rate)
        targetPre = if (noClip) EqMath.headroomDb(target, rate) else 0f
        from = gains.copyOf()
        fromPre = pre
        var far = 0f
        for (i in 0 until EqMath.COUNT) far = max(far, abs(target[i] - from[i]))
        floor = min(fromPre, targetPre)
        if (noClip) {
            // Partway, the curve can peak higher than at either end, so the level makes room
            // for the loudest of a few points along the way, and for how far filters on the
            // move throw a low tone past it.
            var room = targetPre
            for (k in 1 until 8) {
                val mid = FloatArray(EqMath.COUNT) { EqMath.lerp(from[it], target[it], k / 8f) }
                room = min(room, EqMath.headroomDb(mid, rate))
            }
            room -= min(far * 0.06f, 1f)
            // Taken from what is needed, not from where the level is, so a drag restarting
            // this every few blocks does not sink it further each time.
            floor = min(floor, room)
        }
        fun stepsFor(db: Float) = ceil(db / STEP_DB).toInt().coerceAtLeast(0)
        down = stepsFor(fromPre - floor)
        moving = ceil(far / MOVE_DB).toInt()
        step = 0
        steps = down + moving + SETTLE + stepsFor(targetPre - floor)
    }

    /** How far along the stretch of [len] blocks starting after [start] this is. */
    private fun along(start: Int, len: Int): Float =
        if (step >= start + len) 1f else (step - start).coerceAtLeast(0).toFloat() / len.coerceAtLeast(1)

    /** Once a block: take new settings, and move everything a step towards them. */
    private fun update() {
        // The last block's ramp has arrived; land on it exactly.
        if (preRamp != 0.0) {
            preGain = 10.0.pow(pre / 20.0)
            preRamp = 0.0
        }
        if (params.version() != seen) read()
        if (step < steps) {
            step++
            val t = along(down, moving)
            for (i in 0 until EqMath.COUNT) {
                val g = EqMath.lerp(from[i], target[i], t)
                if (g != gains[i]) {
                    gains[i] = g
                    coefs[i] = EqMath.design(i, g, rate)
                }
            }
            // The level is down to the floor before the filters move and stays there until
            // they are done and rung out, so there is room for the curve all the way.
            val p = if (step <= down) {
                EqMath.lerp(fromPre, floor, along(0, down))
            } else {
                EqMath.lerp(floor, targetPre, along(down + moving + SETTLE, steps - down - moving - SETTLE))
            }
            if (p != pre) {
                pre = p
                preRamp = (10.0.pow(p / 20.0) - preGain) / block
            }
            active = true
        }
        if (active) {
            // Silence (a pause) would otherwise ring the delays down into denormals, which are slow.
            var ringing = false
            for (ch in state) {
                for (k in ch.indices) {
                    val d = abs(ch[k])
                    if (d < 1e-20) ch[k] = 0.0
                    if (d > 1e-9) ringing = true
                }
            }
            // Flat filters let the delays die away on their own; once they have, skip it all.
            if (!ringing && step == steps && pre == 0f && preRamp == 0.0 && gains.all { it == 0f }) {
                active = false
                for (ch in state) ch.fill(0.0)
            }
        }
    }

    /** One sample for [channel] (samples come interleaved, channel 0 first). */
    fun process(s: Float, channel: Int): Float {
        if (channel == 0) {
            if (frame % block == 0) update()
            frame++
            preGain += preRamp
        }
        if (!active) return s
        val d = state.getOrNull(channel) ?: return s
        var x = s.toDouble() * preGain
        for (i in 0 until EqMath.COUNT) {
            val k = i * 2
            // A flat band that has rung out would hand `x` back as it is.
            if (gains[i] == 0f && d[k] == 0.0 && d[k + 1] == 0.0) continue
            val c = coefs[i]
            // Transposed direct form II.
            val y = c.b0 * x + d[k]
            d[k] = c.b1 * x - c.a1 * y + d[k + 1]
            d[k + 1] = c.b2 * x - c.a2 * y
            x = y
        }
        // A broken sample would stay in the delays for good: start them over.
        val y = x.toFloat()
        if (!y.isFinite()) {
            d.fill(0.0)
            return 0f
        }
        return y
    }

    private companion object {
        /** Settings are looked at, and gains moved, this many times a second. */
        const val BLOCKS_PER_SEC = 1500.0

        /** How far the level moves per block at most: 12 dB takes ~30 ms, quick but without a click. */
        const val STEP_DB = 0.25f

        /** How far a band moves per block at most: 12 dB takes ~160 ms. */
        const val MOVE_DB = 0.05f

        /** Blocks (~50 ms) the level waits after the filters move, for them to ring out. */
        const val SETTLE = 75
    }
}
