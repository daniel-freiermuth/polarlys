package dev.daniel.polarlys.sky

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.time.Instant

class KpOvalTest {
    /** Midnight in Norway, noon in the Bering Strait. */
    private val time = Instant.parse("2026-12-30T23:00:00Z")

    private fun best(kp: Double, longitude: Double, southern: Boolean = false): Pair<Double, Double> {
        val oval = KpOval(kp, time, southern)
        val sign = if (southern) -1 else 1
        return (30..90).map { sign * it.toDouble() }.map { it to oval.percentAt(it, longitude) }.maxBy { it.second }
    }

    @Test
    fun `is far south and bright at midnight, close to the pole and faint at noon`() {
        val (midnightLatitude, midnight) = best(kp = 4.0, longitude = 15.0)
        val (noonLatitude, noon) = best(kp = 4.0, longitude = -165.0)
        assertTrue(midnight in 40.0..60.0, "$midnight")
        assertTrue(noon in 5.0..15.0, "$noon")
        val atMidnight = magneticLatitude(GeoPoint(midnightLatitude, 15.0))
        val atNoon = magneticLatitude(GeoPoint(noonLatitude, -165.0))
        assertTrue(atNoon > atMidnight + 5, "$atMidnight at midnight, $atNoon at noon")
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `grows with Kp and leaves the polar cap dark`(southern: Boolean) {
        val longitude = 15.0
        val sign = if (southern) -1 else 1
        fun reach(kp: Double): Int {
            val oval = KpOval(kp, time, southern)
            return (30..90).first { oval.percentAt(sign * it.toDouble(), longitude) > 5 }
        }
        assertTrue(reach(8.0) < reach(5.0) - 4)
        assertTrue(reach(5.0) < reach(2.0) - 4)
        assertTrue(best(8.0, longitude, southern).second > best(2.0, longitude, southern).second)
        // The magnetic poles, around which the oval lies.
        val pole = if (southern) GeoPoint(-74.5, 126.0) else GeoPoint(83.0, -85.0)
        assertEquals(0.0, KpOval(5.0, time, southern).percentAt(pole.latitude, pole.longitude))
    }

    @Test
    fun `has no seam at the date line`() {
        val oval = KpOval(5.0, time, southern = false)
        assertEquals(oval.percentAt(66.0, 179.999), oval.percentAt(66.0, -179.999), 0.1)
        assertEquals(oval.percentAt(66.0, -0.001), oval.percentAt(66.0, 0.001), 0.1)
    }

    @Test
    fun `has no notch at the geographic south pole, which it passes over`() {
        for (hour in 0L until 24) {
            val oval = KpOval(4.0, time + Duration.ofHours(hour), southern = true)
            assertEquals(oval.percentAt(-89.9, 0.0), oval.percentAt(-89.9, 180.0), 3.0, "after $hour hours")
        }
    }
}
