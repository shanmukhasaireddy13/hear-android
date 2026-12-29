/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.font.resolveAsTypeface
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.coverUrls
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsFont
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A few lines of a song's lyrics as a picture to send: the lines large over Now Playing's
 * backdrop, with the cover, title and artist above them and the app's name below.
 *
 * Drawn here at a size of its own, 1080 pixels wide and as tall as the lines need, from a square
 * to the shape of a phone's screen, so it comes out the same from every phone.
 */
internal object LyricsCard {
    private const val WIDTH = 1080
    private const val MIN_HEIGHT = 1080
    private const val MAX_HEIGHT = 1920
    private const val MARGIN = 96f
    private const val COVER = 168f

    /** Between the header and the lines, and between the lines and the app's name. */
    private const val GAP = 72f
    private const val MARK = 56f

    /** The lines start this large and come down, four pixels at a time, until they fit. */
    private const val LARGEST = 76f
    private const val SMALLEST = 44f

    /** The cover is asked for at twice the size it is drawn at. */
    private const val COVER_PX = 336

    /** [track]'s cover, from the image cache or the network; null when there is none to be had. */
    suspend fun cover(context: Context, track: Track): Bitmap? {
        val loader = SingletonImageLoader.get(context)
        for (url in coverUrls(track.thumbs, COVER_PX)) {
            // Drawn on a plain canvas, which cannot read a hardware bitmap.
            val request = ImageRequest.Builder(context).data(url).allowHardware(false).size(COVER_PX * 2).build()
            (loader.execute(request) as? SuccessResult)?.let { return it.image.toBitmap() }
        }
        return null
    }

    /**
     * The picture of [lines] from the song called [title], by [artists], in the colors of [look], with the blurred
     * cover [art] behind them where Now Playing has it. The lines have the [weight] picked for the Lyrics screen.
     */
    fun draw(context: Context, lines: List<String>, title: String, artists: String, cover: Bitmap?, look: Tokens, art: BlurredCover?, weight: Int): Bitmap {
        val inner = (WIDTH - 2 * MARGIN).toInt()
        val ink = look.npText.toArgb()
        val head = Header(title, artists, cover, ink)
        // The Lyrics screen's own type, found as it finds it. Letters it doesn't have come from the phone's fonts.
        val face = createFontFamilyResolver(context).resolveAsTypeface(LyricsFont, FontWeight(weight)).value

        // The lines as large as the picture lets them be, each a paragraph of its own.
        val room = MAX_HEIGHT - (MARGIN + head.height + GAP + GAP + MARK + MARGIN)
        var size = LARGEST
        var body = paragraphs(lines, size, face, inner, ink)
        while (tall(body, size) > room && size > SMALLEST) {
            size -= 4f
            body = paragraphs(lines, size, face, inner, ink)
        }
        val height = (MARGIN + head.height + GAP + tall(body, size) + GAP + MARK + MARGIN).roundToInt().coerceIn(MIN_HEIGHT, MAX_HEIGHT)

        val card = createBitmap(WIDTH, height)
        val canvas = Canvas(card)
        backdrop(canvas, height.toFloat(), look, art)
        head.draw(canvas)

        // In the middle of what is left between the header and the app's name. Five very long
        // lines still do not fit at the smallest size: they are cut there.
        val top = MARGIN + head.height + GAP
        val left = height - MARGIN - MARK - GAP - top
        var at = top + max(0f, (left - tall(body, size)) / 2)
        canvas.withClip(0f, top, WIDTH.toFloat(), top + left) {
            for (p in body) {
                withTranslation(MARGIN, at) { p.draw(this) }
                at += p.height + between(size)
            }
        }
        mark(context, canvas, height - MARGIN - MARK, ink)
        return card
    }

