package io.github.grapedjuice.ytmrs.link

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkWireTest {
    private fun id(i: Int) = "song%07d".format(i)
    private fun song(i: Int, title: String = "Song $i") = Track(id = id(i), title = title, artists = listOf(Link("Someone", "UC1")), duration = 200)
    private fun read(text: String) = LinkWire.read(Json.parseToJsonElement(text) as JsonObject)
    private val rick = """{"id":"dQw4w9WgXcQ","title":"Never","artists":[{"name":"Rick","id":null}],"album":null,"duration":213,"thumbs":[],"track_nr":null,"plays":null,"stands_for":null}"""

    @Test
    fun readsTheComputersState() {
        val s = assertIs<LinkIn.State>(
            read(
                """{"t":"state","track":$rick,"index":3,"count":41,"playing":true,"loading":false,"pos":61250,"dur":214000,
                "liked":true,"disliked":false,"repeat":"all","shuffle":true,"volume":0.85,"jam":null,"queue":17,"cmd":4}""",
            ),
        ).state
        assertEquals("dQw4w9WgXcQ", s.track?.id)
        assertEquals(LinkState(s.track, 3, 41, true, false, 61250, 214000, true, false, LinkRepeat.All, true, 0.85f, false, false, 17, 4), s)
        val quiet = assertIs<LinkIn.State>(read("""{"t":"state","track":null,"playing":false,"jam":"guest","volume":7,"repeat":"backwards","pos":-5}""")).state
        assertEquals(LinkState(jam = true), quiet)
        assertNull(read("""{"t":"state","track":null}"""))
        assertEquals(LinkIn.Come, read("""{"t":"come"}"""))
        for ((said, speed) in listOf("1.5" to 1.5f, "0.5" to 0.5f, "0" to 1f, "-2" to 1f, "1e9" to 1f, "null" to 1f, "\"fast\"" to 1f)) {
            assertEquals(speed, assertIs<LinkIn.State>(read("""{"t":"state","playing":true,"speed":$said}""")).state.speed, said)
        }
    }

    @Test
    fun queueItemsKeepTheirPlaces() {
        val q = assertIs<LinkIn.Queue>(read("""{"t":"queue","queue":17,"first":40,"items":[$rick,{"id":"nope"},$rick]}"""))
        assertEquals(listOf(40, 42), q.items.map { it.first })
        assertNull(read("""{"t":"queue","queue":17,"first":-1,"items":[]}"""))
    }

    @Test
    fun aQueueHandedBackKeepsItsSong() {
        val g = assertIs<LinkIn.Give>(read("""{"t":"give","re":8,"items":[{"id":"bad"},$rick,$rick],"index":1,"pos":10,"playing":true,"order":["dQw4w9WgXcQ",3],"title":"Mix"}"""))
        assertEquals(8, g.re)
        assertEquals(2, g.queue.items.size)
        assertEquals(0, g.queue.index)
        assertEquals(listOf("dQw4w9WgXcQ"), g.queue.order)
        assertEquals("Mix", g.queue.title)
        fun title(said: String) = assertIs<LinkIn.Give>(read("""{"t":"give","re":8,"items":[$rick],"index":0,"title":"$said"}""")).queue.title
        assertEquals("My mix", title("\u202eMy\u2066 mix"))
        assertNull(title("\u200f "))
        assertNull(read("""{"t":"give","re":8,"items":[{"id":"bad"},$rick],"index":0}"""), "the song to play can't be read")
        assertNull(read("""{"t":"give","items":[$rick],"index":0}"""), "only as an answer")
    }

    @Test
    fun commandsAreWrittenAsAgreed() {
        fun text(c: LinkCmd) = LinkWire.cmd(4, c).toString()
        assertEquals("""{"t":"cmd","n":4,"k":"pause"}""", text(LinkCmd.Pause))
        assertEquals("""{"t":"cmd","n":4,"k":"seek","pos":0}""", text(LinkCmd.Seek(-3)))
        assertEquals("""{"t":"cmd","n":4,"k":"volume","value":0.35}""", text(LinkCmd.Volume(0.35f)))
        assertEquals("""{"t":"cmd","n":4,"k":"like","value":true}""", text(LinkCmd.Like(true)))
        assertEquals("""{"t":"cmd","n":4,"k":"repeat","value":"one"}""", text(LinkCmd.Repeat(LinkRepeat.One)))
        assertEquals("""{"t":"cmd","n":4,"k":"move","from":7,"to":4,"id":"dQw4w9WgXcQ"}""", text(LinkCmd.Move(7, 4, "dQw4w9WgXcQ")))
        assertTrue(text(LinkCmd.Add(song(1), true)).endsWith(""","next":true}"""))
    }

    @Test
    fun theComputersCommandsAreTheOnesTheComputerTakes() {
        val all = listOf(
            LinkCmd.Play, LinkCmd.Pause, LinkCmd.Moved, LinkCmd.Next, LinkCmd.Prev, LinkCmd.Shuffle, LinkCmd.Seek(61_250), LinkCmd.Volume(0.35f),
            LinkCmd.Like(true), LinkCmd.Dislike(false), LinkCmd.Repeat(LinkRepeat.One), LinkCmd.Jump(3, "dQw4w9WgXcQ"), LinkCmd.Remove(0, "dQw4w9WgXcQ"),
            LinkCmd.Move(7, 4, "dQw4w9WgXcQ"), LinkCmd.Add(Track("dQw4w9WgXcQ", "Never"), true),
        )
        for (c in all) assertEquals(LinkIn.Cmd(4, c), LinkWire.read(LinkWire.cmd(4, c)))
        assertEquals("""{"t":"cmd","n":4,"k":"pause","moved":true}""", LinkWire.cmd(4, LinkCmd.Moved).toString())
        assertEquals(LinkIn.Cmd(4, LinkCmd.Pause), read("""{"t":"cmd","n":4,"k":"pause","moved":false}"""))
        assertEquals(LinkIn.Watch(true), read("""{"t":"watch","on":true}"""))
        assertEquals(LinkIn.Take(9), read("""{"t":"take","n":9}"""))
        assertEquals(LinkIn.AskQueue, read("""{"t":"queue"}"""))
    }

    @Test
    fun nonsenseIsTurnedDownByItsNumber() {
        val wrong = listOf(
            """"k":"dance"""", """"k":7""", """"index":1""", """"k":"seek"""", """"k":"seek","pos":-1""", """"k":"seek","pos":"5"""", """"k":"seek","pos":1.5""",
            """"k":"volume","value":1.01""", """"k":"volume","value":-0.1""", """"k":"volume","value":"1"""", """"k":"like"""", """"k":"like","value":1""",
            """"k":"repeat","value":"backwards"""", """"k":"jump","index":-1,"id":"dQw4w9WgXcQ"""", """"k":"jump","index":99999999999,"id":"dQw4w9WgXcQ"""",
            """"k":"jump","index":1,"id":"../../etc"""", """"k":"remove","index":1""", """"k":"move","from":1,"id":"dQw4w9WgXcQ"""", """"k":"add","track":{"id":"nope"}""",
        )
        for (w in wrong) assertEquals(LinkIn.Bad(4), read("""{"t":"cmd","n":4,$w}"""), w)
        for (n in listOf(""""n":0,""", """"n":-3,""", """"n":"4",""", "")) assertNull(read("""{"t":"cmd",$n"k":"play"}"""), n)
        assertNull(read("""{"t":"take"}"""))
        assertNull(read("""{"t":"watch","on":"yes"}"""))
        assertEquals(LinkIn.Cmd(4, LinkCmd.Seek(7 * 24 * 3_600_000L)), read("""{"t":"cmd","n":4,"k":"seek","pos":99999999999999}"""))
    }

    @Test
    fun aQueueToPlayHereIsWholeOrNotPlayed() {
        fun give(items: String = "{},$rick,$rick", rest: String = """"index":2,"pos":10,"playing":true,"repeat":"all"""") = read("""{"t":"give","n":5,"items":[$items],$rest}""")
        val q = assertIs<LinkIn.Play>(give()).queue
        assertEquals(LinkQueue(q.items, 1, 10, true, LinkRepeat.All), q)
        assertEquals(2, q.items.size)
        for (rest in listOf(
            """"index":0,"pos":0,"playing":true,"repeat":"off"""", """"index":3,"pos":0,"playing":true,"repeat":"off"""", """"index":1,"pos":-1,"playing":true,"repeat":"off"""",
            """"index":1,"pos":0,"repeat":"off"""", """"index":1,"pos":0,"playing":true""", """"index":1,"pos":0,"playing":true,"repeat":"off","order":"no"""",
        )) assertEquals(LinkIn.Bad(5), give(rest = rest), rest)
        assertIs<LinkIn.Play>(give(List(1000) { rick }.joinToString(",")))
        assertEquals(LinkIn.Bad(5), give(List(1001) { rick }.joinToString(",")))
        val order = List(1001) { "\"dQw4w9WgXcQ\"" }.joinToString(",")
        assertEquals(LinkIn.Bad(5), give(rest = """"index":1,"pos":0,"playing":true,"repeat":"off","order":[$order]"""))
    }

    @Test
    fun thePhonesStateIsReadAsTheComputersIs() {
        val s = LinkState(Track("dQw4w9WgXcQ", "Never"), 3, 41, true, false, 61250, 214000, true, false, LinkRepeat.All, true, 0.35f, true, true, 17, 4, 1.25f)
        assertEquals(s, assertIs<LinkIn.State>(LinkWire.read(LinkWire.state(s))).state)
        assertTrue(LinkWire.state(s).toString().contains(""""volume":0.35,"jam":"host","""))
        val guest = LinkWire.state(s.copy(host = false, speed = 1f, volume = 3f)).toString()
        assertTrue(guest.contains(""""volume":1.0,"jam":"guest","""))
        assertTrue("speed" !in guest)
        // The computer drops a state with a song it can't have, or a place past the end.
        val file = LinkWire.state(s.copy(track = Track("content://media/1", "A file")))
        assertTrue(file.toString().startsWith("""{"t":"state","track":null,"index":3,"count":41,"playing":true,"""))
        assertTrue(LinkWire.state(LinkState(index = 5)).toString().contains(""""index":0,"count":0,"""))
        val endless = LinkWire.state(s.copy(index = 200_000, count = 300_000))
        assertEquals(99_999, endless.number("index"))
        assertEquals(100_000, endless.number("count"))
        assertEquals("""{"t":"tick","pos":0}""", LinkWire.tick(-4).toString())
        assertEquals("""{"t":"no","n":3,"code":"jam"}""", LinkWire.no(3, "jam").toString())
    }

    @Test
    fun thePhonesQueueKeepsItsPlacesAndTheLimit() {
        val q = LinkWire.queue(17, 40, listOf(song(1), Track("content://media/1", "A file"), song(2)))
        assertEquals(3, (q["items"] as JsonArray).size)
        assertEquals(40, q.number("first"))
        assertTrue(LinkWire.queue(17, 0, List(551) { song(it, "é".repeat(3000)) }).toString().toByteArray().size <= LinkWire.MAX)
        val given = assertNotNull(LinkWire.answer(8, LinkQueue(listOf(song(1)), 0, 5, true)))
        assertEquals(8, given.number("re"))
        assertTrue("n" !in given, "the computer takes one with a number for a question")
    }

    @Test
    fun controlNeedsTheOthersItIsMadeOf() {
        val all = LinkCaps.FEATURES
        assertEquals(all, LinkCaps.both(all, all + LinkCaps.SOUND))
        assertEquals(setOf(LinkCaps.REMOTE), LinkCaps.both(all, setOf(LinkCaps.REMOTE, LinkCaps.CONTROL)))
        assertEquals(setOf(LinkCaps.REMOTE, LinkCaps.PLAY), LinkCaps.both(all, setOf(LinkCaps.REMOTE, LinkCaps.PLAY)))
    }

    @Test
    fun aLongQueueIsCutAroundItsSong() {
        val items = List(2000) { song(it) }
        val w = assertNotNull(LinkWire.window(LinkQueue(items, 1000, 5, true, order = items.map { it.id }.reversed())))
        assertEquals(551, w.items.size)
        assertEquals(id(1000), w.items[w.index].id)
        assertEquals(50, w.index)
        assertEquals(w.items.map { it.id }.reversed(), w.order)
        val start = assertNotNull(LinkWire.window(LinkQueue(items, 3, 5, true)))
        assertEquals(504, start.items.size)
        assertEquals(3, start.index)
    }

    @Test
    fun songsNotOnYouTubeStayHere() {
        val mine = Track(id = "content://media/1", title = "A file")
        val w = assertNotNull(LinkWire.window(LinkQueue(listOf(mine, song(1), mine, song(2)), 1, 0, true)))
        assertEquals(listOf(id(1), id(2)), w.items.map { it.id })
        assertEquals(0, w.index)
        assertNull(LinkWire.give(1, LinkQueue(listOf(mine), 0, 0, true)))
        assertNull(LinkWire.give(1, LinkQueue(emptyList(), 0, 0, true)))
    }

    @Test
    fun aSongQueuedTwiceIsInTheOrderTwice() {
        val w = assertNotNull(LinkWire.window(LinkQueue(listOf(song(1), song(2), song(1)), 0, 0, true, order = listOf(id(1), id(1), id(1), id(2), id(9)))))
        assertEquals(listOf(id(1), id(1), id(2)), w.order)
    }

    @Test
    fun aGiveNeverGoesOverTheLimit() {
        val items = List(551) { song(it, "é".repeat(3000)) }
        val g = assertNotNull(LinkWire.give(7, LinkQueue(items, 20, 0, true)))
        assertTrue(g.toString().toByteArray().size <= LinkWire.MAX)
        assertEquals(20, g.number("index"))
        assertTrue((g["items"] as JsonArray).size > 21)
    }

    @Test
    fun putsAreSplit() {
        val big = JsonPrimitive("x".repeat(400_000))
        val parts = LinkWire.put("notes", List(5) { SyncItem("t$it", 5, big) } + SyncItem("huge", 5, JsonPrimitive("x".repeat(LinkWire.MAX))) + SyncItem("gone", 9, null))
        assertTrue(parts.all { it.toString().length <= LinkWire.MAX })
        val back = parts.flatMap { assertIs<LinkIn.Put>(LinkWire.read(it)).items }
        assertEquals(listOf("t0", "t1", "t2", "t3", "t4", "gone"), back.map { it.id })
        assertNull(back.last().data)
        assertEquals(3, LinkWire.list("hidden", List(12_000) { "s$it" to 5L }.toMap()).size)
        assertEquals(1, LinkWire.list("hidden", emptyMap()).size, "an empty list is still said")
    }

    @Test
    fun namesAreOneShortLine() {
        assertEquals("My PC", LinkWire.name(" My\n PC ", "Computer"))
        assertEquals("Computer", LinkWire.name("\u0000 ", "Computer"))
        // Anybody on the network can announce one: it must not turn the row it stands in.
        assertEquals("My PC", LinkWire.name("\u202eMy \u2066PC\u2069\u200f", "Computer"))
        assertEquals("Computer", LinkWire.name("\u202e\u200f", "Computer"))
        val rightToLeft = "\u05d4\u05de\u05d7\u05e9\u05d1 \u05e9\u05dc\u05d9"
        assertEquals(rightToLeft, LinkWire.name("\u200f$rightToLeft", "Computer"))
        assertEquals(40, LinkWire.name("x".repeat(500), "Computer").length)
    }

    @Test
    fun addressesAreNumbersOnly() {
        assertEquals(LinkAddress("192.168.1.20"), LinkAddress.parse(" 192.168.1.20 "))
        assertEquals(LinkAddress("192.168.1.20", 4000), LinkAddress.parse("192.168.1.20:4000"))
        assertEquals("192.168.1.20:4000", LinkAddress("192.168.1.20", 4000).toString())
        assertEquals("192.168.1.20", LinkAddress("192.168.1.20").toString())
        for (bad in listOf("", "192.168.1", "192.168.1.300", "192.168.1.20:", "192.168.1.20:0", "192.168.1.20:99999", "example.com", "http://192.168.1.20", "fd12::1", "1.2.3.4:5:6")) {
            assertNull(LinkAddress.parse(bad), bad)
        }
    }
}
