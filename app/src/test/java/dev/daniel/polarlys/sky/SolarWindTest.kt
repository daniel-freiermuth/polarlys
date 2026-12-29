package dev.daniel.polarlys.sky

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class SolarWindTest {
    private val now = Instant.parse("2026-12-29T22:00:00Z")
    private val ordinary = SolarWind(speed = 420.0, density = 5.0, by = 3.0, bz = 0.0)

    /** One sample a minute, arriving from an hour ago to [ahead] minutes from now. */
    private fun wind(ahead: Int, bz: (minute: Int) -> Double) = (-60..ahead).map { minute ->
        val arrival = now + Duration.ofMinutes(minute.toLong())
        WindSample(arrival - Duration.ofMinutes(40), arrival, ordinary.copy(bz = bz(minute)), bt = 20.0)
    }

    @Test
    fun `averages over the half hour up to a moment`() {
        val wind = wind(40) {
            if (it <= -30) {
                10.0
            } else if (it <= 0) {
                -5.0
            } else {
                20.0
            }
        }
        assertEquals(-5.0, wind.windAt(now)!!.bz, 1e-9)
        assertNull(wind.windAt(now + Duration.ofHours(3)), "an outage")
    }
}
