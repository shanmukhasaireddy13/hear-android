package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ControlsLiftTest {
    @Test
    fun noLiftWithoutRoomToSpare() {
        assertEquals(0.dp, controlsLift(0.dp))
        assertEquals(0.dp, controlsLift(25.dp))
        assertEquals(0.dp, controlsLift(40.dp))
    }

    @Test
    fun aLittleRoomGoesMostlyUnderTheControls() {
        assertEquals(6.dp, controlsLift(48.dp))
    }

    @Test
    fun onAPhone360By800() {
        assertEquals(30.dp, controlsLift(80.dp))
    }

    @Test
    fun neverMoreThan96() {
        assertEquals(96.dp, controlsLift(168.dp))
        assertEquals(96.dp, controlsLift(400.dp))
    }

    @Test
    fun theTransportIsInTheMiddle() {
        assertEquals(150, transportTop(above = 100, below = 300, height = 100, least = 110))
    }

    @Test
    fun theTransportKeepsItsPlaceUnderTheSeekBar() {
        assertEquals(110, transportTop(above = 100, below = 210, height = 100, least = 110))
    }
}
