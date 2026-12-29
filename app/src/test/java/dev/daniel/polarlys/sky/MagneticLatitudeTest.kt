package dev.daniel.polarlys.sky

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class MagneticLatitudeTest {
    /**
     * Reference: AACGM-v2 for 2027-01-01 at sea level (Python package aacgmv2). It measures field lines at the
     * dipole's equator rather than at their farthest point, which makes up to 0.3° at 45°: a sixth of a Kp step.
     */
    @ParameterizedTest
    @CsvSource(
        "Tromsø, 69.65, 18.96, 67.07",
        "Oslo, 59.91, 10.75, 56.82",
        "Berlin, 52.52, 13.40, 48.39",
        "Kaiserslautern, 49.44, 7.77, 44.63",
        "Minneapolis, 44.98, -93.27, 53.86",
        "Fairbanks, 64.84, -147.72, 64.93",
        "Reykjavik, 64.15, -21.94, 63.89",
        "Longyearbyen, 78.22, 15.65, 75.95",
        "Hobart, -42.88, 147.33, -53.37",
        "Dunedin, -45.87, 170.5, -52.71",
    )
    fun `agrees with the reference model`(name: String, latitude: Double, longitude: Double, expected: Double) {
        assertEquals(expected, magneticLatitude(GeoPoint(latitude, longitude)), 0.35, name)
    }

    @ParameterizedTest
    @CsvSource("90, 0", "-90, 0", "0, 0", "80.8, -72.8", "-80.8, 107.2", "8.5, -76")
    fun `is defined at poles and equator`(latitude: Double, longitude: Double) {
        val result = magneticLatitude(GeoPoint(latitude, longitude))
        assertEquals(true, result in -90.0..90.0, "$result")
    }
}
