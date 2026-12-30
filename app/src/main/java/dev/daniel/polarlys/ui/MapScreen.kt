package dev.daniel.polarlys.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.sky.AuroraMap
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.KpOval
import dev.daniel.polarlys.sky.KpPeriod
import dev.daniel.polarlys.sky.SIGHT_RADIUS
import dev.daniel.polarlys.sky.filledFrom
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** The oval around the pole, now or in the days to come, with the user's place in it. */
@Composable
fun MapScreen(place: Place?, sky: SkyData, modifier: Modifier = Modifier) {
    var southern by rememberSaveable(place) { mutableStateOf(place != null && place.point.latitude < 0) }

    /** In seconds of the epoch; null for the nowcast. */
    var chosen by rememberSaveable { mutableStateOf<Long?>(null) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!southern, { southern = false }, { Text(stringResource(R.string.map_north)) })
            FilterChip(southern, { southern = true }, { Text(stringResource(R.string.map_south)) })
        }
        Loadable(sky.ovation) { grid ->
            val stops = remember(grid, sky.kp, sky.previousKpForecast) {
                ovalStops(grid.validAt, sky.kp.valueOrNull.orEmpty().filledFrom(sky.previousKpForecast))
            }
            val stop = stops.firstOrNull { it.kp != null && it.time.epochSecond == chosen } ?: stops.first()
            val aurora = remember(grid, stop, southern) {
                if (stop.kp == null) grid else KpOval(stop.kp, stop.time, southern)
            }
            OvalMap(aurora, stop.time, place?.point, southern)
            if (stops.size > 1) {
                TimeBar(stops, stop, onChoose = { chosen = if (it.kp == null) null else it.time.epochSecond })
            }
            Text(
                if (stop.kp == null) {
                    stringResource(R.string.map_time, clockTime(grid.observedAt), clockTime(grid.validAt))
                } else {
                    stringResource(R.string.map_time_kp, dayAndTime(stop.time), stop.kp)
                },
                // Two lines in any case, so that nothing jumps while the user drags the time bar.
                minLines = 2,
                style = MaterialTheme.typography.bodyMedium,
            )
            Legend()
            if (place != null) {
                Text(stringResource(R.string.map_circle, place.name), style = MaterialTheme.typography.bodyMedium)
            }
            Explanation(R.string.explain_oval)
            SourceLine(stringResource(R.string.source_ovation), Feeds.ovation.url, asOf = grid.observedAt)
        }
    }
}

/** A time to show the oval for, with the Kp forecast for it; [kp] is null for NOAA's nowcast. */
internal data class OvalStop(val time: Instant, val kp: Double?)

