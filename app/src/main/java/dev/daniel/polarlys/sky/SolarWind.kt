package dev.daniel.polarlys.sky

import java.time.Duration
import java.time.Instant

/**
 * The solar wind in front of Earth: [speed] in km/s, [density] in protons per cm³ and its magnetic field in nT
 * across the line from the sun. [by] points sideways, [bz] north (positive) or south (negative).
 */
data class SolarWind(val speed: Double, val density: Double, val by: Double, val bz: Double)

/** Solar wind measured by a spacecraft 1.5 million km in front of Earth, and when it gets here. */
data class WindSample(
    val measuredAt: Instant,
    val arrivesAt: Instant,
    val wind: SolarWind,
    /** Strength of the whole magnetic field, in nT: Bz can be anything between minus and plus this. */
    val bt: Double,
)

/** Earth's magnetic field takes about this long to respond; single minutes say little. */
private val RESPONSE: Duration = Duration.ofMinutes(30)

/** The average wind over the half hour up to [time] of arrival; null if none is known. Expects order of arrival. */
fun List<WindSample>.windAt(time: Instant): SolarWind? = averageWind(time - RESPONSE, time)

private fun List<WindSample>.arriving(after: Instant, until: Instant) =
    filter { it.arrivesAt > after && it.arrivesAt <= until }

private fun List<WindSample>.averageWind(after: Instant, until: Instant): SolarWind? {
    val winds = arriving(after, until).ifEmpty { return null }.map { it.wind }
    return SolarWind(
        speed = winds.map { it.speed }.average(),
        density = winds.map { it.density }.average(),
        by = winds.map { it.by }.average(),
        bz = winds.map { it.bz }.average(),
    )
}
