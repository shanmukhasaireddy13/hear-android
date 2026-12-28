package io.github.grapedjuice.ytmrs.player

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * A peak limiter, last before the sound leaves the app: what turns the music up would otherwise
 * take its peaks past full scale. It holds them at -1 dB and lets go over about 100 ms, as the
 * desktop app's does (`audio/limiter.rs`).
 *
 * It looks a couple of milliseconds ahead, so it is already turned down by the time a peak gets
 * out. For that it always holds back that much of the music, on or off: letting it go would move
 * the music in time, and that is a click. The frames held at the end come out with [drain], so as
 * many go out as came in.
 */
class Limiter(rate: Int, private val channels: Int) {
    /** How many frames it holds back. */
    val lookahead: Int = (rate.toLong() * LOOKAHEAD_MS / 1000).toInt().coerceAtLeast(2)

    /** The frames held back, interleaved, going round; [at] is the oldest and the next out. */
    private val delay = FloatArray(lookahead * channels)
    private var at = 0

    /** How many frames it holds now: [lookahead], but for a song's first ones. */
    var held = 0
        private set

    // The peaks of the frames held, in falling order from the oldest: the first is the loudest
    // still to come out. A ring made once, with room for one of each.
    private val peakAt = LongArray(lookahead + 1)
    private val peakOf = FloatArray(lookahead + 1)
    private var peakFirst = 0
    private var peaks = 0
    private var frames = 0L

    /** On for frames before this one: what was turned up is still held after that stops. */
    private var until = 0L
    internal var gain = 1f
        private set

    // Down within the lookahead: after it, less than 0.3% of the way is left.
    private val attack = 1f - exp(-6f / (lookahead - 1))
    private val release = 1f - exp(-1000f / (RELEASE_MS * rate.coerceAtLeast(1)))

    /** Off, with nothing turned down: frames only pass through, and their peaks are not kept (they are found again when it turns on). */
    var idle = true
        private set

    /**
     * Takes [frame] in and puts the one from [lookahead] frames ago in its place; false while it
     * holds too few to give one. [on]: this frame may be past full scale.
     */
    fun process(frame: FloatArray, on: Boolean): Boolean {
        if (on) until = frames + lookahead + 1
        if (idle) {
            if (frames >= until) return exchange(frame).also { frames++ }
            wake()
        }
        var peak = 0f
        for (c in 0 until channels) peak = max(peak, abs(frame[c]))
        val out = exchange(frame)
        if (out) turnDown(frame)
        settle(peak)
        return out
    }

    /** The next frame still held, once the music has ended; false when there is none. */
    fun drain(frame: FloatArray): Boolean {
        if (held == 0) return false
        val i = at * channels
        for (c in 0 until channels) frame[c] = delay[i + c]
        at = (at + 1) % lookahead
        held--
        if (idle) frames++ else {
            turnDown(frame)
            settle(0f)
        }
        return true
    }

    /** Lets go of what is held, unheard: the music jumped somewhere else. */
    fun drop() {
        at = 0
        held = 0
        peaks = 0
    }

    /**
     * Passes a whole block on while [idle], without looking at its samples: what is held goes
     * out, the block follows but for its last frames, and those are held. [input] must have more
     * than [lookahead] frames.
     */
    fun pass(input: ByteBuffer, output: ByteBuffer, float: Boolean) {
        for (k in 0 until held) {
            val i = (at + k) % lookahead * channels
            for (c in 0 until channels) Pcm.put(output, delay[i + c], float)
        }
        val size = channels * (if (float) 4 else 2)
        val count = input.remaining() / size
        val end = input.limit()
        input.limit(input.position() + (count - lookahead) * size)
        output.put(input)
        input.limit(end)
        for (i in delay.indices) delay[i] = Pcm.get(input, float)
        at = 0
        held = lookahead
        frames += count
    }

    private fun exchange(frame: FloatArray): Boolean {
        if (held < lookahead) {
            val i = (at + held) % lookahead * channels
            for (c in 0 until channels) delay[i + c] = frame[c]
            held++
            return false
        }
        val i = at * channels
        for (c in 0 until channels) {
            val out = delay[i + c]
            delay[i + c] = frame[c]
            frame[c] = out
        }
        at = (at + 1) % lookahead
        return true
    }

    private fun turnDown(frame: FloatArray) {
        for (c in 0 until channels) frame[c] = (frame[c] * gain).coerceIn(-1f, 1f)
    }

    /** After a frame with [peak]: what the next one out is turned down by. */
    private fun settle(peak: Float) {
        push(frames, peak)
        while (peaks > 0 && peakAt[peakFirst] + lookahead <= frames) {
            peakFirst = (peakFirst + 1) % peakAt.size
            peaks--
        }
        frames++
        val loudest = if (peaks > 0) peakOf[peakFirst] else 0f
        val active = frames < until
        val want = if (active && loudest > CEILING) CEILING / loudest else 1f
        val next = gain + (want - gain) * (if (want < gain) attack else release)
        // Letting go, a float stops a hair short of 1, where a step no longer moves it: from there it is 1.
        gain = if (want == 1f && next == gain) 1f else next
        if (!active && gain == 1f) {
            idle = true
            peaks = 0
        }
    }

    private fun push(frame: Long, peak: Float) {
        while (peaks > 0 && peakOf[(peakFirst + peaks - 1) % peakOf.size] <= peak) peaks--
        val i = (peakFirst + peaks) % peakOf.size
        peakAt[i] = frame
        peakOf[i] = peak
        peaks++
    }

    /** Turned on: the peaks of what it holds, as if they had been kept all along. */
    private fun wake() {
        idle = false
        peaks = 0
        for (k in 0 until held) {
            val i = (at + k) % lookahead * channels
            var peak = 0f
            for (c in 0 until channels) peak = max(peak, abs(delay[i + c]))
            push(frames - held + k, peak)
        }
    }

    companion object {
        /** Peaks are held here: -1 dBFS, leaving room for the phone's own resampling. */
        const val CEILING = 0.891f

        /** How far ahead it looks, in ms, which is also how much it holds back. */
        const val LOOKAHEAD_MS = 2

        /** How quickly it lets go once the peaks have passed. */
        private const val RELEASE_MS = 100f
    }
}
