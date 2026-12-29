package io.github.grapedjuice.ytmrs.player.link

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkCrypto
import io.github.grapedjuice.ytmrs.link.LinkLedger
import io.github.grapedjuice.ytmrs.link.LinkWire
import io.github.grapedjuice.ytmrs.player.JsonFile
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** A computer this phone is paired with. */
data class Computer(
    val id: String,
    val name: String,
    /** Where it may be, the one it was last reached at first. */
    val addresses: List<LinkAddress>,
    /** When it was paired, in ms. */
    val added: Long = 0,
    /** Share my sources with it: off until switched on. */
    val shareSources: Boolean = false,
    /** Since when both do, in ms; 0 while they don't. */
    val sourcesSince: Long = 0,
    /** Share my listening history with it: off until switched on. */
    val sharePlays: Boolean = false,
    /** Since when both do, in ms; 0 while they don't. */
    val playsSince: Long = 0,
    /** Keep how songs play, and what lists show, the same as on it: off until switched on. */
    val shareSettings: Boolean = false,
    /** Since when both do, in ms; 0 while they don't. */
    val settingsSince: Long = 0,
) {
    /**
     * Since when things of [kind] are kept the same with it. All times are by this phone's own
     * clock, and only compared with what it noted itself: what was deleted before is no news to it.
     */
    fun since(kind: String): Long = when (kind) {
        LinkCaps.SOURCES -> maxOf(added, sourcesSince)
        LinkCaps.PLAYS -> maxOf(added, playsSince)
        LinkCaps.SETTINGS -> maxOf(added, settingsSince)
        else -> added
    }

    /**
     * As a session with it starts [now], in which it [offers] these: the sources, the plays and
     * the settings start anew when they were not shared in the one before. Switched on here, but not read
     * yet, they stay as they were.
     */
    fun met(offers: Set<String>, shared: Set<String>, now: Long): Computer {
        fun of(kind: String, on: Boolean, was: Long): Long = when {
            kind in shared -> if (was > 0) was else now
            on && kind in offers -> was
            else -> 0
        }
        return copy(
            sourcesSince = of(LinkCaps.SOURCES, shareSources, sourcesSince),
            playsSince = of(LinkCaps.PLAYS, sharePlays, playsSince),
            settingsSince = of(LinkCaps.SETTINGS, shareSettings, settingsSince),
        )
    }

    /**
     * Read back [now]. A time ahead of it is from before this phone's clock was put right: what
     * changes until then would count as from before the two were paired.
     */
    fun asOf(now: Long): Computer =
        if (maxOf(added, sourcesSince, playsSince, settingsSince) <= now) this
        else copy(
            added = minOf(added, now), sourcesSince = minOf(sourcesSince, now),
            playsSince = minOf(playsSince, now), settingsSince = minOf(settingsSince, now),
        )
}

/** A paired [computer] with the [key] its sessions are made from, which never leaves this package. */
internal class Kept(val computer: Computer, val key: ByteArray)

/**
 * What Aeri Link keeps: the paired computers with the secrets, this phone's own id, and when
 * each thing that syncs last changed. Every call reads or writes the disk: off the main thread.
 */
internal class LinkStore(context: Context, private val vault: Credentials) {
    private val app = context.applicationContext
    private val file = JsonFile { File(app.filesDir, "link.json") }

    fun computers(): Stored<List<Kept>> = when (val saved = vault.get(COMPUTERS)) {
        Stored.None -> Stored.None
        Stored.Unreadable -> Stored.Unreadable
        is Stored.Found -> Stored.Found(read(saved.value))
    }

    /** False when it could not be saved. */
    fun save(computers: List<Kept>): Boolean = vault.set(COMPUTERS, write(computers).toByteArray())

