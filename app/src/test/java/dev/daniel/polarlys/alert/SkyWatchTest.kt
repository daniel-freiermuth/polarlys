package dev.daniel.polarlys.alert

import dev.daniel.polarlys.AlertHistory
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.Sensitivity
import dev.daniel.polarlys.data.CLOUDS_URL
import dev.daniel.polarlys.data.FakeServer
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.ovationJson
import dev.daniel.polarlys.data.resource
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.darkness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.INFINITE
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SkyWatchTest {
    private val oslo = AppConfig(place = Place("Oslo", GeoPoint(59.91, 10.75)))
    private val evening = Instant.parse("2026-12-29T20:00:00Z") // 21:00 in Oslo: dark.
    private val noon = Instant.parse("2026-12-29T11:00:00Z")
    private val afternoon = Instant.parse("2026-12-29T14:30:00Z")
    private val ready =
        AlertHistory(tonight = Instant.parse("2026-12-29T00:00:00Z").epochSecond / 86_400, place = oslo.place!!.point)

    private fun ovation(percent: Int, validAt: Instant = evening) =
        Feeds.ovation.url to ovationJson(validAt.toString()) { _, lat -> if (lat in 58..70) percent else 0 }

    private fun kp(value: Double) = Feeds.kp.url to (0..7).joinToString(",", "[", "]") {
        """{"time_tag": "2026-12-${if (it < 4) 29 else 30}T${((12 + 3 * it) % 24).toString().padStart(2, '0')}:00:00",
            "kp": $value, "observed": "predicted", "noaa_scale": null}"""
    }

    private fun clouds(percent: Double) = clouds { percent }

    private fun clouds(percentAt: (Instant) -> Double) = CLOUDS_URL to (0..24).joinToString(
        ",",
        """{"properties": {"timeseries": [""",
        "]}}",
    ) {
        val time = Instant.parse("2026-12-29T11:00:00Z").plusSeconds(3600L * it)
        val percent = percentAt(time)
        """{"time": "$time", "data": {"instant":
            {"details": {"cloud_area_fraction": $percent, "cloud_area_fraction_low": $percent}}}}"""
    }

    /** In real time: [runTest] would skip ahead to the time limit while OkHttp is still fetching the answer. */
    @Suppress("InjectDispatcher")
    private suspend fun FakeServer.check(config: AppConfig, history: AlertHistory, now: Instant) =
        withContext(Dispatchers.Default) { SkyWatch(repository()).check(config, history, now) }

    @Test
    fun `a dark, clear sky under the oval is worth a notification`() = runTest {
        val alert = FakeServer(mapOf(ovation(60), clouds(10.0))).check(oslo, ready, evening)
        val now = assertInstanceOf(SkyAlert.Now::class.java, alert)
        assertEquals(0.54, now.chance.total, 0.01)
        assertTrue(now.view.isOverhead)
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
    fun `an aurora that is due only after dawn is not announced`() = runTest {
        val dawn = Instant.parse("2026-12-30T06:20:00Z")
        val place = oslo.place!!.point
        assertTrue(place.darkness(dawn) > 0.9, "still dark")
        val server = FakeServer(mapOf(ovation(60, dawn), clouds(0.0)))
        assertNull(server.check(oslo, ready, dawn), "hardly dark when due")

        val later = dawn + Duration.ofMinutes(30)
        assertTrue(place.darkness(later) > 0, "not yet bright")
        server.requests.clear()
        assertNull(server.check(oslo, ready, later), "bright when due")
        assertEquals(emptyList<String>(), server.requests)

        val before = dawn - Duration.ofHours(1)
        assertInstanceOf(SkyAlert.Now::class.java, server.check(oslo, ready, before), "dark for long enough")
    }

    @Test
    fun `dusk doesn't lower the chance of an aurora that is due in the dark`() = runTest {
        val dusk = Instant.parse("2026-12-29T15:40:00Z")
        assertTrue(oslo.place!!.point.darkness(dusk) in 0.1..0.7)
        val alert = FakeServer(mapOf(ovation(60, dusk), clouds(0.0))).check(oslo, ready, dusk)
        assertEquals(0.6, assertInstanceOf(SkyAlert.Now::class.java, alert).chance.total, 0.05)
    }

    @Test
    fun `the clouds count that are there when the aurora is due`() = runTest {
        val closing = clouds { if (it > evening) 100.0 else 0.0 }
        assertNull(FakeServer(mapOf(ovation(60), closing)).check(oslo, ready, evening), "closing")
        val opening = clouds { if (it > evening) 0.0 else 100.0 }
        assertNotNull(FakeServer(mapOf(ovation(60), opening)).check(oslo, ready, evening), "opening")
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
        assertNull(assertInstanceOf(SkyAlert.Now::class.java, alert).chance.clearSky)
        assertNull(FakeServer(mapOf(clouds(0.0))).check(oslo, ready, evening))
        val old = evening - Duration.ofHours(5)
        assertNull(FakeServer(mapOf(ovation(60, old), clouds(0.0))).check(oslo, ready, evening))
    }

    @Test
    fun `missing clouds are asked for only once, as a check has no time to wait twice`() = runTest {
        val server = FakeServer(mapOf(ovation(5), kp(6.0)))
        assertInstanceOf(SkyAlert.Tonight::class.java, server.check(oslo, AlertHistory(), evening))
        assertEquals(1, server.requests.count { it.startsWith(CLOUDS_URL) }, "${server.requests}")
    }

    /**
     * In virtual time that passes only while [server] leaves all requests hanging, not while OkHttp fetches an answer.
     * The aurora map stops hanging at [mapAt]. Null also if the check takes longer than the 35 s it has after the
     * longest wait for the network.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.checkHanging(
        server: FakeServer,
        history: AlertHistory = AlertHistory(),
        mapAt: kotlin.time.Duration = INFINITE,
    ): SkyAlert? {
        val check = async {
            withTimeoutOrNull(35.seconds) {
                SkyWatch(server.repository(), testScheduler.timeSource).check(oslo, history, evening)
            }
        }
        while (!check.isCompleted) {
            runCurrent()
            if (currentTime.milliseconds >= mapAt) server.hanging -= Feeds.ovation.url
            if (server.isHanging) advanceTimeBy(1.seconds) else Thread.sleep(1)
        }
        return check.getCompleted()
    }

    @Test
    fun `clouds that never arrive leave time for both alerts`() = runTest(timeout = 10.seconds) {
        val hanging = listOf(CLOUDS_URL)
        val quiet = checkHanging(FakeServer(mapOf(ovation(5), kp(6.0)), hanging))
        assertInstanceOf(SkyAlert.Tonight::class.java, quiet)
        assertInstanceOf(SkyAlert.Now::class.java, checkHanging(FakeServer(mapOf(ovation(60)), hanging)))
    }

    @Test
    fun `an aurora map that never arrives leaves time for the outlook`() = runTest(timeout = 10.seconds) {
        val clear = checkHanging(FakeServer(mapOf(clouds(0.0), kp(6.0)), listOf(Feeds.ovation.url)))
        assertInstanceOf(SkyAlert.Tonight::class.java, clear)
    }

    @Test
    fun `neither clouds nor an aurora map arriving leaves time for the outlook`() = runTest(timeout = 10.seconds) {
        val unknown = checkHanging(FakeServer(mapOf(kp(6.0)), listOf(CLOUDS_URL, Feeds.ovation.url)))
        assertInstanceOf(SkyAlert.Tonight::class.java, unknown)
    }

    @Test
    fun `the Kp forecasts don't get stuck behind a slow aurora map`() = runTest(timeout = 10.seconds) {
        val hanging = listOf(CLOUDS_URL, Feeds.ovation.url)
        val newest = checkHanging(FakeServer(mapOf(kp(6.0)), hanging, inOrder = true))
        assertInstanceOf(SkyAlert.Tonight::class.java, newest)
        val both = mapOf(kpWithoutThe30th(before = 2.0), previousForecast)
        val previous = checkHanging(FakeServer(both, hanging, inOrder = true))
        assertEquals(7.0, assertInstanceOf(SkyAlert.Tonight::class.java, previous).best.kp)
    }

    @Test
    fun `a late aurora map still counts if the outlook is nothing to announce`() = runTest(timeout = 10.seconds) {
        val server = FakeServer(mapOf(ovation(60), kp(1.0)), listOf(CLOUDS_URL, Feeds.ovation.url))
        assertInstanceOf(SkyAlert.Now::class.java, checkHanging(server, mapAt = 28.seconds))
    }

    @Test
    fun `a late aurora map doesn't wait for a Kp forecast that never arrives`() = runTest(timeout = 10.seconds) {
        val server = FakeServer(mapOf(ovation(60)), listOf(CLOUDS_URL, Feeds.ovation.url, Feeds.kp.url))
        assertInstanceOf(SkyAlert.Now::class.java, checkHanging(server, mapAt = 28.seconds))
    }

    @Test
    fun `a promising night waits for an aurora map that takes a while`() = runTest(timeout = 10.seconds) {
        val server = FakeServer(mapOf(ovation(60), kp(6.0), clouds(0.0)), listOf(Feeds.ovation.url))
        assertInstanceOf(SkyAlert.Now::class.java, checkHanging(server, mapAt = 24.seconds))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the aurora map gets all the time there is if no outlook is due`() = runTest(timeout = 10.seconds) {
        assertNull(checkHanging(FakeServer(mapOf(clouds(0.0)), listOf(Feeds.ovation.url)), ready))
        assertEquals(35_000, currentTime)
    }

    @Test
    fun `a previous forecast that never arrives doesn't cost the outlook`() = runTest(timeout = 10.seconds) {
        val answers = mapOf(ovation(5), kpWithoutThe30th(before = 6.0), clouds(0.0))
        val alert = checkHanging(FakeServer(answers, listOf(Feeds.kpBulletin.url)))
        assertInstanceOf(SkyAlert.Tonight::class.java, alert)
    }

    @Test
    fun `the night ahead is announced once, in the afternoon, at its best hour`() = runTest {
        val server = FakeServer(mapOf(kp(6.0), clouds(0.0)))
        val alert = server.check(oslo, AlertHistory(), afternoon)
        val tonight = assertInstanceOf(SkyAlert.Tonight::class.java, alert)
        assertTrue(tonight.best.time > afternoon)
        val announced = AlertHistory().after(tonight, oslo.place!!.point, afternoon)
        assertNull(server.check(oslo, announced, afternoon), "repeated")
        assertNull(server.check(oslo, AlertHistory(), noon), "too early")
        assertNull(FakeServer(mapOf(kp(1.0), clouds(0.0))).check(oslo, AlertHistory(), afternoon), "quiet")
        assertNull(FakeServer(mapOf(kp(6.0), clouds(100.0))).check(oslo, AlertHistory(), afternoon), "cloudy")
    }

    /** As NOAA has it around midnight UTC: nothing between the 29th, here with a Kp of [before], and the 31st. */
    private fun kpWithoutThe30th(before: Double) = Feeds.kp.url to
        listOf("29T18" to before, "29T21" to before, "31T00" to 1.0, "31T03" to 1.0)
            .joinToString(",", "[", "]") { (time, kp) -> """{"time_tag": "2026-12-$time:00:00", "kp": $kp}""" }

    /** Issued on the 29th at 12:30 UTC, with a storm on the 30th from 03:00 to 06:00. */
    private val previousForecast = Feeds.kpBulletin.url to resource("3-day-forecast.txt")
        .replace("03-06UT       3.67         1.33", "03-06UT       3.67         7.00 (G3)")

    private suspend fun assertStormAnnounced(config: AppConfig, now: String) {
        val server = FakeServer(mapOf(kpWithoutThe30th(before = 2.0), previousForecast, clouds(0.0)))
        val alert = server.check(config, AlertHistory(), Instant.parse(now))
        val best = assertInstanceOf(SkyAlert.Tonight::class.java, alert).best
        assertEquals(7.0, best.kp, "$best")
    }

    @Test
    fun `a night that the newest forecast lacks is announced from the previous one`() = runTest {
        // It is late afternoon there.
        val yellowknife = AppConfig(place = Place("Yellowknife", GeoPoint(62.45, -114.37)))
        assertStormAnnounced(yellowknife, "2026-12-30T00:10:00Z")
    }

    @Test
    fun `a night that the newest forecast has only the start of is judged as a whole`() = runTest {
        assertStormAnnounced(oslo.copy(tonightUntil = 18), "2026-12-29T22:30:00Z")
    }

    @Test
    fun `the previous forecast is asked for only to fill a gap, and can be done without`() = runTest {
        fun FakeServer.bulletins() = requests.count { it == Feeds.kpBulletin.url }
        val complete = FakeServer(mapOf(kp(6.0), previousForecast, clouds(0.0)))
        assertInstanceOf(SkyAlert.Tonight::class.java, complete.check(oslo, AlertHistory(), afternoon))
        assertEquals(0, complete.bulletins())

        val unavailable = FakeServer(mapOf(kpWithoutThe30th(before = 6.0), clouds(0.0)))
        assertInstanceOf(SkyAlert.Tonight::class.java, unavailable.check(oslo, AlertHistory(), evening))
        assertEquals(1, unavailable.bulletins())
    }

    @Test
    fun `the night ahead is announced only in the user's window, in solar time at the place`() {
        // Solar noon is at 11:17 UTC in Oslo and at 22:00 in Anchorage.
        val anchorage = Place("Anchorage", GeoPoint(61.22, -149.9))
        fun wants(config: AppConfig, time: String) =
            wantsTonight(config.place!!.point, config, AlertHistory(), Instant.parse(time))
        val evening = oslo.copy(tonightFrom = 6, tonightUntil = 8)
        assertFalse(wants(evening, "2026-12-29T17:10:00Z"))
        assertTrue(wants(evening, "2026-12-29T17:20:00Z"))
        assertTrue(wants(evening, "2026-12-29T19:10:00Z"))
        assertFalse(wants(evening, "2026-12-29T19:20:00Z"))
        assertFalse(wants(evening.copy(place = anchorage), "2026-12-29T17:20:00Z"))
        assertTrue(wants(evening.copy(place = anchorage), "2026-12-30T04:10:00Z"))

        val late = oslo.copy(tonightFrom = 0, tonightUntil = 18)
        assertTrue(wants(late, "2026-12-29T11:20:00Z"), "from noon")
        assertTrue(wants(late, "2026-12-30T05:10:00Z"), "until the morning after")
        assertFalse(wants(late, "2026-12-30T05:20:00Z"))

        val next = nextCheck(evening.copy(notifyNow = false), AlertHistory(), noon)!!
        assertTrue(next in Instant.parse("2026-12-29T17:16:00Z")..Instant.parse("2026-12-29T17:30:00Z"), "$next")
    }

    @Test
    fun `notifications for one place don't silence another`() = runTest {
        val here = oslo.place!!.point
        val there = GeoPoint(60.13, 13.01)
        val moved = oslo.copy(place = Place("Torsby", there))
        val aurora = FakeServer(mapOf(ovation(60), clouds(0.0)))
        val now = AlertHistory().after(aurora.check(oslo, ready, evening)!!, here, evening)
        assertNull(aurora.check(oslo, now, evening))
        val nowThere = assertInstanceOf(SkyAlert.Now::class.java, aurora.check(moved, now, evening))

        val outlook = FakeServer(mapOf(kp(6.0), clouds(0.0)))
        val tonight = AlertHistory().after(outlook.check(oslo, AlertHistory(), afternoon)!!, here, afternoon)
        assertInstanceOf(SkyAlert.Tonight::class.java, outlook.check(moved, tonight, afternoon))
        val fromOldVersion = tonight.copy(place = null)
        assertInstanceOf(SkyAlert.Tonight::class.java, outlook.check(moved, fromOldVersion, afternoon))

        val both = tonight.after(nowThere, there, evening)
        assertNull(both.tonight, "the night was announced for the other place only")
        assertNull(aurora.check(moved, both, evening), "repeated")
    }

    @Test
    fun `after an aurora, the outlook for the same night is old news`() = runTest {
        val server = FakeServer(mapOf(ovation(60), kp(6.0), clouds(0.0)))
        val alert = assertInstanceOf(SkyAlert.Now::class.java, server.check(oslo, AlertHistory(), evening))
        val history = AlertHistory().after(alert, oslo.place!!.point, evening)
        assertNull(server.check(oslo, history, evening + Duration.ofMinutes(10)), "same night")

        val lastNight = AlertHistory(Instant.parse("2026-12-29T04:00:00Z").epochSecond, place = oslo.place.point)
        assertInstanceOf(SkyAlert.Tonight::class.java, server.check(oslo, lastNight, afternoon), "next night")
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
    fun `the next check is when there is something to look for`() {
        assertEquals(evening + Duration.ofMinutes(10), nextCheck(oslo, ready, evening), "all the time in the dark")
        assertEquals(
            evening + SETTLING_TIME,
            nextCheck(oslo, ready, evening, SETTLING_TIME),
            "soon after a change in the dark",
        )
        assertTrue(nextCheck(oslo, ready, noon, SETTLING_TIME)!! > noon + Duration.ofHours(1), "no use by day")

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
}
