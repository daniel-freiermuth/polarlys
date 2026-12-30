package dev.daniel.polarlys.sky

import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/** Where auroras are: the probability, in percent, of one overhead. */
fun interface AuroraMap {
    fun percentAt(latitude: Double, longitude: Double): Double
}

/**
 * A rough auroral oval for a time beyond NOAA's nowcast, from the [kp] forecast for it. On the night side it reaches as
 * far as [ovalEdge] says. Towards the day side it retreats to the pole and fades; by how much, and how wide it is, was
 * read off an OVATION map at Kp 4.
 */
class KpOval(private val kp: Double, time: Instant, southern: Boolean) : AuroraMap {
    private val magneticPole = if (southern) SOUTH_MAGNETIC_POLE else NORTH_MAGNETIC_POLE
    private val noon = magneticPole.bearingTo(subsolarPoint(time))
    private val magneticLatitudes = if (southern) MagneticGrid.south else MagneticGrid.north

    override fun percentAt(latitude: Double, longitude: Double): Double {
        val magneticLatitude = abs(magneticLatitudes.at(latitude, longitude))
        // From 0 at midnight to 1 at noon, going around the magnetic pole as the oval does.
        val fromNoon = magneticPole.bearingTo(GeoPoint(latitude, longitude)) - noon
        val day = (1 + cos(Math.toRadians(fromNoon))) / 2
        val rise = (magneticLatitude - (ovalEdge(kp) + EDGE_SHIFT * day) + MARGIN) / SLOPE
        val fall = (POLEWARD_EDGE + POLEWARD_SHIFT * day + SLOPE / 2 - magneticLatitude) / SLOPE
        val share = minOf(rise, fall).coerceIn(0.0, 1.0)
        return PERCENT * ovalProbability(kp) * (1 - DAY_FADING * day) * share
    }

    private companion object {
        /** Where [magneticLatitude] reaches 90 degrees. */
        val NORTH_MAGNETIC_POLE = GeoPoint(83.0, -85.0)
        val SOUTH_MAGNETIC_POLE = GeoPoint(-74.5, 126.0)
        const val PERCENT = 100.0

        /** Degrees the equatorward edge is closer to the pole at noon than at midnight. */
        const val EDGE_SHIFT = 10.0

        /** Magnetic latitude of the edge towards the pole at midnight, and its shift until noon. */
        const val POLEWARD_EDGE = 72.0
        const val POLEWARD_SHIFT = 4.0

        /** Degrees over which the probability rises from nothing, starting [MARGIN] outside the edge. */
        const val SLOPE = 6.0
        const val MARGIN = 2.0

        /** Share of the brightness lost by noon. */
        const val DAY_FADING = 0.8
    }
}

/**
 * Magnetic latitudes from 30 degrees to a pole. Following field lines takes too long for every pixel of a map, so they
 * are computed for a coarse grid; what lies between is off by 0.15 degrees at most where auroras are.
 */
private class MagneticGrid(southern: Boolean) {
    private val sign = if (southern) -1 else 1
    private val rows = Array(ROWS) { row ->
        DoubleArray(COLUMNS) { column ->
            magneticLatitude(GeoPoint(sign * (LOWEST + row * LATITUDE_STEP), column * LONGITUDE_STEP))
        }
    }

    fun at(latitude: Double, longitude: Double): Double {
        val y = (abs(latitude) - LOWEST) / LATITUDE_STEP
        val row = floor(y).toInt().coerceIn(0, ROWS - 2)
        val x = longitude / LONGITUDE_STEP
        val column = floor(x).toInt()
        val right = x - column
        fun across(values: DoubleArray) =
            values[column.mod(COLUMNS)] * (1 - right) + values[(column + 1).mod(COLUMNS)] * right
        val up = y - row
        return across(rows[row]) * (1 - up) + across(rows[row + 1]) * up
    }

    companion object {
        private const val LOWEST = 30.0
        private const val LATITUDE_STEP = 3.0
        private const val LONGITUDE_STEP = 10.0
        private const val ROWS = 21
        private const val COLUMNS = 36

        val north by lazy { MagneticGrid(southern = false) }
        val south by lazy { MagneticGrid(southern = true) }
    }
}
