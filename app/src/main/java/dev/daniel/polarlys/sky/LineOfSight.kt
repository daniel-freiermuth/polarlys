package dev.daniel.polarlys.sky

import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/** Typical height of the bright part of an aurora: the lower edge is at 100 km, red tops reach beyond 300 km. */
private const val AURORA_HEIGHT_KM = 200.0
private const val EARTH_RADIUS_KM = 6371.0

/** Above this many degrees over the horizon, an aurora is as easy to see as one overhead. */
private const val CLEAR_VIEW_ELEVATION = 20.0

/** Below this, haze, hills and houses hide it. */
private const val HORIZON_ELEVATION = 5.0

/** Farthest distance, in degrees, an aurora can still be seen from: about 1100 km. */
const val SIGHT_RADIUS = 10.1

/** Height above the horizon, in degrees, of an aurora over a place [distance] degrees away. */
fun auroraElevation(distance: Double): Double {
    if (distance <= 0) return GeoPoint.POLE
    val angle = Math.toRadians(distance)
    return Math.toDegrees(atan((cos(angle) - EARTH_RADIUS_KM / (EARTH_RADIUS_KM + AURORA_HEIGHT_KM)) / sin(angle)))
}

/** How well an aurora [distance] degrees away can be seen, from 0 (below the horizon) to 1 (high up). */
fun sightWeight(distance: Double): Double =
    ((auroraElevation(distance) - HORIZON_ELEVATION) / (CLEAR_VIEW_ELEVATION - HORIZON_ELEVATION)).coerceIn(0.0, 1.0)
