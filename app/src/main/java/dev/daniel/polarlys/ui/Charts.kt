package dev.daniel.polarlys.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalPointerSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** A value that holds from [start] to [end]; for a line chart both are the same moment. */
@Immutable
data class ChartValue(
    val start: Instant,
    val value: Double,
    val end: Instant = start,
) {
    val middle: Instant get() = start + Duration.between(start, end).dividedBy(2)
}

enum class ChartKind { Line, Bars }

/** A range of values with a background colour that says what they mean. */
@Immutable
data class ChartBand(val from: Double, val to: Double, val color: Color)

/** A curve to compare the main values with. */
@Immutable
data class ChartLine(
    val values: List<ChartValue>,
    val color: Color,
    val width: Dp,
    val dashed: Boolean = false,
)

/** A time that matters, highlighted and named. Its ends are soft, as it isn't known exactly. */
@Immutable
data class ChartSpan(val start: Instant, val end: Instant, val name: String)

/** From quiet to severe, much as NOAA colours its storm levels and the map its probabilities. */
@Suppress("MagicNumber") // Colours.
private val ACTIVITY_COLORS = listOf(Color(0xFF43A047), Color(0xFFFBC02D), Color(0xFFF57C00), Color(0xFFD32F2F))

/** The colour for [value], given the [steps] at which activity goes up a level. */
internal fun activityColor(value: Double, steps: List<Double>): Color = ACTIVITY_COLORS[steps.count { value >= it }]

/** The levels between [quietest] and [strongest], which may be the lower number, as for Bz. */
internal fun activityBands(quietest: Double, steps: List<Double>, strongest: Double): List<ChartBand> =
    (listOf(quietest) + steps + strongest).zipWithNext()
        .zip(ACTIVITY_COLORS) { (a, b), color -> ChartBand(minOf(a, b), maxOf(a, b), color) }

/**
 * Values over time. Touch it to read a single one: the line above the chart shows [label] of the touched value, or
 * else [summary] or, without one, [label] of [current].
 */
@Composable
internal fun TimeChart(
    values: List<ChartValue>,
    kind: ChartKind,
    range: ClosedFloatingPointRange<Double>,
    /** Values with a horizontal line and their number at the edge. */
    gridLines: List<Double>,
    description: String,
    colorOf: (Double) -> Color,
    modifier: Modifier = Modifier,
    current: ChartValue? = values.lastOrNull(),
    summary: String? = null,
    now: Instant? = null,
    nowText: String = stringResource(R.string.chart_now),
    span: ChartSpan? = null,
    /** A dashed line at a value that matters to the user. */
    threshold: Double? = null,
    bands: List<ChartBand> = emptyList(),
    lines: List<ChartLine> = emptyList(),
    label: @Composable (ChartValue) -> String,
) {
    if (values.isEmpty()) return
    // Where in the plot, from 0 to 1, rather than which value: a refresh can remove that one.
    var touchedShare by remember { mutableStateOf<Float?>(null) }
    var scrubbing by remember { mutableStateOf(false) }
    val touched = touchedShare?.let { values.at(it) }
    // New values clear what a tap selected, but not what a finger is still on.
    SideEffect(values) { if (!scrubbing) touchedShare = null }
    val measurer = rememberTextMeasurer()
    val context = LocalContext.current
    val times = remember(context) { TimeFormat(context) }
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val cursorColor = MaterialTheme.colorScheme.onSurface
    Column(modifier) {
        Reading(touched, summary, current, label)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .semantics { contentDescription = description }
                .pointerInput(Unit) {
                    detectTapGestures { touchedShare = if (touchedShare == null) share(it.x) else null }
                }
                // Not restarted by new values: it would ignore the finger already down and let the page scroll.
                .pointerInput(Unit) {
                    detectScrubbing(
                        onEnd = {
                            scrubbing = false
                            touchedShare = null
                        },
                    ) { x ->
                        scrubbing = true
                        touchedShare = share(x)
                    }
                },
        ) {
            val area = Size(size.width - GUTTER.toPx(), size.height - 16.dp.toPx()) // Below it, the times.
            translate(left = GUTTER.toPx()) {
                val plot = Plot(values.first().start, values.last().end, range, area)
                drawBands(plot, bands)
                drawSpan(plot, span, measurer, style, cursorColor)
                drawGrid(plot, gridLines, measurer, style, lineColor, times)
                if (kind == ChartKind.Bars) drawBars(plot, values, colorOf)
                for (line in lines) {
                    drawLine(plot, line.values, line.width.toPx(), if (line.dashed) dashes() else null) { line.color }
                }
                if (kind == ChartKind.Line) drawLine(plot, values, 1.5.dp.toPx(), colorOf = colorOf)
                threshold?.let { drawDashed(plot, plot.y(it), cursorColor) }
                now?.let { drawNow(plot, it, measurer.measure(nowText, style), style.color, besideSpan = span != null) }
                touched?.let { drawCursor(plot, it.middle, cursorColor) }
            }
        }
    }
}

