package io.github.grapedjuice.ytmrs

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Size
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.grapedjuice.ytmrs.innertube.scrobble.LastFm
import io.github.grapedjuice.ytmrs.player.Backups
import io.github.grapedjuice.ytmrs.player.SafeSettings
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.Likes
import io.github.grapedjuice.ytmrs.widget.Widgets
import java.util.concurrent.CancellationException

/**
 * Makes the one image loader for the whole process, so the playback service (which can start
 * without the activity) and the UI share it and its disk cache.
 */
class YtmApp : Application(), SingletonImageLoader.Factory {
    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // A backup made ready to restore takes its place first, before anything has read what it replaces.
        Backups.finishRestore(this)
        YtmServices.artworkLoader = { context, direct -> CoverBitmapLoader(context, direct) }
        YtmServices.libraryOf = { context -> Likes.get(context) }
        YtmServices.onPlayingNow = { context -> Widgets.refresh(context) }
        YtmServices.build = YtmServices.Build(
            BuildConfig.VERSION_NAME,
            LastFm.unmask(BuildConfig.LASTFM_MASKED.hexToByteArray(), BuildConfig.LASTFM_PAD.hexToByteArray()),
        )
        // The backup can have brought another look with it.
        if (Backups.outcome.value != null) Widgets.refresh(this)
    }

    // Settings are only read through the application, never an activity or service: this covers all of them.
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = SafeSettings(super.getSharedPreferences(name, mode))

    // Covers load over the app's one HTTP client.
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val http = YtmServices.get(context).http
        return ImageLoader.Builder(context)
            .components {
                // A missing video thumbnail size falls back to one every video has.
                add(CoverFallback())
                add(OkHttpNetworkFetcherFactory(callFactory = { http }))
            }
            .crossfade(true)
            .build()
    }
}

/**
 * The media notification's and lock screen's covers, read through the image loader: from its
 * disk cache when there (the covers kept for downloaded songs show offline), else over the
 * network into it. Embedded artwork is decoded by [direct].
 */
@OptIn(UnstableApi::class)
private class CoverBitmapLoader(private val context: Context, private val direct: BitmapLoader) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = direct.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = direct.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val request = ImageRequest.Builder(context)
            .data(uri.toString())
            .size(Size.ORIGINAL)
            // The notification needs a bitmap it can hand to the system.
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .listener(
                onSuccess = { _, result -> future.set(result.image.toBitmap()) },
                onError = { _, result -> future.setException(result.throwable) },
                onCancel = { future.setException(CancellationException()) },
            )
            .build()
        val job = SingletonImageLoader.get(context).enqueue(request)
        future.addListener({ if (future.isCancelled) job.dispose() }, Runnable::run)
        return future
    }
}
