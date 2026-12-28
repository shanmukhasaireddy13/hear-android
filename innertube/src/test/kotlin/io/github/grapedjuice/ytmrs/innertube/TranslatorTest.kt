package io.github.grapedjuice.ytmrs.innertube

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TranslatorTest {
    private fun parse(s: String) = InnerTube.json.parseToJsonElement(s)

    @Test
    fun unisonGivesATranslationPerLineAndSkipsWhatNeedsNone() {
        val v = parse(
            """{"lines":[{"translation":"Hello","needsTranslation":true},{"translation":"Same","needsTranslation":false},{"translation":" "},{"romanization":"x"}]}""",
        )
        assertEquals(listOf("Hello", null, null, null), TranslateParse.unison(v, 4))
    }

    @Test
    fun unisonRomanizesTooAndGoogleComesApartAtTheZeros() {
        val v = parse("""{"lines":[{"translation":"Hello","romanization":" konnichiwa "},{"romanization":""},{"romanization":null}]}""")
        assertEquals(listOf("konnichiwa", null, null), TranslateParse.unisonRoman(v, 3))
        assertEquals("0000", TranslateParse.romanSeparator(listOf("君の", "10000 m".replace("0000", "000"))))
        assertEquals("00000", TranslateParse.romanSeparator(listOf("10000")))
        val g = parse("""[[["君に 0000 会いたい","君に 0000 会いたい",null,null,1],[null,null,null,"Kimi ni 0000 aitai"]],null,"ja"]""")
        assertEquals(listOf("Kimi ni", "aitai"), TranslateParse.googleRoman(g, "0000", 2))
        assertFailsWith<IOException> { TranslateParse.googleRoman(g, "0000", 3) }
    }

    @Test
    fun theLanguageToRomanizeFromIsTheLyricsOwnOrTheirScripts() {
        assertEquals("ja-JP", TranslateParse.romanizeFrom("ja-JP", listOf("君")))
        assertEquals("ja", TranslateParse.romanizeFrom("en", listOf("君に", "会いたい", "愛")))
        assertEquals("ko", TranslateParse.romanizeFrom(null, listOf("사랑해", "사랑", "愛")))
        assertEquals("ru", TranslateParse.romanizeFrom(null, listOf("Привет", "hello")))
        assertEquals("auto", TranslateParse.romanizeFrom(null, listOf("hello")))
        assertTrue(TranslateParse.sameLanguage("iw-IL", "he"))
    }

    @Test
    fun unisonWithTheWrongNumberOfLinesIsRefused() {
        assertFailsWith<IOException> { TranslateParse.unison(parse("""{"lines":[{"translation":"a"}]}"""), 2) }
        assertFailsWith<IOException> { TranslateParse.unison(parse("""{"error":"no"}"""), 1) }
    }

    @Test
    fun googleIsCutBackIntoLinesAtTheSeparator() {
        val v = parse("""[[["Hello","a",null,null,1],["\n\n;\n\n",";",null,null,1],["World","b",null,null,1]],null,"ja"]""")
        assertEquals(listOf("Hello", "World"), TranslateParse.google(v, 2))
    }

    @Test
    fun googleFallsBackToSemicolonsAndLineBreaks() {
        assertEquals(listOf("a", "b"), TranslateParse.google(parse("""[[["a;b","x"]]]"""), 2))
        assertEquals(listOf("a", "b"), TranslateParse.google(parse("""[[["a\nb","x"]]]"""), 2))
        assertFailsWith<IOException> { TranslateParse.google(parse("""[[["ab","x"]]]"""), 2) }
    }

    @Test
    fun scriptsAndLanguages() {
        assertTrue(TranslateParse.nonLatin("こんにちは"))
        assertTrue(TranslateParse.nonLatin("Привет"))
        assertFalse(TranslateParse.nonLatin("Héllo wörld 123"))
        assertTrue(TranslateParse.sameLanguage("pt-PT", "pt"))
        assertFalse(TranslateParse.sameLanguage("en", "es"))
    }
}
