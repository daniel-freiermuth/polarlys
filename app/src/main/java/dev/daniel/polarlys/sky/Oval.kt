package dev.daniel.polarlys.sky

import kotlin.math.abs
import kotlin.math.cos

/** Magnetic latitude of the oval's equatorward edge at Kp 0, and how far each Kp step pushes it (NOAA's table). */
private const val EDGE_AT_KP_0 = 66.5
private const val DEGREES_PER_KP = 2.05

/** Rough probability of an aurora under the oval: some at Kp 0, near certain from Kp 8. */
private const val PROBABILITY_AT_KP_0 = 0.2
private const val PROBABILITY_PER_KP = 0.1

const val MAX_KP = 9.0

// The oval's shape, read off NOAA's OVATION maps of one evening at Kp 4.

/** The probability rises over this many degrees of latitude, starting a little outside the edge. */
private const val SLOPE = 6.0
private const val MARGIN = 2.0

/** Magnetic latitude where it is down to half again; further in lies the usually dark polar cap. */
private const val POLEWARD_EDGE = 72.0

/** From midnight to noon both edges move towards the pole, and most of the brightness is lost. */
private const val EDGE_SHIFT = 10.0
private const val POLEWARD_SHIFT = 4.0
private const val DAY_FADING = 0.8

/**
 * What the forecast [kp] promises at [magneticLatitude] (see the function of that name): the probability, from 0 to
 * 1, of an aurora that can be seen from there in a dark, clear sky. [fromMidnight] is how far Earth still has to turn,
 * or has turned since, in degrees: 15 for an hour.
 */
fun expectedAurora(kp: Double, magneticLatitude: Double, fromMidnight: Double): Double {
    val latitude = abs(magneticLatitude)
    val steps = (SIGHT_RADIUS / SEARCH_STEP).toInt()
    return (-steps..steps).maxOf {
        val away = it * SEARCH_STEP
        overheadAurora(kp, latitude + away, fromMidnight) * sightWeight(abs(away))
    }
}

/** Degrees between the latitudes at which to look for the best view. */
private const val SEARCH_STEP = 0.5

private fun overheadAurora(kp: Double, magneticLatitude: Double, fromMidnight: Double): Double {
    // From 0 at midnight to 1 at noon.
    val day = (1 - cos(Math.toRadians(fromMidnight))) / 2
    val rise = (magneticLatitude - (EDGE_AT_KP_0 - DEGREES_PER_KP * kp + EDGE_SHIFT * day) + MARGIN) / SLOPE
    val fall = (POLEWARD_EDGE + POLEWARD_SHIFT * day + SLOPE / 2 - magneticLatitude) / SLOPE
    val probability = (PROBABILITY_AT_KP_0 + PROBABILITY_PER_KP * kp).coerceIn(0.0, 1.0)
    return probability * (1 - DAY_FADING * day) * minOf(rise, fall).coerceIn(0.0, 1.0)
}

/**
 * The Kp from which on there is a chance worth mentioning to see an aurora from [magneticLatitude], in a dark, clear
 * sky. Zero where that is always so, null where even the strongest storm isn't enough. For [fromMidnight] see
 * [expectedAurora], for the time at which it is lowest [leastNeededKp].
 */
fun neededKp(magneticLatitude: Double, fromMidnight: Double = 0.0): Double? {
    // The higher the Kp, the higher the chance; none is exactly right, so the search ends where the enough begin.
    val end = KP_STEPS.binarySearch {
        if (expectedAurora(it, magneticLatitude, fromMidnight) >= NOTABLE_CHANCE) 1 else -1
    }
    return KP_STEPS.getOrNull(-end - 1)
}

private const val NOTABLE_CHANCE = 0.1

/** The [kp] needed at the best time of day: around midnight, or else in the evening and morning. */
data class LeastKp(val kp: Double, val atMidnight: Boolean)

/**
 * The lowest [neededKp] of a day, null where even the strongest storm is never enough. It is the one at midnight,
 * except poleward of the oval: there, its poleward edge comes closer before the fading by day outweighs that.
 */
fun leastNeededKp(magneticLatitude: Double): LeastKp? {
    val atMidnight = neededKp(magneticLatitude)
    // The hours before midnight mirror those after it.
    val least = TIMES_OF_DAY.mapNotNull { neededKp(magneticLatitude, it) }.minOrNull() ?: return null
    return LeastKp(least, atMidnight = least == atMidnight)
}

/** From midnight to noon, in degrees as for [expectedAurora]: every 20 minutes. */
private val TIMES_OF_DAY = List(37) { it * 5.0 }

/** From 0 to [MAX_KP], in tenths. */
private val KP_STEPS = List(91) { it / 10.0 }
