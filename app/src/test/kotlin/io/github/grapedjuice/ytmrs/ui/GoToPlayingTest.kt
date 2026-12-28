package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoToPlayingTest {
    @Test
    fun pointsToWhereTheRowIs() {
        assertEquals(Toward.Up, RowTrip.toward(90, 100, 900))
        assertEquals(Toward.Here, RowTrip.toward(100, 100, 900))
        assertEquals(Toward.Here, RowTrip.toward(500, 100, 900))
        assertEquals(Toward.Down, RowTrip.toward(901, 100, 900))
    }

    @Test
    fun aRowNearByIsGlidedToFromHere() {
        assertNull(RowTrip.landing(20, 5, 15))
        assertNull(RowTrip.landing(29, 5, 15))
        assertNull(RowTrip.landing(0, 5, 15))
    }

    @Test
    fun aRowFarAwayIsLandedNearFirst() {
        // Below: the list lands with the row still under what is seen, above: over it.
        assertEquals(286, RowTrip.landing(300, 5, 15))
        assertEquals(7, RowTrip.landing(2, 280, 290))
    }

    @Test
    fun aRowOutOfSightIsAsManyRowsAway() {
        // Item 10 is 64 high at 500: item 11 starts right under it.
        assertEquals(564, RowTrip.offset(11, 10, 500, 64, 64))
        assertEquals(564 + 3 * 64, RowTrip.offset(14, 10, 500, 64, 64))
        assertEquals(500, RowTrip.offset(10, 10, 500, 64, 64))
        assertEquals(500 - 2 * 64, RowTrip.offset(8, 10, 500, 64, 64))
        // A tall head over the rows counts with its own height.
        assertEquals(-100 + 480, RowTrip.offset(1, 0, -100, 480, 64))
    }
}
