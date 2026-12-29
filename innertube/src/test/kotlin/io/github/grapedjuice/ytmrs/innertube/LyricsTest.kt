package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun readFixture(name: String): String =
    LyricsTest::class.java.getResource("/fixtures/$name.json")!!.readText()

class LyricsTest {
    @Test
    fun lrcHasATimedLineEach() {
        val l = LyricsParse.lrc("[ti:Song]\n[00:01.50]Hello\n[00:03.50]world\n[01:01.23]late", 70_000)
        assertEquals(listOf("Hello", "world", "late"), l.map { it.text })
        assertEquals(1500, l[0].startMs)
        // A line runs to the next one's start; the last to the song's end.
        assertEquals(3500, l[0].endMs)
        assertEquals(70_000, l[2].endMs)
        assertEquals(LyricsSync.Line, LyricsParse.deriveSync(l))
    }

    @Test
    fun enhancedLrcPartsAndSpacing() {
        val l = LyricsParse.lrc("[00:31.69] <00:31.69> Like <00:35.63>   <00:35.64> the <00:35.69>\n[00:40.00] Next", 60_000)
        assertEquals("Like the", l[0].text)
        assertEquals(31_690, l[0].words[0].startMs)
        // Spaced files: word segments are trimmed, and the spaces get their own parts.
        assertEquals("Like", l[0].words[0].text)
        assertEquals(" ", l[0].words[1].text)
        assertEquals(3940, l[0].words[0].endMs - l[0].words[0].startMs)
        assertEquals(40_000, l[1].startMs)
        assertEquals(60_000, l[1].endMs)
        assertEquals(LyricsSync.Word, LyricsParse.deriveSync(l))
    }

    @Test
    fun lrcSkipsCreditsAndReadsTheOffset() {
        val l = LyricsParse.lrc("[offset:+0.5]\n[00:01.00]作词 : 野田洋次郎\n[00:05.00]Hello\n[00:07.00]World", 10_000)
        assertEquals(2, l.size)
        assertEquals(4500, l[0].startMs)
        assertEquals(listOf("野田洋次郎"), LyricsParse.lrcSongwriters("[00:01.00]作词 : 野田洋次郎\n"))
    }

    /** Each line's start, length and text. */
    private fun timed(l: List<LyricLine>) = l.map { Triple(it.startMs, it.endMs - it.startMs, it.text) }

    @Test
    fun anLrcLineWithSeveralTimesIsSungAtEach() {
        assertEquals(
            listOf(Triple(10_000, 10_000, "Verse"), Triple(20_000, 10_000, "Chorus"), Triple(30_000, 30_000, "Bridge"), Triple(60_000, 10_000, "Chorus"), Triple(70_000, 10_000, "")),
            timed(LyricsParse.lrc("[00:10.00]Verse\n[01:00.00][00:20.00]Chorus\n[00:30.00]Bridge\n[01:10.00]", 80_000)),
        )
        assertEquals(
            listOf(Triple(10_000, 10_000, "Chorus"), Triple(20_000, 50_000, "Verse"), Triple(70_000, 20_000, "Chorus")),
            timed(LyricsParse.lrc("[00:10.00][01:10.00]Chorus\n[00:20.00]Verse", 90_000)),
        )
        // With its words timed it is one line, over all of its times.
        val words = LyricsParse.lrc("[00:01.00][00:03.00]<00:01.00>One <00:02.00>two", 5000).single()
        assertEquals(1000 to listOf(1000, 2000), words.startMs to words.words.map { it.startMs })
    }

    @Test
    fun anLrcTimeOutOfOrderDoesNotCutTheLineBeforeIt() {
        assertEquals(listOf(Triple(10_000, 10_000, "A"), Triple(20_000, 10_000, "B")), timed(LyricsParse.lrc("[00:20.00]B\n[00:10.00]A", 30_000)))
        // A blank line stamped 3 s in the middle of a song.
        val l = LyricsParse.lrc("[00:01.00]One\n[01:27.44]Two\n[00:03.00]\n[01:30.76]Three", 100_000)
        assertEquals(Triple(87_440, 3_320, "Two"), timed(l).single { it.third == "Two" })
        // Lines at one time stay as the file has them.
        assertEquals(listOf("Before", "Hello", "你好"), LyricsParse.lrc("[00:05.00]Hello\n[00:05.00]你好\n[00:01.00]Before", 10_000).map { it.text })
    }

