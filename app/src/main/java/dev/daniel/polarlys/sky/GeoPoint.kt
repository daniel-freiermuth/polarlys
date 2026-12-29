package dev.daniel.polarlys.sky

import kotlinx.serialization.Serializable
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A place on Earth in degrees: north and east positive, longitude from -180 to 180. */
@Serializable
data class GeoPoint(val latitude: Double, val longitude: Double) {

    /** Angle between the two places as seen from Earth's centre, in degrees; one degree is about 111 km. */
    fun distanceTo(other: GeoPoint): Double {
        val lat1 = Math.toRadians(latitude)
        val lat2 = Math.toRadians(other.latitude)
        val halfLat = (lat2 - lat1) / 2
        val halfLon = Math.toRadians(other.longitude - longitude) / 2
        val h = sin(halfLat).pow(2) + cos(lat1) * cos(lat2) * sin(halfLon).pow(2)
        return Math.toDegrees(2 * asin(sqrt(h.coerceAtMost(1.0))))
    }

    /** Compass bearing towards [other]: 0 is north, 90 is east. */
    fun bearingTo(other: GeoPoint): Double {
        val lat1 = Math.toRadians(latitude)
        val lat2 = Math.toRadians(other.latitude)
        val dLon = Math.toRadians(other.longitude - longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return Math.toDegrees(atan2(y, x)).mod(FULL_CIRCLE)
    }

    /** The place [distance] degrees away in the direction [bearing]. */
    fun towards(bearing: Double, distance: Double): GeoPoint {
        val lat = Math.toRadians(latitude)
        val d = Math.toRadians(distance)
        val b = Math.toRadians(bearing)
        val targetLat = asin((sin(lat) * cos(d) + cos(lat) * sin(d) * cos(b)).coerceIn(-1.0, 1.0))
        val dLon = atan2(sin(b) * sin(d) * cos(lat), cos(d) - sin(lat) * sin(targetLat))
        return GeoPoint(Math.toDegrees(targetLat), normalizeLongitude(longitude + Math.toDegrees(dLon)))
    }

    companion object {
        const val FULL_CIRCLE = 360.0
        const val HALF_CIRCLE = 180.0
        const val POLE = 90.0

        fun normalizeLongitude(longitude: Double): Double = (longitude + HALF_CIRCLE).mod(FULL_CIRCLE) - HALF_CIRCLE
    }
}
