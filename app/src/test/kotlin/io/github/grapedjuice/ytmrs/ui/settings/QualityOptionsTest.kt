package io.github.grapedjuice.ytmrs.ui.settings

import io.github.grapedjuice.ytmrs.innertube.sources.SourceQuality
import org.junit.Assert.assertEquals
import org.junit.Test

/** The qualities of an audio source, as its list offers them. */
class QualityOptionsTest {
    private val low = SourceQuality("low", "Low", default = false)
    private val high = SourceQuality("high", "High", default = false)

    /** Without a default the source's own choice is an entry too, to go back to. */
    @Test
    fun theSourcesChoiceIsFirstWhereNoneIsTheDefault() {
        fun options(own: Boolean, high: Boolean) =
            listOf(QualityOption(null, null, own), QualityOption("Low", "low", false), QualityOption("High", "high", high))
        assertEquals(options(own = true, high = false), qualityOptions(listOf(low, this.high), null))
        assertEquals(options(own = false, high = true), qualityOptions(listOf(low, this.high), "high"))
        // One it no longer has.
        assertEquals(options(own = true, high = false), qualityOptions(listOf(low, this.high), "gone"))
    }

    /** The default is kept as no pick: it stays the source's choice, should that change. */
    @Test
    fun aDefaultIsTheSourcesChoice() {
        fun options(low: Boolean) = listOf(QualityOption("Low", "low", low), QualityOption("High", null, !low))
        val qualities = listOf(low, high.copy(default = true))
        assertEquals(options(low = false), qualityOptions(qualities, null))
        assertEquals(options(low = true), qualityOptions(qualities, "low"))
        assertEquals(options(low = false), qualityOptions(qualities, "gone"))
    }
}
