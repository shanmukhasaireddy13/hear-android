package io.github.grapedjuice.ytmrs.ui.settings

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The search in Settings knows every setting: this reads the pages' own files and compares. */
class SettingsIndexTest {
    /** The file of each page and of each group on one, by its name. */
    private val files: Map<String, String> = File("src/main/kotlin/io/github/grapedjuice/ytmrs/ui/settings").listFiles { f -> f.extension == "kt" }!!
        .filter { it.name !in setOf("SettingsParts.kt", "SettingsScreen.kt", "SettingsSections.kt", "SettingsIndex.kt", "SettingsFind.kt") }
        .associate { it.name to it.readText().replace("\r\n", "\n") }

    /** Every string of the app, by its name. */
    private val strings: Map<String, String> = File("src/main/res/values").listFiles { f -> f.extension == "xml" }!!.flatMap { f ->
        Regex("""<string name="(\w+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).map { it.groupValues[1] to it.groupValues[2].replace("\\", "") }.toList()
    }.toMap()

    private fun id(name: String): Int = R.string::class.java.getField(name).getInt(null)

    private val names: Map<Int, String> = strings.keys.associateBy { id(it) }

    private val row = Regex("""(?<!fun )\b(Toggle|Opt|NavRow|Service|Radio|ListToggle)\(\s*""")
    private val named = Regex("""^(?:\w+(?:\.\w+)*,\s*)?(?:stringResource\()?R\.string\.(\w+)""")
    private val ringed = Regex("""\bfound\(stringResource\(R\.string\.(\w+)\)""")

    /** The names of the rows in [text], and what is in place of a name in the ones without a fixed one. */
    private fun rows(text: String): Pair<Set<String>, List<String>> {
        val fixed = mutableSetOf<String>()
        val other = mutableListOf<String>()
        for (m in row.findAll(text)) {
            val rest = text.substring(m.range.last + 1)
            val name = named.find(rest)
            if (name != null) fixed += name.groupValues[1] else other += rest.substringBefore(',').substringBefore('\n').trim()
        }
        ringed.findAll(text).forEach { fixed += it.groupValues[1] }
        return fixed to other
    }

    /** Rows that are no setting: they are there for a moment, or are said by the entry of the page they are on. */
    private val noSetting = setOf(
        // Trying again.
        "retry",
        // Only while there is something new: found by "Check for updates".
        "whats_new", "skip_version",
        // Only while the phone does not allow it.
        "sources_allow_network",
        // About one source, or one computer: found by "Sources" and "Computer".
        "sources_test", "sources_allow_downloads", "link_in_sync", "link_forget",
        // Have the computer's name in them: their entries are find_share_settings, find_share_sources and find_share_plays.
        "link_share_settings", "link_share_sources", "link_share_plays",
        // Under ListenBrainz.
        "listenbrainz_token_link",
    )

    /** Rows whose name is not fixed (a song's, a device's), by file; the entry that finds them beside each. */
    private val unnamed = mapOf(
        "AccountPage.kt" to listOf("ch.name"), // grp_channels
        "AppearanceGroups.kt" to listOf("stringResource(b.title())"), // grp_background
        "BackupGroup.kt" to listOf("name"), // backup_now
        "ComputerPage.kt" to listOf("stringResource(status)", "PlaceIcons.Computer"), // link_page, link_pair
        "ContentPage.kt" to listOf("stringResource(title)"), // each ListToggle's own
        "HeadphonesPage.kt" to listOf("h.name"), // headphone_presets
        "LicensesPage.kt" to listOf("Icons.Shield"), // licenses: the license texts' rows
        "OwnPresets.kt" to listOf("p.name"), // save_preset
        "UpdatesGroup.kt" to listOf("if (new != null) stringResource(R.string.update_name"), // check_for_updates
    )

    @Test
    fun everySettingHasAnEntry() {
        val known = settingEntries.map { it.title }.toSet() + sections.map { it.title }
        val missing = files.flatMap { (file, text) -> rows(text).first.filter { it !in noSetting && id(it) !in known }.map { "$it in $file" } }
        assertEquals("Add these to settingEntries (SettingsIndex.kt)", emptyList<String>(), missing)
    }

    @Test
    fun aRowWithoutAFixedNameIsKnownToo() {
        val found = files.mapValues { rows(it.value).second }.filterValues { it.isNotEmpty() }
        assertEquals("Give these an entry in settingEntries, then list them here", unnamed, found)
    }

    /** The files a page is made of: its own, and those of the groups it shows. */
    private fun filesOf(page: SettingsPage): Set<String> = filesOfPages.getOrPut(page) {
        val own = files.entries.first { "page = SettingsPage.${page.name}," in it.value }.key
        val makers = files.entries.flatMap { (file, text) -> Regex("""internal fun (\w+)\(""").findAll(text).map { it.groupValues[1] to file } }.toMap()
        val all = linkedSetOf(own)
        val next = ArrayDeque(all)
        while (next.isNotEmpty()) {
            val text = files.getValue(next.removeFirst())
            for ((name, file) in makers) if (Regex("""(?<!fun )\b$name\(""").containsMatchIn(text) && all.add(file)) next += file
        }
        all
    }

    private val filesOfPages = mutableMapOf<SettingsPage, Set<String>>()

    @Test
    fun everyEntryIsOnItsPage() {
        for (e in settingEntries) {
            for (title in listOfNotNull(e.title, e.or)) {
                val name = names.getValue(title)
                // An entry for a page itself has nothing there to ring.
                if (sectionOf(e.page)?.title == title) continue
                assertTrue("$name is not on ${e.page}", filesOf(e.page).any { Regex("""R\.string\.$name\b""").containsMatchIn(files.getValue(it)) })
            }
            val name = names.getValue(e.title)
            assertTrue("$name is not on ${e.on}", filesOf(e.on).any { Regex("""R\.string\.$name\b""").containsMatchIn(files.getValue(it)) } || sectionOf(e.on)?.title == e.title)
        }
    }

    @Test
    fun everyPageWithoutARowInTheListHasAnEntry() {
        for (s in sections) if (s.group == null && s !== accountSection) assertTrue("${s.page}", settingEntries.any { it.page == s.page && it.title == s.title })
    }

    @Test
    fun entriesAreListedOnceAndTheirWordsAreLowercase() {
        assertEquals(settingEntries.map { it.page to it.title }.distinct().size, settingEntries.size)
        for (e in settingEntries) assertEquals(e.words.lowercase(), e.words)
        for (e in settingEntries) assertTrue(names.getValue(e.title), '%' !in strings.getValue(names.getValue(e.title)))
    }

    private val finder = SettingsFinder(sections, settingEntries, { strings.getValue(names.getValue(it)) }) { "" }

    private fun first(query: String): Pair<SettingsPage?, String?>? = finder.find(query).firstOrNull()?.let { it.section.page to it.entry?.let { e -> names.getValue(e.title) } }

    @Test
    fun aSettingIsFoundByItsNameAndByWhatPeopleCallIt() {
        assertEquals(SettingsPage.Playback to "skip_silence", first("skip sil"))
        assertEquals(SettingsPage.Theme to "look_mode", first("dark"))
        assertEquals(SettingsPage.CommunityThemes to "community_themes", first("community"))
        assertEquals(SettingsPage.Playback to "between_songs", first("crossfade transition"))
        assertEquals(R.string.import_playlists, finder.find("spotify").first().section.title)
        assertEquals(SettingsPage.Theme to "corner_size", first("corner"))
        assertEquals(SettingsPage.Equalizer to "mono_audio", first("mono"))
        assertEquals(SettingsPage.Updates to "update_channel", first("nightly"))
        assertEquals(SettingsPage.LyricsSources to "lyrics_sources", first("lrclib"))
        assertEquals(SettingsPage.Hidden to "set_hidden", first("hidden artists"))
        assertEquals(SettingsPage.Theme to "animated_covers", first("animated"))
        assertEquals(SettingsPage.Theme to "clips_on_wifi", first("only on wi"))
    }

    @Test
    fun slipsAreForgivenAndNonsenseFindsNothing() {
        assertEquals(SettingsPage.Playback to "skip_silence", first("silense"))
        assertEquals(SettingsPage.Equalizer to "equalizer", first("equaliser"))
        assertEquals(SettingsPage.AudioQuality to "normalization", first("nromalization"))
        assertEquals(null, first("qqqqzz"))
    }

    @Test
    fun aPageIsFoundByItsName() {
        assertEquals(SettingsPage.Playback to null, first("playback"))
        assertEquals(SettingsPage.Storage to null, first(strings.getValue("set_storage")))
        assertEquals(SettingsPage.Updates to null, first("updates"))
        assertEquals(SettingsPage.Backup to null, first("backup"))
    }

    /** The headings and pages things were under before: the ones that have them now come up. */
    @Test
    fun theOldNamesStillFindThem() {
        fun pages(query: String) = finder.find(query).map { it.section.page }.toSet()
        assertEquals(setOf(SettingsPage.Theme), pages("appearance"))
        // The page itself, and the first of the groups that were on Appearance.
        assertEquals(setOf("set_theme", "corner_size", "grp_background"), finder.find("appearance").map { names.getValue(it.entry?.title ?: it.section.title) }.toSet())
        assertTrue(pages("sound").containsAll(setOf(SettingsPage.AudioQuality, SettingsPage.Equalizer, SettingsPage.Speed)))
        // The page without one is Import playlists, which opens its own.
        assertEquals(setOf(SettingsPage.History, SettingsPage.Backup, null), pages("your data"))
        assertEquals(setOf(SettingsPage.Computer, SettingsPage.Connections), pages("connections"))
    }

    /** A page and the setting on it with the same name are one row, which rings the setting. */
    @Test
    fun aPageAndItsNamesakeAreFoundOnce() {
        for (name in listOf("audio_quality", "equalizer", "speed_and_effects", "set_hidden", "home_sections", "sources", "link_page")) {
            val hits = finder.find(strings.getValue(name)).filter { (it.entry?.title ?: it.section.title) == id(name) }
            assertEquals(name, 1, hits.size)
            assertEquals(name, id(name), hits.single().entry?.title)
        }
    }
}
