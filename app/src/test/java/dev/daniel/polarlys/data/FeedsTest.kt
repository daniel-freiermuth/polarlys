package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.KpPeriod
import dev.daniel.polarlys.sky.SolarWind
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.time.Instant

/** The fixtures are real responses, shortened. */
class FeedsTest {
    private suspend fun <T> read(feed: Feed<T>, response: String): T =
        FakeServer(mapOf(feed.url to response)).repository().loadFresh(feed)

    @Test
    fun `reads the Kp forecast as three-hour periods in UTC`() = runTest {
        val periods = read(Feeds.kp, resource("kp.json"))
        assertEquals(10, periods.size)
        assertEquals(Instant.parse("2026-12-29T03:00:00Z"), periods.first().start)
        assertEquals(3.67, periods.first().kp)
        assertTrue(periods.zipWithNext().all { (a, b) -> a.end == b.start })
    }

    @Test
    fun `the current Kp survives the start of a new three-hour period`() = runTest {
        fun minutes(vararg estimates: Pair<String, Double>) = estimates.joinToString(",", "[", "]") { (time, kp) ->
            """{"time_tag": "2026-12-29T$time:00", "kp_index": 0, "estimated_kp": $kp, "kp": "0Z"}"""
        }
        val storm = arrayOf("19:30" to 7.0, "20:59" to 6.0, "21:00" to 0.0, "21:10" to 1.33)
        val estimate = KpEstimate(Instant.parse("2026-12-29T21:10:00Z"), 6.0)
        assertEquals(estimate, read(Feeds.currentKp, minutes(*storm)))
        val later = read(Feeds.currentKp, minutes(*storm, "22:05" to 2.0))
        assertEquals(KpEstimate(Instant.parse("2026-12-29T22:05:00Z"), 2.0), later, "but not forever")
    }

    @Test
    fun `reads what was forecast, not what had been measured by then`() = runTest {
        val bulletin = read(Feeds.kpBulletin, resource("3-day-forecast.txt"))
        assertEquals(Instant.parse("2026-12-29T12:30:00Z"), bulletin.issuedAt)
        assertEquals(20, bulletin.periods.size)
        assertEquals(KpPeriod(Instant.parse("2026-12-29T12:00:00Z"), 4.67), bulletin.periods.first())
        assertEquals(KpPeriod(Instant.parse("2026-12-31T21:00:00Z"), 2.0), bulletin.periods.last())
        assertTrue(bulletin.periods.zipWithNext().all { (a, b) -> a.end == b.start })

        val newYear = resource("3-day-forecast.txt")
            .replace("Dec 31 2026", "Jan 01 2027").replace("Dec 31", "Jan 01")
        assertEquals(Instant.parse("2027-01-01T21:00:00Z"), read(Feeds.kpBulletin, newYear).periods.last().start)

        for (text in listOf("<html>Moved</html>", resource("3-day-forecast.txt").replace("21-00UT", ""))) {
            assertThrows<UnexpectedResponseException> { read(Feeds.kpBulletin, text) }
        }
    }

    @Test
    fun `reads measured half hours and skips missing ones`() = runTest {
        val feed = Feeds.halfHourlyKp(Instant.parse("2026-12-29T21:10:00Z"))
        assertTrue(feed.url.endsWith("?start=2026-12-28T00:00:00Z&end=2026-12-30T00:00:00Z&index=Hp30"), feed.url)
        val times = """["2026-12-29T19:30:00Z", "2026-12-29T20:00:00Z", "2026-12-29T20:30:00Z"]"""
        val kp = read(feed, """{"Hp30": [3.667, null, -1], "datetime": $times, "meta": {"license": "CC BY 4.0"}}""")
        val halfHour = KpPeriod(Instant.parse("2026-12-29T19:30:00Z"), 3.667, Duration.ofMinutes(30))
        assertEquals(listOf(halfHour), kp)
    }

