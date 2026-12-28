package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsNeteaseTest {
    private fun json(s: String) = InnerTube.json.parseToJsonElement(s)
    private fun matches(hits: String, title: String, artist: String, ms: Int) = LyricsNetease.matches(json(hits), title, artist, ms)
    private fun match(hits: String, title: String, artist: String, ms: Int) = matches(hits, title, artist, ms).firstOrNull()

    @Test
    fun theTitleBeforeItsTranslation() {
        for ((title, base) in listOf(
            "夜に駆ける (Yoru ni Kakeru)" to "夜に駆ける",
            "夜に駆ける（Yoru ni Kakeru）" to "夜に駆ける",
            "夜に駆ける 【Yoru ni Kakeru】" to "夜に駆ける",
            "孤勇者 - Warrior of the Darkness" to "孤勇者",
            "孤勇者 (《英雄聯盟:雙城之戰》動畫劇集中文主題曲) - Warrior of the Darkness" to "孤勇者",
            "孤勇者 (Live) - Warrior of the Darkness" to "孤勇者 (Live)",
            "夜 － Ｙｏｒｕ" to "夜",
            "すき！ (Suki!)" to "すき！",
            "夜に駆ける (Feather)" to "夜に駆ける",
        )) assertEquals(base, LyricsNetease.titleBeforeTranslation(title), title)
        // A title in Latin letters, a version, a guest, and the translation first stay whole.
        for (title in listOf(
            "Lemon", "Lemon (Remix)", "夜に駆ける (Live)", "夜に駆ける（Ｌｉｖｅ）", "夜に駆ける (feat. Someone)", "夜に駆ける - feat. Someone", "夜 (w/ Someone)",
            "曲 (Foo (Bar))", "曲 [Yoru (Night)]", "曲 (Foo [Bar)", "夜)", "Yoru ni Kakeru (夜に駆ける)", "(Yoru ni Kakeru)", "",
            "孤勇者 - Live", "Love - Hate", "孤勇者 - 另一条路", "晴天 - 2", "Élan - Part II", "夜に駆ける (TV Size)", "夜に駆ける (From THE FIRST TAKE)",
        )) assertNull(LyricsNetease.titleBeforeTranslation(title), title)
    }

    @Test
    fun aSongIsFoundByTitleArtistAndLength() {
        val found = """[{"name":"Song","artists":[{"name":"Cover Artist"}],"duration":180000,"id":1},
            {"name":"Song (Live)","artists":[{"name":"Artist"}],"duration":180000,"id":2},
            {"name":"Song","artists":[{"name":"Artist"}],"duration":189000,"id":3},
            {"name":"Ｓｏｎｇ","artists":[{"name":"Artist"}],"duration":181000,"id":4}]"""
        assertEquals(4, match(found, "Song", "artist", 180000))
        assertNull(match(found, "Song", "Al", 180000))
        val chinese = """[{"name":"晴天","tns":["Sunny Day"],"ar":[{"name":"周杰伦","alias":["Jay Chou"]}],"dt":269000,"id":1},
            {"name":"晴天 (Live)","ar":[{"name":"周杰伦","alias":["Jay Chou"]}],"dt":270000,"id":2}]"""
        assertEquals(1, match(chinese, "Sunny Day", "Jay Chou", 269500))
        assertEquals(1, match(chinese, "晴天 (Sunny Day)", "Jay Chou", 269500))
        assertEquals(2, match(chinese, "晴天 (Live)", "Jay Chou", 270000))
        assertNull(match(chinese, "晴天", "Someone Else", 271000))
    }

    @Test
    fun slowedAndSpedUpReleasesMatchTheirOwn() {
        val found = """[{"name":"Apple Vines","ar":[{"name":"The Autocollants"}],"dt":159386,"id":1},
            {"name":"Apple Vines (Slowed Down)","ar":[{"name":"The Autocollants"}],"dt":167775,"id":2},
            {"name":"Apple Vines (Sped Up)","ar":[{"name":"The Autocollants"}],"dt":144896,"id":3}]"""
        assertEquals(2, match(found, "Apple Vines (Slowed)", "The Autocollants", 168000))
        assertEquals(3, match(found, "Apple Vines (Speed Up)", "The Autocollants", 145000))
        assertEquals(1, match(found, "Apple Vines", "The Autocollants", 159000))
    }

    @Test
    fun anArtistInAnotherScriptNeedsTheTitleAndLength() {
        val found = """[{"name":"Lemon","ar":[{"name":"米津玄師"}],"dt":256000,"id":1},
            {"name":"Lemon","ar":[{"name":"米津玄師"}],"dt":255883,"id":2},
            {"name":"Lemon","ar":[{"name":"Raon"}],"dt":256400,"id":3}"""
        // Its other release comes after it, for its word timing.
        assertEquals(listOf(1L, 2L), matches("$found]", "Lemon", "Kenshi Yonezu", 256000))
        assertNull(match("$found]", "Lemon", "Kenshi Yonezu", 258000))
        // Two artists in that script with one that long: too close to call.
        assertNull(match("""$found,{"name":"Lemon","ar":[{"name":"柠檬乐队"}],"dt":256100,"id":4}]""", "Lemon", "Kenshi Yonezu", 256000))
    }

    @Test
    fun translationsStayOnTheirLines() {
        val got = LyricsNetease.lyrics(
            json(
                """{"lrc":{"lyric":"{\"t\":0,\"c\":[{\"tx\":\"作词: \"},{\"tx\":\"Writer\"}]}\n[00:01.00]First\n[00:02.00]Second\n[00:03.00]Third"},
                "tlyric":{"lyric":"[by:someone]\n[00:01.02]第一\n[00:03.00]第三"},"romalrc":{"lyric":"[00:02.00]sekando"}}""",
            ),
            5000,
        )
        assertEquals(listOf(LyricsProvider.NeteaseSynced), got.map { it.provider })
        assertEquals(listOf("Writer"), got[0].songwriters)
        assertEquals(listOf("第一", null, "第三"), got[0].lines.map { it.translations["zh-Hans"] })
        assertEquals("sekando", got[0].lines[1].romanization)
    }

    @Test
    fun wordTimedLinesTakeTheExtrasOfTheSameLine() {
        val got = LyricsNetease.lyrics(
            json(
                """{"lrc":{"lyric":"[00:01.00]Hello world\n[00:03.00]版权管理方：Somebody\n[00:04.00]Again"},
                "yrc":{"lyric":"{\"t\":0,\"c\":[{\"tx\":\"作曲: \"},{\"tx\":\"Writer\"}]}\n[0,0](0,0,0) 作词 : Writer\n[1100,1500](1100,600,0)Hello (1700,900,0)world\n[4050,800](4050,800,0)(Again)"},
                "tlyric":{"lyric":"[00:01.00]你好世界\n[00:04.00]再一次"}}""",
            ),
            6000,
        )
        assertEquals(listOf(LyricsProvider.NeteaseWord, LyricsProvider.NeteaseSynced), got.map { it.provider })
        assertEquals(LyricsSync.Word, got[0].sync)
        val sung = got[0].lines.filter { !it.instrumental }
        assertEquals(listOf("Hello world", "(Again)"), sung.map { it.text })
        assertEquals(listOf(Triple(1100, 1700, "Hello "), Triple(1700, 2600, "world")), sung[0].words.map { Triple(it.startMs, it.endMs, it.text) })
        assertEquals("再一次", sung[1].translations["zh-Hans"])
        assertEquals(listOf("Hello world", "Again"), got[1].lines.map { it.text })
    }

    @Test
    fun untimedLyricsArePlainAndInstrumentalsHaveNone() {
        val plain = LyricsNetease.lyrics(json("""{"lrc":{"lyric":"[by:someone]\nFirst line\nSecond line"}}"""), 5000)
        assertEquals(listOf(LyricsProvider.NeteasePlain), plain.map { it.provider })
        assertEquals(listOf("First line", "Second line"), plain[0].lines.map { it.text })
        assertTrue(LyricsNetease.lyrics(json("""{"lrc":{"lyric":"[00:00.00] 纯音乐，请欣赏\n"}}"""), 5000).isEmpty())
        assertTrue(LyricsNetease.lyrics(json("""{"nolyric":true}"""), 5000).isEmpty())
        val oneTime = LyricsNetease.lyrics(json("""{"lrc":{"lyric":"[00:00.00]First\n[00:00.00]Second\n[00:30.00]"}}"""), 40000)
        assertEquals(listOf(LyricsProvider.NeteasePlain), oneTime.map { it.provider })
    }
}