    @Test
    fun anLrcTimeWithoutHundredthsIsATime() {
        assertEquals(10_000, LyricsParse.lrc("[00:10]Hi", 20_000).single().startMs)
        assertEquals(
            listOf(5000 to "Hello", 7000 to "World", 12_000 to "World"),
            LyricsParse.lrc("[00:05]Hello\n[00:07] [00:12]World", 15_000).map { it.startMs to it.text },
        )
        // Only in front of a line: a time of day in the words is one of the words.
        assertEquals(listOf(Triple(5000, 5000, "Meet me at [12:30] sharp")), timed(LyricsParse.lrc("[00:05.00]Meet me at [12:30] sharp", 10_000)))
        assertTrue(LyricsParse.lrc("Meet me at [12:30] sharp", 10_000).isEmpty())
        // Brackets around anything else are words too.
        assertEquals("[Verse 1] [x", LyricsParse.lrc("[00:05]" + "[Verse 1] [x", 10_000).single().text)
        assertEquals(listOf("Ann", "Bo"), LyricsParse.lrcSongwriters("[00:01]Written by: Ann, Bo"))
    }

    @Test
    fun aWholeNumberLrcOffsetIsMilliseconds() {
        for ((off, start) in listOf("+500" to 4500, "500" to 4500, "-500" to 5500, "250" to 4750, " 250 " to 4750, "0.5" to 4500, "+0.5" to 4500, "soon" to 5000)) {
            assertEquals(start, LyricsParse.lrc("[offset:$off]\n[00:05.00]Hello\n[00:07.00]World", 10_000)[0].startMs, off)
        }
        val word = LyricsParse.lrc("[offset:500]\n[00:05.00]<00:05.00>Hello", 10_000).single()
        assertEquals(4500 to 4500, word.startMs to word.words.single().startMs)
    }

    @Test
    fun aLineRepeatedToFillTheMemoryIsWrittenOutOnce() {
        assertEquals(1, LyricsParse.lrc("[00:01.00]".repeat(20_000) + "a".repeat(100_000), 0).size)
    }

    @Test
    fun aSongIsJapaneseWithKanaOrWhenItSaysSo() {
        assertEquals(listOf(true, true, false), LyricsParse.japaneseLines(null, listOf("猫に歌う", "青空", "Yeah")))
        assertEquals(listOf(true), LyricsParse.japaneseLines("ja", listOf("青空")))
        assertEquals(listOf(false), LyricsParse.japaneseLines(null, listOf("青空")))
        assertEquals(listOf(false, true), LyricsParse.japaneseLines("zh-Hans", listOf("青空", "猫に歌う")))
        assertEquals(listOf(true, true), LyricsParse.japaneseLines("en", listOf("猫に歌う", "青空")))
        assertEquals(listOf(true, false), LyricsParse.japaneseLines(null, listOf("ﾈｺ", "a・b")))
    }

    @Test
    fun backgroundVocalsAreMarked() {
        val l = LyricsParse.lrc("[00:01.00]<00:01.00>Hi <00:02.00>there [bg: <00:02.50>(ooh)<00:03.00>]\n[00:05.00]x", 8000)
        assertTrue(l[0].words.any { it.background })
        assertFalse(l[0].words.first().background)
    }

    @Test
    fun plainLyricsHaveNoTiming() {
        val l = LyricsParse.plain("One\r\nTwo")
        assertEquals(listOf("One", "Two"), l.map { it.text })
        assertEquals(LyricsSync.None, LyricsParse.deriveSync(l))
    }

    @Test
    fun ttmlTimes() {
        assertEquals(62_345, LyricsParse.ttmlTime("1:02.345"))
        assertEquals(12_500, LyricsParse.ttmlTime("12.5s"))
        assertEquals(250, LyricsParse.ttmlTime("250ms"))
        assertEquals(3_601_000, LyricsParse.ttmlTime("01:00:01.000"))
    }

