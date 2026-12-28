package io.github.grapedjuice.ytmrs.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/** The colors a widget is drawn in, as ARGB. */
internal class WidgetColors(val back: Int, val accent: Int, val onAccent: Int) {
    /** [back], no lighter than the words on it can take. */
    val calm: Int by lazy { readable(Color(back)).toArgb() }

    companion object {
        /** The widget's own shade where its words begin, and how strong the quietest of them are (widget_shade.xml and the layouts). */
        private const val SHADE = 0.38f
        private const val QUIET = 0.7f

        /** [back] darkened until every word on it reads, 4.5 to 1. Most covers' colors stay as they are. */
        fun readable(back: Color): Color {
            var c = back
            while (contrast(c) < 4.5) c = Palette.mix(c, Color.Black, 0.05f)
            return c
        }

        /** How well the quietest words read on [back]. */
        fun contrast(back: Color): Double {
            val on = Palette.mix(back, Color.Black, SHADE)
            return Palette.contrast(Palette.mix(on, Color.White, QUIET), on)
        }

        /** The app's own colors, with no cover. */
        val plain: WidgetColors by lazy { Palette.tokens(null).let { WidgetColors(it.menu.toArgb(), it.accent.toArgb(), it.onAccent.toArgb()) } }

        /** The colors the app's screens would take from [cover], for the widget's background and buttons. */
        fun of(cover: Bitmap): WidgetColors {
            val small = cover.scale(48, 48)
            val pixels = IntArray(48 * 48)
            small.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            val colors = Palette.fromPixels(pixels) ?: return plain
            val tokens = Palette.tokens(colors)
            return WidgetColors(colors.seed.toArgb(), tokens.accent.toArgb(), tokens.onAccent.toArgb())
        }
    }
}

/** A cover ready for the widgets: cut square, with the strip's and the card's round corners, and its colors. */
internal class WidgetArt(val url: String, square: Bitmap) {
    val colors = WidgetColors.of(square)
    val strip: Bitmap = rounded(square, square.width * STRIP_DP / CARD_DP, 14f / 46f)
    val card: Bitmap = rounded(square, square.width, 20f / 84f)

    companion object {
        /** How large the covers are drawn, in dp. */
        const val STRIP_DP = 46
        const val CARD_DP = 84

        private fun rounded(square: Bitmap, side: Int, radius: Float): Bitmap {
            val out = createBitmap(side, side)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            paint.shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(side.toFloat() / square.width, side.toFloat() / square.height) })
            }
            Canvas(out).drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), radius * side, radius * side, paint)
            return out
        }
    }
}

/**
 * The widgets' cover. The last one is kept as a file of its own, so after the phone restarts
 * the widget has it at once, with no network and nothing of the app started.
 */
internal object WidgetArts {
    @Volatile private var last: WidgetArt? = null

    /** The last cover that did not load: tried again, but not waited for with another in its place. */
    @Volatile private var missing: String? = null

    /** What stands in for the cover at [url] while that loads. */
    fun meanwhile(url: String?): WidgetArt? = last?.takeIf { url != null && url != missing }

    /** The cover at [url] if it is the one drawn last. */
    fun ready(url: String?): WidgetArt? = last?.takeIf { it.url == url }

    /** The cover at [url]: the kept file, else through the app's image loader. Null when it does not load. */
    suspend fun load(context: Context, url: String): WidgetArt? {
        ready(url)?.let { return it }
        val side = (WidgetArt.CARD_DP * context.resources.displayMetrics.density).toInt().coerceIn(84, 360)
        val art = withContext(Dispatchers.IO) { read(context, url) } ?: run {
            val square = fetch(context, url, side)
            missing = if (square == null) url else null
            if (square == null) return null
            withContext(Dispatchers.IO) { keep(context, url, square) }
            square
        }
        return WidgetArt(url, art).also { last = it }
    }

    private suspend fun fetch(context: Context, url: String, side: Int): Bitmap? {
        // The image loader is built from the app's services, which belong to the main thread.
        val loader = withContext(Dispatchers.Main) {
            YtmServices.get(context)
            SingletonImageLoader.get(context)
        }
        val request = ImageRequest.Builder(context).data(url).size(side).scale(Scale.FILL).allowHardware(false).build()
        val result = withTimeoutOrNull(FETCH_MS) { loader.execute(request) } as? SuccessResult ?: return null
        return square(result.image.toBitmap(), side)
    }

    /** The middle of [b], [side] by [side]: a video's picture is wide. */
    private fun square(b: Bitmap, side: Int): Bitmap {
        val from = min(b.width, b.height)
        if (from <= 0) return b
        val cut = Bitmap.createBitmap(b, (b.width - from) / 2, (b.height - from) / 2, from, from)
        return if (from > side) cut.scale(max(1, side), max(1, side)) else cut
    }

    private fun file(context: Context, url: String): File {
        val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        return File(File(context.filesDir, "widget"), "$name.png")
    }

    private fun read(context: Context, url: String): Bitmap? = file(context, url).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    private fun keep(context: Context, url: String, square: Bitmap) {
        val file = file(context, url)
        val dir = file.parentFile ?: return
        try {
            dir.mkdirs()
            val fresh = File(dir, "${file.name}.tmp")
            fresh.outputStream().use { square.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // One cover is kept, the last.
            dir.listFiles()?.forEach { if (it != fresh) it.delete() }
            fresh.renameTo(file)
        } catch (_: IOException) {
            // A full disk: the cover is only fetched again.
        }
    }

    private const val FETCH_MS = 6_000L
}
