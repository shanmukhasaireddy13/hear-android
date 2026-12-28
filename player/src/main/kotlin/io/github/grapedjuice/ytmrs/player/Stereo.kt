package io.github.grapedjuice.ytmrs.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How much of the other ear's sound each ear gets, as from a pair of speakers in front of you:
 * the low-pass's cut-off ([hz]) and how far below its own side the other side's bass comes in
 * ([db]). Saved by [key], the desktop's.
 */
enum class Crossfeed(val key: String, internal val hz: Double, internal val db: Double) {
    Off("off", 0.0, 0.0),
    Light("light", 650.0, 9.5),
    Medium("medium", 700.0, 6.0),
    Strong("strong", 700.0, 4.5);

    companion object {
        fun fromKey(key: String?): Crossfeed = entries.firstOrNull { it.key == key } ?: Off
    }
}

/** What the UI wants of the two sides, read by the playback thread. One number, so a frame never sees half a change; 0 is neutral. */
class StereoParams {
    @Volatile private var bits = 0

    /** [balance]: -100 (all left) to 100 (all right). */
    fun set(crossfeed: Crossfeed, mono: Boolean, balance: Int) {
        bits = crossfeed.ordinal or (if (mono) 1 shl 8 else 0) or ((balance.coerceIn(-100, 100) and 0xff) shl 16)
    }

    internal fun bits(): Int = bits

    internal companion object {
        fun crossfeed(bits: Int): Crossfeed = Crossfeed.entries.getOrElse(bits and 0xff) { Crossfeed.Off }
        fun mono(bits: Int): Boolean = bits shr 8 and 1 == 1
        fun balance(bits: Int): Int = (bits shr 16).toByte().toInt()
    }
}

/**
 * Headphone crossfeed, mono and left/right balance, after the equalizer and the reverb, as the
 * desktop app has them (`audio/stereo.rs`). Changes glide over [RAMP_MS] rather than jump, and
 * with everything neutral it is [idle]. Only the front pair of a surround stream is touched, and
 * a stream of one channel not at all.
 */
class Stereo(private val params: StereoParams, rate: Int) {
    private val rate = rate.coerceAtLeast(1).toDouble()

    /** How far a glide moves per frame, of the whole way. */
    private val step = 1f / (rate * RAMP_MS / 1000f).coerceAtLeast(1f)
    private var bits = 0

    /** The crossfeed the filters are set to, which changes once its mix is down to 0. */
    internal var crossfeed = Crossfeed.Off
        private set

    // The filters: each side a high shelf of itself plus a low-pass of the other side, which also
    // runs it a little behind (~0.2 ms), as from a speaker further away. Scaled so bass in the
    // middle stays as loud.
    private var a0Lo = 0.0
    private var b1Lo = 0.0
    private var a0Hi = 0.0
    private var a1Hi = 0.0
    private var b1Hi = 0.0
    private var gain = 0.0

    // Per side: the low-pass's last output, the shelf's, and the shelf's last input.
    private var loL = 0.0
    private var loR = 0.0
    private var hiL = 0.0
    private var hiR = 0.0
    private var lastL = 0.0
    private var lastR = 0.0

    // How much of each the frame gets now, gliding to what is wanted. The balance glides as [pan],
    // so it holds the level partway too.
    internal var mix = 0f
        private set
    internal var mono = 0f
        private set
    internal var pan = 0f
        private set
    internal var left = 1f
        private set
    internal var right = 1f
        private set
    private var rest = false

    init {
        // A stream opened mid-song starts at the settings, not gliding to them.
        bits = params.bits()
        setCrossfeed()
        mix = wantMix()
        mono = wantMono()
        pan = wantPan()
        setBalance()
        rest = atRest()
    }

    /** Neutral and done, with no new setting waiting: frames need not come here. */
    val idle: Boolean get() = rest && params.bits() == bits

    /** Whether this can take a peak past where it was: crossfeed's shelf can on a sudden swing, and the balance's near side does. */
    val boosts: Boolean get() = !rest && (mix > 0f || pan != 0f)

    // A new crossfeed waits for the old one's mix to go down; on mono it has nothing to do.
    private fun wantMix(): Float = if (crossfeed != Crossfeed.Off && crossfeed == StereoParams.crossfeed(bits) && !StereoParams.mono(bits)) 1f else 0f
    private fun wantMono(): Float = if (StereoParams.mono(bits)) 1f else 0f
    private fun wantPan(): Float = StereoParams.balance(bits) / 100f
    private fun atRest() = bits == 0 && crossfeed == Crossfeed.Off && mono == 0f && pan == 0f

