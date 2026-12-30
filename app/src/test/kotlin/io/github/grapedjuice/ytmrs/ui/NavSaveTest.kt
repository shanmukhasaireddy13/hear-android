package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.BrowseRef
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavSaveTest {
    private val thumbs = listOf(Thumb("https://x/a.jpg", 120, 120), Thumb("https://x/b.jpg", 544, 544))

    private val routes = listOf(
        Route.Album("MPREb_1", "1989", thumbs),
        Route.Album("MPREb_2"),
        Route.Playlist("PL1", "Mix \"quoted\" é", thumbs),
        Route.Playlist("RDx", null),
        Route.Playlist("OLAK5uy_1", "Top songs", artist = Link("Taylor Swift", "UC1")),
        Route.Artist("UC1", "Taylor Swift", thumbs),
        Route.Artist("UC2"),
        Route.Mood("ggMPOg1uX1", "Relax", 0xFF3D5AFEL),
        Route.Browse(BrowseRef("UC1", "p", "MUSIC_PAGE_TYPE_ARTIST"), "Videos"),
        Route.Browse(BrowseRef("FEmusic_x"), "More"),
        Route.Releases(BrowseRef("MPADUC1", "q"), Link("Taylor Swift", "UC1"), "Albums"),
        Route.Releases(BrowseRef("MPADUC2"), null, "Singles"),
        Route.Releases(BrowseRef("MPADUC3"), Link("No id"), "Singles"),
        Route.Charts,
        Route.Liked,
        Route.Downloads,
        Route.History,
        Route.Stats,
        Route.Forgotten,
        Route.FollowedReleases,
        Route.Recap(2026),
        Route.Import,
        Route.LocalPlaylist("local-1"),
        Route.Settings(),
        Route.Settings(SettingsPage.Lyrics),
        Route.Settings(SettingsPage.LyricsSources),
        Route.Root(Tab.Library),
    )

    @Test
    fun everyKeptRouteRoundTrips() {
        for (r in routes) {
            val json = RouteCodec.encode(r)!!
            assertEquals(r, RouteCodec.decode(json))
        }
    }

    @Test
    fun cardGridsAreNotKept() {
        val card = Card("A", "", emptyList(), Target.Album("MPREb_1"), false)
        assertNull(RouteCodec.encode(Route.Cards("New releases", listOf(card))))
    }

    @Test
    fun unknownRoutesDoNotRead() {
        val o = kotlinx.serialization.json.buildJsonObject { put("k", kotlinx.serialization.json.JsonPrimitive("someday")) }
        assertNull(RouteCodec.decode(o))
        val broken = kotlinx.serialization.json.buildJsonObject { put("k", kotlinx.serialization.json.JsonPrimitive("album")) }
        assertNull(RouteCodec.decode(broken))
    }

    /** Settings pages that are gone after an update open the one that has their settings now, and unknown ones Settings. */
    @Test
    fun oldSettingsPagesOpenWhatReplacedThem() {
        fun read(page: String) = RouteCodec.decode(kotlinx.serialization.json.Json.parseToJsonElement("{\"k\":\"settings\",\"page\":\"$page\"}") as kotlinx.serialization.json.JsonObject)
        assertEquals(Route.Settings(SettingsPage.Speed), read("Sound"))
        assertEquals(Route.Settings(SettingsPage.Theme), read("Appearance"))
        assertEquals(Route.Settings(SettingsPage.History), read("Data"))
        assertEquals(Route.Settings(SettingsPage.Root), read("Someday"))
        for (p in SettingsPage.entries) assertEquals(Route.Settings(p), read(p.name))

        val nav = Nav()
        assertTrue(nav.restore("{\"tab\":\"Home\",\"stacks\":{\"Home\":[{\"key\":20,\"route\":{\"k\":\"settings\",\"page\":\"Root\"}},{\"key\":21,\"route\":{\"k\":\"settings\",\"page\":\"Appearance\"}}]}}"))
        assertEquals(Route.Settings(SettingsPage.Theme), nav.top.route)
        assertEquals(Route.Settings(), nav.under!!.route)
    }

    @Test
    fun navComesBackWithItsTabPagesAndKeys() {
        val nav = Nav()
        nav.push(Route.Album("MPREb_1", "1989", thumbs))
        nav.select(Tab.Search)
        nav.push(Route.Artist("UC1", "Taylor Swift"))
        nav.push(Route.Settings(SettingsPage.Content))
        val keys = listOf(nav.under!!.key, nav.top.key)
        val saved = nav.save()

        val fresh = Nav()
        assertTrue(fresh.pristine)
        assertTrue(fresh.restore(saved))
        assertEquals(Tab.Search, fresh.tab)
        assertEquals(Route.Settings(SettingsPage.Content), fresh.top.route)
        assertEquals(Route.Artist("UC1", "Taylor Swift"), fresh.under!!.route)
        assertEquals(keys, listOf(fresh.under!!.key, fresh.top.key))
        assertTrue(fresh.pop())
        assertTrue(fresh.pop())
        assertFalse(fresh.canPop)
        fresh.select(Tab.Home)
        assertEquals(Route.Album("MPREb_1", "1989", thumbs), fresh.top.route)
        // New pages get keys not used by the restored ones.
        fresh.push(Route.Charts)
        assertTrue(fresh.top.key > keys.max())
        assertEquals(Route.Root(Tab.Library), fresh.let { it.select(Tab.Library); it.top.route })
    }

    @Test
    fun aStackEndsAtAPageThatIsNotKept() {
        val nav = Nav()
        nav.push(Route.Artist("UC1"))
        nav.push(Route.Cards("New releases", emptyList()))
        nav.push(Route.Album("MPREb_1"))
        val fresh = Nav()
        assertTrue(fresh.restore(nav.save()))
        assertEquals(Route.Artist("UC1"), fresh.top.route)
        assertEquals(Route.Root(Tab.Home), fresh.under!!.route)
    }

    @Test
    fun restoreLeavesALivedOnNavAlone() {
        val other = Nav()
        other.push(Route.Charts)
        val saved = other.save()
        val nav = Nav()
        nav.push(Route.Liked)
        assertFalse(nav.restore(saved))
        assertEquals(Route.Liked, nav.top.route)
    }

    @Test
    fun brokenSavesAreIgnored() {
        val nav = Nav()
        assertFalse(nav.restore("not json"))
        assertTrue(nav.pristine)
        assertTrue(nav.restore("{\"tab\":\"Nowhere\",\"stacks\":{\"Home\":[{\"key\":1,\"route\":{\"k\":\"charts\"}}]}}"))
        // Key 1 is a root's: not taken.
        assertEquals(Tab.Home, nav.tab)
        assertFalse(nav.canPop)
    }
}
