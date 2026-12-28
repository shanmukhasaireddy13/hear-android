package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.SeekLook

/** Now Playing's bar, half as tall as the design's. */
internal val GlassSeekBar = SeekLook(height = 6f, radius = 3f)

/** Its knob: a dot on a slim bar, a wide drop of glass under a finger. */
internal val GlassSeekKnob = KnobSize(rest = DpSize(14.dp, 14.dp), full = DpSize(44.dp, 30.dp))

/** The volume's, the speed's and the others'. */
internal val GlassLineKnob = KnobSize(rest = DpSize(28.dp, 19.dp), full = DpSize(44.dp, 30.dp))

/** An equalizer band's, which goes up and down in a narrow column. */
internal val GlassBandKnob = KnobSize(rest = DpSize(15.dp, 15.dp), full = DpSize(24.dp, 32.dp))
