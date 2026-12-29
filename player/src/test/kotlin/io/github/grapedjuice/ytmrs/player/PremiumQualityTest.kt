package io.github.grapedjuice.ytmrs.player

import android.content.SharedPreferences
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors
import java.lang.reflect.Proxy

/** Settings that hold [held] and can only be read: anything else throws. */
private fun settings(held: Map<String, Int>): SharedPreferences =
    Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "contains" -> args[0] as String in held
            "getInt" -> held[args[0] as String] ?: args[1]
            else -> throw UnsupportedOperationException(method.name)
        }
    } as SharedPreferences

private fun session(user: String) = Session("SAPISID=$user", visitorData = "V", user = user)

/** The wiring as the services have it, on one thread of its own. */
private class Listener(saved: Map<String, Int> = emptyMap()) {
    val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    val scope = CoroutineScope(Job() + thread)
    val picked = PickedQuality().apply { read(settings(saved), "quality") }

    @Volatile var account: Session? = null

    /** What each account is answered, when the test says. */
    val answers = HashMap<String, CompletableDeferred<Boolean?>>()
    val asked = mutableListOf<String>()

    fun answer(user: String) = synchronized(answers) { answers.getOrPut(user) { CompletableDeferred() } }

    /** The answers kept for the next launch. */
    val kept = HashMap<Who, Boolean>()

    @Volatile var byHand = false

    private val premium = PremiumQuality(scope, { account }, { picked.neverPicked }, { s ->
        val answer = answer(s.user!!)
        synchronized(asked) { asked += s.user!! }
        // As a request already on its way: cancelling doesn't stop the answer coming.
        withContext(NonCancellable) { answer.await() }
    }, picked::premium, { kept[it] }, { who, has -> kept[who] = has }, { byHand })

    suspend fun use(user: String?) = withContext(thread) {
        account = user?.let(::session)
        premium.follow()
    }

    /** What says whether the account has Premium changed. */
    suspend fun again() = withContext(thread) { premium.again() }

    /** Waits until [count] asks have gone out. */
    suspend fun sent(count: Int) = withTimeout(5_000) {
        while (synchronized(asked) { asked.size } < count) delay(1)
    }

    /** The next ask about [user] gets an answer of its own. */
    fun askAfresh(user: String) = synchronized(answers) { answers.remove(user) }

    /** Waits for every ask there is to be done. */
    suspend fun settle() = scope.coroutineContext[Job]!!.children.toList().joinAll()

    val quality get() = picked.quality.value
}

class PremiumQualityTest {
    @Test
    fun aPremiumAccountThatNeverPickedGetsHighAndOthersStandard() = runBlocking {
        val listener = Listener()
        assertEquals(Quality.Standard, listener.quality)
        listener.use(null)
        assertEquals(Quality.Standard, listener.quality)
        listener.answer("paying").complete(true)
        listener.use("paying")
        listener.settle()
        assertEquals(Quality.High, listener.quality)
        listener.answer("free").complete(false)
        listener.use("free")
        listener.settle()
        assertEquals(Quality.Standard, listener.quality)
    }

    @Test
    fun aPickStaysWhateverTheAccountAndIsNotAskedAbout() = runBlocking {
        for (q in Quality.entries) {
            val listener = Listener(mapOf("quality" to q.ordinal))
            listener.use("paying")
            listener.settle()
            assertEquals(q, listener.quality)
            assertTrue(listener.asked.isEmpty())
            listener.picked.premium(true)
            assertEquals(q, listener.quality)
        }
    }

    @Test
    fun signingOutGoesBackToStandard() = runBlocking {
        val listener = Listener()
        listener.answer("paying").complete(true)
        listener.use("paying")
        listener.settle()
        listener.use(null)
        assertEquals(Quality.Standard, listener.quality)
        assertTrue(listener.picked.neverPicked)
    }

    @Test
    fun aLateAnswerForAnAccountThatIsGoneIsDropped() = runBlocking {
        val listener = Listener()
        listener.use("paying")
        listener.use("free")
        listener.answer("free").complete(false)
        listener.answer("paying").complete(true)
        listener.settle()
        assertEquals(Quality.Standard, listener.quality)
        listener.use("paying")
        listener.settle()
        listener.use("another")
        // At once, before the new account's answer.
        assertEquals(Quality.Standard, listener.quality)
        listener.use(null)
        listener.answer("another").complete(true)
        listener.settle()
        assertEquals(Quality.Standard, listener.quality)
        assertFalse(listener.asked.isEmpty())
    }