/** The line above a chart. */
@Composable
private fun Reading(
    touched: ChartValue?,
    summary: String?,
    current: ChartValue?,
    label: @Composable (ChartValue) -> String,
) {
    val text = touched?.let { label(it) } ?: summary ?: current?.let { label(it) } ?: return
    Text(text, style = MaterialTheme.typography.titleSmall)
}

/**
 * Like `detectHorizontalDragGestures`, which lets the page take over and scroll while the finger is held still or moves
 * only up and down.
 */
private suspend fun PointerInputScope.detectScrubbing(onEnd: () -> Unit, onTouch: (x: Float) -> Unit) =
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = awaitHorizontalPointerSlopOrCancellation(down.id, down.type) { change, _ -> change.consume() }
            ?: return@awaitEachGesture
        onTouch(start.position.x)
        do {
            val event = awaitPointerEvent()
            val finger = event.changes.firstOrNull { it.pressed }
            finger?.let { onTouch(it.position.x) }
            event.changes.forEach { it.consume() }
        } while (finger != null)
        onEnd()
    }

/** Room for the numbers of the grid lines, left of the plot. */
private val GUTTER = 28.dp

/** How far into the plot a touch at [x] is, from 0 to 1. */
private fun PointerInputScope.share(x: Float) = (x - GUTTER.toPx()) / (size.width - GUTTER.toPx())

private fun List<ChartValue>.at(share: Float): ChartValue {
    val span = Duration.between(first().start, last().end).toMillis()
    val time = first().start.plusMillis((span * share.coerceIn(0f, 1f)).toLong())
    return firstOrNull { time >= it.start && time < it.end }
        ?: minBy { abs(Duration.between(it.start, time).toMillis()) }
}

/** Where a time and a value are on the canvas. */
private class Plot(
    val from: Instant,
    private val to: Instant,
    private val range: ClosedFloatingPointRange<Double>,
    val size: Size,
) {
    private val span = Duration.between(from, to).toMillis().coerceAtLeast(1)

    fun x(time: Instant): Float = size.width * Duration.between(from, time).toMillis() / span

    fun y(value: Double): Float {
        val share = (value.coerceIn(range) - range.start) / (range.endInclusive - range.start)
        return size.height * (1 - share.toFloat())
    }

    /** Baseline of bars. */
    val zero: Float get() = y(0.0)

    private val hours = Duration.ofMillis(span).toHours()

    /**
     * One midnight a week if there are several, midnights for days, else every twelfth, sixth or second hour, and
     * every half hour if there are only a few.
     */
    fun ticks(): List<Instant> {
        val step = when {
            hours > LONG_CHART_HOURS -> HOURS_PER_DAY
            hours > MEDIUM_CHART_HOURS -> HOURS_PER_DAY / 2
            hours > SHORT_CHART_HOURS -> HOURS_PER_DAY / 4
            else -> 2
        }
        val midnight = from.atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.DAYS)
        val candidates = if (hours < DETAILED_CHART_HOURS) {
            generateSequence(midnight) { it.plusMinutes(HALF_HOUR_MINUTES) }
        } else {
            generateSequence(midnight) { it.plusHours(1) }.filter { it.hour % step == 0 }
        }
        return candidates
            .map { it.toInstant() }
            .takeWhile { it <= to }
            .filter { it >= from }
            .distinct()
            .filterIndexed { index, _ -> hours <= WEEKS_CHART_HOURS || index % DAYS_PER_WEEK == 0 }
            .toList()
    }

    fun tickText(time: Instant, times: TimeFormat): String = when {
        hours > WEEKS_CHART_HOURS -> times.day(time)
        hours > LONG_CHART_HOURS -> times.weekday(time)
        hours < DETAILED_CHART_HOURS -> times.clock(time)
        else -> times.hour(time)
    }

    private companion object {
        const val HOURS_PER_DAY = 24
        const val DAYS_PER_WEEK = 7
        const val WEEKS_CHART_HOURS = 240
        const val LONG_CHART_HOURS = 60
        const val MEDIUM_CHART_HOURS = 30
        const val SHORT_CHART_HOURS = 8
        const val DETAILED_CHART_HOURS = 3
        const val HALF_HOUR_MINUTES = 30L
    }
}

