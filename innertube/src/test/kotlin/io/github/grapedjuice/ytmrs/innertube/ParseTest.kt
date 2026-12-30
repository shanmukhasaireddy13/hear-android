package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fixtures trimmed from real music.youtube.com responses (October-November 2026), the same
// ones the desktop app's parser tests use.
private const val SEARCH_ROW = """{"musicResponsiveListItemRenderer":{"thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/JzRduI","width":60,"height":60}]}}},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Blinding Lights","navigationEndpoint":{"watchEndpoint":{"videoId":"_l3v7ZyJZUI"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Emily Dawn","navigationEndpoint":{"browseEndpoint":{"browseId":"UCpTBon3nXs5Y4OuFVr2q6Ug","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},{"text":", "},{"text":"Vive","navigationEndpoint":{"browseEndpoint":{"browseId":"UCZOyQvwe70uoAMFSoUyWJWw","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},{"text":" & "},{"text":"Sandy Beach","navigationEndpoint":{"browseEndpoint":{"browseId":"UCgWx_rcbegYfQuvrkwqKdEw","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},{"text":" • "},{"text":"Blinding Lights","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_91LK9pVGLhy","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}},{"text":" • "},{"text":"2:52"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"2.8K plays"}]}}}],"playlistItemData":{"videoId":"_l3v7ZyJZUI"}}}"""
private const val PLAYLIST_ROW = """{"musicResponsiveListItemRenderer":{"thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/Xl4q7A","width":60,"height":60}]}}},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Universe...","navigationEndpoint":{"watchEndpoint":{"videoId":"F9apex1lPEw","playlistId":"RDCLAK5uy_mPolD_J22gS1SKxufARWcTZd1UrAH_0ZI"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"R3HAB","navigationEndpoint":{"browseEndpoint":{"browseId":"UCjpBcfMn2g8afa3XIZmS3mw","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},{"text":" & "},{"text":"Jason Stephenson"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"259K plays"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Dream inside a dream…","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_t6uDCi8Ljsr","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"1:52"}]}}}],"playlistItemData":{"videoId":"F9apex1lPEw"}}}"""
private const val ALBUM_ROW = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Alone Again","navigationEndpoint":{"watchEndpoint":{"videoId":"JH398xAYpZA","playlistId":"OLAK5uy_l4UqNJCpAF3kNaV37LHdRc_A07MmVdiSU"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"54M plays"}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:11"}]}}}],"playlistItemData":{"videoId":"JH398xAYpZA"},"index":{"runs":[{"text":"1"}]}}}"""
private const val QUICK_PICK = """{"musicResponsiveListItemRenderer":{"thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/r6AM19","width":60,"height":60}]}}},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"地味な色 - Sober Color","navigationEndpoint":{"watchEndpoint":{"videoId":"ccOWvt_7Xig","playlistId":"RDAMVMccOWvt_7Xig"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"mei ehara","navigationEndpoint":{"browseEndpoint":{"browseId":"UC6E1po8d95GkLmZD2azY9Ig","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},{"text":" • "},{"text":"37K plays"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Sway","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_ZVsoTQ0vbS4","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}]}}}],"playlistItemData":{"videoId":"ccOWvt_7Xig"}}}"""
private const val PANEL_ITEM = """{"playlistPanelVideoRenderer":{"title":{"runs":[{"text":"Resonance"}]},"longBylineText":{"runs":[{"text":"Home","navigationEndpoint":{"browseEndpoint":{"browseId":"UCfWnoT0YX8RfjFaXmg2Eq5g","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}},{"text":" • "},{"text":"Odyssey","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_83fMW9gQPxu","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}},{"text":" • "},{"text":"2014"}]},"thumbnail":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/S6e6T4","width":60,"height":60}]},"lengthText":{"runs":[{"text":"3:33"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"aBhrEv5Z7uc","playlistId":"RDAMVMJ7p4bzqLvCw","index":3}},"videoId":"aBhrEv5Z7uc"}}"""
private const val ARTIST_ROW = """{"musicResponsiveListItemRenderer":{"thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://lh3.googleusercontent.com/U-SAmN","width":60,"height":60}]}}},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"The Weeknd"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist"},{"text":" • "},{"text":"239M monthly audience"}]}}}],"navigationEndpoint":{"browseEndpoint":{"browseId":"UClYV6hHlupm_S_ObS1W-DYw","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}"""

private fun parse(s: String): JsonElement = InnerTube.json.parseToJsonElement(s)

private fun row(s: String): JsonElement? = parse(s)["musicResponsiveListItemRenderer"]

private fun names(t: Track) = t.artists.map { it.name }

class ParseTest {
    @Test
    fun searchRowHasArtistsAlbumLengthAndPlays() {
        val t = Parse.listItem(row(SEARCH_ROW))!!
        assertEquals(listOf("Emily Dawn", "Vive", "Sandy Beach"), names(t))
        assertTrue(t.artists.all { it.id != null })
        assertEquals("Blinding Lights", t.album?.name)
        assertEquals(172, t.duration)
        assertEquals(2_800L, t.plays)
        assertEquals("_l3v7ZyJZUI", t.id)
    }

    @Test
    fun searchPagesCarryTheirRowsAndTheNextToken() {
        val item = """{"musicResponsiveListItemRenderer":${parse(SEARCH_ROW)["musicResponsiveListItemRenderer"]}}"""
        // Filtered searches put their rows in one shelf, with the next token on it.
        val first = parse(
            """{"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{
            "contents":[$item,$item],"continuations":[{"nextContinuationData":{"continuation":"P2"}}]}}]}}}}]}}}""",
        )
        Parse.trackPage(first).let { assertEquals(2, it.tracks.size); assertEquals("P2", it.continuation) }
        // ...continued as the shelf...
        val more = parse("""{"continuationContents":{"musicShelfContinuation":{"contents":[$item],"continuations":[{"nextContinuationData":{"continuation":"P3"}}]}}}""")
        Parse.trackPage(more).let { assertEquals(1, it.tracks.size); assertEquals("P3", it.continuation) }
        // ...or as items to append, the token on the last one.
        val appended = parse(
            """{"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[$item,
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"P4"}}}}]}}]}""",
        )
        Parse.trackPage(appended).let { assertEquals(1, it.tracks.size); assertEquals("P4", it.continuation) }
        // The last page has no token.
        val last = parse("""{"continuationContents":{"musicShelfContinuation":{"contents":[$item]}}}""")
        Parse.trackPage(last).let { assertEquals(1, it.tracks.size); assertNull(it.continuation) }
    }

    @Test
    fun playlistRowKeepsUnlinkedArtists() {
        val t = Parse.listItem(row(PLAYLIST_ROW))!!
        assertEquals(listOf("R3HAB", "Jason Stephenson"), names(t))
        assertEquals("UCjpBcfMn2g8afa3XIZmS3mw", t.artists[0].id)
        assertNull(t.artists[1].id)
        assertEquals("MPREb_t6uDCi8Ljsr", t.album?.id)
        assertEquals(112, t.duration)
        assertEquals(259_000L, t.plays)
    }

    @Test
    fun albumRowHasNumberAndNoArtists() {
        val t = Parse.listItem(row(ALBUM_ROW))!!
        assertEquals("Alone Again", t.title)
        assertEquals(1, t.trackNr)
        assertEquals(251, t.duration)
        assertTrue(t.artists.isEmpty())
    }

    @Test
    fun albumRowNumberedZeroHasNoNumber() {
        val t = Parse.listItem(row(ALBUM_ROW.replace("\"index\":{\"runs\":[{\"text\":\"1\"}]}", "\"index\":{\"runs\":[{\"text\":\"0\"}]}")))!!
        assertNull(t.trackNr)
    }

    @Test
    fun quickPickHasArtistPlaysAndAlbum() {
        val t = Parse.listItem(row(QUICK_PICK))!!
        assertEquals("地味な色 - Sober Color", t.title)
        assertEquals(listOf("mei ehara"), names(t))
        assertEquals(37_000L, t.plays)
        assertEquals("Sway", t.album?.name)
        assertEquals("https://yt3.googleusercontent.com/r6AM19", t.thumbs.single().url)
    }

    @Test
    fun panelItemReadsTheByline() {
        val t = Parse.panelItem(parse(PANEL_ITEM)["playlistPanelVideoRenderer"])!!
        assertEquals("aBhrEv5Z7uc", t.id)
        assertEquals("Resonance", t.title)
        assertEquals(listOf(Link("Home", "UCfWnoT0YX8RfjFaXmg2Eq5g")), t.artists)
        assertEquals(Link("Odyssey", "MPREb_83fMW9gQPxu"), t.album)
        assertEquals(213, t.duration)
        assertEquals(1, t.thumbs.size)
    }

    @Test
    fun artistRowOpensTheArtist() {
        val c = Parse.listCard(row(ARTIST_ROW))!!
        assertEquals("The Weeknd", c.title)
        assertEquals("239M monthly audience", c.subtitle)
        assertTrue(c.round)
        assertEquals(Target.Artist("UClYV6hHlupm_S_ObS1W-DYw"), c.target)
    }

    @Test
    fun radioPagesDropVideosAndFollowTheirToken() {
        val song = parse(PANEL_ITEM)
        val video = parse(PANEL_ITEM.replace("\"index\":3}", "\"index\":3,\"watchEndpointMusicSupportedConfigs\":{\"watchEndpointMusicConfig\":{\"musicVideoType\":\"MUSIC_VIDEO_TYPE_OMV\"}}}"))
        val panel = parse("""{"contents":[$song,$video],"continuations":[{"nextRadioContinuationData":{"continuation":"R2"}}]}""")
        val (items, token) = Parse.panelPage(panel)
        assertEquals(listOf(false, true), items.map { it.second })
        assertEquals("R2", token)
        assertEquals(1, Parse.radioTracks(items).size)
        // A radio of only videos keeps them.
        assertEquals(1, Parse.radioTracks(items.filter { it.second }).size)
    }

    @Test
    fun homeHasChipsShelvesAndAToken() {
        val quick = """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Quick picks"}]}}},
            "contents":[$QUICK_PICK],"numItemsPerColumn":"4"}}"""
        val card = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Chill Mix"}]},"subtitle":{"runs":[{"text":"Mix"}]},
            "thumbnailRenderer":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://lh3.googleusercontent.com/m=w226-h226-l90-rj","width":226,"height":226}]}}},
            "navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"RDCLAK5uy_x"}}}}"""
        val artist = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Daft Punk"}]},"subtitle":{"runs":[{"text":"Artist"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"UCRr1xG_2WIDs18a6cIiCxeA","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}"""
        val cards = """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Mixed for you"}]}}},
            "contents":[$card,$artist]}}"""
        val empty = """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Nothing"}]}}},"contents":[]}}"""
        val chips = """{"chipCloudRenderer":{"chips":[
            {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Relax"}]},"navigationEndpoint":{"browseEndpoint":{"params":"ggMPOg1"}}}},
            {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Podcasts"}]},"navigationEndpoint":{"browseEndpoint":{"params":"ggNCSgQIDBAD"}}}},
            {"chipCloudChipRenderer":{"text":{"runs":[{"text":"Focus"}]},"isSelected":true,"navigationEndpoint":{"browseEndpoint":{"params":"self"}},"onDeselectedCommand":{"browseEndpoint":{"params":"back"}}}}]}}"""
        val v = parse(
            """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{
            "header":$chips,"contents":[$quick,$empty,$cards],"continuations":[{"nextContinuationData":{"continuation":"H2"}}]}}}}]}}}""",
        )
        val home = Parse.home(v)
        assertEquals(listOf(Chip("Relax", "ggMPOg1", false), Chip("Focus", "back", true)), home.chips)
        assertEquals(listOf("Quick picks", "Mixed for you"), home.shelves.map { it.title })
        val songs = home.shelves[0].kind as ShelfKind.Songs
        assertEquals(4, songs.rows)
        assertEquals("ccOWvt_7Xig", songs.tracks.single().id)
        val c = (home.shelves[1].kind as ShelfKind.Cards).cards
        assertEquals(Target.Playlist("RDCLAK5uy_x"), c[0].target)
        assertEquals(Target.Artist("UCRr1xG_2WIDs18a6cIiCxeA"), c[1].target)
        assertTrue(c[1].round)
        assertEquals("H2", home.continuation)
        val more = Parse.homeMore(parse("""{"continuationContents":{"sectionListContinuation":{"contents":[$cards]}}}"""))
        assertEquals(1, more.shelves.size)
        assertNull(more.continuation)
    }

    @Test
    fun homeKeepsAShelfOfOnlyVideos() {
        fun card(id: String, type: String) = """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$id"}]},"subtitle":{"runs":[{"text":"Artist"}]},
            "navigationEndpoint":{"watchEndpoint":{"videoId":"$id","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_$type"}}}}}}"""
        fun shelf(title: String, vararg cards: String) = """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"$title"}]}}},
            "contents":[${cards.joinToString(",")}]}}"""
        val videos = shelf("Live performances", card("v1", "UGC"), card("v2", "OMV"))
        val mixed = shelf("Listen again", card("s1", "ATV"), card("v3", "OMV"))
        val more = Parse.homeMore(parse("""{"continuationContents":{"sectionListContinuation":{"contents":[$videos,$mixed]}}}"""))
        fun ids(s: Shelf) = (s.kind as ShelfKind.Cards).cards.map { (it.target as Target.Song).track.id }
        assertEquals(listOf("Live performances", "Listen again"), more.shelves.map { it.title })
        assertEquals(listOf("v1", "v2"), ids(more.shelves[0]))
        assertTrue((more.shelves[0].kind as ShelfKind.Cards).cards.all { it.kind == ItemKind.Video })
        // Among songs a video is still left out, and other pages leave out all of them.
        assertEquals(listOf("s1"), ids(more.shelves[1]))
        assertNull(Parse.shelf(parse(videos)))
    }

    @Test
    fun suggestionsOfferTheSongsArtistsAndAlbumsTheyMean() {
        fun browse(id: String, kind: String) =
            """{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"$kind"}}}}"""
        fun col(runs: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":$runs}}}"""
        val thumb = """{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://lh3.googleusercontent.com/qLhu6P","width":60,"height":60}]}}}"""
        val daft = browse("UCRr1xG_2WIDs18a6cIiCxeA", "MUSIC_PAGE_TYPE_ARTIST")
        val artist = """{"musicResponsiveListItemRenderer":{"thumbnail":$thumb,"navigationEndpoint":$daft,
            "flexColumns":[${col("""[{"text":"Daft Punk"}]""")},${col("""[{"text":"65.2M monthly audience"}]""")}]}}"""
        fun song(kind: String, id: String, title: String, count: String): String {
            val watch = """{"watchEndpoint":{"videoId":"$id","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}}}}"""
            return """{"musicResponsiveListItemRenderer":{"thumbnail":$thumb,"navigationEndpoint":$watch,"playlistItemData":{"videoId":"$id"},
                "flexColumns":[${col("""[{"text":"$title","navigationEndpoint":$watch}]""")},
                ${col("""[{"text":"$kind"},{"text":" • "},{"text":"Daft Punk","navigationEndpoint":$daft},{"text":" • "},{"text":"$count"}]""")}]}}"""
        }
        val album = """{"musicResponsiveListItemRenderer":{"thumbnail":$thumb,"navigationEndpoint":${browse("MPREb_ram", "MUSIC_PAGE_TYPE_ALBUM")},
            "flexColumns":[${col("""[{"text":"Random Access Memories"}]""")},
            ${col("""[{"text":"Album"},{"text":" • "},{"text":"Daft Punk","navigationEndpoint":$daft},{"text":" • "},{"text":"2013"}]""")}]}}"""
        fun answer(rows: String) = parse(
            """{"contents":[
            {"searchSuggestionsSectionRenderer":{"contents":[{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"daft punk"}]}}}]}},
            {"searchSuggestionsSectionRenderer":{"contents":[$rows]}}]}""",
        )
        val v = answer("$artist,${song("Song", "JhulBGMA7G4", "Harder, Better, Faster, Stronger", "401M plays")},$album")
        assertEquals(listOf(Suggestion("daft punk")), Parse.suggestions(v))
        val hits = Parse.suggestedHits(v)
        assertEquals(
            listOf(
                Triple("Daft Punk", "65.2M monthly audience", true),
                Triple("Harder, Better, Faster, Stronger", "Song • Daft Punk • 401M plays", false),
                Triple("Random Access Memories", "Album • Daft Punk • 2013", false),
            ),
            hits.map { Triple(it.title, it.subtitle, it.round) },
        )
        assertEquals(Target.Artist("UCRr1xG_2WIDs18a6cIiCxeA"), hits[0].target)
        assertEquals(Target.Album("MPREb_ram"), hits[2].target)
        val t = (hits[1].target as Target.Song).track
        assertEquals("JhulBGMA7G4", t.id)
        assertEquals("Daft Punk", t.artistLine)
        // In another language the kind is no artist either.
        val es = Parse.suggestedHits(answer(song("Canción", "wU26xVT_vBU", "One More Time", "860 M de reproducciones")))
        assertEquals(listOf("Daft Punk"), names((es[0].target as Target.Song).track))
        // Recent searches, with nothing typed, have no second section.
        assertTrue(Parse.suggestedHits(parse("""{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[]}}]}""")).isEmpty())
    }

    @Test
    fun countsInManyLanguages() {
        assertEquals(3_600_000_000L, Parse.count("3.6B plays"))
        assertEquals(40_100_000L, Parse.count("40.1M"))
        assertEquals(9_660_000L, Parse.count("再生回数 966万 回"))
        assertEquals(1_200_000L, Parse.count("1,2 Mio. Aufrufe"))
        assertEquals(1_234L, Parse.count("1,234 views"))
        assertNull(Parse.count("1.5 something"))
        assertNull(Parse.loneCount("Dec 28, 2025"))
        assertEquals(213, Parse.parseDuration("3:33"))
        assertEquals(3723, Parse.parseDuration("1:02:03"))
        assertTrue(Parse.looksLikeDuration("2:52"))
        assertTrue(!Parse.looksLikeDuration("2:"))
    }

    @Test
    fun topResultIsANamedArtistElseTheFirstSong() {
        val artist = Parse.listCard(row(ARTIST_ROW))!!
        val song = Parse.listItem(row(SEARCH_ROW))!!
        val named = SearchResults("the weeknd ", listOf(song), emptyList(), listOf(artist), emptyList(), emptyList())
        assertEquals(artist, named.top)
        val other = named.copy(query = "blinding")
        assertEquals(Target.Song(song), other.top?.target)
    }

    @Test
    fun aMisspelledSearchCarriesTheRightSpelling() {
        fun page(item: String) = parse(
            """{"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"itemSectionRenderer":{"contents":[$item]}}]}}}}]}}}""",
        )
        val offered = """{"didYouMeanRenderer":{"correctedQuery":{"runs":[{"text":"neon "},{"text":"tidewater","italics":true}]}}}"""
        val instead = """{"showingResultsForRenderer":{"correctedQuery":{"runs":[{"text":"neon tidewater"}]}}}"""
        assertEquals(Spelling.DidYouMean("neon tidewater"), Parse.spelling(page(offered)))
        assertEquals(Spelling.ShowingFor("neon tidewater"), Parse.trackPage(page(instead)).spelling)
        assertNull(Parse.spelling(page("""{"messageRenderer":{"text":{"runs":[{"text":"No results found"}]}}}""")))
        assertNull(Parse.spelling(parse("{}")))
    }
}
