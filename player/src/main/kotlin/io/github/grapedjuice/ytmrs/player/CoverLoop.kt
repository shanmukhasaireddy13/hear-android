package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import java.io.File

/**
 * A cover's short clip, a whole file on the phone, going around without a sound in [view]. It has a
 * decoder from [start] to [release], so there should be one at a time. All of it is for the main thread.
 */
@OptIn(UnstableApi::class)
class CoverLoop(context: Context, private val file: File, private val events: Events) {
    /** What [CoverLoop] reports, on the main thread, and never after [release]. */
    interface Events {
        /** The picture's width by its height. */
        fun sized(ratio: Float)

        /** The first frame was handed to the view, which shows it a moment later. Told once. */
        fun rendered()

        /** It can't be played. */
        fun failed()
    }

    private val app = context.applicationContext
    private var player: ExoPlayer? = null
    private var surface: Surface? = null
    private var started = false
    private var released = false
    private var rendered = false

    private val textures = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            if (released) return
            val made = Surface(texture)
            surface = made
            player?.setVideoSurface(made)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            player?.setVideoSurface(null)
            dropSurface()
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    /** Where the clip shows, all of it stretched to the view's size; see-through until there is a frame. */
    val view: TextureView = TextureView(context).apply {
        isOpaque = false
        surfaceTextureListener = textures
    }

    /** Whether it moves. Held still, it shows the frame it is at, the first one to begin with. */
    var playing: Boolean = false
        set(value) {
            field = value
            player?.playWhenReady = value
        }

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (released || videoSize.width <= 0 || videoSize.height <= 0) return
            events.sized(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
        }

        override fun onRenderedFirstFrame() {
            if (released || rendered) return
            rendered = true
            events.rendered()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (released) return
            Log.w(TAG, "The clip can't be played", error)
            events.failed()
        }
    }

    /** Gets the player going; nothing when it was started or released before. */
    fun start() {
        if (started || released) return
        started = true
        try {
            val made = ExoPlayer.Builder(app, renderers(), source()).setLoadControl(buffers()).build()
            player = made
            made.addListener(listener)
            made.repeatMode = Player.REPEAT_MODE_ONE
            made.playWhenReady = playing
            surface?.let(made::setVideoSurface)
            made.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            made.prepare()
        } catch (e: Exception) {
            Log.w(TAG, "The clip's player can't be made", e)
            player?.release()
            player = null
            Handler(Looper.getMainLooper()).post { if (!released) events.failed() }
        }
    }

    /** Gives the decoder back. The view keeps nothing going after it. */
    fun release() {
        if (released) return
        released = true
        player?.release()
        player = null
        dropSurface()
    }

    /** What the view shows now, the whole frame at [width] by [height]; null when there is none. */
    fun picture(width: Int, height: Int): Bitmap? =
        if (view.isAvailable && width > 0 && height > 0) view.getBitmap(width, height) else null

    private fun dropSurface() {
        surface?.release()
        surface = null
    }

    /** Only a video renderer: with none for audio there is no sound, no audio focus and no audio session, so the song never notices. */
    private fun renderers() = RenderersFactory { handler, video, _, _, _ ->
        arrayOf<Renderer>(
            MediaCodecVideoRenderer.Builder(app)
                .setEventHandler(handler)
                .setEventListener(video)
                .setEnableDecoderFallback(true)
                .build(),
        )
    }

    /** Each lap asks for a new extractor. */
    private fun source() = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(app), ExtractorsFactory { arrayOf(clipExtractor()) })

    /** A few seconds: every lap is loaded again, so with the usual amounts it would hold the clip several times over. These count for local files too. */
    private fun buffers() = DefaultLoadControl.Builder().setBufferDurationsMs(2_500, 5_000, 100, 500).build()

    private companion object {
        const val TAG = "CoverLoop"
    }
}

/**
 * Reads a clip for one lap. The clips' timestamps don't begin at 0 but some seconds in, and the first frame would stand
 * still for that long on every lap. So the first one is moved to 0, and the rest with it. It takes a new adjuster each
 * time, as that one goes by the first timestamp it sees.
 */
@OptIn(UnstableApi::class)
internal fun clipExtractor(): Extractor = OwnLength(
    FragmentedMp4Extractor(
        SubtitleParser.Factory.UNSUPPORTED, FragmentedMp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
        TimestampAdjuster(0), null, emptyList(), null,
    ),
)

/**
 * Leaves out the index a clip may have. Its times are not moved to 0 with the frames', so the clip would count as longer
 * than it is and stand still at the end of every lap. Without it the length is that of the frames; nobody seeks in a clip.
 */
@OptIn(UnstableApi::class)
private class OwnLength(private val clip: Extractor) : Extractor by clip {
    override fun init(output: ExtractorOutput) = clip.init(
        object : ExtractorOutput by output {
            override fun seekMap(seekMap: SeekMap) = output.seekMap(if (seekMap.isSeekable) SeekMap.Unseekable(C.TIME_UNSET) else seekMap)
        },
    )
}
