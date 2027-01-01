package dev.daniel.polarlys.sky

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The solar wind in front of Earth: [speed] in km/s, [density] in protons per cm³ and its magnetic field in nT
 * across the line from the sun. [by] points sideways, [bz] north (positive) or south (negative).
 */
data class SolarWind(val speed: Double, val density: Double, val by: Double, val bz: Double) {

    /**
     * The Kp such a wind leads to if it lasts. Formula of Newell et al. (2008), doi:10.1029/2007JA012825: one part
     * for the energy let in where the magnetic fields join, one for the wind's push. Against the Kp measured in
     * 2015, 2017 and 2021 to 2025 it has a correlation of 0.85 and a typical error of 0.7; without density 0.73.
     */
    val expectedKp: Double get() = kpWith(bz).coerceIn(0.0, MAX_KP)

    /**
     * The Bz at which this wind would lead to [kp], all else being equal. Ends at ±[BZ_LIMIT]: at the lower end the
     * wind can't do it, at the upper one it does so anyway.
     */
    fun bzForKp(kp: Double): Double {
        var low = -BZ_LIMIT
        var high = BZ_LIMIT
        // The further south, the higher the Kp.
        repeat(BISECTIONS) {
            val middle = (low + high) / 2
            if (kpWith(middle) >= kp) low = middle else high = middle
        }
        return low
    }

    private fun kpWith(bz: Double): Double {
        val field = hypot(by, bz)
        // sin² of half the angle between the field and north: 0 when it points north, 1 when it points south.
        val southward = if (field == 0.0) 0.0 else (1 - bz / field) / 2
        val merging = speed.pow(4.0 / 3) * field.pow(2.0 / 3) * southward.pow(4.0 / 3)
        return BASE + PER_MERGING * merging + PER_PUSH * sqrt(density) * speed * speed
    }

    companion object {
        const val BZ_LIMIT = 50.0
        private const val BISECTIONS = 20

        /** The factors of the formula. */
        const val BASE = 0.05
        const val PER_MERGING = 2.244e-4
        const val PER_PUSH = 2.844e-6
    }
}

/** Solar wind measured by a spacecraft 1.5 million km in front of Earth, and when it gets here. */
data class WindSample(
    val measuredAt: Instant,
    val arrivesAt: Instant,
    val wind: SolarWind,
    /** Strength of the whole magnetic field, in nT: Bz can be anything between minus and plus this. */
    val bt: Double,
)

/** What the wind that is still on its way leads to on average, and how that compares to what arrives now. */
data class WindTrend(val until: Instant, val kp: Double, val direction: Direction) {
    enum class Direction { Weaker, Steady, Stronger }
}

/** Earth's magnetic field doesn't follow every gust. Longer averages follow Hp30 better, but announce auroras later. */
internal val RESPONSE: Duration = Duration.ofMinutes(30)

/** The average wind over the half hour up to [time] of arrival; null if none is known. Expects order of arrival. */
fun List<WindSample>.windAt(time: Instant): SolarWind? = averageWind(time - RESPONSE, time)

/**
 * The wind that arrived between so long ago is what probably shapes auroras now. Its average follows the currents that
 * flow along with them (AL, 2010 to 2026) and the measured Hp30 better than the last half hour does: with
 * correlations of 0.74 instead of 0.70, and 0.82 instead of 0.79.
 */
val EFFECT_STARTS: Duration = Duration.ofMinutes(15)
val EFFECT_ENDS: Duration = Duration.ofMinutes(75)

/** From the arrival of the wind to its effect, on average. */
val EFFECT_DELAY: Duration = (EFFECT_STARTS + EFFECT_ENDS).dividedBy(2)

/** The Kp to expect from the wind in effect at [time]; null if none is known. */
fun List<WindSample>.kpInEffect(time: Instant): Double? = meanKp(time - EFFECT_ENDS, time - EFFECT_STARTS)

/** For each arrival [after] a time, the Kp to expect from the wind of the few minutes up to then. */
fun List<WindSample>.arrivingKp(after: Instant): List<Pair<Instant, Double>> =
    filter { it.arrivesAt > after - SMOOTHING }.expectedKp(SMOOTHING).filter { (time, _) -> time > after }

/** Single minutes jump too much to be read. */
private val SMOOTHING: Duration = Duration.ofMinutes(5)

/** The Kp to expect from the half hour of wind up to [time]; null if none is known. */
fun List<WindSample>.expectedKpAt(time: Instant): Double? = meanKp(time - RESPONSE, time)

/**
 * For each arrival [after] a time, the Kp to expect from the half hour of wind up to then. The first ones need wind
 * from before that time, so don't cut it off. Expects order of arrival.
 */
fun List<WindSample>.expectedKp(after: Instant): List<Pair<Instant, Double>> =
    filter { it.arrivesAt > after - RESPONSE }.expectedKp().filter { (time, _) -> time > after }

/**
 * How long after [expectedKp] the Kp measured in half hours follows it best. Against the Hp30 of March 2022 to
 * September 2026, this raises the correlation from 0.80 to 0.81; the typical error is then 0.7.
 */
val KP_DELAY: Duration = Duration.ofMinutes(30)

private fun List<WindSample>.expectedKp(window: Duration = RESPONSE): List<Pair<Instant, Double>> {
    var first = 0
    return mapIndexed { index, sample ->
        while (this[first].arrivesAt <= sample.arrivesAt - window) first++
        sample.arrivesAt to subList(first, index + 1).sumOf { it.wind.expectedKp } / (index + 1 - first)
    }
}

/**
 * How the wind to come compares to the [current] Kp. Null when too little is known of what comes after [now]. Expects
 * order of arrival.
 */
fun List<WindSample>.trend(now: Instant, current: Double? = expectedKpAt(now)): WindTrend? {
    val until = lastOrNull()?.arrivesAt?.takeIf { Duration.between(now, it) >= SHORTEST_OUTLOOK }
    val coming = until?.let { meanKp(now, it) }
    if (until == null || current == null || coming == null) return null
    val direction = when {
        abs(coming - current) < NOTABLE_CHANGE -> WindTrend.Direction.Steady
        coming > current -> WindTrend.Direction.Stronger
        else -> WindTrend.Direction.Weaker
    }
    return WindTrend(until, coming, direction)
}

private val SHORTEST_OUTLOOK: Duration = Duration.ofMinutes(10)

/** In Kp steps. */
private const val NOTABLE_CHANGE = 0.7

private fun List<WindSample>.arriving(after: Instant, until: Instant) =
    filter { it.arrivesAt > after && it.arrivesAt <= until }

private fun List<WindSample>.meanKp(after: Instant, until: Instant): Double? =
    arriving(after, until).ifEmpty { null }?.map { it.wind.expectedKp }?.average()

private fun List<WindSample>.averageWind(after: Instant, until: Instant): SolarWind? {
    val winds = arriving(after, until).ifEmpty { return null }.map { it.wind }
    return SolarWind(
        speed = winds.map { it.speed }.average(),
        density = winds.map { it.density }.average(),
        by = winds.map { it.by }.average(),
        bz = winds.map { it.bz }.average(),
    )
}
