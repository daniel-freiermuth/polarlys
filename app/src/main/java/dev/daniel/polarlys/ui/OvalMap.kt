package dev.daniel.polarlys.ui

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.green
import androidx.core.graphics.red
import dev.daniel.polarlys.R
import dev.daniel.polarlys.sky.AuroraMap
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.darkness
import dev.daniel.polarlys.sky.subsolarPoint
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A hemisphere as seen from far above its pole, down to [EDGE_LATITUDE], with [bottomLongitude] at the bottom.
 * Map coordinates run from -1 to 1, y downwards.
 */
class PolarProjection(val southern: Boolean, private val bottomLongitude: Double) {

    /** Null beyond the edge of the map. */
    fun toMap(place: GeoPoint): Offset? {
        val latitude = if (southern) -place.latitude else place.latitude
        if (latitude < EDGE_LATITUDE) return null
        val radius = cos(Math.toRadians(latitude)) / EDGE_RADIUS
        val angle = Math.toRadians(place.longitude - bottomLongitude)
        // Seen from above the north pole, east is counterclockwise; from above the south pole, clockwise.
        val x = radius * sin(angle)
        return Offset((if (southern) -x else x).toFloat(), (radius * cos(angle)).toFloat())
    }

    /** Null outside the globe. */
    fun toPlace(x: Double, y: Double): GeoPoint? {
        val radius = sqrt(x * x + y * y)
        if (radius > 1) return null
        val latitude = Math.toDegrees(acos(radius * EDGE_RADIUS))
        val angle = Math.toDegrees(atan2(if (southern) -x else x, y))
        val longitude = GeoPoint.normalizeLongitude(bottomLongitude + angle)
        return GeoPoint(if (southern) -latitude else latitude, longitude)
    }

    /** The visible part of a line through [points]. */
    fun path(points: Sequence<GeoPoint>): Path = Path().apply {
        var drawing = false
        for (point in points) {
            val at = toMap(point)
            if (at == null) {
                drawing = false
            } else {
                if (drawing) lineTo(at.x, at.y) else moveTo(at.x, at.y)
                drawing = true
            }
        }
    }

    companion object {
        const val EDGE_LATITUDE = 30.0
        private val EDGE_RADIUS = cos(Math.toRadians(EDGE_LATITUDE))
    }
}

/** Day, night and the aurora, [size] pixels square, for a [projection] at [time]. Can be cancelled at every row. */
suspend fun renderOval(aurora: AuroraMap, projection: PolarProjection, time: Instant, size: Int): ImageBitmap {
    val sun = subsolarPoint(time)
    val pixels = IntArray(size * size)
    for (row in 0 until size) {
        currentCoroutineContext().ensureActive()
        val y = (2 * row + 1.0) / size - 1
        for (column in 0 until size) {
            val x = (2 * column + 1.0) / size - 1
            val place = projection.toPlace(x, y) ?: continue
            val night = darkness(GeoPoint.POLE - place.distanceTo(sun)).toFloat()
            val ground = mix(OvalColors.day, OvalColors.night, night)
            pixels[row * size + column] = OvalColors.over(ground, aurora.percentAt(place.latitude, place.longitude))
        }
    }
    val bitmap = createBitmap(size, size)
    bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
    return bitmap.asImageBitmap()
}

/** The map is always dark, as the sky is; NOAA's familiar green to red shows the probability. */
object OvalColors {
    val day = Color(0xFF3A5A7D).toArgb()
    val night = Color(0xFF0B1430).toArgb()
    val coast = Color(0xB3FFFFFF)
    val graticule = Color(0x33FFFFFF)
    val place = Color(0xFFFFFFFF)
    val placeOutline = Color(night)

    /** A colour of the scale and how much it covers the ground. */
    class Stop(val percent: Float, val color: Int, val opacity: Float)

    val scale = listOf(
        Stop(percent = 0f, color = Color(0xFF00E676).toArgb(), opacity = 0f),
        Stop(percent = 10f, color = Color(0xFF00E676).toArgb(), opacity = 0.7f),
        Stop(percent = 40f, color = Color(0xFFC6FF00).toArgb(), opacity = 0.95f),
        Stop(percent = 60f, color = Color(0xFFFFC400).toArgb(), opacity = 0.95f),
        Stop(percent = 90f, color = Color(0xFFFF1744).toArgb(), opacity = 0.95f),
    )

    /** An aurora of [percent] probability on the opaque colour [ground]. */
    fun over(ground: Int, percent: Double): Int {
        val value = percent.toFloat().coerceIn(scale.first().percent, scale.last().percent)
        val upper = scale.indexOfFirst { it.percent >= value }.coerceAtLeast(1)
        val low = scale[upper - 1]
        val high = scale[upper]
        val share = (value - low.percent) / (high.percent - low.percent)
        return mix(ground, mix(low.color, high.color, share), low.opacity + (high.opacity - low.opacity) * share)
    }
}

/** [share] of the way from one opaque colour to the other. Compose's own lerp is far slower: it converts to Oklab. */
internal fun mix(from: Int, to: Int, share: Float): Int = android.graphics.Color.rgb(
    mixChannel(from.red, to.red, share),
    mixChannel(from.green, to.green, share),
    mixChannel(from.blue, to.blue, share),
)

private fun mixChannel(from: Int, to: Int, share: Float): Int = from + ((to - from) * share).toInt()

/** Natural Earth's 1:110m coastline; see tools/generate_data.py. */
fun readCoastline(context: Context): List<List<GeoPoint>> =
    context.resources.openRawResource(R.raw.coastline).bufferedReader().useLines { lines ->
        lines.map { line ->
            line.split(' ').chunked(2) { (longitude, latitude) -> GeoPoint(latitude.toDouble(), longitude.toDouble()) }
        }.toList()
    }