    @Test
    fun aPickMadeBeforeTheSettingsAreReadStays() {
        for (saved in listOf(emptyMap(), mapOf("quality" to Quality.Standard.ordinal))) {
            val picked = PickedQuality()
            picked.pick(Quality.Saver)
            picked.read(settings(saved), "quality")
            assertEquals(Quality.Saver, picked.quality.value)
            assertFalse(picked.neverPicked)
        }
    }

    @Test
    fun aFailedCheckIsMadeAgainByTheNextFollow() = runBlocking {
        val listener = Listener()
        listener.answer("paying").complete(false)
        listener.use("paying")
        listener.settle()
        assertEquals(Quality.Standard, listener.quality)
        listener.askAfresh("paying")
        listener.answer("paying").complete(true)
        listener.use("paying")
        listener.settle()
        assertEquals(Quality.High, listener.quality)
    }

    @Test
    fun onlyAnotherAccountSwitchesThePremiumSwitchOff() {
        val mine = session("mine")
        assertTrue(anotherAccount(mine, session("theirs")))
        assertFalse(anotherAccount(mine, mine.copy(pageId = "channel")))
        assertFalse(anotherAccount(mine, mine.copy(cookie = "SAPISID=new")))
        assertFalse(anotherAccount(null, mine))
    }

    @Test
    fun theChecksAnswerIsSavedAndAFailedCheckIsNot() = runBlocking {
        val listener = Listener()
        val who = session("paying").who
        listener.answer("paying").complete(null)
        listener.use("paying")
        listener.settle()
        assertTrue(listener.kept.isEmpty())
        for (has in listOf(false, true)) {
            listener.askAfresh("paying")
            listener.answer("paying").complete(has)
            listener.use("paying")
            listener.settle()
            assertEquals(has, listener.kept[who])
        }
        listener.askAfresh("paying")
        listener.answer("paying").complete(null)
        listener.use("paying")
        listener.settle()
        assertEquals(true, listener.kept[who])
    }

    @Test
    fun whatIsSaidByHandIsNotSavedAndTheRealAnswerHoldsOnceItIsOff() = runBlocking {
        for (real in listOf(false, true)) {
            val listener = Listener()
            val who = session("paying").who
            listener.kept[who] = real
            listener.byHand = true
            listener.answer("paying").complete(true)
            listener.again()
            listener.use("paying")
            listener.settle()
            assertEquals(Quality.High, listener.quality)
            assertEquals(real, listener.kept[who])
            listener.byHand = false
            listener.askAfresh("paying")
            val check = listener.answer("paying")
            listener.again()
            // At once, before the check answers.
            assertEquals(if (real) Quality.High else Quality.Standard, listener.quality)
            check.complete(real)
            listener.settle()
            assertEquals(if (real) Quality.High else Quality.Standard, listener.quality)
        }
    }

    @Test
    fun aCheckUnderWayIsDroppedWhenTheAnswerChanges() = runBlocking {
        val listener = Listener()
        val old = listener.answer("paying")
        listener.use("paying")
        listener.sent(1)
        listener.askAfresh("paying")
        listener.answer("paying").complete(true)
        listener.again()
        withTimeout(5_000) { while (listener.quality != Quality.High) delay(1) }
        old.complete(false)
        listener.settle()
        assertEquals(Quality.High, listener.quality)
    }

    @Test
    fun anOldAnswerAfterSwitchingAwayAndBackIsDropped() = runBlocking {
        val listener = Listener()
        val old = listener.answer("paying")
        listener.use("paying")
        listener.sent(1)
        listener.use("free")
        listener.sent(2)
        listener.askAfresh("paying")
        listener.use("paying")
        listener.sent(3)
        listener.answer("paying").complete(true)
        listener.answer("free").complete(false)
        withTimeout(5_000) { while (listener.quality != Quality.High) delay(1) }
        old.complete(false)
        listener.settle()
        assertEquals(Quality.High, listener.quality)
    }
}
