package io.github.grapedjuice.ytmrs.innertube.update

import kotlin.test.Test
import kotlin.test.assertEquals

class ReleaseNotesTest {
    @Test
    fun markdownBecomesPlainLines() {
        val notes = """
            |<!-- For the release page. -->
            |## New in this version
            |
            |- **Sound**: a new `equalizer` ([how it works](https://example.com/eq))
            |* _Faster_ start, and *smoother* lists
            |  - A nested one
            |- [x] Done
            |
            |---
            |
            |### Fixed ###
            |1. Files like my_song_name.mp3 play
            |> A note &amp; more
            |![shot](https://example.com/a.png)
            |Plain text, 2 * 3 = 6 \*really\*
        """.trimMargin()
        assertEquals(
            """
            |New in this version
            |
            |• Sound: a new equalizer (how it works)
            |• Faster start, and smoother lists
            |• A nested one
            |• Done
            |
            |Fixed
            |1. Files like my_song_name.mp3 play
            |A note & more
            |
            |Plain text, 2 * 3 = 6 *really*
            """.trimMargin(),
            ReleaseNotes.plain(notes),
        )
    }

    @Test
    fun whatGitHubAddsIsLeftOut() {
        val notes = "## What's Changed\r\n* Faster search by @someone in https://github.com/grapedjuice/aeri-mobile/pull/12\r\n\r\n" +
            "**Full Changelog**: https://github.com/grapedjuice/aeri-mobile/compare/v0.4.0...v0.4.1"
        assertEquals("What's Changed\n• Faster search", ReleaseNotes.plain(notes))
    }

    @Test
    fun codeStaysAsItIs() {
        assertEquals("Run\n  a_b * **c**\nand go", ReleaseNotes.plain("Run\n```sh\n  a_b * **c**\n```\nand go"))
        assertEquals("", ReleaseNotes.plain(""))
    }
}
