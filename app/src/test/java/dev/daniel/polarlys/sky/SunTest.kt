package dev.daniel.polarlys.sky

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class SunTest {
    private val tromso = GeoPoint(69.65, 18.96)

    @Test
    fun `the sun is over the tropics at the solstices`() {
        assertEquals(23.44, subsolarPoint(Instant.parse("2026-06-21T08:25:00Z")).latitude, 0.02)
        assertEquals(-23.44, subsolarPoint(Instant.parse("2026-12-21T20:50:00Z")).latitude, 0.02)
    }

    @Test
    fun `the equation of time shifts noon by up to a quarter of an hour`() {
        // Early November the sun is 16.4 minutes, i.e. 4.1 degrees, ahead of the clock.
        assertEquals(-4.1, subsolarPoint(Instant.parse("2026-11-03T12:00:00Z")).longitude, 0.1)
    }

    @Test
    fun `it never gets dark in Tromso in June nor light in December`() {
        val june = Instant.parse("2026-06-21T00:00:00Z")
        val december = Instant.parse("2026-12-21T00:00:00Z")
        val hours = (0L until 24).map(Duration::ofHours)
        assertTrue(hours.all { tromso.darkness(june + it) == 0.0 })
        assertTrue(hours.all { tromso.sunElevation(december + it) < 0 })
    }

    @Test
    fun `a night runs from solar noon to solar noon, wherever the place is`() {
        val auckland = GeoPoint(-36.85, 174.76)
        // 02:00 on 30 December in New Zealand is still the night of the 29th.
        val night = Night.at(auckland, Instant.parse("2026-12-29T13:00:00Z"))
        assertEquals(LocalDate.of(2026, 12, 29), night.date)
        assertTrue(night.start < Instant.parse("2026-12-29T13:00:00Z"))
        assertTrue(night.end > Instant.parse("2026-12-29T13:00:00Z"))
        assertEquals(night, Night.at(auckland, night.start))
        assertEquals(night.date.plusDays(1), Night.at(auckland, night.end).date)
    }
}
