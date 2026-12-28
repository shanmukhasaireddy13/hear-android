package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement

/** One line of a song's credits: a role as YouTube Music names it ("Written by", in its language) and who. */
data class Credit(val role: String, val names: List<String>)

/** A song's credits, as YouTube Music's "View song credits" shows them. */
object CreditsParse {
    /** The browse id of a song's credits page. */
    fun browseId(videoId: String) = "MPTC$videoId"

    /** The credits dialog's sections, each a role and its names, one per line. Empty when it has none. */
    fun parse(v: JsonElement?): List<Credit> {
        val dialog = AccountParse.findKey(v, "dismissableDialogRenderer") ?: return emptyList()
        return dialog["sections"].items.mapNotNull { s ->
            val section = s["dismissableDialogContentSectionRenderer"]
            val names = Parse.text(section["subtitle"])?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            if (names.isEmpty()) null else Credit(Parse.text(section["title"]).orEmpty(), names)
        }
    }
}
