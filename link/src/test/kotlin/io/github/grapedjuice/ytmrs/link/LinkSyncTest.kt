package io.github.grapedjuice.ytmrs.link

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkSyncTest {
    private var clock = 1_000_000_000_000L

    /** Values by id, as text. [refuses]: a value it can't use. [keepsOwn]: its own stands on a first sync. */
    private inner class Values(
        override val name: String,
        override val deletions: Boolean,
        override val settles: Boolean,
        override val limit: Long = LinkLedger.MAX_ITEMS.toLong(),
        private val refuses: String? = null,
        private val keepsOwn: Boolean = false,
    ) : LinkKind {
        val map = LinkedHashMap<String, String>()
        override val changes = emptyFlow<Any?>()
        var took = 0

        /** Not to be had now. */
        var away: String? = null

        /** Taken in, and then not kept. */
        var full = false
        var saves = true

        /** What is on the disk, with the number beside it, and whether there is room on it. */
        var disk: Map<String, String> = emptyMap()
        var number = 0L
        var room = true
        var preparing: () -> Unit = {}
        private var was: Map<String, String>? = null

        override suspend fun prepare(items: List<SyncItem>) {
            preparing()
            was = map.toMap()
        }

        override suspend fun done(): Boolean {
            if (saves) return true
            map.clear()
            map += was!!
            return false
        }

        override suspend fun keep(stamp: Long): Boolean {
            if (!room) return false
            disk = map.toMap()
            number = stamp
            return true
        }

        override suspend fun savedAs(stamp: Long) = SavedAs.of(number, stamp)
        override suspend fun items() = map.toMap()
        override suspend fun data(id: String): JsonElement? = map[id]?.let(::JsonPrimitive)
        override suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken {
            took++
            if (first && keepsOwn) return Taken.Own
            if (data == null) map -= id
            else {
                val v = (data as JsonPrimitive).contentOrNull!!
                if (v == refuses) return Taken.Unusable
                if (v == away) return Taken.Later
                if (!full) map[id] = v
            }
            return Taken.Yes
        }
    }

    /** One device: its ledger outlives its sessions. Its own clock is [ahead] of the right time. */
    private inner class Side(val kinds: List<Values>, var ahead: Long = 0, val ledger: LinkLedger = LinkLedger()) {
        val names = kinds.map { it.name }.toSet()

        /** The ledger as it was saved last. */
        var saved = JsonObject(emptyMap())

        /** Whether it can be saved now. */
        var room = true
        val sync = LinkSync(ledger, kinds, { clock + ahead }) {
            if (room) saved = ledger.save(without = emptySet())
            // Nothing is said to be here that isn't on the disk.
            for (k in kinds) for ((id, at) in ledger.times(k.name, deletions = false)) {
                assertTrue(id in k.disk, "$id is in the ledger as of $at, and not on the disk")
            }
        }
        val sent = ArrayDeque<JsonObject>()

        /** Since when things are kept the same with [peer], by the clock here. */
        var since = 0L
        var peer = LinkSync.Peer(names, { since }) { sent += it }
            private set

        /** The next sessions are with [other], where things are kept the same since [at]. */
        fun with(other: Side, at: Long) {
            sync.leave(peer)
            since = at
            peer = LinkSync.Peer(names, { since }, other.ahead - ahead) { sent += it }
        }

        suspend fun look() = sync.look(names)
    }

    private fun side(vararg k: Values) = Side(k.toList())

    /** [side] after the app was gone at once and is started again: with what was on the disk. */
    private fun again(side: Side): Side {
        for (k in side.kinds) {
            k.map.clear()
            k.map += k.disk
        }
        return Side(side.kinds, side.ahead, LinkLedger(side.saved)).also { it.saved = side.saved }
    }

    /** A session: both start, and messages go back and forth until neither has more to say. Counts them. */
    private fun talk(a: Side, b: Side, start: Boolean = true): Int = runBlocking {
        if (start) {
            a.sync.join(a.peer)
            b.sync.join(b.peer)
        }
        var n = 0
        while (a.sent.isNotEmpty() || b.sent.isNotEmpty()) {
            check(n++ < 100) { "they never stop" }
            a.sent.removeFirstOrNull()?.let { b.sync.hear(b.peer, LinkWire.read(it)!!) }
            b.sent.removeFirstOrNull()?.let { a.sync.hear(a.peer, LinkWire.read(it)!!) }
        }
        n
    }

    private fun hidden() = Values("hidden", deletions = true, settles = false)

    @Test
    fun theFirstSyncPutsBothSetsTogether() {
        val p = hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") }
        val d = hidden().apply { map += mapOf("s:2" to "Two", "a:3" to "Three") }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        assertEquals(setOf("s:1", "s:2", "a:3"), p.map.keys)
        assertEquals(p.map.toSortedMap(), d.map.toSortedMap())
        // Nothing more to say the next time but the lists themselves.
        val took = p.took + d.took
        assertEquals(1, talk(phone, desk))
        assertEquals(took, p.took + d.took)
    }

    @Test
    fun theLaterChangeWinsAndDeletionsCross() {
        val p = hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") }
        val d = hidden()
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        clock += 1000
        d.map -= "s:1"
        runBlocking { desk.look() }
        clock += 1000
        p.map["s:4"] = "Four"
        runBlocking { phone.look() }
        talk(phone, desk, start = false)
        assertEquals(setOf("s:2", "s:4"), p.map.keys)
        assertEquals(setOf("s:2", "s:4"), d.map.keys)
        // Deleted on one side, then hidden again on the other: the later one stands.
        clock += 1000
        p.map -= "s:2"
        runBlocking { phone.look() }
        clock += 1000
        d.map["s:2"] = "Two again"
        runBlocking { desk.look() }
        talk(phone, desk, start = false)
        assertEquals("Two again", p.map["s:2"])
        assertEquals("Two again", d.map["s:2"])
    }

    @Test
    fun aFirstClashIsSettledByThePhoneOnce() {
        val p = Values("sound", deletions = false, settles = true).apply { map += mapOf("eq" to "1", "normalize" to "1") }
        // The desktop never asks about what is from before on both sides.
        val d = Values("sound", deletions = false, settles = false).apply { map += mapOf("eq" to "0", "normalize" to "1") }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        assertEquals("0", p.map["eq"], "the desktop's stands")
        assertEquals(p.map, d.map)
        clock += 1000
        assertEquals(1, talk(phone, desk), "settled for good")
        // From then on the later one, whichever side.
        p.map["eq"] = "1"
        talk(phone, desk)
        assertEquals("1", d.map["eq"])
    }

    @Test
    fun aKindMayKeepThePhonesOwnAndTellTheDesktop() {
        val p = Values("notes", deletions = false, settles = true, keepsOwn = true).apply { map["ink"] = "v3" }
        val d = Values("notes", deletions = false, settles = false).apply { map["ink"] = "v2" }
        talk(side(p), side(d))
        assertEquals("v3", p.map["ink"])
        assertEquals("v3", d.map["ink"])
    }

    /** Once it had it, and its ledger still says so. */
    @Test
    fun aKindThePhoneNoLongerHasIsLeftAsItIsOnBothSides() {
        val p = hidden()
        val had = Values("notes", deletions = false, settles = true).apply { map["ink"] = "v1" }
        val before = side(p, had)
        val d = hidden().apply { map["s:1"] = "One" }
        val notes = Values("notes", deletions = false, settles = false).apply { map["sea"] = "v1" }
        val desk = side(d, notes)
        talk(before, desk)
        assertEquals(setOf("ink", "sea"), had.map.keys)
        val phone = Side(listOf(p), before.ahead, LinkLedger(before.saved))
        clock += 1000
        d.map["s:2"] = "Two"
        notes.map["sky"] = "v1"
        talk(phone, desk)
        assertEquals(setOf("s:1", "s:2"), p.map.keys)
        assertEquals(setOf("ink", "sea", "sky"), notes.map.keys)
        assertEquals(setOf("ink", "sea"), had.map.keys)
    }

    @Test
    fun aValueThePhoneCantUseStaysThere() {
        val p = Values("sound", deletions = false, settles = true, refuses = "loud").apply { map["normalize"] = "1" }
        val d = Values("sound", deletions = false, settles = false).apply { map["normalize"] = "1" }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        clock += 1000
        d.map["normalize"] = "loud"
        talk(phone, desk)
        assertEquals("1", p.map["normalize"])
        assertEquals("loud", d.map["normalize"], "the phone's own is not sent back")
        val took = p.took
        clock += 1000
        talk(phone, desk)
        assertEquals(took, p.took, "nor is it asked for again")
        clock += 1000
        p.map["normalize"] = "quiet"
        talk(phone, desk)
        assertEquals("quiet", d.map["normalize"])
        // One the phone has none of: not taken, not told as deleted, and tried again once it changes.
        val pt = Values("notes", deletions = false, settles = true, refuses = "broken")
        val dt = Values("notes", deletions = false, settles = false).apply { map["x"] = "broken" }
        val (a, b) = side(pt) to side(dt)
        talk(a, b)
        clock += 1000
        talk(a, b)
        assertEquals(1, pt.took)
        assertEquals("broken", dt.map["x"])
        clock += 1000
        dt.map["x"] = "fine"
        talk(a, b)
        assertEquals("fine", pt.map["x"])
    }

    @Test
    fun whatCantBeHadNowIsAskedForAtTheNextConnection() {
        val p = hidden().apply { away = "Two" }
        val d = hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        assertEquals(setOf("s:1"), p.map.keys)
        assertEquals(setOf("s:1", "s:2"), d.map.keys, "nor is it taken for deleted")
        p.away = null
        clock += 1000
        talk(phone, desk)
        assertEquals(setOf("s:1", "s:2"), p.map.keys)
    }

    @Test
    fun whatCouldNotBeSavedIsAskedForAgain() {
        val p = hidden().apply { saves = false }
        val d = hidden().apply { map["s:1"] = "One" }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        assertTrue(p.map.isEmpty())
        p.saves = true
        clock += 1000
        talk(phone, desk)
        assertEquals("One", p.map["s:1"])
    }

    @Test
    fun theLedgerIsSavedAfterWhatItSaysIsHere() {
        val p = hidden()
        val d = hidden().apply { map["s:1"] = "One" }
        val (phone, desk) = side(p) to side(d)
        p.room = false
        talk(phone, desk)
        assertEquals("One", p.map["s:1"])
        assertTrue(phone.saved.isEmpty())
        // Gone and started again, it has neither the song nor a word of it, and takes it once more.
        var restarted = again(phone)
        assertTrue(p.map.isEmpty())
        clock += 1000
        talk(restarted, desk)
        assertEquals("One", d.map["s:1"])
        assertEquals("One", p.map["s:1"])
        // With room again, whatever changes next saves both.
        p.room = true
        p.map["s:2"] = "Two"
        runBlocking { restarted.look() }
        restarted = again(restarted)
        assertEquals(setOf("s:1", "s:2"), p.map.keys)
        clock += 1000
        talk(restarted, desk)
        assertEquals(setOf("s:1", "s:2"), d.map.keys)
    }

    @Test
    fun settingsOlderThanTheLedgerDeleteAndChangeNothing() {
        val (p, d) = hidden().apply { map["s:mine"] = "Mine" } to hidden().apply { map["s:1"] = "One" }
        val (pSound, dSound) = sound("0") to sound("0")
        val (phone, desk) = side(p, pSound) to side(d, dSound)
        talk(phone, desk)
        clock += 1000
        d.map["s:2"] = "Two"
        dSound.map["eq"] = "1"
        runBlocking { desk.look() }
        talk(phone, desk, start = false)
        assertEquals("1", pSound.map["eq"])
        // The phone's settings are gone, or an old copy of them is back. The ledger is not.
        p.disk = emptyMap()
        p.number = 0
        pSound.disk = mapOf("eq" to "0")
        pSound.number = 1
        val restarted = again(phone)
        clock += 1000
        talk(restarted, desk)
        assertEquals(setOf("s:mine", "s:1", "s:2"), d.map.keys)
        assertEquals(d.map.keys, p.map.keys)
        assertEquals("1", dSound.map["eq"])
        assertEquals("1", pSound.map["eq"])
        // From then on what is missing was deleted, as ever: also when it went while nobody looked.
        p.map -= "s:1"
        p.disk = p.map.toMap()
        val later = again(restarted)
        clock += 1000
        talk(later, desk)
        assertEquals(setOf("s:mine", "s:2"), d.map.keys)
    }

    /** Both are paired [now][clock], each by its own clock. */
    private fun pair(a: Side, b: Side) {
        a.with(b, clock + a.ahead)
        b.with(a, clock + b.ahead)
    }

    private fun sound(eq: String, computer: Boolean = false) = Values("sound", deletions = false, settles = !computer).apply { map["eq"] = eq }

    /** Changes [map] as someone does, and it is looked at. */
    private fun Side.edit(change: () -> Unit) {
        clock += MINUTE
        change()
        runBlocking { look() }
    }

    @Test
    fun whatWasShownAgainBeforeAPhoneWasPairedStaysHiddenOnIt() {
        // The computer has a phone, and a song is shown again on both.
        val (a, d) = hidden() to hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") }
        val (first, desk) = side(a) to side(d)
        pair(first, desk)
        talk(first, desk)
        desk.edit { d.map -= "s:1" }
        talk(first, desk)
        assertEquals(setOf("s:2"), a.map.keys)
        // Months later there is another phone, where it is hidden.
        clock += 60 * DAY
        val b = hidden().apply { map += mapOf("s:1" to "One", "s:3" to "Three") }
        val second = side(b)
        pair(second, desk)
        talk(second, desk)
        assertEquals(setOf("s:1", "s:2", "s:3"), b.map.keys)
        assertEquals(b.map.keys, d.map.keys, "both lists together")
        // The first phone knows that it was shown again. It is hidden again since, and takes that.
        desk.with(first, first.since)
        clock += MINUTE
        talk(first, desk)
        assertEquals(b.map.keys, a.map.keys)
        // Shown again now, it is shown again everywhere.
        first.edit { a.map -= "s:1" }
        talk(first, desk)
        desk.with(second, second.since)
        talk(second, desk)
        assertEquals(setOf("s:2", "s:3"), b.map.keys)
        assertEquals(b.map.keys, d.map.keys)
    }

    @Test
    fun onePairedAnewDeletesNothingWhicheverSideHadForgottenTheOther() {
        for (forgotten in listOf("computer", "phone", "neither")) {
            val (p, pSound) = hidden().apply { map["s:1"] = "One" } to sound("0")
            val (d, dSound) = hidden() to sound("0", computer = true)
            var phone = side(p, pSound)
            var desk = side(d, dSound)
            pair(phone, desk)
            talk(phone, desk)
            desk.edit { d.map -= "s:1" }
            phone.edit { pSound.map["eq"] = "1" }
            talk(phone, desk)
            assertTrue(p.map.isEmpty())
            assertEquals("1", dSound.map["eq"])
            // One of them forgets the other, and with it when things changed: it starts anew.
            if (forgotten == "computer") desk = Side(desk.kinds)
            if (forgotten == "phone") phone = Side(phone.kinds)
            val (mine, other) = if (forgotten == "phone") phone to p else desk to d
            mine.edit {
                other.map["s:1"] = "One"
                dSound.map["eq"] = "0"
            }
            clock += DAY
            pair(phone, desk)
            talk(phone, desk)
            assertEquals(setOf("s:1"), p.map.keys, forgotten)
            assertEquals(setOf("s:1"), d.map.keys, forgotten)
            assertEquals("0", dSound.map["eq"], "at first the computer's stands, not what was changed later before that ($forgotten)")
            assertEquals("0", pSound.map["eq"], forgotten)
            // And it stays so.
            clock += MINUTE
            talk(phone, desk)
            assertEquals(setOf("s:1"), d.map.keys, forgotten)
            assertEquals(p.map, d.map)
        }
    }

    @Test
    fun aDeletionAnotherPhoneTellsLateIsFromBeforeAsWell() {
        // The clock of the one that deletes is a little ahead, or behind.
        for (ahead in listOf(0L, 5 * MINUTE, -5 * MINUTE)) {
            val (a, d) = hidden().apply { map["s:1"] = "One" } to hidden()
            val first = Side(listOf(a), ahead)
            val desk = side(d)
            pair(first, desk)
            talk(first, desk)
            val old = desk.since
            // Shown again on the first phone while the computer is away.
            clock += 30 * MINUTE
            first.edit { a.map -= "s:1" }
            clock += MINUTE
            val b = hidden().apply { map["s:1"] = "One" }
            val second = side(b)
            pair(second, desk)
            talk(second, desk)
            val new = desk.since
            // Only now does the computer hear of it, and then the second phone is back.
            clock += 30 * MINUTE
            desk.with(first, old)
            talk(first, desk)
            clock += MINUTE
            desk.with(second, new)
            talk(second, desk)
            assertEquals(setOf("s:1"), b.map.keys, "it was hidden there, and nobody showed it again since ($ahead)")
            assertEquals(b.map.keys, d.map.keys)
        }
    }

    @Test
    fun oneRemovedHereStaysRemovedWhenAnotherComputerHasIt() {
        val p = Values("notes", deletions = false, settles = true).apply { map += mapOf("ink" to "v1", "sea" to "mine") }
        val phone = side(p)
        phone.edit {}
        phone.edit {
            p.map -= "ink"
            p.map["sea"] = "mine, changed"
        }
        val d = Values("notes", deletions = false, settles = false).apply { map += mapOf("ink" to "v1", "sea" to "theirs") }
        clock += DAY
        val desk = side(d)
        pair(phone, desk)
        talk(phone, desk)
        // Nothing is lost by that: it stays where it is.
        assertEquals(setOf("sea"), p.map.keys)
        assertEquals("v1", d.map["ink"])
        // Of one that both have, neither is the later one: the kind's own rule picks.
        assertEquals("theirs", p.map["sea"])
        assertEquals("theirs", d.map["sea"])
    }

    @Test
    fun whatIsRestoredDeletesNothingElsewhereAndStands() {
        val (p, pSound) = hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") } to sound("0")
        val (d, dSound) = hidden() to sound("0", computer = true)
        val phone = side(p, pSound)
        val desk = side(d, dSound)
        pair(phone, desk)
        talk(phone, desk)
        val backup = p.map.toMap()
        // Since the backup one was hidden, one shown again, and the equalizer switched on.
        phone.edit {
            p.map += mapOf("s:3" to "Three")
            p.map -= "s:1"
            pSound.map["eq"] = "1"
        }
        desk.edit { d.map["s:4"] = "Four" }
        talk(phone, desk)
        assertEquals(setOf("s:2", "s:3", "s:4"), d.map.keys)
        // One more goes on the computer, which the phone hasn't heard of.
        desk.edit { d.map -= "s:2" }
        for ((k, was) in listOf(p to backup, pSound to mapOf("eq" to "0"))) {
            k.disk = was
            k.number = SavedAs.RESTORED
        }
        clock += MINUTE
        val restored = again(phone).also { it.since = phone.since }
        talk(restored, desk)
        assertEquals(setOf("s:1", "s:2", "s:3", "s:4"), d.map.keys, "both lists together")
        assertEquals(d.map.keys, p.map.keys)
        assertEquals("0", dSound.map["eq"], "someone chose to have it back")
        assertEquals("0", pSound.map["eq"])
        assertTrue(p.number < SavedAs.RESTORED && pSound.number < SavedAs.RESTORED)
        // From then on what is missing was deleted, as ever.
        clock += MINUTE
        p.map -= "s:3"
        p.disk = p.map.toMap()
        val later = again(restored).also { it.since = phone.since }
        talk(later, desk)
        assertEquals(setOf("s:1", "s:2", "s:4"), d.map.keys)
    }

    @Test
    fun settingsNewerThanTheLedgerDeleteNothingAndStillCountAsChanged() {
        val (p, d) = hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") } to hidden()
        val phone = side(p)
        val desk = side(d)
        pair(phone, desk)
        talk(phone, desk)
        desk.edit { d.map -= "s:1" }
        talk(phone, desk)
        // Hidden again, and another shown again. The app is gone between the two writes.
        phone.room = false
        phone.edit {
            p.map["s:1"] = "One"
            p.map -= "s:2"
        }
        clock += MINUTE
        val restarted = again(phone).also { it.since = phone.since }
        talk(restarted, desk)
        assertEquals(setOf("s:1", "s:2"), p.map.keys, "what was hidden again is, and what is missing is in doubt")
        assertEquals(p.map.keys, d.map.keys)
    }

    @Test
    fun sourcesStartAnewOnceTheyAreSharedAgain() {
        fun sources(vararg ids: String) = Values("sources", deletions = true, settles = true).apply { for (id in ids) map[id] = "" }
        val (p, d) = sources("a", "b") to sources("b", "c")
        val phone = side(p)
        val desk = side(d)
        pair(phone, desk)
        talk(phone, desk)
        assertEquals(setOf("a", "b", "c"), p.map.keys)
        assertEquals(p.map.keys, d.map.keys)
        // Not shared any more on the computer: the phone, which still would, notes what goes.
        runBlocking { desk.sync.forget(setOf("sources")) }
        assertFalse("sources" in desk.ledger)
        assertEquals(setOf("stamps"), desk.saved.keys)
        desk.edit { d.map -= "a" }
        phone.edit { p.map -= "b" }
        clock += DAY
        pair(phone, desk)
        talk(phone, desk)
        assertEquals(setOf("a", "b", "c"), p.map.keys)
        assertEquals(p.map.keys, d.map.keys)
        phone.edit { p.map -= "b" }
        talk(phone, desk)
        assertEquals(setOf("a", "c"), d.map.keys)
    }

    /** One of the devices of [everythingThatCanHappenLosesNothing]. */
    private inner class Device(val name: String, val ahead: Long) {
        val hidden = hidden()
        val sound = sound("0", computer = name == "computer")
        var side = Side(listOf(hidden, sound), ahead)

        /** When each song that is hidden was, by the right time. */
        val since = HashMap<String, Long>()
        var backup: Map<String, String>? = null
        var before: Pair<Map<String, String>, Long>? = null

        fun restart() {
            side = again(side)
            since.keys.retainAll(hidden.map.keys)
            for (id in hidden.map.keys) since.putIfAbsent(id, 0)
            // As the app does when it starts.
            runBlocking { side.look() }
        }

        fun hide(id: String) {
            if (hidden.map.put(id, "Song ${id.drop(2)}") == null) since[id] = clock
        }

        fun forget() {
            side = Side(side.kinds, ahead)
        }
    }

    /** A phone's pairing with the computer: by the right time, and by both clocks. */
    private inner class Pairing(val phone: Device, val desk: Device) {
        val at = clock
        private val here = clock + phone.ahead
        private val there = clock + desk.ahead
        val toDesk = ArrayDeque<JsonObject>()
        val toPhone = ArrayDeque<JsonObject>()
        lateinit var ends: List<Pair<Side, LinkSync.Peer>>

        fun open() = runBlocking {
            toDesk.clear()
            toPhone.clear()
            ends = listOf(
                phone.side to LinkSync.Peer(phone.side.names, { here }, there - here) { toDesk += it },
                desk.side to LinkSync.Peer(desk.side.names, { there }, here - there) { toPhone += it },
            )
            for ((side, peer) in ends) side.sync.join(peer)
        }

        /** Whether there was something to pass on. */
        fun pass(): Boolean = runBlocking {
            val a = toDesk.removeFirstOrNull()?.also { ends[1].first.sync.hear(ends[1].second, LinkWire.read(it)!!) }
            val b = toPhone.removeFirstOrNull()?.also { ends[0].first.sync.hear(ends[0].second, LinkWire.read(it)!!) }
            a != null || b != null
        }

        fun close() = ends.forEach { (side, peer) -> side.sync.leave(peer) }
    }

    /**
     * A computer and two phones: things are hidden, shown again, paired, forgotten, lost in a
     * crash and restored, in any order. In the end those that are paired have the same, and
     * nothing went from a device in between that nobody showed again since it was paired.
     */
    private fun anything(seed: Int, ahead: (Random) -> Long, step: LongRange, losses: Boolean) {
        val r = Random(seed)
        val desk = Device("computer", ahead(r))
        val phones = listOf(Device("phone A", ahead(r)), Device("phone B", ahead(r)))
        val all = phones + desk
        val pairs = HashMap<Device, Pairing>()
        val shown = HashMap<String, Long>()
        val log = ArrayList<String>()

        fun sync(lines: Collection<Pairing>) {
            val before = all.associateWith { it.hidden.map.keys.toSet() }
            lines.forEach { it.open() }
            var n = 0
            while (lines.map { it.pass() }.any { it }) check(n++ < 200) { "seed $seed: they never stop: $log" }
            lines.forEach { it.close() }
            for (d in all) {
                val since = lines.filter { it.phone == d || it.desk == d }.minOfOrNull { it.at } ?: continue
                for (id in before.getValue(d) - d.hidden.map.keys) {
                    val at = shown[id] ?: 0
                    val fine = at > since && at >= d.since.getValue(id)
                    if (losses) assertTrue(fine, "seed $seed: $id went from ${d.name}: $log")
                    d.since -= id
                }
                for (id in d.hidden.map.keys - before.getValue(d)) d.since[id] = all.filter { id in before.getValue(it) }.minOf { it.since.getValue(id) }
            }
        }

        for (d in all) for (i in 1..5) if (r.nextBoolean()) d.hidden.map["s:$i"] = "Song $i".also { _ -> d.since["s:$i"] = 0 }
        repeat(40) {
            clock += r.nextLong(step.first, step.last)
            val d = all[r.nextInt(all.size)]
            val id = "s:${r.nextInt(1, 6)}"
            fun looked() = runBlocking {
                val (map, number) = d.hidden.disk to d.hidden.number
                d.side.look()
                if (d.hidden.number != number) d.before = map to number
            }
            when (val what = r.nextInt(12)) {
                0, 1, 2 -> {
                    log += "$id hidden on ${d.name}"
                    d.hide(id)
                    looked()
                }
                3, 4 -> if (d.hidden.map.remove(id) != null) {
                    log += "$id shown on ${d.name}"
                    d.since -= id
                    shown[id] = clock
                    looked()
                }
                5 -> {
                    log += "equalizer on ${d.name}"
                    d.sound.map["eq"] = "${r.nextInt(100)}"
                    looked()
                }
                6 -> {
                    val phone = phones[r.nextInt(2)]
                    log += "${phone.name} paired"
                    pairs[phone] = Pairing(phone, desk)
                    sync(listOf(pairs.getValue(phone)))
                }
                7 -> phones[r.nextInt(2)].let { phone ->
                    if (pairs.remove(phone) == null) return@let
                    val by = r.nextInt(3)
                    log += "${phone.name} forgotten by ${listOf("the computer", "the phone", "both")[by]}"
                    if (by != 1 && pairs.isEmpty()) desk.forget()
                    if (by != 0) phone.forget()
                }
                8 -> {
                    log += "${d.name} is gone and back"
                    d.restart()
                }
                9 -> {
                    log += "${d.name} is gone before its ledger is saved, $id hidden just then"
                    d.side.room = false
                    d.hide(id)
                    looked()
                    d.restart()
                }
                10 -> d.before?.let { (map, number) ->
                    log += "${d.name} is back with older settings"
                    d.hidden.disk = map
                    d.hidden.number = number
                    d.restart()
                }
                else -> if (what == 11 && d.backup != null && r.nextBoolean()) {
                    log += "${d.name} is restored with ${d.backup!!.keys}"
                    d.hidden.disk = d.backup!!
                    d.hidden.number = SavedAs.RESTORED
                    d.restart()
                    for (i in d.hidden.map.keys) d.since[i] = clock
                    looked()
                } else {
                    d.backup = d.hidden.map.toMap()
                }
            }
            if (r.nextInt(3) == 0 && pairs.isNotEmpty()) {
                val some = pairs.values.filter { r.nextInt(3) > 0 }
                log += "connected: ${some.map { it.phone.name }}"
                sync(some)
            }
        }
        repeat(3) {
            clock += step.last
            sync(pairs.values)
        }
        for (phone in pairs.keys) {
            assertEquals(desk.hidden.map.toSortedMap(), phone.hidden.map.toSortedMap(), "seed $seed, ${phone.name}: $log")
            assertEquals(desk.sound.map, phone.sound.map, "seed $seed, ${phone.name}: $log")
        }
    }

    @Test
    fun everythingThatCanHappenLosesNothing() {
        for (seed in 1..400) anything(seed, { 0 }, 1L..30 * MINUTE, losses = true)
        // Clocks a little apart, and further apart than what happens: then there is no telling what was first.
        for (seed in 1..400) anything(seed, { it.nextLong(-2 * MINUTE, 2 * MINUTE) }, 5 * MINUTE..30 * MINUTE, losses = true)
        for (seed in 1..400) anything(seed, { it.nextLong(-4 * MINUTE, 4 * MINUTE) }, 1L..MINUTE, losses = false)
    }

    @Test
    fun oneThereWasNoRoomForIsNotToldAsDeleted() {
        val p = hidden().apply { full = true }
        val d = hidden().apply { map["s:1"] = "One" }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        clock += 1000
        talk(phone, desk)
        assertTrue(p.map.isEmpty())
        assertEquals("One", d.map["s:1"])
        assertEquals(1, p.took)
    }

    @Test
    fun nothingIsTakenFromOneThatLeftMeanwhile() {
        val p = hidden()
        val d = hidden().apply { map["s:1"] = "One" }
        val (phone, desk) = side(p) to side(d)
        p.preparing = { phone.sync.leave(phone.peer) }
        talk(phone, desk)
        assertTrue(p.map.isEmpty())
        assertEquals(0, p.took)
        p.preparing = {}
        talk(phone, desk)
        assertEquals("One", p.map["s:1"])
    }

    @Test
    fun withoutDeletionsOneRemovedHereStaysThereAndDoesNotComeBack() {
        val p = Values("notes", deletions = false, settles = true).apply { map["ink"] = "v1" }
        val d = Values("notes", deletions = false, settles = false)
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        assertEquals("v1", d.map["ink"])
        clock += 1000
        p.map -= "ink"
        talk(phone, desk)
        assertTrue("ink" in d.map)
        assertFalse("ink" in p.map)
        // Not even long after, unless it changed there since.
        clock += 2 * LinkLedger.FORGET_MS
        talk(phone, desk)
        assertFalse("ink" in p.map)
        d.map["ink"] = "v2"
        talk(phone, desk)
        assertEquals("v2", p.map["ink"])
    }

    @Test
    fun aChangeHereStandsThoughTheComputersClockIsAhead() {
        val p = Values("sound", deletions = false, settles = true).apply { map["eq"] = "0" }
        val d = Values("sound", deletions = false, settles = false).apply { map["eq"] = "0" }
        val phone = side(p)
        val desk = Side(listOf(d), ahead = 2 * MINUTE)
        talk(phone, desk)
        clock += 10 * MINUTE
        d.map["eq"] = "1"
        runBlocking { desk.look() }
        talk(phone, desk, start = false)
        assertEquals("1", p.map["eq"])
        // Switched off here a minute later: by the clocks that is before it was switched on there.
        clock += MINUTE
        p.map["eq"] = "0"
        runBlocking { phone.look() }
        talk(phone, desk, start = false)
        assertEquals("0", d.map["eq"])
        // And it doesn't come back when they connect again.
        talk(phone, desk)
        assertEquals("0", p.map["eq"])
        assertEquals("0", d.map["eq"])
        assertEquals(phone.ledger.times("sound", false), desk.ledger.times("sound", false))
        // What the computer changes after that is later still, and wins.
        clock += MINUTE
        d.map["eq"] = "1"
        runBlocking { desk.look() }
        talk(phone, desk, start = false)
        assertEquals("1", p.map["eq"])
    }

    @Test
    fun aDeletionHereStandsThoughTheComputersClockIsAhead() {
        val p = hidden()
        val d = hidden()
        val phone = side(p)
        val desk = Side(listOf(d), ahead = 2 * MINUTE)
        talk(phone, desk)
        clock += 10 * MINUTE
        d.map["s:1"] = "One"
        runBlocking { desk.look() }
        talk(phone, desk, start = false)
        assertEquals("One", p.map["s:1"])
        clock += MINUTE
        p.map -= "s:1"
        runBlocking { phone.look() }
        talk(phone, desk, start = false)
        talk(phone, desk)
        assertTrue(p.map.isEmpty())
        assertTrue(d.map.isEmpty())
        // Hidden there once more: that is later than the deletion.
        clock += MINUTE
        d.map["s:1"] = "Again"
        talk(phone, desk)
        assertEquals("Again", p.map["s:1"])
    }

    @Test
    fun aChangeHereStandsThoughThePhonesClockWentBack() {
        val p = hidden().apply { map["s:1"] = "One" }
        val d = hidden()
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        clock += MINUTE
        d.map += mapOf("s:1" to "Uno", "s:2" to "Two")
        talk(phone, desk)
        assertEquals(d.map, p.map)
        phone.ahead = -5 * MINUTE
        clock += MINUTE
        p.map["s:1"] = "Eins"
        p.map -= "s:2"
        talk(phone, desk)
        assertEquals(mapOf("s:1" to "Eins"), p.map.toMap())
        assertEquals(p.map, d.map)
        assertEquals(phone.ledger.times("hidden", true), desk.ledger.times("hidden", true))
        // The clock is right again: the later change wins as ever.
        phone.ahead = 0
        clock += MINUTE
        d.map["s:1"] = "Un"
        talk(phone, desk)
        assertEquals("Un", p.map["s:1"])
    }

    @Test
    fun aChangeStillCrossesAfterThePhonesClockWasFarAhead() {
        val p = hidden().apply { map += mapOf("s:1" to "One", "s:2" to "Two") }
        val d = hidden()
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        phone.ahead = DAY
        clock += MINUTE
        p.map += mapOf("s:1" to "Uno", "s:2" to "Dos")
        talk(phone, desk)
        assertEquals(p.map, d.map)
        // The clock is right again, and what changes here has the time it is.
        phone.ahead = 0
        clock += MINUTE
        p.map["s:1"] = "Eins"
        p.map -= "s:2"
        talk(phone, desk)
        assertEquals(mapOf("s:1" to "Eins"), d.map.toMap())
        assertEquals(mapOf("s:1" to clock, "s:2" to -clock), phone.ledger.times("hidden", true))
        assertEquals(phone.ledger.times("hidden", true), desk.ledger.times("hidden", true))
        // So the computer's next change is later, and wins.
        clock += MINUTE
        d.map += mapOf("s:1" to "Un", "s:2" to "Deux")
        talk(phone, desk)
        assertEquals(mapOf("s:1" to "Un", "s:2" to "Deux"), p.map.toMap())
        assertEquals(p.map, d.map)
    }

    @Test
    fun theTimeOfAChangeComesAfterWhatItChangedAndNoFurther() {
        val l = LinkLedger()
        l.look("hidden", mapOf("s:1" to "One", "s:2" to "Two"), clock, true)
        assertEquals(mapOf("s:1" to 0L, "s:2" to 0L), l.times("hidden", true), "the first look knows no times")
        val theirs = clock + 2 * MINUTE
        l.put("hidden", "s:1", "Uno", theirs, clock)
        l.put("hidden", "s:2", "Dos", theirs, clock)
        assertEquals(setOf("s:1", "s:2"), l.look("hidden", mapOf("s:1" to "One"), clock, true))
        assertEquals(mapOf("s:1" to theirs + 1, "s:2" to -(theirs + 1)), l.times("hidden", true))
        // After a restart it is still so, with a clock that went back too: no change is made up, and a real one comes after.
        val back = LinkLedger(JsonObject(mapOf("hidden" to l.save("hidden"))))
        assertEquals(l.times("hidden", true), back.times("hidden", true))
        assertEquals(emptySet(), back.look("hidden", mapOf("s:1" to "One"), clock - 5 * MINUTE, true))
        back.look("hidden", mapOf("s:1" to "Eins", "s:2" to "Zwei"), clock - 5 * MINUTE, true)
        assertEquals(mapOf("s:1" to theirs + 2, "s:2" to theirs + 2), back.times("hidden", true))
        // Once the clock is past it, it is the plain time again.
        back.look("hidden", mapOf("s:1" to "Un", "s:2" to "Deux"), clock + DAY, true)
        assertEquals(mapOf("s:1" to clock + DAY, "s:2" to clock + DAY), back.times("hidden", true))
        // And so it is when that clock was a day ahead: no computer has such a time.
        back.look("hidden", mapOf("s:1" to "Ein"), clock, true)
        assertEquals(mapOf("s:1" to clock, "s:2" to -clock), back.times("hidden", true))
        // A time from far ahead was taken as now, so what comes after it is no further than that.
        l.put("hidden", "s:9", "Nine", clock + 365 * DAY, clock)
        l.look("hidden", mapOf("s:1" to "One", "s:9" to "Neun"), clock, true)
        assertEquals(clock + 1, l.times("hidden", true)["s:9"])
    }

    @Test
    fun aClockFarAheadCountsAsNow() {
        val l = LinkLedger()
        l.look("hidden", mapOf("s:1" to "One"), clock, true)
        l.look("hidden", mapOf("s:1" to "Uno"), clock, true)
        val future = clock + 365L * 24 * 60 * 60 * 1000
        assertEquals(emptyList(), l.wanted("hidden", mapOf("s:1" to future), clock, deletions = true, settle = false))
        assertEquals(listOf("s:1"), l.wanted("hidden", mapOf("s:1" to clock + 60_000), clock, deletions = true, settle = false))
        l.put("hidden", "s:9", "Nine", future, clock)
        assertEquals(clock, l.times("hidden", true)["s:9"])
    }

    @Test
    fun aDeletionOfWhatWasNeverHereIsLeftAlone() = runBlocking {
        val p = Values("hidden", deletions = true, settles = false, refuses = "broken").apply { map["s:1"] = "One" }
        val phone = side(p)
        phone.sync.join(phone.peer)
        phone.sync.hear(phone.peer, LinkIn.Put("hidden", listOf(SyncItem("s:2", 3, JsonPrimitive("broken")))))
        phone.sent.clear()
        p.took = 0
        // Neither asked for, nor taken and noted when it comes all the same.
        phone.sync.hear(phone.peer, LinkIn.Items("hidden", mapOf("s:9" to -5L, "s:2" to -5L)))
        phone.sync.hear(phone.peer, LinkIn.Put("hidden", listOf(SyncItem("s:9", 5, null), SyncItem("s:2", 5, null))))
        assertTrue(phone.sent.isEmpty())
        assertEquals(0, p.took)
        assertFalse(phone.ledger.knows("hidden", "s:9"))
        assertEquals(setOf("s:1"), phone.ledger.times("hidden", true).keys)
        // What is here is still deleted, and that is remembered.
        val deleted = clock - MINUTE
        phone.sync.hear(phone.peer, LinkIn.Put("hidden", listOf(SyncItem("s:1", deleted, null))))
        assertTrue(p.map.isEmpty())
        assertEquals(mapOf("s:1" to -deleted), phone.ledger.times("hidden", true))
    }

    @Test
    fun aComputerCantFillTheLedgerWithoutEnd() {
        val l = LinkLedger()
        l.look("hidden", mapOf("s:a" to "A"), clock, true)
        val ids = l.wanted("hidden", (0 until LinkLedger.MAX_ITEMS + 500).associate { "s:$it" to 1L }, clock, deletions = true, settle = false)
        assertEquals(LinkLedger.MAX_ITEMS - 1, ids.size)
        for (id in ids) l.put("hidden", id, id, 1, clock)
        assertFalse(l.takes("hidden", "s:more", 1, clock, gone = false))
        // What is here already still changes.
        assertTrue(l.takes("hidden", "s:a", 1, clock, gone = false))
        assertEquals(listOf("s:a"), l.wanted("hidden", mapOf("s:more" to 1L, "s:a" to 1L), clock, deletions = true, settle = false))
    }

    @Test
    fun norCanOneMessage() = runBlocking {
        val p = hidden().apply { map["s:a"] = "A" }
        val phone = side(p)
        phone.sync.join(phone.peer)
        val many = List(LinkLedger.MAX_ITEMS + 5) { SyncItem("s:$it", 1, JsonPrimitive("x")) }
        phone.sync.hear(phone.peer, LinkIn.Put("hidden", many + SyncItem("s:a", 1, JsonPrimitive("B"))))
        assertEquals(LinkLedger.MAX_ITEMS, p.map.size)
        assertEquals(LinkLedger.MAX_ITEMS, phone.ledger.times("hidden", true).size)
        assertEquals("B", p.map["s:a"])
    }

    @Test
    fun aFirstSyncOfTwentyThousandPlaysComesOver() {
        // A history worth of plays, as a first sync of it goes over. Every item of every message
        // asks the ledger whether to take it, so counting what is held for each one would make
        // this take minutes: the ledger keeps count instead.
        fun plays() = Values("plays", deletions = false, settles = false, limit = 40_000L)
        val p = plays()
        val d = plays().apply { map += (0 until 20_000).associate { "p:$it:dQw4w9WgXcQ" to "Play $it" } }
        val (phone, desk) = side(p) to side(d)
        talk(phone, desk)
        assertEquals(d.map, p.map)
        assertEquals(20_000, p.map.size)
        // Nothing more to say about it the next time.
        val took = p.took + d.took
        talk(phone, desk)
        assertEquals(took, p.took + d.took)
    }

    @Test
    fun theLedgerIsKeptAndForgetsOldDeletions() {
        val l = LinkLedger()
        assertEquals(setOf("s:1", "s:2"), l.look("hidden", mapOf("s:1" to "One", "s:2" to "Two"), clock, true))
        assertEquals(mapOf("s:1" to 0L, "s:2" to 0L), l.times("hidden", true))
        assertEquals(emptySet(), l.look("hidden", mapOf("s:1" to "One", "s:2" to "Two"), clock, true))
        assertEquals(setOf("s:2"), l.look("hidden", mapOf("s:1" to "One"), clock, true))
        l.look("sources", mapOf("abc" to "x"), clock, true)
        l.stamped("sources", now = 5)
        assertEquals(listOf(5L, 6L, 7L), listOf(5L, 5L, 3L).map { l.stamped("hidden", it) }, "always a later one, whatever the clock says")
        val saved = l.save(without = setOf("sources"))
        assertEquals(setOf("hidden", "stamps"), saved.keys)
        assertEquals(7L to 0L, LinkLedger(saved).let { it.stamp("hidden") to it.stamp("sources") })
        assertFalse("stamps" in LinkLedger(saved))
        val back = LinkLedger(JsonObject(mapOf("hidden" to l.save("hidden"))))
        assertEquals(mapOf("s:1" to 0L, "s:2" to -clock), back.times("hidden", true))
        // The kind was looked at before, so a new one is new.
        back.look("hidden", mapOf("s:1" to "One", "s:3" to "Three"), clock + 5, true)
        assertEquals(clock + 5, back.times("hidden", true)["s:3"])
        back.look("hidden", mapOf("s:1" to "One", "s:3" to "Three"), clock + LinkLedger.FORGET_MS + 1, true)
        assertFalse("s:2" in back.times("hidden", true))
        assertEquals(16, LinkLedger.hash("x").length)
    }

    @Test
    fun whatOneComputerBringsTheOthersHearOf() = runBlocking {
        val p = hidden()
        val d = hidden().apply { map["s:1"] = "One" }
        val (phone, desk) = side(p) to side(d)
        val other = ArrayDeque<JsonObject>()
        val alsoThere = LinkSync.Peer(setOf("hidden")) { other += it }
        phone.sync.join(alsoThere)
        val shares = ArrayDeque<JsonObject>()
        phone.sync.join(LinkSync.Peer(setOf("sound")) { shares += it })
        clock += 1000
        d.map["s:2"] = "Two"
        talk(phone, desk)
        val told = other.mapNotNull { LinkWire.read(it) as? LinkIn.Items }.flatMap { it.times.keys }
        assertEquals(setOf("s:1", "s:2"), told.toSet())
        assertTrue(shares.isEmpty())
        phone.sync.leave(alsoThere)
        other.clear()
        p.map -= "s:1"
        phone.look()
        assertTrue(other.isEmpty())
        assertEquals(1, phone.sent.size)
    }

    @Test
    fun whatIsNotSharedIsNotAnswered() = runBlocking {
        val p = side(hidden())
        p.sync.hear(p.peer, LinkIn.Items("sources", mapOf("a" to 5L)))
        p.sync.hear(p.peer, LinkIn.Get("sources", listOf("a")))
        p.sync.hear(p.peer, LinkIn.Put("sources", listOf(SyncItem("a", 5, JsonPrimitive("x")))))
        assertTrue(p.sent.isEmpty())
        assertEquals(0, p.kinds[0].took)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE
    }
}