    @Test
    fun `reads the 27-day outlook across the turn of the year`() = runTest {
        val outlook = read(Feeds.kpOutlook, resource("27-day-outlook.txt"))
        assertEquals(Instant.parse("2026-12-28T07:39:00Z"), outlook.issuedAt)
        assertEquals(27, outlook.periods.size)
        assertTrue(outlook.periods.zipWithNext().all { (a, b) -> a.end == b.start })
        val best = KpPeriod(Instant.parse("2027-01-20T00:00:00Z"), 6.0, Duration.ofDays(1))
        assertEquals(best, outlook.periods.maxBy { it.kp })
        assertThrows<UnexpectedResponseException> { read(Feeds.kpOutlook, "<html>Moved</html>") }
    }

    @Test
    fun `reads the solar wind by arrival and skips incomplete rows`() = runTest {
        val wind = read(Feeds.solarWind, resource("solar-wind.json"))
        assertEquals(40, wind.size, "of 42 rows, one holds the names and one lacks Bz")
        assertEquals(wind.sortedBy { it.arrivesAt }, wind)
        val last = wind.maxBy { it.measuredAt }
        assertEquals(Instant.parse("2026-12-29T22:19:00Z"), last.measuredAt)
        assertEquals(Instant.parse("2026-12-29T22:50:19Z"), last.arrivesAt)
        assertEquals(SolarWind(speed = 629.4, density = 3.26, by = -3.98, bz = 4.42), last.wind)
        assertEquals(7.39, last.bt)
        val swapped = resource("solar-wind.json").replaceFirst(""""by", "bz"""", """"bz", "by"""")
        assertThrows<UnexpectedResponseException> { read(Feeds.solarWind, swapped) }
    }

    @Test
    fun `tells geomagnetic messages from the others`() = runTest {
        val alerts = read(Feeds.alerts, resource("alerts.json"))
        val geomagnetic = alerts.filter { it.geomagnetic }.map { it.id }.toSet()
        assertTrue(geomagnetic.containsAll(listOf("K05W", "K05A", "A20F")), "$geomagnetic")
        assertTrue(alerts.filterNot { it.geomagnetic }.map { it.id }.containsAll(listOf("EF3A", "TIIA")))
        val warning = alerts.first { it.id == "K05W" }
        assertEquals("WARNING: Geomagnetic K-index of 5 expected", warning.headline)
        assertTrue(
            alerts.all { ": " in it.headline && "Message Code" !in it.headline },
            "${alerts.map { it.headline }}",
        )
    }

    @Test
    fun `shows a message sent several times only once`() = runTest {
        fun row(time: String, serial: Int) = """
            {"product_id": "K04W", "issue_datetime": "2026-12-20 $time", "message": "Serial Number: $serial"}
        """
        // NOAA sent number 5466 three times within milliseconds.
        val repeats = listOf("23:51:31.303", "23:51:31.280", "23:51:31.277").map { row(it, serial = 5466) }
        val alerts = read(Feeds.alerts, "${repeats + row("23:51:31.277", serial = 5467)}")
        assertEquals(listOf("Serial Number: 5466", "Serial Number: 5467"), alerts.map { it.text })
    }

    @Test
    fun `reads clouds by layer as shares`() = runTest {
        val oslo = GeoPoint(59.9139, 10.7522)
        assertTrue(Feeds.clouds(oslo).url.endsWith("lat=59.91&lon=10.75"), "rounded for privacy")
        val clouds = read(Feeds.clouds(oslo), resource("clouds.json"))
        assertEquals(3, clouds.size)
        assertTrue(clouds.all { it.total in 0.0..1.0 && it.low in 0.0..1.0 && it.high in 0.0..1.0 })
    }

    @Test
    fun `finds the best aurora in sight and where to look`() = runTest {
        // A band over 65 to 70 degrees north, only between Greenwich and 20 degrees east.
        val grid = read(
            Feeds.ovation,
            ovationJson("2026-12-29T21:00:00Z") { lon, lat -> if (lat in 65..70 && lon in 0..20) 80 else 0 },
        )
        val inside = grid.viewFrom(GeoPoint(67.5, 10.0))
        assertEquals(0.8, inside.probability, 1e-9)
        assertTrue(inside.isOverhead)

        val oslo = grid.viewFrom(GeoPoint(59.91, 10.75))
        assertTrue(oslo.probability in 0.2..0.7, "$oslo")
        assertTrue(oslo.bearing < 15 || oslo.bearing > 345, "$oslo")
        assertTrue(oslo.elevation in 8.0..20.0, "$oslo")

        assertEquals(0.0, grid.viewFrom(GeoPoint(49.44, 7.77)).probability)
        assertEquals(0.0, grid.viewFrom(GeoPoint(-67.5, 10.0)).probability)
    }

    @Test
    fun `of equally good auroras in sight, the highest one tells where to look`() = runTest {
        val tromso = GeoPoint(69.65, 18.96)
        // Wide enough to be on all sides; the cells around the place are slightly weaker.
        val wide = read(
            Feeds.ovation,
            ovationJson("2026-12-29T21:00:00Z") { lon, lat ->
                if (lat in 69..70 && lon in 18..19) {
                    42
                } else if (lat in 66..72) {
                    43
                } else {
                    0
                }
            },
        ).viewFrom(tromso)
        assertEquals(0.43, wide.probability, 1e-9)
        assertTrue(wide.isOverhead, "$wide")

        val north = read(
            Feeds.ovation,
            ovationJson("2026-12-29T21:00:00Z") { _, lat -> if (lat in 72..75) 43 else 0 },
        ).viewFrom(tromso)
        assertEquals(0.43, north.probability, 1e-9)
        assertTrue(north.bearing < 5 || north.bearing > 355, "$north")
    }

    @Test
    fun `the grid wraps around at the date line and ends at the poles`() = runTest {
        val grid = read(
            Feeds.ovation,
            ovationJson("2026-12-29T21:00:00Z") { lon, lat ->
                if (lon == 0) {
                    50
                } else if (lat == 90) {
                    30
                } else {
                    0
                }
            },
        )
        assertEquals(25.0, grid.percentAt(10.0, 359.5))
        assertEquals(25.0, grid.percentAt(10.0, -0.5))
        assertEquals(30.0, grid.percentAt(90.0, 12.5))
        assertEquals(50.0, grid.percentAt(-90.0, 0.0))
    }

    @Test
    fun `a changed format is reported, not crashed on or misread`() = runTest {
        for (json in listOf("<html>", "[]", """{"Observation Time": 1}""", "")) {
            assertThrows<UnexpectedResponseException>(json) { read(Feeds.ovation, json) }
        }
        val time = "2026-12-29T21:00:00Z"
        for (cell in listOf("[0, -90]", "[360, 0, 5]")) {
            val json = """{"Observation Time": "$time", "Forecast Time": "$time", "coordinates": [$cell]}"""
            assertThrows<UnexpectedResponseException>(cell) { read(Feeds.ovation, json) }
        }
        for (name in listOf("Observation Time", "Forecast Time")) {
            val json = ovationJson(time) { _, _ -> 0 }.replace(""""$name": "$time"""", """"$name": "x"""")
            assertThrows<UnexpectedResponseException>(name) { read(Feeds.ovation, json) }
        }
    }

    @Test
    fun `reads the times of the grid however NOAA writes UTC`() = runTest {
        for (time in listOf("2026-12-29T21:00:00Z", "2026-12-29T21:00:00", "2026-12-29 21:00:00.000")) {
            val grid = read(Feeds.ovation, ovationJson(time) { _, _ -> 0 })
            assertEquals(Instant.parse("2026-12-29T21:00:00Z"), grid.observedAt, time)
            assertEquals(Instant.parse("2026-12-29T21:00:00Z"), grid.validAt, time)
        }
    }

    @Test
    fun `a grid with missing cells is reported, not read as no aurora`() = runTest {
        val time = "2026-12-29T21:00:00Z"
        val full = ovationJson(time) { _, _ -> 0 }
        val incomplete = mapOf(
            "empty" to """{"Observation Time": "$time", "Forecast Time": "$time", "coordinates": []}""",
            "one cell missing" to full.replace("[10, 60, 0],", ""),
            "one cell replaced by a duplicate" to full.replace("[10, 60, 0]", "[10, 61, 0]"),
        )
        val accepted = incomplete.filterValues { json ->
            try {
                read(Feeds.ovation, json)
                true
            } catch (_: UnexpectedResponseException) {
                false
            }
        }
        assertEquals(emptySet<String>(), accepted.keys)
    }
}
