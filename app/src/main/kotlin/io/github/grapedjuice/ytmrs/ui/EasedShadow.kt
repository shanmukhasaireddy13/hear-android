package io.github.grapedjuice.ytmrs.ui

import android.graphics.BlurMaskFilter
import android.util.LruCache
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.nativePaint
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A drop shadow whose [color] can change from frame to frame, as the accent does for a second at a
 * new cover, or a shadow that fades in: [color] is read while drawing.
 *
 * Compose's own `dropShadow` ends its picture a [radius] away from the shape, where the blur isn't over:
 * 4% of the shadow is left there, and on a light page, or in a light color, that end is a line one can
 * see. This one has room for all of the blur. The picture is made once for a shape and size and takes
 * its color as it is drawn, so changing the color costs no blur.
 */
internal fun Modifier.easedShadow(shape: Shape, radius: Dp, spread: Dp, offset: DpOffset, color: () -> Color): Modifier = drawWithCache {
    val picture = shadowPicture(shape, radius, spread)
    val away = spread + ShadowBlur.room(radius.value).dp
    val at = IntOffset((offset.x - away).roundToPx(), (offset.y - away).roundToPx())
    val whole = picture?.let { IntSize((it.width * density).roundToInt(), (it.height * density).roundToInt()) }
    onDrawBehind {
        val c = color()
        if (picture != null && whole != null && c.alpha > 0f) drawImage(picture, dstOffset = at, dstSize = whole, colorFilter = ColorFilter.tint(c))
    }
}

/** Compose's `dropShadow` with a plain color, drawn as [easedShadow] is, so that it has no edge. For anything with a large blur. */
internal fun Modifier.dropShadow(shape: Shape, shadow: Shadow): Modifier =
    easedShadow(shape, shadow.radius, shadow.spread, shadow.offset) { shadow.color }

/** The size of a shadow's blur, in plain numbers. */
internal object ShadowBlur {
    /** The deviation of the blur Android makes of [radius]. */
    fun sigma(radius: Float): Float = if (radius > 0f) 0.57735f * radius + 0.5f else 0f

    /** How far out of its shape a shadow reaches: three deviations, where a thousandth of it is left. In whole dp. */
    fun room(radius: Float): Int = ceil(3f * sigma(radius)).toInt()
}

private data class PictureKey(val shape: Shape, val width: Int, val height: Int, val radius: Float, val spread: Float, val direction: LayoutDirection)

/** The last pictures made, by what they are of: a row of cards shares one. 2 MB at most. */
private val pictures = object : LruCache<PictureKey, ImageBitmap>(2 shl 20) {
    override fun sizeOf(key: PictureKey, value: ImageBitmap): Int = value.width * value.height
}

/**
 * The blurred shape, black, with [ShadowBlur.room] on every side. One pixel to a dp: there is nothing finer
 * in a blur this wide, and it is a ninth of the work and of the memory it would be at a phone's full size.
 */
private fun CacheDrawScope.shadowPicture(shape: Shape, radius: Dp, spread: Dp): ImageBitmap? {
    val key = PictureKey(shape, (size.width / density).roundToInt(), (size.height / density).roundToInt(), radius.value, spread.value, layoutDirection)
    pictures.get(key)?.let { return it }
    val shadow = Size(key.width + 2 * key.spread, key.height + 2 * key.spread)
    if (shadow.width <= 0f || shadow.height <= 0f) return null
    val room = ShadowBlur.room(key.radius)
    val picture = ImageBitmap(ceil(shadow.width).toInt() + 2 * room, ceil(shadow.height).toInt() + 2 * room, ImageBitmapConfig.Alpha8)
    val paint = Paint()
    if (key.radius > 0f) paint.nativePaint.maskFilter = BlurMaskFilter(key.radius, BlurMaskFilter.Blur.NORMAL)
    Canvas(picture).run {
        translate(room.toFloat(), room.toFloat())
        drawOutline(shape.createOutline(shadow, key.direction, Density(1f)), paint)
    }
    pictures.put(key, picture)
    return picture
}