    private fun setCrossfeed() {
        crossfeed = StereoParams.crossfeed(bits)
        clear()
        if (crossfeed == Crossfeed.Off) return
        val loDb = crossfeed.db * -5.0 / 6.0 - 3.0
        val hiDb = crossfeed.db / 6.0 - 3.0
        val gLo = 10.0.pow(loDb / 20.0)
        val gHi = 1.0 - 10.0.pow(hiDb / 20.0)
        val cutHi = crossfeed.hz * 2.0.pow((loDb - 20.0 * log10(gHi)) / 12.0)
        val xLo = exp(-2.0 * PI * crossfeed.hz / rate)
        val xHi = exp(-2.0 * PI * cutHi / rate)
        a0Lo = gLo * (1.0 - xLo)
        b1Lo = xLo
        a0Hi = 1.0 - gHi * (1.0 - xHi)
        a1Hi = -xHi
        b1Hi = xHi
        gain = 1.0 / (1.0 - gHi + gLo)
    }

    private fun clear() {
        loL = 0.0
        loR = 0.0
        hiL = 0.0
        hiR = 0.0
        lastL = 0.0
        lastR = 0.0
    }

    /**
     * Each side's gain at [pan]. Constant power, so the music stays as loud as it was, scaled so
     * the center is unity: the side it is turned toward goes up to +3 dB as the other fades out,
     * which suits an ear that hears less (the limiter keeps that from clipping).
     */
    private fun setBalance() {
        if (pan == 0f) {
            left = 1f
            right = 1f
            return
        }
        val t = (pan.coerceIn(-1f, 1f) + 1f) * (PI / 4).toFloat()
        left = (SQRT_2 * cos(t)).coerceAtLeast(0f)
        right = if (pan == -1f) 0f else SQRT_2 * sin(t)
        if (pan == 1f) left = 0f
    }

    private fun toward(v: Float, to: Float, by: Float): Float = if (abs(to - v) <= by) to else if (to > v) v + by else v - by

    private fun glide() {
        if (mix == 0f && crossfeed != StereoParams.crossfeed(bits)) setCrossfeed()
        mix = toward(mix, wantMix(), step)
        mono = toward(mono, wantMono(), step)
        val to = wantPan()
        if (pan != to) {
            // All the way across in one ramp's time.
            pan = toward(pan, to, step * 2f)
            setBalance()
        }
        // Fresh for when it comes back up.
        if (mix == 0f) clear()
        rest = atRest()
    }

    /** One frame, front left and right first. */
    fun process(frame: FloatArray) {
        val now = params.bits()
        if (now != bits) {
            bits = now
            rest = false
        }
        if (rest || frame.size < 2) return
        glide()
        var l = frame[0]
        var r = frame[1]
        if (mix > 0f) {
            val inL = l.toDouble()
            val inR = r.toDouble()
            loL = quiet(a0Lo * inL + b1Lo * loL)
            loR = quiet(a0Lo * inR + b1Lo * loR)
            hiL = quiet(a0Hi * inL + a1Hi * lastL + b1Hi * hiL)
            hiR = quiet(a0Hi * inR + a1Hi * lastR + b1Hi * hiR)
            lastL = inL
            lastR = inR
            val wetL = ((hiL + loR) * gain).toFloat()
            val wetR = ((hiR + loL) * gain).toFloat()
            l += mix * (wetL - l)
            r += mix * (wetR - r)
        }
        if (mono > 0f) {
            val mid = (l + r) / 2f
            // Settled, exactly the same in each: the glide's sum rounds each its own way.
            if (mono == 1f) {
                l = mid
                r = mid
            } else {
                l += mono * (mid - l)
                r += mono * (mid - r)
            }
        }
        frame[0] = l * left
        frame[1] = r * right
    }

    /** Silence (a pause) would otherwise ring the filters down into denormals, which are slow. */
    private fun quiet(v: Double): Double = if (abs(v) < 1e-20) 0.0 else v

    private companion object {
        /** How long a change takes: long enough not to click, short enough to feel at once. */
        const val RAMP_MS = 20f
        val SQRT_2 = sqrt(2f)
    }
}