    /** Now Playing's backdrop, held still: its gradient, its four lights or the blurred cover [art], and its darkening. */
    private fun backdrop(canvas: Canvas, h: Float, look: Tokens, art: BlurredCover?) {
        val w = WIDTH.toFloat()
        fun fill(shader: Shader) = canvas.drawRect(0f, 0f, w, h, Paint(Paint.DITHER_FLAG).apply { this.shader = shader })
        fill(LinearGradient(0f, 0f, 0f, h, intArrayOf(look.npTop.toArgb(), look.npMid.toArgb(), look.npLow.toArgb()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP))
        val k = w / 390f
        fun light(cx: Float, cy: Float, r: Float, color: androidx.compose.ui.graphics.Color) =
            fill(RadialGradient(cx * k, cy * h, r * k, color.toArgb(), color.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP))
        light(20f, 0.12f, 280f, look.npLight1)
        light(370f, 0.47f, 280f, look.npLight2)
        light(100f, 0.95f, 280f, look.npLight3)
        light(230f, 0.6f, 210f, look.npLight1)
        // Stretched over all of it, as it is there. One made for dark pages is not for light ones, and the other way around.
        art?.takeIf { it.light == look.light }?.let { canvas.drawBitmap(it.still.asAndroidBitmap(), null, RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)) }
        if (look.npEdge.alpha > 0f) {
            // The vignette that goes with the lights, around 50% / 38%.
            val r = 0.9f * h
            fill(
                RadialGradient(w / 2, 0.38f * h, r, intArrayOf(look.npEdge.copy(alpha = 0f).toArgb(), look.npEdge.toArgb()), floatArrayOf(0.4f, 1f), Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(Matrix().apply { setScale(1.3f * w / r, 1f, w / 2, 0.38f * h) })
                },
            )
        }
        fill(LinearGradient(0f, 0f, 0f, h, intArrayOf(look.npShade1.toArgb(), look.npShade2.toArgb(), look.npShade3.toArgb()), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP))
    }

    /** The cover with the title and the artists beside it, or the two across the width when there is no cover. */
    private class Header(title: String, artists: String, private val cover: Bitmap?, ink: Int) {
        private val left = if (cover != null) MARGIN + COVER + 36f else MARGIN
        private val width = (WIDTH - MARGIN - left).toInt()
        private val titleText = layout(title, paint(46f, bold, ink), width, maxLines = 2)
        private val artistText = artists.takeIf { it.isNotBlank() }?.let { layout(it, paint(36f, Typeface.DEFAULT, ink, 0.78f), width, maxLines = 2) }
        private val words = titleText.height + (artistText?.let { 8 + it.height } ?: 0)
        val height = max(if (cover != null) COVER else 0f, words.toFloat())

        fun draw(canvas: Canvas) {
            cover?.let { square(canvas, it, RectF(MARGIN, MARGIN + (height - COVER) / 2, MARGIN + COVER, MARGIN + (height + COVER) / 2)) }
            val top = MARGIN + (height - words) / 2
            canvas.withTranslation(left, top) { titleText.draw(this) }
            artistText?.let { canvas.withTranslation(left, top + titleText.height + 8) { it.draw(this) } }
        }
    }

    /** The Hear mark and its name after it, from [top]. */
    private fun mark(context: Context, canvas: Canvas, top: Float, ink: Int) {
        ContextCompat.getDrawable(context, R.drawable.ic_hear_mark_mono)?.mutate()?.let { mark ->
            mark.setTint(ink)
            mark.alpha = 230
            mark.setBounds(MARGIN.toInt(), top.toInt(), (MARGIN + MARK).toInt(), (top + MARK).toInt())
            mark.draw(canvas)
        }
        val name = paint(40f, bold, ink, 0.9f)
        canvas.drawText(context.getString(R.string.app_name), MARGIN + MARK + 16f, top + MARK / 2 - (name.descent() + name.ascent()) / 2, name)
    }

    /** [cover] cut square from its middle, with round corners. */
    private fun square(canvas: Canvas, cover: Bitmap, into: RectF) {
        val side = minOf(cover.width, cover.height).toFloat()
        val from = RectF((cover.width - side) / 2, (cover.height - side) / 2, (cover.width + side) / 2, (cover.height + side) / 2)
        val shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setRectToRect(from, into, Matrix.ScaleToFit.FILL) })
        }
        canvas.drawRoundRect(into, 26f, 26f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
    }

    private val bold: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    private fun paragraphs(lines: List<String>, size: Float, face: Typeface, width: Int, ink: Int): List<StaticLayout> =
        lines.map { layout(it, paint(size, face, ink), width, spacing = 1.08f) }

    /** The lines' height together, with the room between them that tells one from the next where a long one wraps. */
    private fun tall(lines: List<StaticLayout>, size: Float): Float = lines.sumOf { it.height }.toFloat() + between(size) * (lines.size - 1).coerceAtLeast(0)

    private fun between(size: Float) = size * 0.45f

    /** Text in [ink], the color Now Playing's text has in the look in use. */
    private fun paint(size: Float, face: Typeface, ink: Int, alpha: Float = 1f) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        this.alpha = (alpha * 255).roundToInt()
        textSize = size
        typeface = face
    }

    private fun layout(text: String, paint: TextPaint, width: Int, maxLines: Int = Int.MAX_VALUE, spacing: Float = 1f): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, spacing)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
}