    @Test
    fun ttmlPartsBackgroundAgentsAndExtras() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xml:lang="ja"><head><metadata><ttm:agent type="person" xml:id="v1"/><ttm:agent type="person" xml:id="v2"/><iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal"><translations><translation xml:lang="en"><text for="L1">Hello world</text></translation></translations><songwriters><songwriter>野田洋次郎</songwriter></songwriters><transliterations><transliteration xml:lang="ja-Latn"><text for="L1"><span begin="1.0" end="2.0">kon</span> <span begin="2.0" end="3.0">nichiwa</span></text></transliteration></transliterations></iTunesMetadata></metadata></head><body dur="20.0"><div>
<p begin="1.0" end="3.0" itunes:key="L1" ttm:agent="v1"><span begin="1.0" end="1.5">こん</span><span begin="1.5" end="2.0">に</span> <span begin="2.0" end="3.0">ちは</span><span ttm:role="x-bg"><span begin="2.5" end="3.5">(yeah)</span></span></p>
<p begin="10.0" end="11.0" itunes:key="L2" ttm:agent="v2">Line two</p></div></body></tt>"""
        val t = LyricsParse.ttml(xml, 0)
        assertTrue(t.wordSynced)
        assertEquals("ja", t.language)
        assertEquals(listOf("野田洋次郎"), t.songwriters)
        val l = t.lines[0]
        assertEquals("こんに ちは(yeah)", l.text)
        assertEquals(5, l.words.size)
        assertEquals(LyricWord(2000, 2000, " ", false), l.words[2])
        assertTrue(l.words[4].background && l.words[4].startMs == 2500)
        assertEquals("v1", l.agent)
        assertEquals(mapOf("en" to "Hello world"), l.translations)
        assertEquals("kon nichiwa", l.romanization)
        assertEquals(3, l.romanWords.size)
        // A gap of more than five seconds becomes an instrumental line.
        assertTrue(t.lines[1].instrumental && t.lines[1].startMs == 3000)
        assertEquals("v2", t.lines[2].agent)
        assertTrue(t.lines[2].words.isEmpty())
        assertTrue(t.lines.last().instrumental)
    }

    @Test
    fun ofTwoTranslationsInOneLanguageTheFirstIsShown() {
        fun of(vararg text: String) = text.joinToString("") { """<translation xml:lang="en"><text for="L1">$it</text></translation>""" }
        fun got(translations: String) = LyricsParse.ttml(
            """<tt><head><metadata><iTunesMetadata><translations>$translations</translations></iTunesMetadata></metadata></head>
            <body><div><p begin="1.0" end="3.0" itunes:key="L1">la</p></div></body></tt>""",
            0,
        ).lines[0].translations
        assertEquals(mapOf("en" to "first"), got(of("first", "second")))
        assertEquals(mapOf("en" to "second"), got(of(" ", "second")))
    }

    @Test
    fun aTtmlLineEndingBeforeItStartsRunsToTheNext() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml"><body dur="00:08:00.000"><div>
<p begin="00:07:48.320" end="00:07:54.200"><span begin="00:07:48.320" end="00:07:54.200">rain</span></p>
<p begin="00:07:54.200"><span begin="00:07:54.200" end="00:07:55.000">la</span></p>
<p begin="00:07:56.000" end="00:00:00.000"></p></div></body></tt>"""
        val lines = LyricsParse.ttml(xml, 0).lines
        assertTrue(lines.zipWithNext().all { (a, b) -> a.startMs <= b.startMs }, "$lines")
        assertTrue(lines.all { it.endMs >= it.startMs }, "$lines")
        assertEquals(474_200 to 476_000, lines[2].startMs to lines[2].endMs)
        assertEquals(476_000 to 480_000, lines[3].startMs to lines[3].endMs)
        assertEquals(4, lines.size)
    }

    @Test
    fun brokenXmlIsNoLyrics() {
        assertTrue(LyricsParse.ttml("<tt><body>", 0).lines.isEmpty())
        assertTrue(LyricsParse.ttml("not xml", 0).lines.isEmpty())
    }

    @Test
    fun unisonCreditsTheSongAndSubmitter() {
        val data = InnerTube.json.parseToJsonElement(readFixture("unison-word-lyrics"))["data"]
        val got = LyricsClient.fromUnison(data, "asked", 180_000)
        assertEquals(LyricsProvider.UnisonRich, got[0].provider)
        assertEquals(LyricsSync.Word, got[0].sync)
        assertTrue(got[0].usable)
        val c = got[0].credit!!
        assertEquals("https://unison.betterlyrics.org/song/Tq7_mK2pLx0", c.songUrl)
        assertEquals("sampler", c.submitterName)
        assertEquals(
            "https://unison.betterlyrics.org/curator/0ac832684c2688be32d90eaacb6a91643a3688ee76bdeceb852b17742d9bfdc3",
            c.submitterUrl,
        )
        // No submitter or video id: Unison alone, linked to the song asked for.
        val bare = InnerTube.json.parseToJsonElement("""{"format":"plain","lyrics":"la la"}""")
        val plain = LyricsClient.fromUnison(bare, "asked", 0).single()
        assertEquals(LyricsProvider.UnisonPlain, plain.provider)
        assertEquals(UnisonCredit("asked"), plain.credit)
        assertNull(plain.credit!!.submitterUrl)
        // A name without its page, or the other way round, is not one to credit.
        for (half in listOf(""""displayName":"sampler"""", """"displayName":" ","keyId":"k"""")) {
            val v = InnerTube.json.parseToJsonElement("""{"format":"plain","lyrics":"la la","submitter":{$half}}""")
            assertEquals(UnisonCredit("asked"), LyricsClient.fromUnison(v, "asked", 0).single().credit)
        }
    }

    @Test
    fun unisonLrcRichsyncIsWordTimed() {
        val lrc = InnerTube.json.parseToJsonElement(
            """{"format":"lrc","syncType":"richsync","language":"en","lyrics":"[00:01.00]<00:01.00>a <00:01.50>b\n[00:03.00]<00:03.00>c"}""",
        )
        val got = LyricsClient.fromUnison(lrc, "v", 5000).single()
        assertEquals(LyricsProvider.UnisonWord, got.provider)
        assertEquals("en", got.language)
        assertEquals(LyricsSync.Word, got.sync)
    }

    @Test
    fun lrclibPicksTheClosestSyncedHit() {
        val hits = InnerTube.json.parseToJsonElement(
            """[{"duration":200.0,"plainLyrics":"far off"},{"duration":181.0,"plainLyrics":"plain only"},
            {"duration":182.5,"syncedLyrics":"[00:01.00]synced","plainLyrics":"synced"},{"duration":180.0,"instrumental":true}]""",
        ).items
        val got = LyricsClient.fromLrclib(hits, 180_000)
        assertEquals(listOf(LyricsProvider.LrclibSynced, LyricsProvider.LrclibPlain), got.map { it.provider })
        assertEquals("synced", got[0].lines.first { !it.instrumental }.text)
        // Nothing within 3 s: nothing, rather than another song's lyrics.
        assertTrue(LyricsClient.fromLrclib(hits, 120_000).isEmpty())
    }

    @Test
    fun theBestSourceFollowsTheProviderOrder() {
        fun l(p: LyricsProvider) = Lyrics(listOf(LyricLine(1000, 2000, "x")), LyricsSync.Line, p)
        val set = LyricsSet(listOf(l(LyricsProvider.YoutubePlain), l(LyricsProvider.LrclibSynced), l(LyricsProvider.LrclibPlain)))
        assertEquals(LyricsProvider.LrclibSynced, set.best?.provider)
        assertNull(LyricsSet().best)
        assertNull(LyricsSet(listOf(Lyrics(listOf(LyricLine(0, 0, "  ")), LyricsSync.None, LyricsProvider.LrclibPlain))).best)
    }

    @Test
    fun lyricsAreSerializable() {
        val l = LyricsClient.fromLrclib(
            InnerTube.json.parseToJsonElement("""[{"duration":10.0,"syncedLyrics":"[00:01.00]a"}]""").items, 10_000,
        )
        val set = LyricsSet(l)
        val text = InnerTube.json.encodeToString(LyricsSet.serializer(), set)
        assertEquals(set, InnerTube.json.decodeFromString(LyricsSet.serializer(), text))
    }

    @Test
    fun aMemoryCacheKeepsTheLastFew() {
        val cache = MemoryLyricsCache(2)
        for (id in listOf("a", "b", "c")) cache.put(id, LyricsSet())
        assertNull(cache.get("a"))
        assertNotNull(cache.get("c"))
    }

    private fun song(title: String, vararg artists: String) = Track("id", title, artists.map { Link(it) }, duration = 200)

    @Test
    fun lyricsAreLookedUpByTheBareTitleAndFirstArtist() {
        val v = song("Dua Lipa - Levitating (feat. DaBaby) (Official Music Video)", "Dua Lipa", "DaBaby")
        assertEquals("Levitating" to "Dua Lipa", TitleClean.lyricsNames(v))
        assertEquals("Together Forever (2022 Remaster)", TitleClean.lyricsNames(song("Together Forever (2022 Remaster)", "Rick Astley")).first)
    }

    @Test
    fun aMusicVideoTitleLosesItsVideoMarkings() {
        assertEquals("Ghostbusters", TitleClean.songTitle("Ghostbusters (Official HD Video)"))
        assertEquals("Take On Me", TitleClean.songTitle("Take On Me (Official Video) [4K]"))
        assertEquals("Bad Guy", TitleClean.songTitle("Bad Guy | Official Lyric Video"))
        assertEquals("\"Jaan-E-Zigar Jaaneman", TitleClean.songTitle("\"Jaan-E-Zigar Jaaneman\" Lyrical Video"))
        assertEquals("Hothon Se Chhu Lo Tum (From \"Prem Geet\")", TitleClean.songTitle("Hothon Se Chhu Lo Tum (From \"Prem Geet\")"))
        assertEquals("Together Forever (2022 Remaster)", TitleClean.songTitle("Together Forever (2022 Remaster)"))
        // Nothing left once the markings are off: keep the title.
        assertEquals("Official Video", TitleClean.songTitle("Official Video"))
        assertEquals("Ça Plane Pour Moi", TitleClean.songTitle("Ça Plane Pour Moi (Clip Officiel)"))
    }
}
