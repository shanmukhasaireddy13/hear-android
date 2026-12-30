package io.github.grapedjuice.ytmrs.player

import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** A cover's clip as it comes and goes, and that it leaves the music alone. Nothing is decoded: its file isn't there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CoverLoopTest {
    private val context = RuntimeEnvironment.getApplication()
    private val told = mutableListOf<String>()

    private val loop = CoverLoop(
        context, File(context.cacheDir, "no-such-clip.mp4"),
        object : CoverLoop.Events {
            override fun sized(ratio: Float) { told += "sized" }
            override fun rendered() { told += "rendered" }
            override fun failed() { told += "failed" }
        },
    )

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @After
    fun stop() = loop.release()

    @Test
    fun releasedTwiceItSaysNothingMore() {
        loop.start()
        loop.release()
        loop.release()
        told.clear()
        pass(1_000)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun releasedBeforeItsStartItNeverStarts() {
        loop.release()
        loop.start()
        pass(1_000)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun playingMayBeSetAfterItsRelease() {
        loop.start()
        loop.release()
        loop.playing = true
        loop.playing = false
        pass(1_000)
    }

    @Test
    fun itAsksForNoAudioFocus() {
        loop.playing = true
        loop.start()
        pass(1_000)
        assertNull(shadowOf(context.getSystemService(AudioManager::class.java)).lastAudioFocusRequest)
    }
}

/** How long a clip counts as, which is when its next lap begins. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ClipLengthTest {
    /** An index of one part 4 s long, which begins 10 s in, as the clips' timestamps don't begin at 0. */
    private val index: ByteArray = ByteBuffer.allocate(44)
        .putInt(44).put("sidx".toByteArray()).putInt(0)
        .putInt(1).putInt(1_000).putInt(10_000).putInt(0)
        .putShort(0).putShort(1).putInt(100).putInt(4_000).putInt(0)
        .array()

    /** What [extractor] says of the length of a clip with that index. */
    private fun told(extractor: Extractor): SeekMap {
        val maps = mutableListOf<SeekMap>()
        extractor.init(
            object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput = DiscardingTrackOutput()
                override fun endTracks() = Unit
                override fun seekMap(seekMap: SeekMap) { maps += seekMap }
            },
        )
        val source = ByteArrayDataSource(index).apply { open(DataSpec(Uri.EMPTY)) }
        val input = DefaultExtractorInput(source, 0, index.size.toLong())
        while (input.position < index.size) extractor.read(input, PositionHolder())
        return maps.first()
    }

    /** Why the index is left out: 14 s for the 4 s there are. */
    @Test
    fun theIndexCountsTheTimeBeforeTheClip() =
        assertEquals(14_000_000L, told(FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED)).durationUs)

    @Test
    fun theLengthIsLeftToTheFrames() {
        val map = told(clipExtractor())
        assertEquals(C.TIME_UNSET, map.durationUs)
        assertFalse(map.isSeekable)
    }
}
