package io.github.grapedjuice.ytmrs

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.player.CoverUris
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Hands covers to the car and the system's media controls, at the addresses [CoverUris] makes.
 * They come through the app's image loader, so one seen before is there with no network. Only
 * those two and the app itself may read them, and only YouTube Music's pictures are loaded.
 */
class CoverProvider : ContentProvider() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException("not ready")
        val url = uri.lastPathSegment?.let { CoverUris.url(it) }
        if (mode != "r" || url == null || !CoverUris.mayRead(context, callingPackage)) throw FileNotFoundException("no such cover")
        // Answered at once and filled in as the cover comes: the car asks for a screenful at a
        // time, and each one waited for here would hold up a thread the playback needs too.
        val (from, to) = ParcelFileDescriptor.createReliablePipe()
        scope.launch { send(context, url, to) }
        return from
    }

    private suspend fun send(context: Context, url: String, to: ParcelFileDescriptor) {
        try {
            val cover = withTimeoutOrNull(GIVE_UP_MS) { load(context, url) }
            if (cover == null) {
                to.closeWithError("the cover did not load")
                return
            }
            ParcelFileDescriptor.AutoCloseOutputStream(to).use { cover.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        } catch (_: IOException) {
            // Whoever asked has gone.
        }
    }

    private suspend fun load(context: Context, url: String): Bitmap? {
        // The image loader is built from the app's services, which belong to the main thread.
        val loader = withContext(Dispatchers.Main) {
            YtmServices.get(context)
            SingletonImageLoader.get(context)
        }
        val request = ImageRequest.Builder(context).data(url).size(SIDE_PX).allowHardware(false).build()
        return (loader.execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private companion object {
        /** As large as the car draws them. */
        const val SIDE_PX = 512
        const val GIVE_UP_MS = 10_000L
    }
}
