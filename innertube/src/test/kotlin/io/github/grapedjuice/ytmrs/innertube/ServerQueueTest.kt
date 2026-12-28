package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ServerQueueTest {
    private fun fixture() = InnerTube.json.parseToJsonElement(ServerQueueTest::class.java.getResource("/fixtures/server_queue.json")!!.readText())

    @Test
    fun theRequestAsksForTheAccountsQueue() {
        val b = ServerQueueParse.body()
        assertEquals("WATCH_NEXT_TYPE_GET_QUEUE", b["watchNextType"].str)
        assertEquals("", b["queueContextParams"].str)
        assertEquals(true, b["enablePersistentPlaylistPanel"].bool)
        assertEquals(true, b["isAudioOnly"].bool)
    }

    @Test
    fun theQueueHasItsSongsTheSelectedOneAndWhenItWasPlayed() {
        val q = assertNotNull(ServerQueueParse.parse(fixture()))
        assertEquals(listOf("ARfJ55bUAw0", "oz7-7ouXUJU", "JWxoRY7AFSw"), q.tracks.map { it.id })
        // The wrapped item is the selected one.
        assertEquals(1, q.index)
        assertEquals(1760000000L, q.watchedAt)
        assertEquals(true, q.tracks.all { it.title.isNotBlank() })
    }

    @Test
    fun anAnswerWithoutASelectedSongHasNoQueue() {
        val text = ServerQueueTest::class.java.getResource("/fixtures/server_queue.json")!!.readText().replace("\"selected\": true", "\"selected\": false")
        assertNull(ServerQueueParse.parse(InnerTube.json.parseToJsonElement(text)))
    }

    @Test
    fun anAnswerWithoutAQueueIsNull() {
        assertNull(ServerQueueParse.parse(InnerTube.json.parseToJsonElement("{}")))
        assertNull(ServerQueueParse.parse(InnerTube.json.parseToJsonElement("""{"contents":{}}""")))
    }

    @Test
    fun withoutATimestampItIsZero() {
        val text = ServerQueueTest::class.java.getResource("/fixtures/server_queue.json")!!.readText().replace("\"seconds\": \"1760000000\"", "\"x\": 1")
        assertEquals(0L, ServerQueueParse.parse(InnerTube.json.parseToJsonElement(text))!!.watchedAt)
    }
}
