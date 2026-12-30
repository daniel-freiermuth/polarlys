package dev.daniel.polarlys.alert

import dev.daniel.polarlys.AlertHistory
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.Sensitivity
import dev.daniel.polarlys.Thresholds
import dev.daniel.polarlys.data.CLOUDS_URL
import dev.daniel.polarlys.data.FakeServer
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.ovationJson
import dev.daniel.polarlys.sky.GeoPoint
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class SkyWatchTest {
    private val oslo = AppConfig(place = Place("Oslo", GeoPoint(59.91, 10.75)))
    private val evening = Instant.parse("2026-12-29T20:00:00Z") // 21:00 in Oslo: dark.
    private val noon = Instant.parse("2026-12-29T11:00:00Z")
    private val afternoon = Instant.parse("2026-12-29T14:30:00Z")
    private val ready = AlertHistory(tonight = Instant.parse("2026-12-29T00:00:00Z").epochSecond / 86_400)

    private fun ovation(percent: Int, validAt: Instant = evening) =
        Feeds.ovation.url to ovationJson(validAt.toString()) { _, lat -> if (lat in 58..70) percent else 0 }

    private fun kp(value: Double) = Feeds.kp.url to (0..7).joinToString(",", "[", "]") {
        """{"time_tag": "2026-12-${if (it < 4) 29 else 30}T${((12 + 3 * it) % 24).toString().padStart(2, '0')}:00:00",
            "kp": $value, "observed": "predicted", "noaa_scale": null}"""
    }

    private fun currentKp(value: Double, time: Instant = evening) = Feeds.currentKp.url to
        """[{"time_tag": "${time.toString().removeSuffix("Z")}", "kp_index": 1, "estimated_kp": $value, "kp": "1Z"}]"""

    private fun clouds(percent: Double) = CLOUDS_URL to (0..24).joinToString(
        ",",
        """{"properties": {"timeseries": [""",
        "]}}",
    ) {
        """{"time": "${Instant.parse("2026-12-29T11:00:00Z").plusSeconds(3600L * it)}", "data": {"instant":
            {"details": {"cloud_area_fraction": $percent, "cloud_area_fraction_low": $percent}}}}"""
    }

    private fun bz(value: Double, time: Instant = evening) = Feeds.latestMagneticField.url to
        """[{"bt": 12, "bz_gsm": $value, "time_tag": "$time"}]"""

    private suspend fun FakeServer.check(config: AppConfig, history: AlertHistory, now: Instant) =
        SkyWatch(repository()).check(config, history, now)

    @Test
    fun `a dark, clear sky under the oval is worth a notification`() = runTest {
        val alert = FakeServer(mapOf(ovation(60), clouds(10.0))).check(oslo, ready, evening)
        val now = assertInstanceOf(SkyAlert.Now::class.java, alert)
        assertEquals(0.54, now.chance!!.total, 0.01)
        assertTrue(now.view!!.isOverhead)
    }

    @Test
    fun `clouds, daylight, a faint aurora or a notification just before are reasons not to`() = runTest {
        assertNull(FakeServer(mapOf(ovation(60), clouds(90.0))).check(oslo, ready, evening), "clouds")
        assertNull(FakeServer(mapOf(ovation(60, noon), clouds(0.0))).check(oslo, ready, noon), "daylight")
        assertNull(FakeServer(mapOf(ovation(15), clouds(0.0))).check(oslo, ready, evening), "faint")
        val server = FakeServer(mapOf(ovation(60), clouds(0.0)))
        val recent = ready.copy(nowAt = evening.minus(Duration.ofHours(2)).epochSecond)
        assertNull(server.check(oslo, recent, evening), "just notified")
        assertNotNull(server.check(oslo, ready.copy(nowAt = evening.epochSecond - 4 * 3600), evening), "hours ago")
        assertNull(server.check(oslo.copy(notifyNow = false), ready, evening), "switched off")
        assertNull(server.check(oslo.copy(place = null), ready, evening), "no place")
    }

    @Test
    fun `sensitivity sets the bar`() = runTest {
        val server = FakeServer(mapOf(ovation(15), clouds(0.0)))
        assertNotNull(server.check(oslo.copy(sensitivity = Sensitivity.Eager), ready, evening))
        assertNull(server.check(oslo.copy(sensitivity = Sensitivity.Picky), ready, evening))
        // 15 percent, in a dark and clear sky.
        assertNotNull(server.check(oslo.copy(ownPercent = 15), ready, evening))
        assertNull(server.check(oslo.copy(sensitivity = Sensitivity.Eager, ownPercent = 20), ready, evening))
    }

    @Test
    fun `nothing is downloaded by day, and no aurora map under clouds`() = runTest {
        val server = FakeServer(mapOf(ovation(60), clouds(100.0)))
        server.check(oslo, ready, noon)
        assertEquals(emptyList<String>(), server.requests)
        server.check(oslo, ready, evening)
        assertTrue(server.requests.single().startsWith(CLOUDS_URL))
    }

    @Test
    fun `missing clouds don't silence the alert, a missing or outdated aurora map does`() = runTest {
        val alert = FakeServer(mapOf(ovation(60))).check(oslo, ready, evening)
        assertNull(assertInstanceOf(SkyAlert.Now::class.java, alert).chance!!.clearSky)
        assertNull(FakeServer(mapOf(clouds(0.0))).check(oslo, ready, evening))
        val old = evening - Duration.ofHours(5)
        assertNull(FakeServer(mapOf(ovation(60, old), clouds(0.0))).check(oslo, ready, evening))
    }

    @Test
    fun `the night ahead is announced once, in the afternoon, at its best hour`() = runTest {
        val server = FakeServer(mapOf(kp(6.0), clouds(0.0)))
        val alert = server.check(oslo, AlertHistory(), afternoon)
        val tonight = assertInstanceOf(SkyAlert.Tonight::class.java, alert)
        assertTrue(tonight.best.time > afternoon)
        assertNull(server.check(oslo, AlertHistory().after(tonight, afternoon), afternoon), "repeated")
        assertNull(server.check(oslo, AlertHistory(), noon), "too early")
        assertNull(FakeServer(mapOf(kp(1.0), clouds(0.0))).check(oslo, AlertHistory(), afternoon), "quiet")
        assertNull(FakeServer(mapOf(kp(6.0), clouds(100.0))).check(oslo, AlertHistory(), afternoon), "cloudy")
    }

    @Test
    fun `midsummer nights in the north need no data at all`() = runTest {
        val server = FakeServer(emptyMap())
        val tromso = AppConfig(place = Place("Tromsø", GeoPoint(69.65, 18.96)))
        for (hour in 0L until 24) {
            assertNull(
                server.check(tromso, AlertHistory(), Instant.parse("2026-06-21T00:00:00Z").plusSeconds(hour * 3600)),
            )
        }
        assertEquals(emptyList<String>(), server.requests)
    }

    @Test
    fun `own thresholds must all be met`() = runTest {
        val limits = Thresholds(minKp = 5, maxBz = -5, minAurora = 20, maxClouds = 50)
        val config = oslo.copy(thresholds = limits)
        val good = mapOf(ovation(30), currentKp(5.0), bz(-7.0), clouds(40.0))
        assertNotNull(FakeServer(good).check(config, ready, evening))
        assertNull(FakeServer(good + ovation(10)).check(config, ready, evening), "aurora")
        assertNull(FakeServer(good + currentKp(4.67)).check(config, ready, evening), "Kp")
        val old = evening - Duration.ofHours(3)
        assertNull(FakeServer(good + currentKp(7.0, old)).check(config, ready, evening), "old Kp")
        assertNull(FakeServer(good + bz(-4.0)).check(config, ready, evening), "Bz")
        assertNull(FakeServer(good + bz(-7.0, old)).check(config, ready, evening), "old Bz")
        assertNull(FakeServer(good + clouds(60.0)).check(config, ready, evening), "clouds")
        assertNull(FakeServer(good - CLOUDS_URL).check(config, ready, evening), "clouds unknown")
    }

    @Test
    fun `the Kp threshold looks at the wind on its way, and at the measured Kp only without it`() = runTest {
        /** Half an hour of wind before [now], half an hour after it with [comingBz]. */
        fun wind(comingBz: Double, now: Instant = evening) = Feeds.latestSolarWind.url to (-30L..30L).joinToString(
            ",",
            """[["time_tag", "speed", "density", "temperature", "bx", "by", "bz", "bt", "vx", "vy", "vz",
                "propagated_time_tag"],""",
            "]",
        ) {
            val arrival = now + Duration.ofMinutes(it)
            """["${arrival - Duration.ofMinutes(40)}",600,6,1,1,2,${if (it <= 0) 3.0 else comingBz},15,1,1,1,"$arrival"]"""
        }
        val config = oslo.copy(thresholds = Thresholds(minKp = 5, maxBz = null, minAurora = null, maxClouds = null))
        assertNotNull(FakeServer(mapOf(wind(-10.0), currentKp(1.0))).check(config, ready, evening), "storm on its way")
        assertNull(FakeServer(mapOf(wind(3.0), currentKp(7.0))).check(config, ready, evening), "storm over")
        assertNotNull(FakeServer(mapOf(currentKp(7.0))).check(config, ready, evening), "no wind data")
        val old = wind(3.0, evening - Duration.ofHours(4))
        assertNotNull(FakeServer(mapOf(old, currentKp(7.0))).check(config, ready, evening), "outdated wind data")
    }

    @Test
    fun `thresholds without any condition on the aurora never notify`() = runTest {
        val config = oslo.copy(thresholds = Thresholds(minKp = null, maxBz = null, minAurora = null, maxClouds = 50))
        val server = FakeServer(mapOf(ovation(90), kp(9.0), currentKp(9.0), bz(-20.0), clouds(0.0)))
        assertNull(server.check(config, AlertHistory(), evening))
    }

    @Test
    fun `the next check is when there is something to look for`() {
        assertEquals(evening + Duration.ofMinutes(10), nextCheck(oslo, ready, evening), "all the time in the dark")

        val announcement = nextCheck(oslo, AlertHistory(), noon)!!
        assertTrue(announcement in noon + Duration.ofHours(3)..noon + Duration.ofHours(4), "afternoon: $announcement")

        val dusk = nextCheck(oslo, ready, noon)!!
        assertTrue(dusk in Instant.parse("2026-12-29T15:00:00Z")..Instant.parse("2026-12-29T15:45:00Z"), "dusk: $dusk")

        val justNotified = ready.copy(nowAt = evening.epochSecond)
        assertEquals(evening + Duration.ofHours(3), nextCheck(oslo, justNotified, evening), "after the cool-down")

        val tromso = oslo.copy(place = Place("Tromsø", GeoPoint(69.65, 18.96)))
        val june = Instant.parse("2026-06-21T12:00:00Z")
        assertEquals(june + Duration.ofDays(1), nextCheck(tromso, AlertHistory(), june), "midsummer")

        assertNull(nextCheck(oslo.copy(notifyNow = false, notifyTonight = false), ready, evening))
        assertNull(nextCheck(oslo.copy(place = null), ready, evening))
    }

    @Test
    fun `with own thresholds the night is judged by Kp and clouds`() = runTest {
        val config = oslo.copy(thresholds = Thresholds(minKp = 5, maxBz = -5, minAurora = 90, maxClouds = 50))
        assertNotNull(FakeServer(mapOf(kp(5.0), clouds(50.0))).check(config, AlertHistory(), afternoon))
        assertNull(FakeServer(mapOf(kp(4.0), clouds(0.0))).check(config, AlertHistory(), afternoon))
        assertNull(FakeServer(mapOf(kp(5.0), clouds(60.0))).check(config, AlertHistory(), afternoon))
    }
}