    /** This phone, to a computer: random, made the first time it is asked for. */
    fun phoneId(): String {
        val prefs = app.getSharedPreferences("link", Context.MODE_PRIVATE)
        prefs.getString(PHONE, null)?.takeIf(LinkCrypto::isId)?.let { return it }
        return LinkCrypto.newId().also { prefs.edit(commit = true) { putString(PHONE, it) } }
    }

    /** Null when the secret part of it cannot be read just now. */
    fun ledger(): LinkLedger? {
        val secret = when (val saved = vault.get(LEDGER)) {
            Stored.Unreadable -> return null
            Stored.None -> null
            is Stored.Found -> parse(saved.value) as? JsonObject
        }
        return LinkLedger(JsonObject((file.read() as? JsonObject).orEmpty() + secret.orEmpty()))
    }

    fun forgetLedger() {
        file.delete()
        vault.delete(LEDGER)
    }

    /** Saves [ledger], the kinds named in [secret] with the secrets. */
    fun save(ledger: LinkLedger, secret: Set<String>) {
        file.write(JsonObject(mapOf<String, JsonElement>("v" to JsonPrimitive(1)) + ledger.save(without = secret)))
    }

    fun saveSecret(ledger: LinkLedger, kinds: Set<String>) {
        // One that was never looked at, or forgotten, is not there: an empty one would be.
        val known = kinds.filter { it in ledger }
        if (known.isEmpty()) vault.delete(LEDGER) else vault.set(LEDGER, JsonObject(known.associateWith { ledger.save(it) }).toString().toByteArray())
    }

    companion object {
        /** The secrets' names in the vault. */
        private const val COMPUTERS = "link"
        const val LEDGER = "link-ledger"
        private const val PHONE = "phone"

        private fun parse(text: ByteArray): JsonElement? = try {
            Json.parseToJsonElement(text.decodeToString())
        } catch (_: SerializationException) {
            null
        }

        internal fun write(computers: List<Kept>): String = JsonArray(
            computers.map { k ->
                val c = k.computer
                buildJsonObject {
                    put("id", c.id)
                    put("name", c.name)
                    put("key", LinkCrypto.b64(k.key))
                    c.addresses.firstOrNull()?.let {
                        put("host", it.host)
                        put("port", it.port)
                    }
                    if (c.addresses.size > 1) put("others", JsonArray(c.addresses.drop(1).map { JsonPrimitive(it.toString()) }))
                    put("added", c.added)
                    if (c.shareSources) put("share_sources", true)
                    if (c.sourcesSince > 0) put("sources_since", c.sourcesSince)
                    if (c.sharePlays) put("share_plays", true)
                    if (c.playsSince > 0) put("plays_since", c.playsSince)
                    if (c.shareSettings) put("share_settings", true)
                    if (c.settingsSince > 0) put("settings_since", c.settingsSince)
                }
            },
        ).toString()

        /** From what [write] made; one that can't be read is left out. */
        internal fun read(text: ByteArray): List<Kept> = parse(text).items.mapNotNull { v ->
            val id = v["id"].str?.takeIf(LinkCrypto::isId) ?: return@mapNotNull null
            val key = LinkCrypto.unb64(v["key"].str)?.takeIf { it.size == 32 } ?: return@mapNotNull null
            val host = v["host"].str ?: return@mapNotNull null
            val port = v["port"].long?.toInt()?.takeIf { it in 1..65535 } ?: LinkAddress.PORT
            val name = LinkWire.name(v["name"].str, "Computer")
            val addresses = listOf(LinkAddress(host, port)) + v["others"].items.mapNotNull { a -> a.str?.let(LinkAddress::parse) }
            val computer = Computer(
                id, name, addresses, v["added"].long ?: 0,
                v["share_sources"].bool ?: false, v["sources_since"].long ?: 0,
                v["share_plays"].bool ?: false, v["plays_since"].long ?: 0,
                v["share_settings"].bool ?: false, v["settings_since"].long ?: 0,
            )
            Kept(computer, key)
        }
    }
}
