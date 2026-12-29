package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.fail
import kotlin.math.abs

/**
 * What the desktop app's own code gives for many inputs: `fixtures/lyrics-motion.json`, blocks of cases with how
 * far off a value may be. Times are seconds, places dp, y goes down.
 */
internal object MotionCases {
    private val blocks: JsonObject by lazy {
        val text = MotionCases::class.java.getResourceAsStream("/fixtures/lyrics-motion.json")!!.bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonObject
    }

    /** Runs [check] on every case of [block], then fails with all that was off, each with its case and both values. */
    fun each(block: String, check: MotionCase.() -> Unit) {
        val of = blocks.getValue(block).jsonObject
        val cases = of.getValue("cases").jsonArray
        val tolerance = of.getValue("tolerance").jsonPrimitive.double
        val wrong = ArrayList<String>()
        if (cases.isEmpty()) wrong += "$block: no cases"
        cases.forEachIndexed { i, case -> MotionCase(block, i, case.jsonObject, tolerance, wrong).check() }
        report(wrong)
    }

    /** Checks these numbers of the default look against the desktop's. */
    fun constants(vararg ours: Pair<String, Number>) {
        val theirs = blocks.getValue("constants").jsonObject
        val wrong = ArrayList<String>()
        for ((name, value) in ours) {
            val expected = theirs.getValue(name).jsonPrimitive.double
            if (abs(expected - value.toDouble()) > 1e-6) wrong += "constants: $name: expected $expected, was $value"
        }
        report(wrong)
    }

    private fun report(wrong: List<String>) {
        if (wrong.isEmpty()) return
        val more = if (wrong.size > SHOWN) "\n... and ${wrong.size - SHOWN} more" else ""
        fail("${wrong.size} off\n" + wrong.take(SHOWN).joinToString("\n") + more)
    }

    private const val SHOWN = 25
}

/** A case of [block]: its values by name, and checks that write down what is off instead of stopping there. */
internal class MotionCase(
    private val block: String, private val index: Int, val json: JsonObject, private val tolerance: Double, private val wrong: MutableList<String>,
) {
    fun has(name: String): Boolean = json[name].let { it != null && it != JsonNull }
    fun double(name: String): Double = json.getValue(name).jsonPrimitive.double
    fun float(name: String): Float = double(name).toFloat()
    fun int(name: String): Int = json.getValue(name).jsonPrimitive.int
    fun flag(name: String): Boolean = json.getValue(name).jsonPrimitive.boolean
    fun list(name: String): JsonArray = json.getValue(name).jsonArray

    fun same(what: String, expected: Double, actual: Double, within: Double = tolerance) {
        // Written so that a NaN is off too.
        if (!(abs(expected - actual) <= within)) off(what, expected, actual)
    }

    fun same(what: String, expected: Float, actual: Float, within: Double = tolerance) = same(what, expected.toDouble(), actual.toDouble(), within)

    fun <T> equal(what: String, expected: T, actual: T) {
        if (expected != actual) off(what, expected, actual)
    }

    private fun off(what: String, expected: Any?, actual: Any?) {
        val name = json["name"]?.jsonPrimitive?.content?.let { " ($it)" }.orEmpty()
        wrong += "$block, case $index$name: $what: expected $expected, was $actual, in ${json.toString().take(240)}"
    }
}

internal fun JsonObject.number(name: String): Double = getValue(name).jsonPrimitive.double
internal fun JsonArray.doubles(): List<Double> = map { it.jsonPrimitive.double }
internal fun JsonArray.floats(): FloatArray = FloatArray(size) { this[it].jsonPrimitive.double.toFloat() }
internal fun JsonArray.ints(): List<Int> = map { it.jsonPrimitive.int }
