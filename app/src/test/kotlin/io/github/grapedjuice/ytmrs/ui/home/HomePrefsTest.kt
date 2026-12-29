package io.github.grapedjuice.ytmrs.ui.home

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch

/** The app's context, whose preferences are not there until [go]. */
internal class SlowDisk(context: Context) : ContextWrapper(context) {
    private val there = CountDownLatch(1)

    fun go() = there.countDown()

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        there.await()
        return super.getSharedPreferences(name, mode)
    }
}

@RunWith(RobolectricTestRunner::class)
class HomePrefsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun <T> soon(block: suspend () -> T): T = runBlocking { withTimeout(5_000) { block() } }

    @Test
    fun aSavedOrderIsThereOnceItIsRead() {
        val order = listOf(HomeParts.DIAL, HomeParts.HERO, "Live\n2")
        val before = HomePrefs(context)
        soon { before.read.first { it } }
        assertEquals(HomeSetup(), before.setup.value)
        before.setOrder(order)
        before.hide("Covers", "Covers", true)
        // Saved off the main thread, one change after another.
        val saved = context.getSharedPreferences("home", Context.MODE_PRIVATE)
        val until = System.currentTimeMillis() + 5_000
        while (HomeJson.readHidden(saved.getString("hidden", null)).isEmpty()) {
            check(System.currentTimeMillis() < until) { "The changes were not saved" }
            Thread.sleep(5)
        }
        val after = HomePrefs(context)
        soon { after.read.first { it } }
        // Read means it is all there already.
        assertEquals(HomeSetup(listOf("Covers" to "Covers"), order), after.setup.value)
    }

    @Test
    fun aChangeMadeBeforeThatIsKept() {
        context.getSharedPreferences("home", Context.MODE_PRIVATE).edit()
            .putString("order", HomeJson.writeOrder(listOf("b"))).putString("hidden", HomeJson.writeHidden(listOf("Covers" to "Covers"))).commit()
        val disk = SlowDisk(context)
        val prefs = HomePrefs(disk)
        prefs.setOrder(listOf("a"))
        assertEquals(false, prefs.read.value)
        assertEquals(HomeSetup(), prefs.setup.value)
        disk.go()
        soon { prefs.setup.first { it.order == listOf("a") } }
        assertEquals(true, prefs.read.value)
        assertEquals(listOf("Covers" to "Covers"), prefs.setup.value.hidden)
    }
}
