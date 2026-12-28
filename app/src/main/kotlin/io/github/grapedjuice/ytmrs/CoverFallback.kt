package io.github.grapedjuice.ytmrs

import android.graphics.Bitmap
import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import io.github.grapedjuice.ytmrs.innertube.coverFallbacks
import io.github.grapedjuice.ytmrs.innertube.ytimgLetterboxed
import io.github.grapedjuice.ytmrs.innertube.ytimgVideoThumb
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads a video thumbnail size that some videos lack (the full 1280 one) and falls back to the
 * 480 one every video has when it is missing, so every screen, the download cover keeper and
 * the media notification share one rule. A size found missing is not asked for again while
 * the app runs. A video thumbnail is drawn without its black bars: a 4:3 one from its middle
 * three quarters, and a song's art set in a video frame without the black at its sides.
 */
class CoverFallback : Interceptor {
    private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String ?: return chain.proceed()
        val urls = coverFallbacks(url)
        if (urls.size == 1 && !ytimgVideoThumb(url)) return chain.proceed()
        var last: ImageResult? = null
        for ((i, u) in urls.withIndex()) {
            if (i < urls.lastIndex && u in missing) continue
            val next = request.newBuilder().data(u)
            if (ytimgVideoThumb(u)) next.transformations(request.transformations + Bars(ytimgLetterboxed(u)))
            val result = chain.withRequest(next.build()).proceed()
            if (result is SuccessResult) return result
            last = result
            val error = (result as? ErrorResult)?.throwable
            if (error is HttpException && error.response.code == 404) missing += u
        }
        return last ?: chain.proceed()
    }
}

/**
 * Cuts a video thumbnail to the picture inside its black bars: a 4:3 one ([letterboxed]) to
 * the 16:9 picture in it, then black bars at both sides (a song's art set in a video frame)
 * are cut away too.
 */
private class Bars(private val letterboxed: Boolean) : Transformation() {
    override val cacheKey: String = if (letterboxed) "bars2-4:3" else "bars2"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        var b = input
        // Only a 4:3 one has bars above and below.
        if (letterboxed && b.height > 0 && kotlin.math.abs(b.width * 3 - b.height * 4) <= b.width / 20) {
            val inner = b.height * 3 / 4
            b = Bitmap.createBitmap(b, 0, (b.height - inner) / 2, b.width, inner)
        }
        val w = b.width
        val h = b.height
        if (w < 16 || h < 16) return b
        // Nineteen rows across the picture; a column is a bar's when nearly all of them are near
        // black there (a bar's JPEG noise, or a mark set in it, may lift a pixel or two).
        val rows = Array(19) { i -> IntArray(w).also { b.getPixels(it, 0, w, 0, h * (i + 1) / 20, w, 1) } }
        fun black(c: Int) = (c shr 16 and 0xFF) < 40 && (c shr 8 and 0xFF) < 40 && (c and 0xFF) < 40
        fun dark(x: Int) = rows.count { r -> black(r[x]) } >= rows.size - 2
        var left = 0
        while (left < w / 3 && dark(left)) left++
        var right = 0
        while (right < w / 3 && dark(w - 1 - right)) right++
        // Bars on both sides, about as wide: a picture set in a frame, not a dark picture.
        val min = w / 50
        if (left < min || right < min || kotlin.math.abs(left - right) > w / 25) return b
        // A little more (1% of the width), so no dark seam is left where the bar fades into the art.
        val cut = maxOf(left, right) + 2 + w / 100
        return Bitmap.createBitmap(b, cut, 0, w - 2 * cut, h)
    }
}

/**
 * Cuts away a dark frame drawn into a cover (some album art has a thin black border), side by
 * side: each edge loses its run of near-black rows or columns (up to a quarter of the picture),
 * plus 1% so no dark seam is left. For a wide card, where a frame's sides would show as bars.
 */
class TrimDarkEdges : Transformation() {
    override val cacheKey: String = "trim-dark-edges"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        if (w < 32 || h < 32) return input
        val cols = Array(19) { i -> IntArray(w).also { input.getPixels(it, 0, w, 0, h * (i + 1) / 20, w, 1) } }
        val rows = Array(19) { i -> IntArray(h).also { input.getPixels(it, 0, 1, w * (i + 1) / 20, 0, 1, h) } }
        fun black(c: Int) = (c shr 16 and 0xFF) < 40 && (c shr 8 and 0xFF) < 40 && (c and 0xFF) < 40
        fun darkCol(x: Int) = cols.count { black(it[x]) } >= cols.size - 2
        fun darkRow(y: Int) = rows.count { black(it[y]) } >= rows.size - 2
        var left = 0
        while (left < w / 4 && darkCol(left)) left++
        var right = 0
        while (right < w / 4 && darkCol(w - 1 - right)) right++
        var top = 0
        while (top < h / 4 && darkRow(top)) top++
        var bottom = 0
        while (bottom < h / 4 && darkRow(h - 1 - bottom)) bottom++
        fun margin(run: Int, of: Int) = if (run == 0) 0 else run + of / 100
        val l = margin(left, w)
        val r = margin(right, w)
        val t = margin(top, h)
        val b = margin(bottom, h)
        if (l + r + t + b == 0) return input
        return Bitmap.createBitmap(input, l, t, w - l - r, h - t - b)
    }
}
