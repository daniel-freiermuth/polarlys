package dev.daniel.polarlys.sky

import kotlin.math.abs

/** Magnetic latitude of the oval's equatorward edge at Kp 0, and how far each Kp step pushes it (NOAA's table). */
private const val EDGE_AT_KP_0 = 66.5
private const val DEGREES_PER_KP = 2.05

/** Magnetic latitude of the poleward edge; inside it lies the usually dark polar cap. */
private const val POLAR_CAP_EDGE = 77.0

/** Rough probability of an aurora under the oval: some at Kp 0, near certain from Kp 8. */
private const val PROBABILITY_AT_KP_0 = 0.2
private const val PROBABILITY_PER_KP = 0.1

const val MAX_KP = 9.0

/** Magnetic latitude the oval reaches at midnight. */
internal fun ovalEdge(kp: Double): Double = EDGE_AT_KP_0 - DEGREES_PER_KP * kp

/** Probability, from 0 to 1, of an aurora under the oval. */
internal fun ovalProbability(kp: Double): Double = (PROBABILITY_AT_KP_0 + PROBABILITY_PER_KP * kp).coerceIn(0.0, 1.0)

/**
 * What the forecast [kp] promises at [magneticLatitude] (see the function of that name): the probability, from 0 to
 * 1, of an aurora that can be seen from there in a dark, clear sky.
 */
fun expectedAurora(kp: Double, magneticLatitude: Double): Double {
    val latitude = abs(magneticLatitude)
    val distance = maxOf(ovalEdge(kp) - latitude, latitude - POLAR_CAP_EDGE, 0.0)
    return ovalProbability(kp) * sightWeight(distance)
}

/**
 * The Kp from which on the oval comes close enough to be seen low over the horizon at [magneticLatitude]; above
 * [MAX_KP] when even the strongest storm doesn't bring it there.
 */
fun kpForHorizonView(magneticLatitude: Double): Double =
    ((EDGE_AT_KP_0 - SIGHT_RADIUS - abs(magneticLatitude)) / DEGREES_PER_KP).coerceAtLeast(0.0)
