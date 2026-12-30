package dev.daniel.polarlys.ui

import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.AuroraView
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.KpPeriod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
    fun `the map's time bar runs from the nowcast to the end of the Kp forecast`() {
        val nowcast = Instant.parse("2026-12-30T01:35:00Z")
        val periods = listOf(
            KpPeriod(Instant.parse("2026-12-30T00:00:00Z"), 4.0),
            KpPeriod(Instant.parse("2026-12-30T03:00:00Z"), 2.0),
        )
        val stops = ovalStops(nowcast, periods)
        assertEquals(OvalStop(nowcast, kp = null), stops.first())
        assertEquals(listOf(4.0, 2.0, 2.0, 2.0), stops.drop(1).map { it.kp })
        assertEquals(Instant.parse("2026-12-30T02:00:00Z"), stops[1].time)
        assertEquals(Instant.parse("2026-12-30T05:00:00Z"), stops.last().time)
        assertEquals(1, ovalStops(nowcast, emptyList()).size, "no forecast")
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
