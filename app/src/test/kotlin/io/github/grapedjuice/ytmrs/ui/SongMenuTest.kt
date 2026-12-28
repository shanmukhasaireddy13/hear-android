package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SongMenuTest {
    /** Two rows with one number would come in the order they are listed, which a merge can change. */
    @Test
    fun everyRowHasAPlaceOfItsOwn() {
        val orders = songMenuItems.map { it.order }
        assertEquals(orders.distinct().sorted(), orders)
    }

    /** Play next, Add to queue, Playlist, Share: there is room for four round buttons, whatever is added. */
    @Test
    fun fourRoundButtonsOnTop() {
        assertEquals(listOf(10, 20, 30, 140), songMenuItems.filter { it.part == MenuPart.Top }.map { it.order })
    }

    /** Now Playing's menu has Sound among the player's own rows: the speed row would open the same sheet again. */
    @Test
    fun nothingTwiceInNowPlayingsMenu() {
        assertEquals(songMenuItems, songMenuRows(player = false))
        assertEquals(songMenuItems.map { it.order } - 120, songMenuRows(player = true).map { it.order })
    }
}
