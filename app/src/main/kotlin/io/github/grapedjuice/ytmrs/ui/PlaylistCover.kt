package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Thumb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** A new picture for one of the account's playlists, picked on the Edit playlist sheet. */
sealed interface CoverChange {
    /** A picture of the listener's own: a square JPEG ([PlaylistCover]). */
    class Set(val jpeg: ByteArray) : CoverChange

    /** Back to the cover YouTube Music makes from the songs. */
    data object Remove : CoverChange
}

/** A picture from the phone as a playlist's cover. */
internal object PlaylistCover {
    /** How wide a cover is at most, as in the desktop app. */
    const val MAX_PX = 1200

    /** The [picture] as a cover, turned the way the camera says; null when it can't be read. */
    suspend fun read(context: Context, picture: Uri): ByteArray? {
        val request = ImageRequest.Builder(context).data(picture).size(MAX_PX).scale(Scale.FILL).precision(Precision.INEXACT)
            .allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) { jpeg(result.image.toBitmap()) }
    }

    /** The middle square of [b], at most [MAX_PX] wide. What is see-through is black, as JPEG has no such thing. */
    fun jpeg(b: Bitmap): ByteArray {
        val from = minOf(b.width, b.height)
        val side = minOf(from, MAX_PX)
        val left = (b.width - from) / 2
        val top = (b.height - from) / 2
        val square = createBitmap(side, side)
        square.eraseColor(Color.BLACK)
        Canvas(square).drawBitmap(b, Rect(left, top, left + from, top + from), Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
        return ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
}

/**
 * The playlist's picture on its Edit sheet, as it is ([thumbs]) or as [change] makes it, with the
 * buttons that change it. While a picked one is [reading] (a large one, or one from the cloud, takes
 * a moment) it says so, and what is pressed meanwhile is what stays.
 */
@Composable
internal fun CoverPick(ui: Ui, thumbs: List<Thumb>, change: CoverChange?, reading: Boolean, onReading: (Boolean) -> Unit, onChange: (CoverChange) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    val done by rememberUpdatedState(onChange)
    // The system's own picker: the app sees the picked picture only, and needs no permission.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        job?.cancel()
        onReading(true)
        job = scope.launch {
            val jpeg = PlaylistCover.read(context, uri)
            onReading(false)
            if (jpeg != null) done(CoverChange.Set(jpeg)) else ui.toast(ui.string(R.string.edit_playlist_picture_unreadable))
        }
    }
    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        val shape = Ytm.corners.thumb(12)
        Box(contentAlignment = Alignment.Center) {
            if (change is CoverChange.Set) {
                AsyncImage(change.jpeg, contentDescription = null, modifier = Modifier.size(COVER).clip(shape))
            } else {
                // Removed: YouTube Music makes its own once it is saved, so there is none to show yet.
                Cover(if (change == null) thumbs else emptyList(), COVER, Modifier.size(COVER), shape)
            }
            if (reading) {
                Box(
                    Modifier.size(COVER).clip(shape).background(ComposeColor.Black.copy(alpha = 0.55f))
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    contentAlignment = Alignment.Center,
                ) { BusyRing(ComposeColor.White, 28.dp, 3.dp) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.edit_playlist_picture_change), filled = false, enabled = true) {
                try {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } catch (_: ActivityNotFoundException) {
                    ui.toast(ui.string(R.string.lyrics_no_file_picker))
                }
            }
            if (change != CoverChange.Remove || reading) {
                SheetButton(
                    stringResource(R.string.edit_playlist_picture_remove), filled = false, enabled = true,
                    spoken = stringResource(R.string.edit_playlist_picture_remove_label),
                ) {
                    job?.cancel()
                    onReading(false)
                    onChange(CoverChange.Remove)
                }
            }
        }
    }
}

private val COVER = 88.dp
