@file:Suppress("MagicNumber") // Coefficients of the Astronomical Almanac's low-precision solar position.

package dev.daniel.polarlys.sky

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val J2000: Instant = Instant.parse("2000-01-01T12:00:00Z")
private const val SECONDS_PER_DAY = 86_400.0
private const val DEGREES_PER_HOUR = 15.0

/** Where the sun is in the zenith at [time]. Good to about 0.01° between 1950 and 2050. */
fun subsolarPoint(time: Instant): GeoPoint {
    val days = Duration.between(J2000, time).seconds / SECONDS_PER_DAY
    val meanLongitude = 280.460 + 0.9856474 * days
    val anomaly = Math.toRadians(357.528 + 0.9856003 * days)
    val eclipticLongitude = Math.toRadians(meanLongitude + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
    val obliquity = Math.toRadians(23.439 - 0.0000004 * days)
    val declination = asin(sin(obliquity) * sin(eclipticLongitude))
    val rightAscension = atan2(cos(obliquity) * sin(eclipticLongitude), cos(eclipticLongitude))
    val siderealTime = 280.46062 + 360.98564737 * days
    return GeoPoint(
        latitude = Math.toDegrees(declination),
        longitude = GeoPoint.normalizeLongitude(Math.toDegrees(rightAscension) - siderealTime),
    )
}

/** Degrees the sun is above the horizon at this place, negative when below; without refraction. */
fun GeoPoint.sunElevation(time: Instant): Double = GeoPoint.POLE - distanceTo(subsolarPoint(time))

/** How far Earth still has to turn until solar midnight at this place, or has turned since, in degrees: 15 an hour. */
fun GeoPoint.fromMidnight(time: Instant): Double = longitude - subsolarPoint(time).longitude - GeoPoint.HALF_CIRCLE

/** How dark the sky is, from 0 (too bright for any aurora) to 1 (fully dark), for the sun at [sunElevation]. */
fun darkness(sunElevation: Double): Double =
    ((BRIGHT_TWILIGHT - sunElevation) / (BRIGHT_TWILIGHT - NAUTICAL_DUSK)).coerceIn(0.0, 1.0)

fun GeoPoint.darkness(time: Instant): Double = darkness(sunElevation(time))

/** End of civil twilight: before it, the sky outshines every aurora. */
private const val BRIGHT_TWILIGHT = -6.0

/** End of nautical twilight: from here on the sun no longer matters. */
private const val NAUTICAL_DUSK = -12.0

/**
 * The night around or after a moment, from one local solar noon to the next. Solar rather than civil time, so it
 * needs no time zone for the place, and noon rather than sunset, so it also exists in the polar night.
 */
data class Night(val date: LocalDate, val start: Instant) {
    val end: Instant get() = start + Duration.ofDays(1)

    fun next() = Night(date.plusDays(1), end)

    companion object {
        fun at(place: GeoPoint, time: Instant): Night {
            val solarOffset = Duration.ofSeconds((place.longitude / DEGREES_PER_HOUR * 3600).toLong())
            val date = (time + solarOffset - HALF_DAY).atOffset(ZoneOffset.UTC).toLocalDate()
            return Night(date, date.atStartOfDay().toInstant(ZoneOffset.UTC) + HALF_DAY - solarOffset)
        }

        private val HALF_DAY: Duration = Duration.ofHours(12)
    }
}
