package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UploadsTest {
    private fun parse(s: String): JsonElement = InnerTube.json.parseToJsonElement(s)

    private fun row(s: String): JsonElement? = parse(s)["musicResponsiveListItemRenderer"]

    @Test
    fun uploadRowLinksItsArtistAndAlbumToTheirUploadsPages() {
        val t = Parse.listItem(row(UPLOAD_ROW))!!
        assertEquals(listOf("Coldplay"), t.artists.map { it.name })
        assertEquals(ARTIST, t.artists[0].id)
        assertEquals("Ghost Stories" to ALBUM, t.album?.let { it.name to it.id })
        assertEquals(268, t.duration)
        assertTrue(t.uploaded)
        // Whatever page type the artist's run carries: none, or a plain artist's.
        val bare = UPLOAD_ROW.replace(""","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_UNKNOWN"}}""", "")
        assertEquals(t.artists, Parse.listItem(row(bare))!!.artists)
        val plain = UPLOAD_ROW.replace("MUSIC_PAGE_TYPE_UNKNOWN", "MUSIC_PAGE_TYPE_ARTIST")
        assertEquals(t.artists, Parse.listItem(row(plain))!!.artists)
        // Those pages open in the app; Library › Uploads' own tabs are not one of them.
        assertTrue(Uploads.uploaded(ARTIST) && Uploads.uploaded(ALBUM))
        assertTrue(Uploads.isArtist(ARTIST) && Uploads.isAlbum(ALBUM))
        assertFalse(Uploads.isAlbum(ARTIST) || Uploads.isArtist(ALBUM))
        assertFalse(Uploads.uploaded(Uploads.TRACKS) || Uploads.uploaded("MPREb_54uxDZG0XOp") || Uploads.uploaded(null))
    }

    @Test
    fun anUploadedSongKnowsWhatDeletesIt() {
        val t = Uploads.row(row(withDeleteMenu(UPLOAD_ROW)))!!
        assertEquals("FDpg6FxVQZU", t.id)
        assertEquals("t_po_CL-T5LKR7Zrq4QEQ2fetwwY", t.uploadEntity)
        // Without one, nothing to delete it by.
        assertNull(Uploads.row(row(UPLOAD_ROW))!!.uploadEntity)
        // And it lasts through what the phone keeps (the queue, history, downloads).
        assertEquals(t, TrackJson.decode(TrackJson.encode(t)))
    }

    @Test
    fun deletingAnUploadSendsItsEntity() {
        assertEquals("""{"entityId":"t_po_CL-T5LKR7Zrq4QEQ2fetwwY"}""", TrackJson.write(Uploads.deleteBody("t_po_CL-T5LKR7Zrq4QEQ2fetwwY")))
    }

    @Test
    fun uploadsPageListsTheSongsAndPages() {
        val v = parse("""{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$UPLOAD_ROW],"continuations":[{"nextContinuationData":{"continuation":"next"}}]}}]}}}}]}}}""")
        val shelf = Uploads.shelf(v)
        assertEquals(listOf("FDpg6FxVQZU"), Uploads.rows(shelf).map { it.id })
        assertEquals("next", Parse.continuation(shelf))
        val more = Uploads.more(parse("""{"continuationContents":{"musicShelfContinuation":{"contents":[$UPLOAD_ROW]}}}"""))
        assertEquals(1, more.tracks.size)
        assertNull(more.continuation)
        assertNull(Uploads.shelf(parse("{}")))
    }

    @Test
    fun uploadedAlbumPageListsItsSongs() {
        val id = ALBUM
        val (a, token) = Uploads.album(uploadAlbumPage(), id)!!
        assertEquals("Ghost Stories", a.title)
        assertEquals(ItemKind.Album, a.kind)
        assertEquals(2014, a.year)
        assertNull(a.playlistId)
        assertEquals(ARTIST, a.artists[0].id)
        assertEquals(1, a.thumbs.size)
        assertEquals(listOf("FDpg6FxVQZU" to "A Sky Full Of Stars", "dX3k_QDnzHE" to "Midnight City"), a.tracks.map { it.id to it.title })
        // What a row leaves out, the header says.
        val last = a.tracks[1]
        assertEquals(listOf("Coldplay"), last.artists.map { it.name })
        assertEquals(id, last.album?.id)
        assertEquals(1, last.thumbs.size)
        assertEquals("more", token)
    }

    @Test
    fun uploadedAlbumPageReadsTheNewerHeaderToo() {
        val shelf = uploadAlbumPage()["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"][0]
        val v = parse(
            """{"contents":{"twoColumnBrowseResultsRenderer":{
                "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{
                    "title":{"runs":[{"text":"Ghost Stories"}]},
                    "subtitle":{"runs":[{"text":"Album"},{"text":" • "},{"text":"2014"}]},
                    "straplineTextOne":{"runs":[{"text":"Coldplay"}]}}}]}}}}],
                "secondaryContents":{"sectionListRenderer":{"contents":[$shelf]}}}}}""",
        )
        val (a, _) = Uploads.album(v, "FEmusic_library_privately_owned_release_detailb")!!
        assertEquals(listOf("Coldplay"), a.artists.map { it.name })
        assertEquals(2014, a.year)
        assertEquals(2, a.tracks.size)
    }

    @Test
    fun uploadedArtistPageListsAllYourSongsByThem() {
        val noHeader = JsonObject(uploadAlbumPage().jsonObject + ("header" to JsonNull))
        val (page, token) = Uploads.artist(noHeader, ARTIST)!!
        // No header: the name its songs give it.
        assertEquals(ARTIST, page.id)
        assertEquals("Coldplay", page.name)
        assertEquals(2, page.topSongs.size)
        assertNull(page.channelId)
        assertEquals("more", token)
        val named = JsonObject(uploadAlbumPage().jsonObject + ("header" to parse("""{"musicHeaderRenderer":{"title":{"runs":[{"text":"Coldplay (uploads)"}]}}}""")))
        assertEquals("Coldplay (uploads)", Uploads.artist(named, ARTIST)!!.first.name)
        assertNull(Uploads.artist(parse("{}"), ARTIST))
    }

    @Test
    fun aSignedPlayerRequestCarriesTheAccountButAnAnonymousOneDoesNot() {
        val anon = PlayerApi.requestHeaders(PlayerClient.VISIONOS, "visitor", null, 1_700_000_000).toMap()
        assertEquals(PlayerClient.VISIONOS_UA, anon["User-Agent"])
        assertNull(anon["Cookie"])
        assertNull(anon["Authorization"])
        val s = Session("SAPISID=abc123", sessionIndex = 1)
        val signed = PlayerApi.requestHeaders(PlayerClient.IOS_PRODUCER, "visitor", s, 1_700_000_000).toMap()
        assertEquals("SAPISID=abc123", signed["Cookie"])
        assertEquals("1", signed["X-Goog-AuthUser"])
        // Hashed for www.youtube.com, where the player endpoint is.
        assertEquals("SAPISIDHASH 1700000000_${Session.sha1Hex("1700000000 abc123 https://www.youtube.com")}", signed["Authorization"])
        assertEquals("https://www.youtube.com", signed["Origin"])
    }

    // An uploaded album's page (not checked against a live answer): the header albums had
    // before 2024, then the songs in one column.
    private fun uploadAlbumPage(): JsonElement {
        val menuOnly = """{"musicResponsiveListItemRenderer":{
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Midnight City"}]}}}],
            "menu":{"menuRenderer":{"items":[{"menuServiceItemRenderer":{"serviceEndpoint":{"queueAddEndpoint":{"queueTarget":{"videoId":"dX3k_QDnzHE"}}}}}]}}}}"""
        val shuffle = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Shuffle all"}]}}}]}}"""
        return parse(
            """{
            "header":{"musicDetailHeaderRenderer":{
                "title":{"runs":[{"text":"Ghost Stories"}]},
                "subtitle":{"runs":[{"text":"Album"},{"text":" • "},{"text":"Coldplay","navigationEndpoint":{"browseEndpoint":{"browseId":"$ARTIST"}}},{"text":" • "},{"text":"2014"}]},
                "thumbnail":{"croppedSquareThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://lh3.googleusercontent.com/gs=w226-h226","width":226,"height":226}]}}}}},
            "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{
                "contents":[$shuffle,$UPLOAD_ROW,$menuOnly],
                "continuations":[{"nextContinuationData":{"continuation":"more"}}]}}]}}}}]}}}""",
        )
    }

    private fun withDeleteMenu(rowJson: String): String = rowJson.replace(
        """"fixedColumns":""",
        """"menu":{"menuRenderer":{"items":[
            {"menuNavigationItemRenderer":{"text":{"runs":[{"text":"Go to artist"}]}}},
            {"menuNavigationItemRenderer":{"icon":{"iconType":"DELETE"},"navigationEndpoint":{"confirmDialogEndpoint":{"content":{"confirmDialogRenderer":{
                "confirmButton":{"buttonRenderer":{"command":{"musicDeletePrivatelyOwnedEntityCommand":{"entityId":"t_po_CL-T5LKR7Zrq4QEQ2fetwwY"}}}}}}}}}}]}},"fixedColumns":""",
    )

    private companion object {
        const val ARTIST = "FEmusic_library_privately_owned_artist_detaila_po_CICr2crg7OWpchIIY29sZHBsYXk"
        const val ALBUM = "FEmusic_library_privately_owned_release_detailb_po_CICr2crg7OWpchIOZ2hvc3Qgc3Rvcmllcw"

        // Library › Uploads row, shaped like a real answer (November 2026): the artist and album
        // lead to the account's uploads, the artist's page type UNKNOWN and the album's ALBUM.
        const val UPLOAD_ROW = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"A Sky Full Of Stars","navigationEndpoint":{"watchEndpoint":{"videoId":"FDpg6FxVQZU"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Coldplay","navigationEndpoint":{"browseEndpoint":{"browseId":"FEmusic_library_privately_owned_artist_detaila_po_CICr2crg7OWpchIIY29sZHBsYXk","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_UNKNOWN"}}}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Ghost Stories","navigationEndpoint":{"browseEndpoint":{"browseId":"FEmusic_library_privately_owned_release_detailb_po_CICr2crg7OWpchIOZ2hvc3Qgc3Rvcmllcw","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}}}}]}}}],"fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:28"}]}}}]}}"""
    }
}
