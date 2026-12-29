package io.github.grapedjuice.ytmrs.player

import android.os.Looper
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.StreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A remembered "not Premium" goes with signing out, and with signing in again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SignInPremiumTest {
    private val context = RuntimeEnvironment.getApplication()

    /** Whether YouTube says the account has Premium. */
    @Volatile private var premium = false

    /** Whether the Premium check's requests fail. */
    @Volatile private var broken = false

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val text = when (chain.request().url.encodedPath) {
            "/youtubei/v1/browse" ->
                """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"${if (premium) "YOUTUBE_PREMIUM_LOGO" else "YOUTUBE_LOGO"}"}}}}}}"""
            "/youtubei/v1/account/account_menu" ->
                """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{}},"sections":[]}}}}]}"""
            else -> """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.20260101.00.00""""
        }
        val failing = broken && chain.request().url.encodedPath != "/"
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (failing) 500 else 200).message("")
            .body(text.toResponseBody("text/plain".toMediaType())).build()
    }.build()

    private val session = Session("SAPISID=abc123", visitorData = "VISITOR")

    private fun set(of: Any, name: String, value: Any) = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(of, value)

    private fun forget() = YtmServices::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    /** Lets the main thread run until [done], however slow the machine. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            assertTrue(System.nanoTime() < end, "$what never came")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(5)
        }
    }

    private fun services(): YtmServices {
        forget()
        val services = YtmServices.get(context)
        until("the saved account") { services.accountLoaded.isCompleted }
        val api = InnerTube(http)
        api.account = session
        set(services, "api", api)
        // A clock that stands still: a remembered answer never ages.
        set(services, "resolver", StreamResolver(api, clock = { 0L }))
        return services
    }

    private fun finish(what: String, block: suspend () -> Unit) {
        val job = CoroutineScope(Dispatchers.IO).launch { block() }
        until(what) { job.isCompleted }
    }

    private fun YtmServices.askPremium(): Boolean = runBlocking(Dispatchers.IO) { resolver.isPremium(session) }

    @After
    fun stop() = forget()

    @Test
    fun signingInAgainAsksAnew() {
        val services = services()
        assertFalse(services.askPremium())
        premium = true
        assertFalse(services.askPremium(), "kept")
        finish("the sign-in") { services.signIn(session) }
        assertTrue(services.resolver.mayHavePremium())
        assertTrue(services.askPremium())
    }

    @Test
    fun signingInAgainDropsASavedNoButNeverAYes() {
        val services = services()
        until("the settings") { services.playbackPrefs.loaded.isCompleted }
        services.playbackPrefs.setQuality(Quality.High)
        services.playbackPrefs.savePremium(session.who, false)
        assertEquals(Quality.Standard, services.askedQuality())
        // The check after it gets no answer, so nothing takes the place of the no.
        broken = true
        finish("the sign-in") { services.signIn(session) }
        assertNull(services.playbackPrefs.savedPremium(session.who))
        assertEquals(Quality.High, services.askedQuality())
        services.playbackPrefs.savePremium(session.who, true)
        finish("the next sign-in") { services.signIn(session) }
        assertEquals(true, services.playbackPrefs.savedPremium(session.who))
    }

    @Test
    fun anAnswerIsSavedAgainForSomeoneWhoPickedHigh() {
        val services = services()
        until("the settings") { services.playbackPrefs.loaded.isCompleted }
        services.playbackPrefs.setQuality(Quality.High)
        services.playbackPrefs.savePremium(session.who, false)
        finish("the sign-in") { services.signIn(session) }
        until("the new answer") { services.playbackPrefs.savedPremium(session.who) == false }
    }

    @Test
    fun aSavedYesIsWhatTheResolverGoesByForWaiting() {
        forget()
        val services = YtmServices.get(context)
        until("the saved account") { services.accountLoaded.isCompleted }
        until("the settings") { services.playbackPrefs.loaded.isCompleted }
        services.api.account = session
        assertFalse(services.resolver.premiumKnown())
        services.playbackPrefs.savePremium(session.who, true)
        assertTrue(services.resolver.premiumKnown())
    }

    @Test
    fun signingOutForgetsTheAnswer() {
        val services = services()
        assertFalse(services.askPremium())
        premium = true
        finish("the sign-out") { services.signOut() }
        services.api.account = session
        assertTrue(services.askPremium())
    }
}
