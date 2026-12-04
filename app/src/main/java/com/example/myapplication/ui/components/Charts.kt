package com.example.myapplication.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.FitCloudHistory
import com.example.myapplication.ble.FitCloudHistory.SleepStage
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Surface
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary
import com.example.myapplication.ui.theme.Violet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// Charts are drawn on a Canvas with no extra library. Each one shows a single series in its
// metric's accent colour, keeps grid and axis text recessive, and swaps the readout above the
// plot for the touched value while a finger is on it (touch is the phone's version of hover).

private val AxisWidth = 36.dp
private val LabelHeight = 20.dp

/** Headline above a chart: the summary, or the touched value while scrubbing. */
@Composable
fun Readout(value: String, caption: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge, color = TextPrimary, maxLines = 1)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
    }
}

/** Reports the finger's x position while it is down, then null when it lifts. */
private fun Modifier.scrub(onX: (Float?) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onX(down.position.x)
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: break
            if (!change.pressed) break
            onX(change.position.x)
        }
        onX(null)
    }
}

// ------------------------------------------------------------------------------- bars

data class Bar(val label: String, val value: Float, val readout: String, val caption: String)

@Composable
fun BarChart(
    bars: List<Bar>,
    color: Color,
    summary: Pair<String, String>,
    modifier: Modifier = Modifier,
    height: Dp = 140.dp,
    labelEvery: Int = 1,
    reference: Float? = null,
) {
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = TextMuted)
    val axisPx = with(LocalDensity.current) { AxisWidth.toPx() }
    var width by remember { mutableFloatStateOf(1f) }
    var touchX by remember { mutableStateOf<Float?>(null) }
    val selected = touchX?.let { x ->
        ((x / (width - axisPx)) * bars.size).toInt().coerceIn(0, bars.lastIndex)
    }?.takeIf { bars.isNotEmpty() }

    Column(modifier) {
        val (value, caption) = selected?.let { bars[it].readout to bars[it].caption } ?: summary
        Readout(value, caption)
        Spacer(Modifier.height(16.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { width = it.width.toFloat() }
                .scrub { touchX = it },
        ) {
            if (bars.isEmpty()) return@Canvas
            val plotW = size.width - AxisWidth.toPx()
            val plotH = size.height - LabelHeight.toPx()
            val yMax = niceMax(max(bars.maxOf { it.value }, reference ?: 0f))
            fun y(v: Float) = plotH - v / yMax * plotH

            grid(measurer, axisStyle, plotW, plotH, listOf(0f, yMax / 2, yMax), ::y)
            reference?.let { r ->
                drawLine(
                    TextSecondary, Offset(0f, y(r)), Offset(plotW, y(r)), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                )
                val t = measurer.measure("GOAL", axisStyle)
                drawText(t, topLeft = Offset(0f, y(r) - t.size.height - 2.dp.toPx()))
            }

            val slot = plotW / bars.size
            val gap = max(2.dp.toPx(), slot * 0.28f)
            bars.forEachIndexed { i, b ->
                if (b.value > 0f) {
                    val h = max(b.value / yMax * plotH, 2.dp.toPx())
                    val c = if (selected == null || selected == i) color else color.copy(alpha = 0.3f)
                    drawRect(c, Offset(i * slot + gap / 2, plotH - h), Size(slot - gap, h))
                }
                // While scrubbing only the touched bar is labelled, so labels never collide.
                val showLabel = if (selected != null) i == selected else i % labelEvery == 0
                if (showLabel) {
                    val t = measurer.measure(b.label, axisStyle.copy(color = if (i == selected) TextPrimary else TextMuted))
                    val x = (i * slot + slot / 2 - t.size.width / 2f).coerceIn(0f, plotW - t.size.width)
                    drawText(t, topLeft = Offset(x, plotH + 4.dp.toPx()))
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------- line

data class Point(val time: Long, val value: Float)

@Composable
fun LineChart(
    points: List<Point>,
    color: Color,
    start: Long,
    end: Long,
    summary: Pair<String, String>,
    readout: (Point) -> Pair<String, String>,
    xLabels: List<Pair<Long, String>>,
    modifier: Modifier = Modifier,
    height: Dp = 140.dp,
    maxGap: Long = 60 * FitCloudHistory.MINUTE,
    floorValue: Float? = null,
    ceilValue: Float? = null,
) {
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = TextMuted)
    val axisPx = with(LocalDensity.current) { AxisWidth.toPx() }
    var width by remember { mutableFloatStateOf(1f) }
    var touchX by remember { mutableStateOf<Float?>(null) }
    val sorted = remember(points) { points.sortedBy { it.time } }
    fun px(t: Long, plotW: Float) = (t - start).toFloat() / (end - start) * plotW
    val selected = touchX?.let { x ->
        val plotW = width - axisPx
        sorted.minByOrNull { abs(px(it.time, plotW) - x) }
    }

    Column(modifier) {
        val (value, caption) = selected?.let(readout) ?: summary
        Readout(value, caption)
        Spacer(Modifier.height(16.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { width = it.width.toFloat() }
                .scrub { touchX = it },
        ) {
            if (sorted.isEmpty()) return@Canvas
            val plotW = size.width - AxisWidth.toPx()
            val plotH = size.height - LabelHeight.toPx()
            var lo = sorted.minOf { it.value }
            var hi = sorted.maxOf { it.value }
            val pad = max((hi - lo) * 0.15f, 3f)
            lo = floor(lo - pad); hi = ceil(hi + pad)
            floorValue?.let { lo = max(lo, it) }
            ceilValue?.let { hi = min(hi, it) }
            if (hi <= lo) hi = lo + 1
            fun y(v: Float) = plotH - (v - lo) / (hi - lo) * plotH
            fun x(t: Long) = px(t, plotW)

            grid(measurer, axisStyle, plotW, plotH, listOf(lo, (lo + hi) / 2, hi), ::y)
            xLabels.forEach { (t, label) ->
                val m = measurer.measure(label, axisStyle)
                drawText(m, topLeft = Offset((x(t) - m.size.width / 2f).coerceIn(0f, plotW - m.size.width), plotH + 4.dp.toPx()))
            }

            // Break the line where readings are missing rather than bridging the gap.
            val runs = mutableListOf(mutableListOf(sorted.first()))
            sorted.zipWithNext().forEach { (a, b) ->
                if (b.time - a.time > maxGap) runs += mutableListOf(b) else runs.last() += b
            }
            runs.forEach { run ->
                if (run.size == 1) {
                    drawCircle(color, 2.5.dp.toPx(), Offset(x(run[0].time), y(run[0].value)))
                    return@forEach
                }
                val line = Path().apply {
                    moveTo(x(run[0].time), y(run[0].value))
                    run.drop(1).forEach { lineTo(x(it.time), y(it.value)) }
                }
                val area = Path().apply {
                    addPath(line)
                    lineTo(x(run.last().time), plotH)
                    lineTo(x(run[0].time), plotH)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.22f), Color.Transparent), 0f, plotH))
                drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            val focus = selected ?: sorted.last()
            val fx = x(focus.time)
            if (selected != null) drawLine(TextSecondary, Offset(fx, 0f), Offset(fx, plotH), 1.dp.toPx())
            drawCircle(Surface, 6.dp.toPx(), Offset(fx, y(focus.value)))
            drawCircle(color, 4.dp.toPx(), Offset(fx, y(focus.value)))
        }
    }
}

/** A tiny line of recent values, no axes. Used for the live heart rate. */
@Composable
fun Sparkline(values: List<Int>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val lo = values.min() - 2f
        val hi = values.max() + 2f
        val step = size.width / (values.size - 1)
        fun y(v: Int) = size.height - (v - lo) / (hi - lo) * size.height
        val path = Path().apply {
            moveTo(0f, y(values[0]))
            values.forEachIndexed { i, v -> if (i > 0) lineTo(i * step, y(v)) }
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val last = Offset(size.width, y(values.last()))
        drawCircle(Surface, 5.dp.toPx(), last)
        drawCircle(color, 3.dp.toPx(), last)
    }
}

// ------------------------------------------------------------------------------ sleep

private val stageRows = listOf(SleepStage.AWAKE, SleepStage.LIGHT, SleepStage.DEEP)

fun sleepColor(stage: SleepStage) = when (stage) {
    SleepStage.DEEP -> Violet
    SleepStage.LIGHT -> lerp(Violet, Surface, 0.5f)
    SleepStage.AWAKE -> TextSecondary
}

private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())

/**
 * One night as a timeline. Stages sit on their own rows (awake on top, deep at the bottom),
 * so the stage is readable from position as well as colour.
 */
@Composable
fun SleepChart(segments: List<FitCloudHistory.SleepSegment>, summary: Pair<String, String>, modifier: Modifier = Modifier, height: Dp = 132.dp) {
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = TextMuted)
    val leftPx = with(LocalDensity.current) { 48.dp.toPx() }
    var width by remember { mutableFloatStateOf(1f) }
    var touchX by remember { mutableStateOf<Float?>(null) }
    val sorted = remember(segments) { segments.sortedBy { it.start } }
    val start = sorted.firstOrNull()?.start ?: 0L
    val end = sorted.lastOrNull()?.let { it.start + it.minutes * FitCloudHistory.MINUTE } ?: 1L
    val selected = touchX?.let { x ->
        val t = start + ((x - leftPx) / (width - leftPx) * (end - start)).toLong()
        sorted.lastOrNull { it.start <= t } ?: sorted.firstOrNull()
    }

    Column(modifier) {
        val (value, caption) = selected?.let {
            val name = it.stage.name.lowercase().replaceFirstChar(Char::uppercase)
            "$name · ${it.minutes / 60}h %02dm".format(it.minutes % 60) to
                "${clock.format(Date(it.start))} – ${clock.format(Date(it.start + it.minutes * FitCloudHistory.MINUTE))}"
        } ?: summary
        Readout(value, caption)
        Spacer(Modifier.height(16.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { width = it.width.toFloat() }
                .scrub { touchX = it },
        ) {
            if (sorted.isEmpty()) return@Canvas
            val left = 48.dp.toPx()
            val plotW = size.width - left
            val plotH = size.height - LabelHeight.toPx()
            val band = plotH / stageRows.size
            fun x(t: Long) = left + (t - start).toFloat() / (end - start) * plotW

            stageRows.forEachIndexed { r, stage ->
                val t = measurer.measure(stage.name, axisStyle)
                drawText(t, topLeft = Offset(0f, r * band + (band - t.size.height) / 2))
                drawLine(Hairline, Offset(left, (r + 1) * band), Offset(size.width, (r + 1) * band), 1.dp.toPx())
            }
            sorted.forEach { s ->
                val r = stageRows.indexOf(s.stage)
                val x0 = x(s.start)
                val x1 = x(s.start + s.minutes * FitCloudHistory.MINUTE)
                val c = sleepColor(s.stage).let { if (selected == null || selected == s) it else it.copy(alpha = 0.3f) }
                drawRect(c, Offset(x0, r * band + 3.dp.toPx()), Size(max(x1 - x0, 1.dp.toPx()), band - 6.dp.toPx()))
            }
            listOf(start, end).forEach { t ->
                val m = measurer.measure(clock.format(Date(t)), axisStyle)
                drawText(m, topLeft = Offset((x(t) - m.size.width / 2f).coerceIn(left, size.width - m.size.width), plotH + 4.dp.toPx()))
            }
        }
    }
}

// ----------------------------------------------------------------------------- shared

private fun DrawScope.grid(
    measurer: TextMeasurer,
    style: TextStyle,
    plotW: Float,
    plotH: Float,
    values: List<Float>,
    y: (Float) -> Float,
) {
    values.forEach { v ->
        drawLine(Hairline, Offset(0f, y(v)), Offset(plotW, y(v)), 1.dp.toPx())
        val t = measurer.measure(compact(v), style)
        drawText(t, topLeft = Offset(plotW + 6.dp.toPx(), (y(v) - t.size.height / 2f).coerceIn(0f, plotH - t.size.height)))
    }
}

/** Rounds up to 1, 2 or 5 times a power of ten, so the grid lands on round numbers. */
private fun niceMax(v: Float): Float {
    if (v <= 0f) return 1f
    val p = 10f.pow(floor(log10(v)))
    return listOf(1f, 2f, 5f, 10f).first { it * p >= v } * p
}

private fun compact(v: Float): String = when {
    v >= 1000f -> if (v % 1000f == 0f) "${(v / 1000).toInt()}k" else "%.1fk".format(v / 1000)
    else -> v.toInt().toString()
}
