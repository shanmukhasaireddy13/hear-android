package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsFileTest {
    private fun lines(text: String, songMs: Int = 100_000) = LyricsFile.parse(text, songMs)!!.lines.filter { !it.instrumental && it.text.isNotEmpty() }

    @Test
    fun lrcFilesReadWithEveryKindOfTime() {
        val l = LyricsFile.parse("\uFEFF[ti:Song]\n[au:A Writer]\n[00:12.50]One\n[0:15]Two\n[00:18:25]Three".removePrefix("\uFEFF"), 30_000)!!
        assertEquals(LyricsProvider.LocalSynced, l.provider)
        assertEquals(LyricsSync.Line, l.sync)
        assertEquals(listOf("A Writer"), l.songwriters)
        assertEquals(listOf(12_500 to "One", 15_000 to "Two", 18_250 to "Three"), l.lines.map { it.startMs to it.text })
        assertEquals(30_000, l.lines.last().endMs)
    }

    @Test
    fun aLineSungTwiceComesTwiceAndInOrder() {
        val l = lines("[00:10.00][01:10.00] Chorus\n[00:20.00]Verse\n[00:05.00]Intro")
        assertEquals(listOf(5_000 to "Intro", 10_000 to "Chorus", 20_000 to "Verse", 70_000 to "Chorus"), l.map { it.startMs to it.text })
        assertEquals(10_000, l[1].endMs - l[1].startMs)
    }

    @Test
    fun theOffsetInAFileIsMilliseconds() {
        assertEquals(9_500, lines("[offset:500]\n[00:10.00]One")[0].startMs)
        assertEquals(10_250, lines("[offset: -250]\n[00:10.00]One")[0].startMs)
    }

    @Test
    fun aTimeOfDayInTheWordsStaysOne() {
        assertEquals(listOf(5_000 to "Meet me at [12:30] sharp"), lines("[00:05]Meet me at [12:30] sharp").map { it.startMs to it.text })
    }

    @Test
    fun wordTimedLrcStaysWordTimed() {
        val l = LyricsFile.parse("[00:01.00]<00:01.00>Hi <00:02.00>there\n[00:04.00]x", 8000)!!
        assertEquals(LyricsSync.Word, l.sync)
        assertEquals(listOf(1000, 2000), l.lines[0].words.map { it.startMs })
    }

    @Test
    fun ttmlFilesRead() {
        val l = LyricsFile.parse(
            """<?xml version="1.0"?><tt xmlns="http://www.w3.org/ns/ttml" xml:lang="fr"><body><div>
               <p begin="1.0" end="2.5"><span begin="1.0" end="1.4">Bon</span><span begin="1.4" end="2.5">jour</span></p>
               <p begin="3.0" end="4.0">Encore</p></div></body></tt>""",
            5000,
        )!!
        assertEquals(LyricsProvider.LocalSynced, l.provider)
        assertEquals("fr", l.language)
        assertEquals(LyricsSync.Word, l.sync)
        assertEquals(listOf("Bonjour", "Encore"), l.lines.map { it.text })
        // Broken, or without a line: not shown as text.
        assertNull(LyricsFile.parse("<tt><body>", 5000))
        assertNull(LyricsFile.parse("<tt><body><div></div></body></tt>", 5000))
    }

    @Test
    fun plainTextIsPlain() {
        val l = LyricsFile.parse("\n[ar:Someone]\nFirst line\r\n\r\nSecond line\n\n", 0)!!
        assertEquals(LyricsProvider.LocalPlain, l.provider)
        assertEquals(LyricsSync.None, l.sync)
        assertEquals(listOf("First line", "", "Second line"), l.lines.map { it.text })
        assertNull(LyricsFile.parse(" \n\n", 0))
        assertNull(LyricsFile.parse("[ti:Only tags]\n[00:10.00]\n", 0))
    }

    @Test
    fun bytesAreReadStrictly() {
        assertEquals("é夜", LyricsFile.decode("é夜".encodeToByteArray()))
        assertEquals("é", LyricsFile.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "é".encodeToByteArray()))
        assertEquals("夜", LyricsFile.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "夜".toByteArray(Charsets.UTF_16LE)))
        assertEquals("夜", LyricsFile.decode(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "夜".toByteArray(Charsets.UTF_16BE)))
        // Latin-1, a cut UTF-16 file, half a pair, and a picture.
        assertNull(LyricsFile.decode(byteArrayOf('c'.code.toByte(), 0xE9.toByte(), '\n'.code.toByte())))
        assertNull(LyricsFile.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41, 0x00, 0x42)))
        assertNull(LyricsFile.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0xD8.toByte())))
        assertNull(LyricsFile.decode(byteArrayOf(0x41, 0, 0, 0x42)))
    }

    @Test
    fun aFileThatCannotBeUsedSaysWhy() {
        fun problem(b: ByteArray) = assertIs<LyricsFile.Result.Failed>(LyricsFile.read(b, 0)).problem
        assertEquals(LyricsFile.Problem.TooLarge, problem(ByteArray(LyricsFile.MAX_BYTES + 1) { 'a'.code.toByte() }))
        assertEquals(LyricsFile.Problem.NotText, problem(byteArrayOf(0x89.toByte(), 'P'.code.toByte())))
        assertEquals(LyricsFile.Problem.Empty, problem(ByteArray(0)))
        assertNotNull(assertIs<LyricsFile.Result.Read>(LyricsFile.read("[00:01.00]a".encodeToByteArray(), 0)).lyrics)
    }

    @Test
    fun aLineRepeatedToFillTheMemoryIsNotTimed() {
        val got = LyricsFile.parse("[00:01.00]".repeat(50_000) + "a".repeat(500_000), 0)
        assertEquals(LyricsProvider.LocalPlain, got?.provider)
    }

    @Test
    fun lengthsAsTyped() {
        assertEquals(225, LyricsLength.parse(" 3:45 "))
        assertEquals(225, LyricsLength.parse("225"))
        assertEquals(3_730, LyricsLength.parse("1:02:10"))
        for (bad in listOf("", "0", "3:60", "1:60:00", "-3", "3:4a", ":30", "1:2:3:4", "24:00:01", "9999999")) assertNull(LyricsLength.parse(bad), bad)
        assertEquals("3:45", LyricsLength.format(225))
        assertEquals("1:02:10", LyricsLength.format(3_730))
    }

    @Test
    fun sourcesKeepTheirOrderAndWhatIsOff() {
        val d = LyricsSources.DEFAULT
        assertFalse(d.netease)
        assertEquals(LyricsProvider.ORDER, d.list.map { it.first })
        assertEquals(d, LyricsSources.parse(null))
        assertEquals(d, LyricsSources.parse(d.save()))
        val own = d.set(LyricsProvider.BetterRich, false).set(LyricsProvider.NeteaseSynced, true).move(LyricsProvider.LrclibSynced.ordinal, 0)
        assertTrue(own.save().startsWith("lrclib-synced,d_bLyrics-richsynced,"))
        assertEquals(own, LyricsSources.parse(own.save()))
        assertTrue(own.netease)
        assertEquals(own, own.move(0, 0).move(-1, 3).move(2, 99))
    }

    @Test
    fun aSourceNotYetListedGoesNextToItsNeighbor() {
        // Unknown and repeated keys, and files, are passed over.
        val s = LyricsSources.parse("yt-lyrics,d_lrclib-synced,gone-source,lrclib-synced,local-plain")
        val names = s.list.map { it.first }
        assertEquals(LyricsProvider.ORDER.toSet(), names.toSet())
        assertEquals(LyricsProvider.ORDER.size, names.size)
        assertFalse(s.list.first { it.first == LyricsProvider.LrclibSynced }.second)
        assertEquals(names.indexOf(LyricsProvider.LrclibSynced) + 1, names.indexOf(LyricsProvider.LegatoSynced))
        assertFalse(s.netease)
        assertTrue(names.indexOf(LyricsProvider.OriginalRetimed) < names.indexOf(LyricsProvider.YoutubePlain))
    }

    @Test
    fun youtubeMusicsTimesComeAfterTheOtherTimedOnes() {
        for (s in listOf(LyricsSources.DEFAULT, LyricsSources.parse("lrclib-synced,d_yt-lyrics,unison-plain"))) {
            val i = s.list.indexOfFirst { it.first == LyricsProvider.OriginalRetimed }
            assertTrue(s.list[i].second)
            assertTrue(s.list.take(i).none { it.first.sync == LyricsSync.None })
            // For a speed edit they can be the original's.
            assertEquals(LyricsProvider.YoutubeSynced to true, s.list[i + 1])
            assertTrue(s.list.drop(i + 2).all { it.first.sync == LyricsSync.None })
        }
    }

    @Test
    fun youtubeMusicMovedUpTakesItsTimedLyricsAlong() {
        val set = LyricsSet(listOf(LyricsProvider.BetterRich, LyricsProvider.YoutubeSynced, LyricsProvider.YoutubePlain).map { Lyrics(listOf(LyricLine(1000, 2000, "la")), LyricsSync.Line, it) })
        fun shown(order: String) = LyricsSources.parse(order).choose(set)?.provider
        assertEquals(LyricsProvider.YoutubeSynced, shown("yt-lyrics,bLyrics-richsynced,lrclib-synced"))
        // Never moved, or moved but switched off: they go in after the other timed ones.
        assertEquals(LyricsProvider.BetterRich, shown("bLyrics-richsynced,lrclib-synced,yt-lyrics"))
        assertEquals(LyricsProvider.BetterRich, shown("d_yt-lyrics,bLyrics-richsynced,lrclib-synced"))
        // Once listed, they stay where they were put.
        assertEquals(LyricsProvider.BetterRich, shown("bLyrics-richsynced,d_yt-synced,yt-lyrics"))
        assertEquals(LyricsProvider.YoutubePlain, shown("d_yt-synced,yt-lyrics,bLyrics-richsynced"))
    }

    @Test
    fun theFirstThatIsOnIsShownUnlessTheSongHasAPick() {
        fun of(p: LyricsProvider, text: String = "la") = Lyrics(listOf(LyricLine(1, 2, text)), LyricsSync.Line, p)
        val set = LyricsSet(listOf(of(LyricsProvider.BetterRich), of(LyricsProvider.LrclibSynced), of(LyricsProvider.UnisonPlain, " "), of(LyricsProvider.LocalPlain)))
        val d = LyricsSources.DEFAULT
        assertEquals(LyricsProvider.BetterRich, d.choose(set)?.provider)
        assertEquals(LyricsProvider.LrclibSynced, d.choose(set, LyricsProvider.LrclibSynced)?.provider)
        // A pick without lyrics here, or switched off, falls back.
        assertEquals(LyricsProvider.BetterRich, d.choose(set, LyricsProvider.UnisonPlain)?.provider)
        val off = d.set(LyricsProvider.BetterRich, false)
        assertEquals(LyricsProvider.LrclibSynced, off.choose(set, LyricsProvider.BetterRich)?.provider)
        assertEquals(listOf(LyricsProvider.LrclibSynced, LyricsProvider.LocalPlain), off.available(set).map { it.provider })
        // Picked by hand: shown though its source is off.
        assertEquals(LyricsProvider.BetterRich, off.choose(LyricsSet(listOf(of(LyricsProvider.BetterRich)), chosen = true))?.provider)
        assertNull(d.choose(LyricsSet()))
    }
}
