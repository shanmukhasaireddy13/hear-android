package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JamWireTest {
    private fun fixture(name: String): String =
        javaClass.getResource("/fixtures/$name")!!.readText()

    private val ok = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
    private fun song(id: String, thumb: String = ok) = Track(id = id, title = id, thumbs = listOf(Thumb(thumb, 60, 60)))

    @Test
    fun readsTheDesktopAppsState() {
        val m = JamWire.decode(fixture("desktop-state.json"))
        assertIs<InMsg.State>(m)
        assertEquals(1764950000123, m.ts)
        val s = m.state
        assertEquals(3, s.queue.size)
        assertEquals(0, s.index)
        assertEquals("dQw4w9WgXcQ", s.vid)
        assertEquals(61234, s.pos)
        assertTrue(s.playing)
        val rick = s.queue[0]
        assertEquals("Never Gonna Give You Up", rick.title)
        assertEquals(listOf(Link("Rick Astley", "UCuAXFkgsw1L7xaCfnd5JJOw")), rick.artists)
        assertEquals(Link("Whenever You Need Somebody", "MPREb_abc"), rick.album)
        assertEquals(213, rick.duration)
        assertEquals(2, rick.thumbs.size)
        assertFalse(rick.explicit)
        val d = s.queue[1]
        assertTrue(d.explicit && d.musicVideo && d.video)
        assertEquals(3, d.trackNr)
        assertEquals(8_000_000_000L, d.plays)
        assertEquals(Link("Luis Fonsi", null), d.artists[0])
        // A picture from anywhere else is dropped; the song stays.
        assertEquals(listOf("https://i.ytimg.com/vi/kJQP7kiw5Fk/hqdefault.jpg"), d.thumbs.map { it.url })
        assertEquals(listOf(null, QueueEntry("6f1c2a52-0d0e-4e44-9a43-7b0f5b2a7c11", "m-b", "Sam"), QueueEntry("1b2d1a40-3f43-4a55-8e33-0a4b2c7d9e01", "m-a", null)), s.entries)
        assertEquals(mapOf("kJQP7kiw5Fk" to "Sam"), s.by)
    }

    @Test
    fun writesSongsTheWayTheDesktopAppReadsThem() {
        val t = Track(
            id = "dQw4w9WgXcQ", title = "Never", artists = listOf(Link("Rick", "UC1"), Link("Other")),
            album = null, duration = 213,
            thumbs = listOf(
                Thumb("https://lh3.googleusercontent.com/x=w1200", 1200, 1200),
                Thumb("https://lh3.googleusercontent.com/x=w60", 60, 60),
                Thumb("https://lh3.googleusercontent.com/x=w120", 120, 120),
                Thumb("http://lh3.googleusercontent.com/x=w30", 30, 30),
            ),
        )
        val o = JamWire.encodeTrack(t)
        // Every field the desktop app's song has, in its names; the false flags left out.
        assertEquals(setOf("id", "title", "artists", "album", "duration", "thumbs", "track_nr", "plays"), o.keys)
        assertEquals(JsonNull, o["album"])
        assertEquals(JsonNull, o["track_nr"])
        val artists = o["artists"]!!.jsonArray
        assertEquals(JsonNull, artists[1].jsonObject["id"])
        assertEquals("UC1", artists[0].jsonObject["id"]!!.jsonPrimitive.content)
        // Only pictures guests keep, the two smallest, as url/width/height.
        val thumbs = o["thumbs"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("https://lh3.googleusercontent.com/x=w60", "https://lh3.googleusercontent.com/x=w120"), thumbs.map { it["url"]!!.jsonPrimitive.content })
        assertEquals(setOf("url", "width", "height"), thumbs[0].keys)
        val flagged = JamWire.encodeTrack(t.copy(explicit = true, video = true, musicVideo = true))
        assertEquals(JsonPrimitive(true), flagged["explicit"])
        assertEquals(JsonPrimitive(true), flagged["music_video"])
        assertEquals(JsonPrimitive(true), flagged["video"])
        // And it reads back.
        assertEquals(t.copy(thumbs = t.thumbs.subList(1, 3)), JamWire.decodeTrack(o))
    }

    @Test
    fun stateRoundTripsWithEntriesAndTheRequiredMaps() {
        val a = QueueEntry.new("a", "Alice")
        val b = QueueEntry.new("b", "Bob")
        val song = song("dQw4w9WgXcQ")
        val rows = listOf(HostRow(song, a), HostRow(song, null), HostRow(song, b))
        val state = HostSender.roomState(rows, 1, Tick("dQw4w9WgXcQ", 5000, true))
        val text = JamWire.state(state)
        val o = Json.parseToJsonElement(text).jsonObject
        assertEquals("state", o["t"]!!.jsonPrimitive.content)
        for (k in listOf("queue", "index", "by", "owner", "entries", "vid", "pos", "playing")) assertNotNull(o[k], k)
        assertIs<JsonObject>(o["by"])
        // The relay echoes it with its time stamp.
        val back = JamWire.decode(text.dropLast(1) + ""","ts":7}""")
        assertIs<InMsg.State>(back)
        assertEquals(listOf(a, null, b), back.state.entries)
        assertEquals(1, back.state.index)
        // No one added anything: entries are left out, `by` is still an (empty) object.
        val plain = Json.parseToJsonElement(JamWire.state(HostSender.roomState(listOf(HostRow(song, null)), 0, Tick("", 0, false)))).jsonObject
        assertNull(plain["entries"])
        assertEquals(JsonObject(emptyMap()), plain["by"])
    }

    @Test
    fun theHostsRulesForGuestsTravelWithTheState() {
        fun read(extra: String): RoomState? =
            (JamWire.decode(stateJson(emptyList(), vid = "").dropLast(1) + extra + "}") as? InMsg.State)?.state
        // Older hosts say nothing: five songs, none right away.
        assertEquals(5, read("")!!.guestWaiting)
        assertFalse(read("")!!.playNow)
        // null is no limit, and a number is that many.
        assertNull(read(""","guest_waiting":null""")!!.guestWaiting)
        assertEquals(20, read(""","guest_waiting":20""")!!.guestWaiting)
        assertTrue(read(""","play_now":true""")!!.playNow)
        // Anything else is not a state either app reads.
        for (bad in listOf(""","guest_waiting":-1""", ""","guest_waiting":"x"""", ""","play_now":null""", ""","play_now":1""")) {
            assertNull(read(bad), bad)
        }
        // And what this phone sends as host reads back, unlimited as null.
        for (cap in listOf(5, 10, 20, null)) for (now in listOf(true, false)) {
            val text = JamWire.state(HostSender.roomState(emptyList(), 0, Tick("", 0, false), now, cap))
            assertTrue(""""guest_waiting":$cap""" in text, text)
            assertEquals(now, "play_now" in text, text)
            val back = JamWire.decode(text.dropLast(1) + ""","ts":7}""")
            assertIs<InMsg.State>(back)
            assertEquals(cap, back.state.guestWaiting)
            assertEquals(now, back.state.playNow)
        }
        // A change of either is sent to the room.
        fun sig(now: Boolean, cap: Int?) = HostSender.signature(emptyList(), emptyList(), 0, "", false, 0, now, cap)
        assertEquals(4, setOf(sig(false, 5), sig(true, 5), sig(false, 10), sig(false, null)).size)
    }

    @Test
    fun playNextCarriesNowOnlyWhenSet() {
        val t = song("dQw4w9WgXcQ")
        val plain = JamWire.encodeCmd(Cmd.Next(t))
        assertNull(plain["now"])
        assertEquals(Cmd.Next(t, now = false), JamWire.decodeCmd(plain))
        val now = JamWire.encodeCmd(Cmd.Next(t, now = true))
        assertEquals(JsonPrimitive(true), now["now"])
        assertEquals(Cmd.Next(t, now = true), JamWire.decodeCmd(now))
    }

    @Test
    fun songsFromTheRoomAreChecked() {
        assertEquals(1, JamWire.peerTrack(song("dQw4w9WgXcQ"), null)?.thumbs?.size)
        // An id that would be a path, or anything that is not a video id.
        for (id in listOf("../../../../x", """C:\Windows\x""", """\\host\share\x""", "/tmp/ytmrs-poc", "dQw4w9WgXcQ/", "short", "")) {
            assertNull(JamWire.peerTrack(song(id), null), id)
        }
        assertNull(JamWire.peerTrack(song("dQw4w9WgXcQ"), "../x"))
        // Pictures from anywhere else are dropped; the song stays.
        for (url in listOf(
            """file://\\host\share\a.jpg""",
            "http://i.ytimg.com/vi/x/a.jpg",
            "https://evil.example/a.jpg",
            "https://ytimg.com.evil.example/a.jpg",
            "https://evilytimg.com/a.jpg",
            "https://user@i.ytimg.com/a.jpg",
            "https://i.ytimg.com:8080/a.jpg",
            "https://127.0.0.1/a.jpg",
        )) {
            assertEquals(0, JamWire.peerTrack(song("dQw4w9WgXcQ", url), null)?.thumbs?.size, url)
        }
        assertTrue(JamWire.youtubeImage("https://lh3.googleusercontent.com/abc=w120"))
        assertTrue(JamWire.youtubeImage("https://yt3.ggpht.com/abc"))
        assertTrue(JamWire.youtubeImage("https://ytimg.com"))
    }

    private fun stateJson(queue: List<String>, vid: String = "dQw4w9WgXcQ", entries: String? = null): String {
        val q = queue.joinToString(",") { JamWire.encodeTrack(song(it)).toString() }
        val e = entries?.let { ""","entries":$it""" } ?: ""
        return """{"t":"state","queue":[$q],"index":0,"by":{},"vid":"$vid","pos":0,"playing":false,"ts":1$e}"""
    }

    @Test
    fun oneBadSongDropsTheWholeState() {
        assertIs<InMsg.State>(JamWire.decode(stateJson(listOf("dQw4w9WgXcQ"))))
        assertNull(JamWire.decode(stateJson(listOf("dQw4w9WgXcQ", "../x"))))
        assertNull(JamWire.decode(stateJson(emptyList(), vid = "../x")))
        assertIs<InMsg.State>(JamWire.decode(stateJson(emptyList(), vid = "")))
        // Entries must line up with the queue, with unique, non-empty ids.
        assertIs<InMsg.State>(JamWire.decode(stateJson(listOf("dQw4w9WgXcQ"), entries = """[{"id":"x","owner":"a","by":null}]""")))
        assertNull(JamWire.decode(stateJson(listOf("dQw4w9WgXcQ", "dQw4w9WgXcQ"), entries = """[{"id":"x","owner":"a"}]""")))
        assertNull(JamWire.decode(stateJson(listOf("dQw4w9WgXcQ", "dQw4w9WgXcQ"), entries = """[{"id":"x","owner":"a"},{"id":"x","owner":"b"}]""")))
        assertNull(JamWire.decode(stateJson(listOf("dQw4w9WgXcQ"), entries = """[{"id":"","owner":"a"}]""")))
        // A song without its arrays is not one the desktop app reads either.
        assertNull(JamWire.decodeTrack(Json.parseToJsonElement("""{"id":"dQw4w9WgXcQ","title":"x","thumbs":[]}""")))
        assertNull(JamWire.decodeTrack(Json.parseToJsonElement("""{"id":"dQw4w9WgXcQ","title":"x","artists":[]}""")))
    }

    @Test
    fun parsesServerMessages() {
        val tick = JamWire.decode("""{"t":"tick","vid":"x","pos":1200,"playing":true,"ts":5}""")
        assertEquals(InMsg.TickMsg(Tick("x", 1200, true), 5), tick)
        val seek = JamWire.decode("""{"t":"req","from":"a","name":"Sam","cmd":{"k":"seek","pos":3000}}""")
        assertEquals(InMsg.Req("a", "Sam", Cmd.Seek(3000)), seek)
        val w = JamWire.decode("""{"t":"welcome","you":"a","host":"a","control":false,"members":[{"id":"a","name":"Sam"}],"state":null,"tick":null,"now":1}""")
        assertIs<InMsg.Welcome>(w)
        assertTrue(w.queue) // older relays say nothing about adding: on
        assertEquals(listOf(Member("a", "Sam")), w.members)
        assertEquals(InMsg.Control(true, false), JamWire.decode("""{"t":"control","on":true,"queue":false}"""))
        assertEquals(InMsg.Pong(10, 20), JamWire.decode("""{"t":"pong","c":10,"s":20}"""))
        assertEquals(InMsg.Error("not_found", null), JamWire.decode("""{"t":"error","code":"not_found"}"""))
        assertEquals(InMsg.Ended, JamWire.decode("""{"t":"ended"}"""))
        assertNull(JamWire.decode("pong"))
        assertNull(JamWire.decode("""{"t":"what"}"""))
        // A request whose song is not a video is dropped.
        val bad = JamWire.request(Cmd.Add(song("dQw4w9WgXcQ"))).replace("dQw4w9WgXcQ", "../../x")
        assertNull(JamWire.decode(bad.replace("\"t\":\"req\"", "\"t\":\"req\",\"from\":\"a\",\"name\":\"b\"")))
    }

    @Test
    fun aNameCantTurnTheTextAroundIt() {
        // The characters that change the direction of text go, a name that reads from right to left stays as it is.
        assertEquals(
            InMsg.Members("a", listOf(Member("a", "Sam"), Member("b", "\u05d3\u05e0\u05d4"))),
            JamWire.decode("""{"t":"members","host":"a","members":[{"id":"a","name":" \u202eSam\u2069\n"},{"id":"b","name":"\u200f\u05d3\u05e0\u05d4"}]}"""),
        )
        assertEquals(InMsg.Req("a", "Sam", Cmd.Skip), JamWire.decode("""{"t":"req","from":"a","name":"\u2067Sam","cmd":{"k":"skip"}}"""))
        val state = stateJson(listOf("dQw4w9WgXcQ"), entries = """[{"id":"x","owner":"a","by":"\u202eSam"}]""")
            .replace("\"by\":{}", "\"by\":{\"dQw4w9WgXcQ\":\"\\u202eSam\"}")
        val s = assertIs<InMsg.State>(JamWire.decode(state)).state
        assertEquals("Sam", s.entries.single()?.by)
        assertEquals(mapOf("dQw4w9WgXcQ" to "Sam"), s.by)
        val long = assertIs<InMsg.Req>(JamWire.decode("""{"t":"req","from":"a","name":"${"x".repeat(500)}","cmd":{"k":"skip"}}"""))
        assertEquals(100, long.name.length)
    }

    @Test
    fun commandsUseTheDesktopAppsTags() {
        val t = song("dQw4w9WgXcQ")
        val tags = listOf(Cmd.Add(t), Cmd.Next(t), Cmd.Toggle, Cmd.Skip, Cmd.Prev, Cmd.Seek(3000), Cmd.Jump(4)).map { cmd ->
            val o = Json.parseToJsonElement(JamWire.request(cmd)).jsonObject
            assertEquals("req", o["t"]!!.jsonPrimitive.content)
            val c = o["cmd"]!!.jsonObject
            assertEquals(cmd, JamWire.decodeCmd(c))
            c["k"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("add", "next", "toggle", "skip", "prev", "seek", "jump"), tags)
        assertFalse(Cmd.Add(t).isControl)
        assertFalse(Cmd.Next(t).isControl)
        assertTrue(Cmd.Jump(0).isControl && Cmd.Toggle.isControl)
        assertEquals("""{"t":"control","on":true,"queue":false}""", JamWire.control(true, false))
        assertEquals("""{"t":"ping","c":12}""", JamWire.ping(12))
        assertEquals("tick", Json.parseToJsonElement(JamWire.tick(Tick("dQw4w9WgXcQ", 1, true))).jsonObject["t"]!!.jsonPrimitive.content)
    }

    @Test
    fun theRelaysRefusalsInTheAppsWords() {
        assertEquals(JamReason.HostOnlyPlayback, JamConnection.reasonFor("denied", "Only the host can control playback"))
        assertEquals(JamReason.AddingOff, JamConnection.reasonFor("denied", "The host turned off adding songs"))
        assertEquals(JamReason.HostOnly, JamConnection.reasonFor("denied", "Only the host can do that"))
        assertEquals(JamReason.HostOnly, JamConnection.reasonFor("denied", null))
        assertEquals(JamReason.Text("Something else"), JamConnection.reasonFor("denied", "Something else"))
        assertEquals(JamReason.SlowDown, JamConnection.reasonFor("rate", "x"))
        assertEquals(JamReason.NotFound, JamConnection.reasonFor("not_found", null))
        assertEquals(JamReason.Taken, JamConnection.reasonFor("taken", null))
        assertEquals(JamReason.Full, JamConnection.reasonFor("full", null))
        assertEquals(JamReason.Text("bad"), JamConnection.reasonFor("bad", null))
    }
}
