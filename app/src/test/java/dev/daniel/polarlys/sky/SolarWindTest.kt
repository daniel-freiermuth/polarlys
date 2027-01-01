package dev.daniel.polarlys.sky

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
    fun `an ordinary wind is quiet and a storm's is not`() {
        assertEquals(2.0, ordinary.expectedKp, 0.7)
        assertEquals(6.5, SolarWind(speed = 600.0, density = 6.0, by = 2.0, bz = -8.0).expectedKp, 1.0)
        // The storm of 10 May 2024.
        assertEquals(MAX_KP, SolarWind(speed = 750.0, density = 20.0, by = 10.0, bz = -40.0).expectedKp)
    }

    @Test
    fun `more negative Bz, more speed and more density all help`() {
        val south = ordinary.copy(bz = -5.0)
        assertTrue(south.expectedKp > ordinary.expectedKp + 1)
        assertTrue(south.copy(bz = -10.0).expectedKp > south.expectedKp)
        assertTrue(south.copy(speed = 600.0).expectedKp > south.expectedKp)
        assertTrue(south.copy(density = 20.0).expectedKp > south.expectedKp)
        // With the gate closed, speed achieves far less than with it open.
        fun gain(bz: Double) = ordinary.copy(bz = bz, speed = 600.0).expectedKp - ordinary.copy(bz = bz).expectedKp
        assertTrue(gain(-10.0) > 1.5 * gain(10.0))
    }

    @Test
    fun `finds the Bz a place needs`() {
        for (kp in listOf(3.0, 5.0, 7.0)) {
            val bz = ordinary.bzForKp(kp)
            assertTrue(bz < 0)
            assertEquals(kp, ordinary.copy(bz = bz).expectedKp, 0.01)
        }
        assertTrue(ordinary.bzForKp(0.0) > 0, "nothing needed")
        assertEquals(-SolarWind.BZ_LIMIT, ordinary.copy(speed = 280.0, density = 1.0).bzForKp(9.0), 0.01, "impossible")
    }

    @Test
    fun `without a magnetic field only the push remains`() {
        assertEquals(1.17, ordinary.copy(by = 0.0, bz = 0.0).expectedKp, 0.01)
    }

    @Test
    fun `tells what is on its way`() {
        fun direction(before: Double, after: Double) = wind(40) { if (it <= 0) before else after }.trend(now)?.direction
        assertEquals(WindTrend.Direction.Stronger, direction(2.0, -8.0))
        assertEquals(WindTrend.Direction.Weaker, direction(-8.0, 2.0))
        assertEquals(WindTrend.Direction.Steady, direction(-4.0, -4.5))
        assertEquals(now + Duration.ofMinutes(40), wind(40) { 0.0 }.trend(now)?.until)
        val turning = wind(40) { if (it <= 0) 2.0 else -8.0 }
        assertEquals(ordinary.copy(bz = 2.0).expectedKp, turning.expectedKpAt(now)!!, 1e-9)
        assertEquals(ordinary.copy(bz = -8.0).expectedKp, turning.trend(now)!!.kp, 1e-9)
        assertNull(turning.expectedKpAt(now + Duration.ofHours(3)), "an outage")
        assertNull(wind(5) { 0.0 }.trend(now), "too short")
        assertNull(emptyList<WindSample>().trend(now))
    }

    @Test
    fun `in effect is the wind that arrived 75 to 15 minutes ago`() {
        val wind = wind(40) { if (it in -34..25) -8.0 else 5.0 }
        val later = now + Duration.ofMinutes(40)
        assertEquals(ordinary.copy(bz = -8.0).expectedKp, wind.kpInEffect(later)!!, 1e-9)
        assertEquals(WindTrend.Direction.Weaker, wind.trend(now + Duration.ofMinutes(25), 6.0)?.direction)
        assertNull(wind.kpInEffect(now + Duration.ofHours(3)), "an outage")
    }

    @Test
    fun `smooths the arriving wind over five minutes from the first value on`() {
        val curve = wind(0) { if (it <= -10) 10.0 else -5.0 }.arrivingKp(after = now - Duration.ofMinutes(10))
        assertEquals(10, curve.size)
        val (time, kp) = curve.first()
        assertEquals(now - Duration.ofMinutes(9), time)
        val average = (4 * ordinary.copy(bz = 10.0).expectedKp + ordinary.copy(bz = -5.0).expectedKp) / 5
        assertEquals(average, kp, 1e-9)
        assertEquals(ordinary.copy(bz = -5.0).expectedKp, curve.last().second, 1e-9)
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
        val curve = wind.expectedKp(after = now - Duration.ofHours(2))
        assertEquals(wind.size, curve.size)
        assertEquals(ordinary.copy(bz = -5.0).expectedKp, curve.first { it.first == now }.second, 1e-9)
    }

    @Test
    fun `averages over the whole half hour from the first value on`() {
        val curve = wind(0) { if (it <= -30) 10.0 else -5.0 }.expectedKp(after = now - Duration.ofMinutes(30))
        assertEquals(30, curve.size)
        val (time, kp) = curve.first()
        assertEquals(now - Duration.ofMinutes(29), time)
        // 29 minutes from before the curve begins, and its own.
        val average = (29 * ordinary.copy(bz = 10.0).expectedKp + ordinary.copy(bz = -5.0).expectedKp) / 30
        assertEquals(average, kp, 1e-9)
    }
}
