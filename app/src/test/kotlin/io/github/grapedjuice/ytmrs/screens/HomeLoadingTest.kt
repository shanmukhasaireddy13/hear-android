package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Chip
import io.github.grapedjuice.ytmrs.innertube.HomePage
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Likes
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.home.HomeJson
import io.github.grapedjuice.ytmrs.ui.home.HomeParts
import io.github.grapedjuice.ytmrs.ui.home.HomePrefs
import io.github.grapedjuice.ytmrs.ui.home.HomeScreen
import io.github.grapedjuice.ytmrs.ui.home.SlowDisk
import io.github.grapedjuice.ytmrs.ui.rememberUi
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.InetSocketAddress
import java.net.URI

/**
 * Home itself, with the app's own model, before and after its feed is there: what comes stands where
 * its gray shape stood. Only the feed is made up, and nothing gets out to the network.
 */
@OptIn(DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class HomeLoadingTest {
    @get:Rule
    val screen = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val direct = ProxySelector.getDefault()
    private lateinit var model: AppModel

    /** What Home, and a mood, is answered with, once it is. */
    private var home = CompletableDeferred<HomePage>()
    private val mood = CompletableDeferred<HomePage>()

    /** The one instance of a class goes, so that the next test starts the app anew. */
    private fun forget(c: Class<*>) = c.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    private fun field(of: Any, name: String) = of.javaClass.getDeclaredField(name).apply { isAccessible = true }

    @Before
    fun offline() {
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 1)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, e: IOException?) = Unit
        })
        // Every cover is one plain color.
        val plain = Interceptor { chain ->
            val hue = Math.floorMod(chain.request.data.toString().substringAfterLast('/').hashCode() * 47, 360).toFloat()
            SuccessResult(ColorImage(Color.HSVToColor(floatArrayOf(hue, 0.45f, 0.75f)), 544, 544), chain.request, DataSource.MEMORY)
        }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components { add(plain) }.build())
    }

    @After
    fun reset() {
        uiFont = null
        ProxySelector.setDefault(direct)
        SingletonImageLoader.reset()
        for (c in listOf(AppModel::class.java, Likes::class.java, YtmServices::class.java)) forget(c)
    }

    // ------------------------------------------------------------------ a made-up feed

    private fun art(id: String) = listOf(Thumb("https://covers.invalid/$id", 544, 544))

    private val songs = listOf(
        "Paper Kite Parade", "Teapot Weather", "Nine Green Ladders", "Slow Ferry", "Harbor Lights", "Tin Umbrella",
        "Marble Stairs", "Lantern Street", "Cloud Atlas Club", "Pocket Orchard", "Velvet Compass", "Old Radio Hill",
    )

    private fun songShelf(title: String) = Shelf(title, kind = ShelfKind.Songs(songs.map { Track("$title $it", it, thumbs = art(it)) }, 4))

    private fun albums(title: String, vararg names: String) =
        Shelf(title, kind = ShelfKind.Cards(names.map { Card(it, "Nobody", art(it), Target.Album(it), round = false, kind = ItemKind.Album, detail = "Nobody") }))

    private fun page(songs: String, mood: Boolean = false) = HomePage(
        listOf("Relax", "Focus", "Sleep", "Energize", "Commute").map { Chip(it, it, selected = mood && it == "Relax") },
        listOf(
            songShelf(songs),
            albums("New releases", "Glass Harvest", "Small Engines", "Night Bakery", "Copper Moon"),
            albums("Covers", "Borrowed Hats", "Second Hand Suns", "Echo Garden"),
        ),
        null,
    )

    // ------------------------------------------------------------------ Home

    /** Opens Home as [order] was saved, its feed still on its way. */
    private fun open(style: LookStyle, vararg order: String, disk: SlowDisk? = null) {
        context.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString("order", HomeJson.writeOrder(order.toList())).commit()
        model = AppModel.get(context)
        if (disk != null) field(model.library, "home").set(model.library, HomePrefs(disk))
        val answer: suspend (String?) -> HomePage = { params -> (if (params == null) home else mood).await() }
        val feed = field(model, "feed").get(model)!!
        field(feed, "first").set(feed, answer)
        // The app asks for Home by itself once it knows who is signed in: not in the middle of a test.
        until("The app did not ask for Home") { field(feed, "job").get(feed) != null }
        model.loadHome()
        val player = PlayerController(context)
        screen.mainClock.autoAdvance = false
        screen.show(style) {
            CompositionLocalProvider(LocalUi provides rememberUi(model, player)) { HomeScreen(model, player, PlayerState(), rememberLazyListState()) }
        }
        if (disk == null) read() else settle()
        assertEquals(Load.Loading, model.home.value)
    }

    private fun read() {
        until("The order was not read") { model.library.home.read.value }
        settle()
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { what }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** Lets what goes on come to its end: the feed's entrance, and the gray's way out. */
    private fun settle() = repeat(15) {
        shadowOf(Looper.getMainLooper()).idle()
        screen.mainClock.advanceTimeBy(100)
        screen.waitForIdle()
    }

    private fun come(feed: CompletableDeferred<HomePage>, page: HomePage) {
        feed.complete(page)
        settle()
        assertEquals(page, (model.home.value as Load.Ready).value)
    }

    /** The covers and cards on the screen, or their gray: the headings and lines between them are left out. */
    private fun blocks(on: Bitmap): List<Drawn> = screen.density.density.let { d -> on.down(d).filter { it.height > 80 * d } }

    /** In [after] everything stands where it did in [before], as far as both have it whole, and the first of them are as tall as [heights] says. */
    private fun same(before: Bitmap, after: Bitmap, vararg heights: Float) {
        val gray = blocks(before)
        val real = blocks(after)
        val d = screen.density.density
        for ((i, h) in heights.withIndex()) {
            assertEquals("height of $i in $gray", h * d, gray[i].height.toFloat(), 1.5f)
            // A cover's shadow (and Hear's soft top color wash) shows under it where the page is not black.
            assertTrue("height of $i in $real", real[i].height / d in h - 0.6f..h + 26f)
            assertEquals("top of $i, $gray and $real", gray[i].top.toFloat(), real[i].top.toFloat(), 1f)
        }
    }

    private fun picture(name: String, vararg screens: Bitmap) {
        val gap = 40
        val all = Bitmap.createBitmap(screens.sumOf { it.width } + gap * (screens.size - 1), screens[0].height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(all)
        canvas.drawColor(Color.GRAY)
        screens.forEachIndexed { i, b -> canvas.drawBitmap(b, i * (b.width + gap).toFloat(), 0f, null) }
        all.captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /** A tile of the speed dial, a third of the screen's 411. */
    private val tile = (411.4f - 48f) / 3

    private fun dialFirst(style: LookStyle) {
        open(style, HomeParts.DIAL, HomeParts.HERO)
        val before = screen.drawn()
        come(home, page("Quick picks"))
        val after = screen.drawn()
        same(before, after, tile, tile, tile, 284f)
        picture("home_dial_first_${style.id}", before, after)
    }

    @Test
    fun theDialFirstAeri() = dialFirst(LookStyle.Aeri)

    @Test
    fun theDialFirstMaterial() = dialFirst(LookStyle.Material)

    @Test
    fun theDialFirstGlass() = dialFirst(LookStyle.Glass)

    @Test
    fun theUsualOrder() {
        open(LookStyle.Aeri)
        val before = screen.drawn()
        come(home, page("Quick picks"))
        same(before, screen.drawn(), 284f, tile, tile)
    }

    private fun shelfFirst(style: LookStyle) {
        open(style, "New releases", HomeParts.DIAL, HomeParts.HERO)
        val before = screen.drawn()
        come(home, page("Quick picks"))
        same(before, screen.drawn(), 144f, tile, tile)
    }

    @Test
    fun aShelfFirstAeri() = shelfFirst(LookStyle.Aeri)

    @Test
    fun aShelfFirstMaterial() = shelfFirst(LookStyle.Material)

    @Test
    fun aShelfFirstGlass() = shelfFirst(LookStyle.Glass)

    /** A mood picked on a Home whose [order] was saved. */
    private fun mood(vararg order: String): Pair<Bitmap, Bitmap> {
        open(LookStyle.Aeri, *order)
        come(home, page("Quick picks"))
        screen.onNodeWithText("Relax").performClick()
        settle()
        assertEquals(Load.Loading, model.home.value)
        val before = screen.drawn()
        come(mood, page("Relaxing songs", mood = true))
        val after = screen.drawn()
        same(before, after, tile, tile, tile, 284f)
        return before to after
    }

    @Test
    fun aMoodIsInTheOrderMadeOnHome() {
        val (before, after) = mood(HomeParts.DIAL, HomeParts.HERO)
        picture("home_mood_aeri", before, after)
    }

    /** From before the dial had one key: it is in the order by the title it has on the mood's feed. */
    @Test
    fun aMoodIsInAnOrderMadeOnItBefore() {
        mood("Relaxing songs", HomeParts.HERO)
    }

    @Test
    fun homeIsWhatComesAfterAMoodThatFailed() {
        open(LookStyle.Aeri, "New releases", HomeParts.DIAL, HomeParts.HERO)
        come(home, page("Quick picks"))
        screen.onNodeWithText("Relax").performClick()
        mood.completeExceptionally(IOException())
        settle()
        assertTrue(model.home.value is Load.Failed)
        home = CompletableDeferred()
        screen.onNodeWithText("Try again").performClick()
        settle()
        assertEquals(Load.Loading, model.home.value)
        val before = screen.drawn()
        come(home, page("Quick picks"))
        same(before, screen.drawn(), 144f, tile, tile)
    }

    @Test
    fun onlyTheChipsUntilTheOrderIsRead() {
        val disk = SlowDisk(context)
        open(LookStyle.Aeri, HomeParts.DIAL, HomeParts.HERO, disk = disk)
        val d = screen.density.density
        val unread = screen.drawn().down(d)
        assertEquals(36f * d, unread.last().height.toFloat(), 1.5f)
        disk.go()
        read()
        val after = screen.drawn()
        assertEquals(unread, after.down(d).take(unread.size))
        for ((want, got) in listOf(tile, tile, tile, 284f).zip(blocks(after))) assertEquals(want * d, got.height.toFloat(), 1.5f)
        assertEquals(4, blocks(after).size)
    }
}