@Suppress("LongParameterList") // What the canvas remembers across frames.
private fun DrawScope.drawGrid(
    plot: Plot,
    gridLines: List<Double>,
    measurer: TextMeasurer,
    style: TextStyle,
    color: Color,
    times: TimeFormat,
) {
    for (value in gridLines) {
        val y = plot.y(value)
        drawLine(color, Offset(0f, y), Offset(plot.size.width, y))
        val text = measurer.measure(value.roundToInt().toString(), style)
        // Centred on its line, but inside the canvas for the topmost one.
        val top = (y - text.size.height / 2).coerceAtLeast(0f)
        drawText(text, topLeft = Offset(-4.dp.toPx() - text.size.width, top))
    }
    for (time in plot.ticks()) {
        val x = plot.x(time)
        drawLine(color, Offset(x, 0f), Offset(x, plot.size.height))
        val text = measurer.measure(plot.tickText(time, times), style)
        val left = (x - text.size.width / 2).coerceIn(0f, (plot.size.width - text.size.width).coerceAtLeast(0f))
        drawText(text, topLeft = Offset(left, plot.size.height))
    }
}

private const val BAND_ALPHA = 0.25f

private fun DrawScope.drawBands(plot: Plot, bands: List<ChartBand>) {
    for (band in bands) {
        val top = plot.y(band.to)
        drawRect(band.color, Offset(0f, top), Size(plot.size.width, plot.y(band.from) - top), alpha = BAND_ALPHA)
    }
}

/** Longer gaps between samples are shown as gaps: the instrument delivered nothing. */
private val MAX_GAP: Duration = Duration.ofMinutes(15)

private fun DrawScope.drawLine(
    plot: Plot,
    values: List<ChartValue>,
    width: Float,
    effect: PathEffect? = null,
    colorOf: (Double) -> Color,
) {
    // One path per colour: hundreds of single segments would be slower and show their joints.
    val paths = LinkedHashMap<Color, Path>()
    var open: Path? = null // The one that ends at the last value; dashes only work on a line in one piece.
    for (i in 1 until values.size) {
        val a = values[i - 1]
        val b = values[i]
        if (Duration.between(a.start, b.start) > MAX_GAP) {
            open = null
            continue
        }
        val path = paths.getOrPut(colorOf((a.value + b.value) / 2), ::Path)
        if (path !== open) path.moveTo(plot.x(a.start), plot.y(a.value))
        path.lineTo(plot.x(b.start), plot.y(b.value))
        open = path
    }
    for ((color, path) in paths) drawPath(path, color, style = Stroke(width, pathEffect = effect))
}

private fun DrawScope.drawBars(plot: Plot, values: List<ChartValue>, colorOf: (Double) -> Color) {
    val gap = 1.dp.toPx()
    val stub = 2.dp.toPx() // A zero is still a value: show that there is one.
    for (value in values) {
        val left = plot.x(value.start) + gap / 2
        val right = plot.x(value.end) - gap / 2
        val top = minOf(plot.y(value.value), plot.zero - stub)
        drawRect(colorOf(value.value), Offset(left, top), Size((right - left).coerceAtLeast(1f), plot.zero - top))
    }
}

private fun DrawScope.dashes(): PathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))

private fun DrawScope.drawDashed(plot: Plot, y: Float, color: Color) {
    drawLine(color, Offset(0f, y), Offset(plot.size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = dashes())
}

/** The present: what is right of it is still to come. */
private fun DrawScope.drawNow(
    plot: Plot,
    time: Instant,
    text: TextLayoutResult,
    color: Color,
    besideSpan: Boolean = false,
) {
    drawCursor(plot, time, color)
    val left = plot.x(time) - text.size.width - 3.dp.toPx()
    // The name of the span takes the first line.
    val top = if (besideSpan) text.size.height.toFloat() else 0f
    if (left >= 0 && left + text.size.width <= plot.size.width) drawText(text, topLeft = Offset(left, top))
}

private const val SPAN_ALPHA = 0.22f

/** The share of a span at each end over which it fades. */
private const val SPAN_FADE = 0.2f

private fun DrawScope.drawSpan(plot: Plot, span: ChartSpan?, measurer: TextMeasurer, style: TextStyle, color: Color) {
    if (span == null) return
    val left = plot.x(span.start).coerceAtLeast(0f)
    val right = plot.x(span.end).coerceAtMost(plot.size.width)
    if (right <= left) return
    val full = color.copy(alpha = SPAN_ALPHA)
    val clear = color.copy(alpha = 0f)
    val brush = Brush.horizontalGradient(
        0f to clear,
        SPAN_FADE to full,
        1 - SPAN_FADE to full,
        1f to clear,
        startX = left,
        endX = right,
    )
    drawRect(brush, Offset(left, 0f), Size(right - left, plot.size.height))
    val text = measurer.measure(span.name, style)
    drawText(text, topLeft = Offset((left + right - text.size.width) / 2, 0f))
}

private fun DrawScope.drawCursor(plot: Plot, time: Instant, color: Color) {
    val x = plot.x(time)
    if (x in 0f..plot.size.width) {
        drawLine(color, Offset(x, 0f), Offset(x, plot.size.height), strokeWidth = 1.5.dp.toPx())
    }
}
