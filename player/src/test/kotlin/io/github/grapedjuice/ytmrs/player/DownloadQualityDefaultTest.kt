package io.github.grapedjuice.ytmrs.player

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DownloadQualityDefaultTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun read(): Quality = runBlocking { PlaybackPrefs(context).also { it.loaded.await() }.downloadQuality.value }

    @Test
    fun neverPickedIsHighAndASavedPickStays() {
        assertEquals(Quality.High, read())
        for (q in Quality.entries) {
            context.getSharedPreferences("playback", Context.MODE_PRIVATE).edit().putInt("downloadQuality", q.ordinal).commit()
            assertEquals(q, read())
        }
    }
}
