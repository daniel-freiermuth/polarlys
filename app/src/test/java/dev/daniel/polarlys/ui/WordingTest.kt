package dev.daniel.polarlys.ui

import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.AuroraView
import dev.daniel.polarlys.data.Loaded
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.time.Instant

class WordingTest {
    @Test
    fun `directions wrap around at north`() {
        fun direction(bearing: Double) = AuroraView(0.5, elevation = 10.0, bearing).toUiText().args.single()
        assertEquals(UiText(R.string.direction_north), direction(359.0))
        assertEquals(UiText(R.string.direction_north), direction(22.0))
        assertEquals(UiText(R.string.direction_northeast), direction(23.0))
        assertEquals(UiText(R.string.direction_northwest), direction(337.0))
        assertEquals(UiText(R.string.direction_south), direction(180.0))
    }

    @Test
    fun `a missing outlook is put down to a bright night only when the night is bright`() {
        val tromso = GeoPoint(69.65, 18.96)
        val noDarkness = UiText(R.string.night_no_darkness)
        val noForecast = UiText(R.string.data_empty)
        assertEquals(noForecast, noOutlookWording(tromso, Instant.parse("2026-12-29T19:20:00Z")), "winter evening")
        assertEquals(noForecast, noOutlookWording(tromso, Instant.parse("2026-12-29T09:38:00Z")), "winter morning")
        assertEquals(noDarkness, noOutlookWording(tromso, Instant.parse("2026-06-21T19:20:00Z")), "midsummer")
    }

    @Test
    fun `a cloud forecast that says nothing about now is unknown, not loading`() {
        val now = Instant.parse("2026-12-30T20:00:00Z")
        val overcast = CloudCover(now, total = 1.0, low = 1.0, medium = 0.0, high = 0.0)
        fun ready(vararg steps: CloudCover, staleReason: UiText? = null) =
            Load.Ready(Loaded(steps.toList(), now, staleBecause = null), staleReason)

        val blocked = UiText(R.string.error_http, 403)
        val ranOut = overcast.copy(time = now - Duration.ofHours(4))
        assertEquals(UiText(R.string.sky_unknown, blocked), skyWording(ready(ranOut, staleReason = blocked), now))
        val noValues = UiText(R.string.sky_unknown, UiText(R.string.data_empty))
        assertEquals(noValues, skyWording(ready(), now), "no step has clouds")
        assertEquals(noValues, skyWording(ready(ranOut), now), "ran out without an error")

        assertEquals(UiText(R.string.sky_overcast), skyWording(ready(overcast, staleReason = blocked), now))
        assertEquals(UiText(R.string.sky_unknown, blocked), skyWording(Load.Failed(blocked), now))
        assertEquals(UiText(R.string.sky_loading), skyWording(Load.Loading, now))
    }

    @Test
    fun `coordinates may have a decimal comma but must be on Earth`() {
        assertEquals(49.44, parseDegrees(" 49,44 ", GeoPoint.POLE))
        assertEquals(-93.27, parseDegrees("-93.27", GeoPoint.HALF_CIRCLE))
        for (text in listOf("", "north", "90.1", "-91", "NaN", "1.234,5")) assertNull(parseDegrees(text, GeoPoint.POLE))
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `the map shows places where they are`(southern: Boolean) {
        val sign = if (southern) -1 else 1
        val projection = PolarProjection(southern, bottomLongitude = 10.0)
        for (place in listOf(GeoPoint(sign * 49.4, 7.8), GeoPoint(sign * 80.0, -150.0), GeoPoint(sign * 31.0, 100.0))) {
            val at = assertNotNull(projection.toMap(place)).let { projection.toMap(place)!! }
            val back = projection.toPlace(at.x.toDouble(), at.y.toDouble())!!
            assertEquals(0.0, place.distanceTo(back), 0.01)
        }
        // East is to the right of the bottom in the north, to the left in the south.
        assertEquals(!southern, projection.toMap(GeoPoint(sign * 50.0, 40.0))!!.x > 0)
        assertNull(projection.toMap(GeoPoint(sign * -50.0, 10.0)))
        assertNull(projection.toPlace(0.9, 0.9))
    }
}
