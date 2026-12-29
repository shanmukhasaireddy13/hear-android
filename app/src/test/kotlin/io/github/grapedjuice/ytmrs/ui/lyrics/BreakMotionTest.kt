package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class BreakMotionTest {
    /**
     * Against `smooth`. The desktop itself goes in steps of 1/128 and 1/8, only so that it can keep its pictures of
     * the note: `desktop` in the cases is left out.
     */
    @Test
    fun theNoteFillsAsOnTheDesktop() = MotionCases.each("note") {
        val light = LineLight()
        light.t = double("e")
        light.selected = !has("sinceExit")
        light.on = light.selected && light.t >= 0.0
        if (has("sinceExit")) light.exitFor = double("sinceExit")
        val look = NoteLook()
        noteLook(light, double("dur"), look)
        same("opacity", float("alpha"), look.opacity)
        if (has("smooth")) {
            val smooth = json.getValue("smooth").jsonObject
            same("travel", smooth.number("travel"), look.travel.toDouble())
            same("flatten", smooth.number("flatten"), look.flatten.toDouble())
            same("morph", smooth.number("morph"), look.morph.toDouble())
        }
    }

    @Test
    fun theWaveIsTheDesktops() = MotionCases.each("waveY") {
        val look = NoteLook()
        look.morph = float("morph")
        look.flatten = float("flatten")
        val still = FloatArray(18)
        noteWave(look, still)
        look.travel = float("travel")
        val moved = FloatArray(18)
        noteWave(look, moved)
        val y = list("y").doubles()
        val edge = list("edge").doubles()
        list("x").doubles().forEachIndexed { i, x ->
            same("y at $x", y[i], heightAt(still, x))
            // With the solid part under it.
            same("edge at $x", edge[i], min(heightAt(moved, x), SOLID + look.travel))
        }
    }

    /** The y of the wave at [x], as its curves are drawn. */
    private fun heightAt(wave: FloatArray, x: Double): Double {
        val from = (0 until 4).firstOrNull { x <= wave[4 * it + 4] } ?: 3
        val a = wave[4 * from].toDouble()
        val c = wave[4 * from + 2].toDouble()
        val b = wave[4 * from + 4].toDouble()
        val square = a - 2 * c + b
        val linear = 2 * (c - a)
        val root = sqrt(max(linear * linear - 4 * square * (a - x), 0.0))
        val one = (root - linear) / (2 * square)
        val at = when {
            square == 0.0 -> (x - a) / linear
            one in 0.0..1.0 -> one
            else -> (-linear - root) / (2 * square)
        }
        val t = at.coerceIn(0.0, 1.0)
        return (1 - t) * (1 - t) * wave[4 * from + 1] + 2 * (1 - t) * t * wave[4 * from + 3] + t * t * wave[4 * from + 5]
    }

    private companion object {
        /** All below this is filled, in the note's units, before its travel. */
        const val SOLID = 3.9
    }
}
