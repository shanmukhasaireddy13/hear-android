package io.github.grapedjuice.ytmrs.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.player.StatsMath
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlin.math.abs

/** One column of a [BarChart]: its time, what it is called in full, and what stands under it ("" for nothing). */
class ChartBar(val ms: Long, val name: String, val label: String)

/** The line across a chart: a round amount of time under its tallest column. */
internal object ChartScale {
    private val STEPS = longArrayOf(1, 2, 5, 10, 15, 30, 60, 120, 180, 240, 360, 480, 720, 1440, 2880, 4320, 7200, 14400, 28800, 57600, 115200)

    /** The largest round amount that fits under [max], or null when there is none. */
    fun line(max: Long): Long? = STEPS.lastOrNull { it * StatsMath.MINUTE_MS <= max }?.let { it * StatsMath.MINUTE_MS }

    /** Which of the labels [widths] wide, centered at [centers], can stand without touching: the first, and each that has room after the last. */
    fun room(widths: FloatArray, centers: FloatArray, gap: Float): BooleanArray {
        var end = Float.NEGATIVE_INFINITY
        return BooleanArray(widths.size) { i ->
            val from = centers[i] - widths[i] / 2
            (widths[i] > 0f && from >= end + gap).also { if (it) end = centers[i] + widths[i] / 2 }
        }
    }
}

/**
 * Time heard as columns in the accent, over one hairline at a round amount. The words above
 * name the tallest column, or the one tapped; TalkBack reads every column's time.
 */
@Composable
fun BarChart(title: String, bars: List<ChartBar>, time: (Long) -> String, modifier: Modifier = Modifier) {
    var picked by remember(bars) { mutableIntStateOf(-1) }
    val peak = remember(bars) { bars.indices.maxByOrNull { bars[it].ms } ?: -1 }
    val shown = if (picked >= 0) picked else peak
    val all = remember(bars) { bars.filter { it.ms > 0 }.joinToString(", ") { "${it.name}: ${time(it.ms)}" } }
    val measurer = rememberTextMeasurer()
    val accent = Ytm.accent
    val line = Ytm.line2
    val dim = Ytm.dim
    val font = uiFont
    Column(modifier.fillMaxWidth().padding(14.dp)) {
        Text(title, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
        if (shown >= 0) Text("${bars[shown].name}: ${time(bars[shown].ms)}", color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em)
        Canvas(
            Modifier.padding(top = 10.dp).fillMaxWidth().height(136.dp)
                .semantics { contentDescription = "$title. $all" }
                .pointerInput(bars) {
                    detectTapGestures { at ->
                        val i = (at.x / size.width * bars.size).toInt().coerceIn(bars.indices)
                        picked = if (picked == i) -1 else i
                    }
                },
        ) {
            if (bars.isEmpty()) return@Canvas
            val style = TextStyle(fontFamily = font, color = dim, fontSize = 11.sp)
            val labels = bars.map { if (it.label.isEmpty()) null else measurer.measure(it.label, style, maxLines = 1) }
            val foot = (labels.maxOfOrNull { it?.size?.height ?: 0 } ?: 0) + 4.dp.toPx()
            val floor = size.height - foot
            val max = bars.maxOf { it.ms }.coerceAtLeast(1)
            val mark = ChartScale.line(max)
            val markText = mark?.let { measurer.measure(time(it), style, maxLines = 1) }
            // Room above for the line's words, which stand on it.
            val top = (markText?.size?.height ?: 0) + 2.dp.toPx()
            val slot = size.width / bars.size
            val wide = (slot - 2.dp.toPx()).coerceIn(1f, 24.dp.toPx()).let { if (bars.size <= 12) minOf(it, slot * 0.62f) else it }
            val round = CornerRadius(minOf(4.dp.toPx(), wide / 2))
            fun y(ms: Long) = floor - (floor - top) * ms / max
            drawLine(line, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
            for (i in bars.indices) {
                val ms = bars[i].ms
                if (ms <= 0) continue
                val x = slot * i + (slot - wide) / 2
                // The least heard still shows.
                val up = minOf(y(ms), floor - 2.dp.toPx())
                val bar = Path().apply { addRoundRect(RoundRect(Rect(x, up, x + wide, floor), topLeft = round, topRight = round)) }
                drawPath(bar, accent, alpha = if (picked < 0 || picked == i) 1f else 0.4f)
            }
            if (mark != null && markText != null) {
                drawLine(line, Offset(0f, y(mark)), Offset(size.width, y(mark)), 1.dp.toPx())
                drawText(markText, topLeft = Offset(0f, y(mark) - markText.size.height))
            }
            val centers = FloatArray(bars.size) { i ->
                val half = (labels[i]?.size?.width ?: 0) / 2f
                (slot * (i + 0.5f)).coerceIn(half, maxOf(half, size.width - half))
            }
            val fits = ChartScale.room(FloatArray(bars.size) { (labels[it]?.size?.width ?: 0).toFloat() }, centers, 6.dp.toPx())
            for (i in bars.indices) labels[i]?.takeIf { fits[i] }?.let { drawText(it, topLeft = Offset(centers[i] - it.size.width / 2f, floor + 4.dp.toPx())) }
        }
    }
}

/** How a time compares to the one before: a share to one side, as whole percents. */
internal fun percentChange(change: Double): Int = abs((change - 1) * 100).let { Math.round(it).toInt() }
