package dev.daniel.polarlys.ui

import dev.daniel.polarlys.Place
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.leastNeededKp
import dev.daniel.polarlys.sky.magneticLatitude
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.Locale

class StringsTest {
    private val files = File("src/main/res").walk().filter { it.name == "strings.xml" }.toList()

    /** A text decoded with the wrong charset shows up as pairs like "Â " or "Ã¼"; lint doesn't notice. */
    @Test
    fun `no translation is garbled`() {
        assertEquals(6, files.size)
        val garbled = Regex("[\u00C2\u00C3\u00E2][\u0080-\u00BF]|\uFFFD")
        val found = files.flatMap { file -> file.readLines().filter { garbled.containsMatchIn(it) } }
        assertEquals(emptyList<String>(), found)
    }

    /** Rounded up, they said Kp 3 for Oslo, where the line goes down to 2.1. */
    @Test
    fun `the texts on the Kp a place needs name the lowest point of the forecast's dashed line`() {
        val start = Instant.parse("2026-12-30T00:00:00Z")
        val places = mapOf(
            Place("Oslo", GeoPoint(59.91, 10.75)) to listOf("kp_needed", "place_kp"),
            Place("McMurdo", GeoPoint(-77.85, 166.67)) to listOf("kp_needed_polar", "place_kp_polar"),
        )
        for ((place, names) in places) {
            val lowest = neededKp(place, start, start + Duration.ofDays(3), Duration.ofMinutes(15)).minOf { it.value }
            val expected = "Kp %.1f".format(Locale.ROOT, lowest)
            val least = leastNeededKp(magneticLatitude(place.point))!!
            assertEquals("kp_needed" in names, least.atMidnight, place.name)
            for (file in files) {
                for (name in names) {
                    val text = Regex("""<string name="$name">(.*)</string>""").find(file.readText())!!.groupValues[1]
                    val shown = text.format(Locale.ROOT, least.kp)
                    assertTrue(expected in shown, "$expected in ${file.parent}: $shown")
                }
            }
        }
    }
}
