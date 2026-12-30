package dev.daniel.polarlys.sky

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The chance to see an aurora, as the product of what has to come together; each factor is between 0 and 1.
 * A rule of thumb, not a calibrated probability: it is meant to compare nights and to decide when to look.
 */
data class Chance(
    /** An aurora that can be seen from the place, were the sky dark and clear. */
    val aurora: Double,
    val darkness: Double,
    /** Null when there is no cloud forecast; [total] then assumes a clear sky. */
    val clearSky: Double?,
) {
    val total get() = aurora * darkness * (clearSky ?: 1.0)

    /** What holds the chance back most. */
    val limit: Limit
        get() = when (minOf(aurora, darkness, clearSky ?: 1.0)) {
            darkness -> Limit.Daylight
            clearSky -> Limit.Clouds
            else -> Limit.Aurora
        }

    enum class Limit { Daylight, Clouds, Aurora }
}

/** Share of the sky covered by clouds at a time, from 0 to 1, by height. */
data class CloudCover(val time: Instant, val total: Double, val low: Double, val medium: Double, val high: Double) {
    /**
     * How much of an aurora gets through. Low and medium clouds block it; high ones are thin veils that let about
     * half through. Layers overlap by chance, but never cover more than the forecast total.
     */
    val clearSky: Double
        get() = maxOf((1 - low) * (1 - medium) * (1 - VEIL * high), 1 - total)

    private companion object {
        const val VEIL = 0.5
    }
}

/** The cover forecast closest to [time], or null when the forecast doesn't reach there. */
fun List<CloudCover>.at(time: Instant): CloudCover? =
    minByOrNull { Duration.between(it.time, time).abs() }
        ?.takeIf { Duration.between(it.time, time).abs() <= MAX_CLOUD_GAP }

/** Beyond two and a half days, forecast steps are six hours apart. */
private val MAX_CLOUD_GAP: Duration = Duration.ofHours(3)

/** The planetary K index over a period: Earth's magnetic unrest from 0 (calm) to 9 (extreme storm). */
data class KpPeriod(val start: Instant, val kp: Double, val length: Duration = LENGTH) {
    val end: Instant get() = start + length

    companion object {
        /** Of the official index. */
        val LENGTH: Duration = Duration.ofHours(3)
    }
}

/**
 * These periods, and those of [other] that are missing here. Around midnight UTC, NOAA's newest forecast lacks the
 * whole day that begins; the previous one has it.
 */
fun List<KpPeriod>.filledFrom(other: List<KpPeriod>): List<KpPeriod> {
    val known = mapTo(HashSet()) { it.start }
    return (this + other.filter { it.start !in known }).sortedBy { it.start }
}

/** One hour of the night ahead. */
data class HourOutlook(val time: Instant, val kp: Double, val chance: Chance)

/** The full hours of [night] after [now] at which it is dark. */
fun darkHours(place: GeoPoint, night: Night, now: Instant): Sequence<Instant> {
    val firstHour = maxOf(now, night.start).truncatedTo(ChronoUnit.HOURS) + HOUR
    return generateSequence(firstHour) { it + HOUR }
        .takeWhile { it < night.end }
        .filter { place.darkness(it) > 0 }
}

/**
 * The dark hours of [night] that begin after [now] and for which there is a Kp forecast. [clouds] is null when their
 * forecast is unavailable.
 */
fun nightOutlook(
    place: GeoPoint,
    night: Night,
    now: Instant,
    kp: List<KpPeriod>,
    clouds: List<CloudCover>?,
): List<HourOutlook> {
    val magneticLatitude = magneticLatitude(place)
    return darkHours(place, night, now)
        .mapNotNull { time ->
            val period = kp.lastOrNull { time >= it.start && time < it.end } ?: return@mapNotNull null
            val chance = Chance(
                aurora = expectedAurora(period.kp, magneticLatitude, place.fromMidnight(time)),
                darkness = place.darkness(time),
                clearSky = clouds?.at(time)?.clearSky,
            )
            HourOutlook(time, period.kp, chance)
        }
        .toList()
}

private val HOUR: Duration = Duration.ofHours(1)
