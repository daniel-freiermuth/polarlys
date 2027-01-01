package dev.daniel.polarlys.ui

import dev.daniel.polarlys.Place
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.SolarWind
import dev.daniel.polarlys.sky.WindSample
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class SolarWindCardsTest {
    private val midnight = Instant.parse("2026-12-29T23:00:00Z")
    private val oslo = Place("Oslo", GeoPoint(59.91, 10.75))
    private val berlin = Place("Berlin", GeoPoint(52.52, 13.41))

    /** The needed Bz over an hour of the same [wind] at [place], in a chart up to [limit]. */
    private fun neededBz(place: Place, wind: SolarWind, limit: Double): List<Double> {
        val samples = (-30..30).map { minute ->
            val arrival = midnight + Duration.ofMinutes(minute.toLong())
            WindSample(arrival - Duration.ofMinutes(40), arrival, wind, bt = limit)
        }
        return neededBz(place, samples, after = midnight - Duration.ofMinutes(31), limit).map { it.value }
    }

    @Test
    fun `shows the needed Bz that fits the chart`() {
        val needed = neededBz(oslo, SolarWind(speed = 420.0, density = 5.0, by = 3.0, bz = 0.0), limit = 10.0)
        assertEquals(13, needed.size)
        assertTrue(needed.all { it in -10.0..0.0 }, "$needed")
    }

    /** The field of such a storm stretches the chart past the ends of the search for the needed Bz. */
    @Test
    fun `shows no needed Bz where the wind alone is enough`() {
        val storm = SolarWind(speed = 750.0, density = 15.0, by = 5.0, bz = -40.0)
        assertEquals(emptyList<Double>(), neededBz(oslo, storm, limit = 60.0))
    }

    @Test
    fun `shows no needed Bz that is out of reach`() {
        val slow = SolarWind(speed = 300.0, density = 5.0, by = 0.0, bz = 0.0)
        assertEquals(emptyList<Double>(), neededBz(berlin, slow, limit = 45.0))
    }

    @Test
    fun `arriving wind needs what the place needs when it is in effect`() {
        val noon = midnight + Duration.ofHours(12)
        val evening = noon + Duration.ofHours(6)
        val onArrival = neededKpOnArrival(oslo, noon, evening)
        assertEquals(noon, onArrival.first().start)
        assertEquals(evening, onArrival.last().start)
        val inEffect = evening + Duration.ofMinutes(45)
        val needed = neededKp(oslo, inEffect, inEffect).single().value
        assertEquals(needed, onArrival.last().value, 1e-9)
        assertTrue(needed < neededKp(oslo, evening, evening).single().value, "it takes less towards midnight")
    }

    /** The wind turns south at midnight, and the ground follows half an hour later. */
    @Test
    fun `the measured Kp is compared with the wind of half an hour before`() {
        val north = SolarWind(speed = 420.0, density = 5.0, by = 3.0, bz = 5.0)
        val south = north.copy(bz = -10.0)
        fun at(minute: Int) = midnight + Duration.ofMinutes(minute.toLong())
        val wind = (-240..60).map { minute ->
            WindSample(at(minute - 40), at(minute), if (minute > 0) south else north, bt = 12.0)
        }
        val curve = wind.delayedKp(at(-60), at(60))
        assertEquals(at(-59), curve.first().start)
        assertEquals(at(60), curve.last().start, "what comes after the last bar is left out")
        assertEquals(north.expectedKp, curve.first { it.start == at(30) }.value, 1e-9)
        assertTrue(curve.first { it.start == at(31) }.value > north.expectedKp)
        assertEquals(south.expectedKp, curve.last().value, 1e-9)
    }

    @Test
    fun `shows no needed Bz where no field is enough`() {
        val slowest = SolarWind(speed = 250.0, density = 1.0, by = 0.0, bz = 0.0)
        assertEquals(emptyList<Double>(), neededBz(berlin, slowest, limit = 60.0))
    }

    @Test
    fun `averages the wind over the whole half hour from the first needed Bz on`() {
        val before = SolarWind(speed = 300.0, density = 5.0, by = 3.0, bz = 0.0)
        val since = SolarWind(speed = 420.0, density = 5.0, by = 0.0, bz = 0.0)
        val samples = (-60..60).map { minute ->
            val arrival = midnight + Duration.ofMinutes(minute.toLong())
            WindSample(arrival - Duration.ofMinutes(40), arrival, if (minute <= 0) before else since, bt = 10.0)
        }
        val needed = neededBz(oslo, samples, after = midnight, limit = 30.0)
        val first = midnight + Duration.ofMinutes(1)
        assertEquals(first, needed.first().start)
        assertEquals(samples.last().arrivesAt, needed.last().start)
        // 29 minutes from before the chart begins, and its own.
        val average = since.copy(speed = (29 * 300.0 + 420.0) / 30, by = 29 * 3.0 / 30)
        val inEffect = first + Duration.ofMinutes(45)
        val kp = neededKp(oslo, inEffect, inEffect).single().value
        assertEquals(average.bzForKp(kp), needed.first().value, 1e-3)
    }
}