/** The nowcast for [nowcast], then every full hour that [periods] cover. */
internal fun ovalStops(nowcast: Instant, periods: List<KpPeriod>): List<OvalStop> {
    val hours = generateSequence(nowcast.truncatedTo(ChronoUnit.HOURS)) { it + Duration.ofHours(1) }.drop(1)
    val end = periods.maxOfOrNull { it.end } ?: nowcast
    return listOf(OvalStop(nowcast, kp = null)) + hours.takeWhile { it < end }.mapNotNull { time ->
        periods.lastOrNull { time >= it.start && time < it.end }?.let { OvalStop(time, it.kp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class) // SliderState.
@Composable
private fun TimeBar(
    stops: List<OvalStop>,
    current: OvalStop,
    onChoose: (OvalStop) -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = stringResource(R.string.map_time_bar)
    val time = dayAndTime(current.time)
    // Kept while dragging: only new data make a new one.
    val state = remember(stops) {
        SliderState(value = stops.indexOf(current).toFloat(), trackRange = 0f..stops.lastIndex.toFloat())
    }
    Column(modifier) {
        Slider(
            state = state,
            onValueChange = {
                state.value = it
                onChoose(stops[it.roundToInt()])
            },
            // It starts at the edge of the screen, where a drag would otherwise mean "back".
            modifier = Modifier.systemGestureExclusion().semantics {
                contentDescription = name
                stateDescription = time
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.chart_now), style = MaterialTheme.typography.labelSmall)
            Text(dayAndTime(stops.last().time), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** What doesn't change while the map is shown. */
private class MapLines(val coast: List<Path>, val graticule: List<Path>, val sight: Path?, val place: Offset?)

private const val IMAGE_SIZE = 480
private const val MAX_ZOOM = 6f

/** Less is hardly visible, and rarely meant: two fingers never move quite in parallel. */
private const val MIN_ZOOM = 1.1f

@Composable
private fun OvalMap(
    aurora: AuroraMap,
    time: Instant,
    place: GeoPoint?,
    southern: Boolean,
    modifier: Modifier = Modifier,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val context = LocalContext.current
    val projection = remember(place, southern) { PolarProjection(southern, place?.longitude ?: 0.0) }
    val lines by produceState<MapLines?>(null, projection) {
        value = withContext(computeDispatcher) { mapLines(projection, readCoastline(context), place) }
    }
    val image by produceState<ImageBitmap?>(null, projection, aurora) {
        value = withContext(computeDispatcher) { renderOval(aurora, projection, time, IMAGE_SIZE) }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val description = stringResource(R.string.map_description)
    Box(modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
        val oval = image
        if (oval == null) {
            CircularProgressIndicator()
            return@Box
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .semantics { contentDescription = description }
                .pointerInput(Unit) {
                    val settle = {
                        if (zoom < MIN_ZOOM) {
                            zoom = 1f
                            pan = Offset.Zero
                        }
                    }
                    detectMapGestures(canPan = { zoom > 1f }, onEnd = settle) { centroid, drag, change ->
                        val before = zoom
                        zoom = (zoom * change).coerceIn(1f, MAX_ZOOM)
                        val focus = centroid - Offset(size.width / 2f, size.height / 2f)
                        val moved = focus - (focus - pan) * (zoom / before) + drag
                        val limit = size.width / 2f * (zoom - 1)
                        pan = Offset(moved.x.coerceIn(-limit, limit), moved.y.coerceIn(-limit, limit))
                    }
                },
        ) { drawMap(oval, lines, zoom, pan) }
    }
}

/**
 * Like `detectTransformGestures`, but one finger only drags the map while it [canPan]; otherwise the page scrolls.
 * `Modifier.transformable` has a `canPan` too, but keeps the page from scrolling with a trackpad.
 */
private suspend fun PointerInputScope.detectMapGestures(
    canPan: () -> Boolean,
    onEnd: () -> Unit,
    onGesture: (centroid: Offset, drag: Offset, change: Float) -> Unit,
) = awaitEachGesture {
    var zoom = 1f
    var turn = 0f
    var pan = Offset.Zero
    var started = false
    awaitFirstDown(requireUnconsumed = false)
    do {
        val event = awaitPointerEvent()
        if (event.changes.any { it.isConsumed }) break
        val fingers = event.changes.count { it.pressed }
        if (started || fingers > 1 || canPan()) {
            val drag = event.calculatePan()
            val change = event.calculateZoom()
            if (!started) {
                zoom *= change
                turn += event.calculateRotation()
                pan += drag
                val radius = event.calculateCentroidSize(useCurrent = false)
                // Turning does nothing to the map, but it isn't scrolling either.
                val motion = maxOf(abs(1 - zoom) * radius, abs(Math.toRadians(turn.toDouble()).toFloat()) * radius)
                started = maxOf(motion, pan.getDistance()) > viewConfiguration.touchSlop
            }
            if (started) {
                if (change != 1f || drag != Offset.Zero) {
                    onGesture(event.calculateCentroid(useCurrent = false), drag, change)
                }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        }
    } while (fingers > 0)
    onEnd()
}

private fun mapLines(projection: PolarProjection, coastline: List<List<GeoPoint>>, place: GeoPoint?): MapLines {
    val pole = if (projection.southern) -1 else 1
    val parallels = PARALLELS.map { latitude ->
        projection.path((0..FULL_CIRCLE step LINE_STEP).asSequence().map { GeoPoint(pole * latitude, it.toDouble()) })
    }
    val meridians = (0 until FULL_CIRCLE step MERIDIAN_STEP).map { longitude ->
        val ends = sequenceOf(PolarProjection.EDGE_LATITUDE, PARALLELS.last())
        projection.path(ends.map { GeoPoint(pole * it, longitude.toDouble()) })
    }
    return MapLines(
        coast = coastline.map { projection.path(it.asSequence()) },
        graticule = parallels + meridians,
        sight = place?.let { center ->
            projection.path(
                (0..FULL_CIRCLE step LINE_STEP).asSequence().map { center.towards(it.toDouble(), SIGHT_RADIUS) },
            )
        },
        place = place?.let(projection::toMap),
    )
}

private const val FULL_CIRCLE = 360
private const val LINE_STEP = 3
private const val MERIDIAN_STEP = 30

@Suppress("MagicNumber") // The circles of latitude to draw.
private val PARALLELS = listOf(40.0, 50.0, 60.0, 70.0, 80.0)

@Suppress("MagicNumber") // Line widths and dot sizes in dp.
private fun DrawScope.drawMap(oval: ImageBitmap, lines: MapLines?, zoom: Float, pan: Offset) {
    val radius = size.minDimension / 2
    withTransform({
        translate(pan.x, pan.y)
        scale(zoom, zoom, center)
    }) {
        drawImage(oval, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
    if (lines == null) return
    withTransform({
        translate(center.x + pan.x, center.y + pan.y)
        scale(radius * zoom, radius * zoom, Offset.Zero)
    }) {
        // In map units, so lines keep their width on screen at every zoom.
        val unit = 1.dp.toPx() / (radius * zoom)
        lines.graticule.forEach { drawPath(it, OvalColors.graticule, style = Stroke(unit)) }
        lines.coast.forEach { drawPath(it, OvalColors.coast, style = Stroke(unit)) }
        val dash = PathEffect.dashPathEffect(floatArrayOf(5 * unit, 4 * unit))
        lines.sight?.let { drawPath(it, OvalColors.place, style = Stroke(1.5f * unit, pathEffect = dash)) }
        lines.place?.let {
            drawCircle(OvalColors.placeOutline, 6 * unit, it)
            drawCircle(OvalColors.place, 4 * unit, it)
        }
    }
}

@Composable
private fun Legend(modifier: Modifier = Modifier) {
    val top = OvalColors.scale.last().percent
    val stops = remember {
        OvalColors.scale.map { it.percent / top to Color(OvalColors.over(OvalColors.night, it.percent.toDouble())) }
    }
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            @Suppress("SpreadOperator") // Five stops.
            drawRect(Brush.horizontalGradient(*stops.toTypedArray()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.percent, 0), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(R.string.map_legend), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(R.string.map_legend_top, top.toInt()), style = MaterialTheme.typography.labelSmall)
        }
    }
}
