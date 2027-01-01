package dev.daniel.polarlys.sky

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class ChanceTest {
    private val time = Instant.parse("2026-12-29T21:00:00Z")
    private fun cover(total: Double, low: Double = 0.0, medium: Double = 0.0, high: Double = 0.0) =
        CloudCover(time, total, low, medium, high)

    @Test
    fun `high clouds dim, low clouds block`() {
        assertEquals(0.0, cover(1.0, low = 1.0).clearSky)
        assertEquals(0.0, cover(1.0, medium = 1.0).clearSky)
        assertEquals(0.5, cover(1.0, high = 1.0).clearSky)
        assertEquals(1.0, cover(0.0).clearSky)
    }

    @Test
    fun `overlapping layers never cover more than the total`() {
        assertEquals(0.5, cover(0.5, low = 0.5, medium = 0.5).clearSky)
    }

    @Test
    fun `without a cloud forecast the sky counts as clear`() {
        assertEquals(0.4, Chance(aurora = 0.4, darkness = 1.0, clearSky = null).total)
    }

    @Test
    fun `clouds are taken from the closest forecast step, but not from far away`() {
        val forecast = listOf(cover(0.1), cover(0.9).copy(time = time.plusSeconds(3600)))
        assertEquals(0.1, forecast.at(time.plusSeconds(1700))?.total)
        assertEquals(0.9, forecast.at(time.plusSeconds(1900))?.total)
        assertNull(forecast.at(time.plusSeconds(6 * 3600)))
    }

    @Test
    fun `an aurora sinks to the horizon at about a thousand kilometres`() {
        assertEquals(90.0, auroraElevation(0.0))
        assertEquals(1.0, sightWeight(4.0))
        assertTrue(sightWeight(7.0) in 0.2..0.6)
        assertEquals(0.0, sightWeight(SIGHT_RADIUS + 0.1))
        assertTrue(sightWeight(SIGHT_RADIUS - 0.2) > 0)
    }

    @Test
    fun `higher Kp brings the oval to lower latitudes`() {
        val tromso = 67.1
        val kaiserslautern = 44.6
        assertTrue(expectedAurora(1.0, tromso, 0.0) in 0.2..0.4)
        assertEquals(0.0, expectedAurora(5.0, kaiserslautern, 0.0), 0.01)
        assertTrue(expectedAurora(8.0, kaiserslautern, 0.0) > 0.2)
        assertEquals(expectedAurora(8.0, kaiserslautern, 0.0), expectedAurora(8.0, -kaiserslautern, 0.0))
    }

    /** What OVATION said on 30 December 2026 for 02:20 UTC, when the solar wind was worth Kp 4.1. */
    @Test
    fun `the forecast from Kp agrees with NOAA's nowcast at the edge of the oval, too`() {
        fun assertAgrees(nowcast: Double, magneticLatitude: Double, fromMidnight: Double) =
            assertEquals(nowcast, expectedAurora(4.1, magneticLatitude, fromMidnight), 0.1)
        assertAgrees(0.30, magneticLatitude = 57.1, fromMidnight = 48.0) // Torsby, Sweden.
        assertAgrees(0.47, magneticLatitude = 56.5, fromMidnight = 0.0)
        assertAgrees(0.35, magneticLatitude = 54.9, fromMidnight = -15.0)
        assertAgrees(0.57, magneticLatitude = 65.8, fromMidnight = 0.0)
        assertAgrees(0.04, magneticLatitude = 46.8, fromMidnight = 0.0)
    }

    @Test
    fun `around midnight is the best time`() {
        val byHour = (0..6).map { expectedAurora(4.0, 57.0, fromMidnight = 15.0 * it) }
        assertEquals(byHour.sortedDescending(), byHour)
        assertEquals(byHour[3], expectedAurora(4.0, 57.0, fromMidnight = -45.0), 1e-9)
        assertEquals(byHour[3], expectedAurora(4.0, 57.0, fromMidnight = 45.0 - 360), 1e-9)
    }

    @Test
    fun `the Kp a place needs gives it a chance of ten percent`() {
        for (latitude in listOf(44.6, 48.4, 53.9, -57.1)) {
            assertEquals(0.1, expectedAurora(neededKp(latitude)!!, latitude, 0.0), 0.01, "at $latitude")
        }
        assertEquals(0.0, neededKp(67.0), "always under the oval")
        assertNull(neededKp(25.0), "too far away for any storm")
    }

    /** A strong Kp of 6 on a winter morning once stood next to a chance of 2 %, seemingly far above what is needed. */
    @Test
    fun `it takes a much higher Kp by day than around midnight`() {
        val torsby = GeoPoint(60.13, 13.01)
        fun needed(utc: String) =
            neededKp(magneticLatitude(torsby), torsby.fromMidnight(Instant.parse("2026-12-30T${utc}Z")))!!
        assertTrue(needed("23:08:00") in 1.5..2.5, "around midnight")
        assertTrue(needed("05:00:00") in 4.0..5.5, "early in the morning")
        assertTrue(needed("09:00:00") > 6.5, "in the late morning")
        assertEquals(needed("20:08:00"), needed("02:08:00"), 0.11, "three hours before and after midnight")
        assertNull(neededKp(46.8, fromMidnight = 180.0), "no storm is enough at noon in the Alps")
    }

    @Test
    fun `it takes least around midnight up to the oval`() {
        for (latitude in listOf(44.6, 57.1, 67.0, -57.1)) {
            assertEquals(LeastKp(neededKp(latitude)!!, atMidnight = true), leastNeededKp(latitude), "at $latitude")
        }
        assertNull(leastNeededKp(25.0), "too far away for any storm")
    }

    /** From there, the oval comes closer as its poleward edge moves towards the pole after midnight. */
    @Test
    fun `it takes least in the evening and morning poleward of the oval`() {
        val mcMurdo = magneticLatitude(GeoPoint(-77.85, 166.67))
        for (latitude in listOf(78.0, mcMurdo, 81.0)) {
            val overTheDay = (-180..180).mapNotNull { neededKp(latitude, it.toDouble()) }
            val least = leastNeededKp(latitude)!!
            assertEquals(overTheDay.min(), least.kp, 0.11, "at $latitude")
            assertFalse(least.atMidnight, "at $latitude")
        }
        assertTrue(neededKp(mcMurdo)!! > leastNeededKp(mcMurdo)!!.kp + 2)
        assertNull(neededKp(81.0), "no storm is enough around midnight")
    }

    @Test
    fun `an older forecast fills gaps but replaces nothing`() {
        val previous = listOf(
            KpPeriod(Instant.parse("2026-12-29T18:00:00Z"), 1.0),
            KpPeriod(Instant.parse("2026-12-30T00:00:00Z"), 2.0),
        )
        val latest = listOf(
            KpPeriod(Instant.parse("2026-12-29T18:00:00Z"), 3.0),
            KpPeriod(Instant.parse("2026-12-31T00:00:00Z"), 4.0),
        )
        assertEquals(listOf(3.0, 2.0, 4.0), latest.filledFrom(previous).map { it.kp })
    }

    @Test
    fun `the outlook ends with the night and with the forecast`() {
        val oslo = GeoPoint(59.91, 10.75)
        val kp = listOf(
            KpPeriod(Instant.parse("2026-12-29T18:00:00Z"), 3.0),
            KpPeriod(Instant.parse("2026-12-29T21:00:00Z"), 6.0),
        )
        val now = Instant.parse("2026-12-29T19:20:00Z")
        val hours = nightOutlook(oslo, Night.at(oslo, now), now, kp, clouds = null)
        assertEquals(Instant.parse("2026-12-29T20:00:00Z"), hours.first().time)
        assertEquals(Instant.parse("2026-12-29T23:00:00Z"), hours.last().time)
        assertEquals(listOf(3.0, 6.0, 6.0, 6.0), hours.map { it.kp })
    }

    @Test
    fun `in the morning, the outlook for the next night starts at its dusk`() {
        val oslo = GeoPoint(59.91, 10.75)
        val morning = Instant.parse("2026-12-29T09:38:00Z")
        val kp = (0L until 16).map {
            KpPeriod(
                Instant.parse("2026-12-29T00:00:00Z").plus(KpPeriod.LENGTH.multipliedBy(it)),
                3.0,
            )
        }
        val night = Night.at(oslo, morning)
        assertEquals(emptyList<HourOutlook>(), nightOutlook(oslo, night, morning, kp, clouds = null))
        val next = nightOutlook(oslo, night.next(), morning, kp, clouds = null)
        // Sunset is at 15:20 local time, 14:20 UTC; civil twilight ends an hour later.
        assertEquals(Instant.parse("2026-12-29T16:00:00Z"), next.first().time)
        assertEquals(Instant.parse("2026-12-30T07:00:00Z"), next.last().time)
        assertTrue(next.all { it.chance.darkness > 0 })
    }
}
