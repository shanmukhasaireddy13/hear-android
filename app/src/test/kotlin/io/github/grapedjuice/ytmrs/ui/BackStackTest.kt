package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.BrowseRef
import io.github.grapedjuice.ytmrs.innertube.Link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackStackTest {
    @Test
    fun pushAndPop() {
        val s = BackStack("root")
        assertFalse(s.canPop)
        assertNull(s.under)
        s.push("a")
        s.push("b")
        assertEquals("b", s.top)
        assertEquals("a", s.under)
        assertEquals("b", s.pop())
        assertEquals("a", s.pop())
        assertNull(s.pop())
        assertEquals("root", s.top)
        assertEquals(1, s.size)
    }

    @Test
    fun popToRootReturnsThePagesTopFirst() {
        val s = BackStack(0)
        s.push(1)
        s.push(2)
        s.push(3)
        assertEquals(listOf(3, 2, 1), s.popToRoot())
        assertEquals(listOf(0), s.entries)
        assertEquals(emptyList<Int>(), s.popToRoot())
    }

    @Test
    fun eachTabKeepsItsOwnStack() {
        val nav = Nav()
        nav.push(Route.Album("MPREa"))
        assertTrue(nav.canPop)
        assertFalse(nav.select(Tab.Search))
        assertEquals(Route.Root(Tab.Search), nav.top.route)
        assertFalse(nav.canPop)
        nav.push(Route.Artist("UCx"))
        nav.select(Tab.Home)
        assertEquals(Route.Album("MPREa"), nav.top.route)
        assertEquals(NavChange.Tab, nav.change)
        assertTrue(nav.pop())
        assertEquals(NavChange.Pop, nav.change)
        assertFalse(nav.pop())
        nav.select(Tab.Search)
        assertEquals(Route.Artist("UCx"), nav.top.route)
    }

    @Test
    fun selectingTheShownTabGoesBackToItsRoot() {
        val nav = Nav()
        nav.push(Route.Album("MPREa"))
        nav.push(Route.Artist("UCx"))
        val buried = nav.top.key
        assertFalse(nav.select(Tab.Home))
        assertEquals(Route.Root(Tab.Home), nav.top.route)
        assertFalse(nav.alive(buried))
        // At the root already: the caller scrolls to the top.
        assertTrue(nav.select(Tab.Home))
    }

    @Test
    fun gesturePopIsMarked() {
        val nav = Nav()
        nav.push(Route.Charts)
        nav.pop(gesture = true)
        assertEquals(NavChange.Gesture, nav.change)
    }

    @Test
    fun linksOpenTheRightPages() {
        assertEquals(Route.Album("MPREb_1", "A"), routeFor(Link("A", "MPREb_1")))
        assertEquals(Route.Artist("UC1", "B"), routeFor(Link("B", "UC1")))
        assertEquals(Route.Playlist("PL1", "C"), routeFor(Link("C", "VLPL1")))
        assertEquals(Route.Playlist("OLAK5uy_1", "D"), routeFor(Link("D", "OLAK5uy_1")))
        assertEquals(Route.Playlist("MPSPPL1", "F"), routeFor(Link("F", "MPSPPL1")))
        assertNull(routeFor(Link("E")))
        assertNull(routeFor(Link("F", "FEmusic_home")))
    }

    @Test
    fun moreLinksOpenPlaylistsGridsOrShelves() {
        assertEquals(Route.Playlist("PLx", "Top"), routeForMore(BrowseRef("VLPLx"), "Top", null))
        // All of an artist's songs, from their page.
        assertEquals(Route.Playlist("OLAK5uy_1", "Top", artist = Link("X", "UC1")), routeForMore(BrowseRef("VLOLAK5uy_1"), "Top", Link("X", "UC1")))
        // Those of them in the account's library.
        assertEquals(Route.Playlist("MPLAUC1", "Mine", artist = Link("X", "UC1")), routeForMore(BrowseRef("MPLAUC1", "p"), "Mine", Link("X", "UC1")))
        val grid = routeForMore(BrowseRef("MPADUC1", "p"), "Albums", Link("X", "UC1"))
        assertTrue(grid is Route.Releases)
        assertTrue(routeForMore(BrowseRef("UC1", "p"), "Videos", null) is Route.Browse)
        // Home's: an endless grid, and the artist or album a shelf is about.
        assertEquals(Route.Releases(BrowseRef("FEmusic_listen_again", "p"), null, "Listen again"), routeForMore(BrowseRef("FEmusic_listen_again", "p"), "Listen again", null))
        assertEquals(Route.Artist("UC1", "X"), routeForMore(BrowseRef("UC1"), "X", null))
        assertEquals(Route.Album("MPRE1", "Y"), routeForMore(BrowseRef("MPRE1"), "Y", null))
    }
}
