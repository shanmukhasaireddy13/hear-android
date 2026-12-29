package io.github.grapedjuice.ytmrs.ui.lyrics

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Draws the music note of one break: the whole of it dim, and over that the part that is filled so far, like a glass
 * with a wave on the water, with a glow around it. Kept as long as its [note].
 */
internal class NotePainter(private val note: LaidNote) {
    private val unit = note.side / NOTE_UNITS

    /** The note in its place in the line's block. */
    private val shape: Path = PathParser().parsePathString(NOTE_PATH).toPath().asAndroidPath().apply {
        transform(
            Matrix().apply {
                setScale(unit, unit)
                postTranslate(note.x, note.y)
            },
        )
    }

    /** Everything under the wave's edge, in the same place. */
    private val water = Path()
    private val filled = Path()
    private val points = FloatArray(18)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glow = NoteGlow()

    /** [dim]: how strong the note is where it isn't filled. */
    fun draw(canvas: Canvas, look: NoteLook, ink: LyricsInk, dim: Float, glows: Boolean) {
        paint.color = ink.text
        paint.alpha = alphaOf(dim)
        canvas.drawPath(shape, paint)
        if (look.opacity <= 0f) return
        fill(look)
        if (filled.isEmpty) return
        if (glows && ink.glow ushr 24 != 0) glow.draw(canvas, look, ink)
        paint.color = ink.lit
        paint.alpha = alphaOf(look.opacity)
        canvas.drawPath(filled, paint)
    }

    private fun fill(look: NoteLook) {
        noteWave(look, points)
        water.rewind()
        water.moveTo(x(points[0]), y(points[1]))
        for (i in 2 until points.size step 4) water.quadTo(x(points[i]), y(points[i + 1]), x(points[i + 2]), y(points[i + 3]))
        // Far enough down at any place of the wave.
        val bottom = y(NOTE_UNITS * 2f)
        water.lineTo(x(points[16]), bottom)
        water.lineTo(x(points[0]), bottom)
        water.close()
        // Never shallower than this: where the wave dips lower, the box is filled. The same way around, so that both count.
        water.addRect(x(points[0]), y(WATER + look.travel), x(points[16]), bottom, Path.Direction.CW)
        filled.rewind()
        filled.op(shape, water, Path.Op.INTERSECT)
    }

    private fun x(units: Float) = note.x + units * unit
    private fun y(units: Float) = note.y + units * unit

    /**
     * The blurred picture of the filled part. A blur this wide has nothing fine in it, so it is made at a quarter of
     * the size, and only anew when the water has moved on a little.
     */
    private inner class NoteGlow {
        private val sigma = LyricEm.NOTE_GLOW * note.side * SMALL
        private val room = ceil(sigma * 3f).toInt() + 1
        private val size = (ceil(note.side * SMALL).toInt() + 2 * room).coerceAtLeast(1)
        private val place = RectF(note.x - room / SMALL, note.y - room / SMALL, note.x + (size - room) / SMALL, note.y + (size - room) / SMALL)

        /** From the line's block to the picture, and the filled part in there. The canvas itself isn't scaled: that would scale the blur, too. */
        private val shrink = Matrix().apply {
            setTranslate(-note.x, -note.y)
            postScale(SMALL, SMALL)
            postTranslate(room.toFloat(), room.toFloat())
        }
        private val small = Path()

        /** Two, for the last one can still be on its way to the screen while the next is made. */
        private val pictures = arrayOfNulls<Bitmap>(2)
        private val canvases = arrayOfNulls<Canvas>(2)
        private var last = 0
        private var level = Int.MIN_VALUE
        private var morph = Int.MIN_VALUE
        private var color = 0
        private val blur = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            // The filter's own radius for that deviation.
            maskFilter = BlurMaskFilter(((sigma - 0.5f) / 0.57735f).coerceAtLeast(0.1f), BlurMaskFilter.Blur.NORMAL)
        }

        fun draw(canvas: Canvas, look: NoteLook, ink: LyricsInk) {
            val nextLevel = (look.travel * LEVELS).roundToInt()
            val nextMorph = (look.morph * MORPHS).roundToInt()
            if (nextLevel != level || nextMorph != morph || ink.lit != color || pictures[last] == null) {
                level = nextLevel
                morph = nextMorph
                color = ink.lit
                make(ink.lit)
            }
            val picture = pictures[last] ?: return
            paint.alpha = alphaOf(LyricAlpha.NOTE_GLOW * look.opacity)
            canvas.drawBitmap(picture, null, place, paint)
        }

        private fun make(lit: Int) {
            last = 1 - last
            val picture = pictures[last] ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { made ->
                pictures[last] = made
                canvases[last] = Canvas(made)
            }
            picture.eraseColor(0)
            blur.color = lit
            filled.transform(shrink, small)
            canvases[last]?.drawPath(small, blur)
        }
    }

    private companion object {
        /** The water reaches at least up to here, in the note's units, travel not counted. */
        const val WATER = 3.9f

        /** The size of the glow's picture for one on the screen. */
        const val SMALL = 0.25f

        /** The picture is made anew at each of 128 levels of the water and eight shapes of its wave. */
        const val LEVELS = 128f / (0.82f * NOTE_UNITS)
        const val MORPHS = 8f

        fun alphaOf(share: Float): Int = (share.coerceIn(0f, 1f) * 255f).roundToInt()
    }
}
