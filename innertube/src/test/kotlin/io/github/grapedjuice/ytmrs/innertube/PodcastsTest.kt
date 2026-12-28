package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PodcastsTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun opens(id: String, type: String) =
        """{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"$type"}}}}"""

    private fun show(name: String, id: String) = """{"text":"$name","navigationEndpoint":${opens(id, "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE")}}"""

    private fun col(vararg runs: String) = """{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[${runs.joinToString(",")}]}}}"""

    private fun run(text: String) = """{"text":"$text"}"""

    private fun row(id: String, title: String, vararg second: String) =
        """{"playlistItemData":{"videoId":"$id"},"flexColumns":[${col(run(title))},${col(*second)}]}"""

    private val episode = """{"title":{"runs":[{"text":"The Good Show"}]},"secondTitle":{"runs":[${show("Radiolab", "MPSPPL1")}]},
        "onTap":{"watchEndpoint":{"videoId":"gjhnOKvSeXA"}},
        "playbackProgress":{"musicPlaybackProgressRenderer":{"durationText":{"runs":[{"text":" • "},{"text":"1 hr 3 min"}]}}},
        "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"u","width":120,"height":120}]}}}}"""

    @AfterTest
    fun off() {
        Podcasts.shown = false
    }

    @Test
    fun `an episode reads like a song by its show`() {
        val t = assertNotNull(Podcasts.episode(json(episode)))
        assertEquals("gjhnOKvSeXA", t.id)
        assertEquals("The Good Show", t.title)
        assertEquals(3780, t.duration)
        assertEquals(listOf(Link("Radiolab", "MPSPPL1")), t.artists)
        assertEquals(1, t.thumbs.size)
        assertTrue(t.episode)
        assertEquals("MPSPPL1", t.show?.id)
        // When it came out is not always said.
        assertNull(t.published)
        // Nothing to play: not an episode.
        assertNull(Podcasts.episode(json("""{"title":{"runs":[{"text":"x"}]}}""")))
    }

    @Test
    fun `an episode says when it came out`() {
        fun out(subtitle: String) = Podcasts.episode(json("""{"subtitle":{"runs":[$subtitle]},${episode.drop(1)}"""))?.published
        assertEquals("Aug 19", out(run("Aug 19")))
        assertEquals("2d ago", out("""${run("128K views")},${run(" • ")},${run("2d ago")}"""))
        assertEquals("Oct 9, 2025", out(run("1.2K views • Oct 9, 2025")))
        assertNull(out(run(" ")))
    }

    @Test
    fun `a found episode is by its show and not its date, and has no plays`() {
        val t = assertNotNull(Podcasts.episodeRow(json(row("xjZ31IKfu4Q", "The Buried Bodies Case", run("Episode"), run(" • "), run("Dec 28, 2025"), run(" • "), show("Radiolab", "MPSPPL1")))))
        assertEquals(listOf(Link("Radiolab", "MPSPPL1")), t.artists)
        assertNull(t.plays)
        assertNull(t.album)
        // The same row in the history or a playlist.
        assertTrue(assertNotNull(Parse.listItem(json(row("xjZ31IKfu4Q", "The Buried Bodies Case", run("2d ago"), run(" • "), show("Radiolab", "MPSPPL1"))))).episode)
        assertFalse(assertNotNull(Parse.listItem(json(row("aaaaaaaaaaa", "Song", run("Artist"))))).episode)
    }

    @Test
    fun `spoken lengths`() {
        assertEquals(12_960, Podcasts.spokenDuration("3 hr 36 min"))
        assertEquals(2_940, Podcasts.spokenDuration("49 min"))
        assertEquals(3_600, Podcasts.spokenDuration("1 hr"))
        assertEquals(45, Podcasts.spokenDuration("45 sec"))
        assertEquals(469, Podcasts.spokenDuration("7 分 49 秒"))
        assertEquals(3_900, Podcasts.spokenDuration("1 Std. 5 Min."))
        assertNull(Podcasts.spokenDuration(" • "))
        assertNull(Podcasts.spokenDuration("Aug 19"))
    }

    @Test
    fun `a show is shared by its playlist's id`() {
        assertEquals("PLLHAUHF-RPhlA7", Podcasts.listId("MPSPPLLHAUHF-RPhlA7"))
        assertEquals("PLabc", Podcasts.listId("PLabc"))
        assertTrue(Podcasts.isShow("MPSPPL1"))
        assertFalse(Podcasts.isShow("PL1"))
        assertFalse(Podcasts.isShow(null))
    }

    @Test
    fun `shows open only while podcasts are shown`() {
        val card = json(
            """{"title":{"runs":[{"text":"Radiolab"}]},"subtitle":{"runs":[{"text":"WNYC Studios"}]},
            "navigationEndpoint":${opens("MPSPPL1", "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE")}}""",
        )
        assertNull(Parse.twoRow(card))
        Podcasts.shown = true
        val c = assertNotNull(Parse.twoRow(card))
        assertEquals(Target.Playlist("MPSPPL1"), c.target)
        assertEquals(ItemKind.Podcast, c.kind)
    }

    @Test
    fun `a shelf of episodes`() {
        val shelf = json(
            """{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"New episodes"}]}}},
            "contents":[{"musicMultiRowListItemRenderer":$episode}]}}""",
        )
        assertNull(Parse.shelf(shelf, podcasts = false))
        val s = assertNotNull(Parse.shelf(shelf, podcasts = true))
        val songs = s.kind as ShelfKind.Songs
        assertEquals(3, songs.rows)
        assertEquals("gjhnOKvSeXA", songs.tracks.single().id)
    }

    @Test
    fun `a show's page lists its episodes and says how many only when it knows`() {
        fun page(more: String) = json(
            """{"contents":{"twoColumnBrowseResultsRenderer":{
            "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Radiolab"}]}}}]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[{"musicMultiRowListItemRenderer":$episode}]$more}}]}}}}}""",
        )
        val all = assertNotNull(PageParse.playlist(page(""), "MPSPPL1"))
        assertEquals("MPSPPL1", all.id)
        assertEquals(listOf("The Good Show"), all.tracks.map { it.title })
        assertEquals(1L, all.count)
        assertNull(all.continuation)
        val first = assertNotNull(PageParse.playlist(page(""","continuations":[{"nextContinuationData":{"continuation":"NEXT"}}]"""), "MPSPPL1"))
        assertEquals("NEXT", first.continuation)
        assertNull(first.count)
        // Its later pages are plain shelves.
        val more = PageParse.playlistMore(json("""{"continuationContents":{"musicShelfContinuation":{"contents":[{"musicMultiRowListItemRenderer":$episode}]}}}"""))
        assertEquals(1, more.tracks.size)
    }

    @Test
    fun `a suggested episode plays by its show, and only with podcasts shown`() {
        val answer = json("""{"contents":[{},{"searchSuggestionsSectionRenderer":{"contents":[{"musicResponsiveListItemRenderer":${row("xjZ31IKfu4Q", "The Buried Bodies Case", run("Episode"), run(" • "), run("Dec 28, 2025"), run(" • "), show("Radiolab", "MPSPPL1"))}}]}}]}""")
        assertTrue(Parse.suggestedHits(answer, podcasts = false).isEmpty())
        val c = Parse.suggestedHits(answer, podcasts = true).single()
        assertEquals("Episode • Dec 28, 2025 • Radiolab", c.detail)
        assertEquals("Radiolab", (c.target as Target.Song).track.artistLine)
    }

    @Test
    fun `the account's lists of episodes have an end`() {
        assertFalse(isEndlessMix("RDPN"))
        assertTrue(isEndlessMix("RDTMAK5uy_1"))
        assertTrue(listOf("RDPN", "SE", "MPSPPL1").all(Podcasts::listsEpisodes))
        assertFalse(Podcasts.listsEpisodes("PL1"))
    }

    @Test
    fun `an episode in the queue panel names its show`() {
        val t = assertNotNull(Parse.panelItem(json("""{"videoId":"gjhnOKvSeXA","title":{"runs":[{"text":"The Good Show"}]},"longBylineText":{"runs":[${show("Radiolab", "MPSPPL1")}]}}""")))
        assertTrue(t.episode)
    }

    @Test
    fun `Home's Podcasts chip shows with podcasts`() {
        val home = json(
            """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[],
            "header":{"chipCloudRenderer":{"chips":[{"chipCloudChipRenderer":{"text":{"runs":[{"text":"Podcasts"}]},"navigationEndpoint":{"browseEndpoint":{"params":"ggNCSgQIDBAD"}}}}]}}}}}}]}}}""",
        )
        assertTrue(Parse.home(home).chips.isEmpty())
        Podcasts.shown = true
        assertEquals("ggNCSgQIDBAD", Parse.home(home).chips.single().params)
    }
}
