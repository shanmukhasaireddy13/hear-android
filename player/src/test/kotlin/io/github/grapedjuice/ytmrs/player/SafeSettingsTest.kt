package io.github.grapedjuice.ytmrs.player

import android.content.SharedPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Settings that hand out what they hold as Android does: of another kind than asked for, it throws. */
private class Raw(private val held: Map<String, Any>) : SharedPreferences {
    private inline fun <reified T> get(key: String?, default: T): T = held[key]?.let { it as T } ?: default

    override fun getAll(): MutableMap<String, *> = held.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = get(key, defValue)

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = held[key]?.let { it as MutableSet<String> } ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = get(key, defValue)
    override fun getLong(key: String?, defValue: Long): Long = get(key, defValue)
    override fun getFloat(key: String?, defValue: Float): Float = get(key, defValue)
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = get(key, defValue)
    override fun contains(key: String?): Boolean = key in held
    override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class SafeSettingsTest {
    @Test
    fun aValueOfAnotherKindCountsAsNotSet() {
        val raw = Raw(mapOf("text" to "high", "number" to 3, "nan" to Float.NaN))
        assertFailsWith<ClassCastException> { raw.getInt("text", 1) }
        val s: SharedPreferences = SafeSettings(raw)
        assertEquals(1, s.getInt("text", 1))
        assertEquals(2L, s.getLong("number", 2L))
        assertEquals(true, s.getBoolean("number", true))
        assertEquals(1f, s.getFloat("number", 1f))
        assertEquals(1f, s.getFloat("nan", 1f))
        assertEquals("other", s.getString("number", "other"))
        assertNull(s.getString("number", null))
        assertEquals(mutableSetOf("a"), s.getStringSet("text", mutableSetOf("a")))
    }

    @Test
    fun whatIsRightIsReadAsItIs() {
        val s: SharedPreferences = SafeSettings(Raw(mapOf("text" to "high", "number" to 3, "time" to 4L, "part" to 0.5f, "on" to true, "texts" to mutableSetOf("a", "b"))))
        assertEquals("high", s.getString("text", null))
        assertEquals(3, s.getInt("number", 0))
        assertEquals(4L, s.getLong("time", 0L))
        assertEquals(0.5f, s.getFloat("part", 0f))
        assertEquals(true, s.getBoolean("on", false))
        assertEquals(setOf("a", "b"), s.getStringSet("texts", null)?.toSet())
        assertEquals(7, s.getInt("not there", 7))
        assertEquals(6, s.all.size)
    }
}
