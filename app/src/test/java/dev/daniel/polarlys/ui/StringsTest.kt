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

    /** Rounded up, it said Kp 3 for Oslo, below a line that goes down to 2.1. */
    @Test
    fun `the text below the Kp forecast names the lowest point of its dashed line`() {
        val start = Instant.parse("2026-12-30T00:00:00Z")
        val places = mapOf(
            "kp_needed" to Place("Oslo", GeoPoint(59.91, 10.75)),
            "kp_needed_polar" to Place("McMurdo", GeoPoint(-77.85, 166.67)),
        )
        for ((name, place) in places) {
            val lowest = neededKp(place, start, start + Duration.ofDays(3), Duration.ofMinutes(15)).minOf { it.value }
            val expected = "Kp %.1f".format(Locale.ROOT, lowest)
            val least = leastNeededKp(magneticLatitude(place.point))!!
            assertEquals(name == "kp_needed", least.atMidnight, place.name)
            for (file in files) {
                val text = Regex("""<string name="$name">(.*)</string>""").find(file.readText())!!.groupValues[1]
                val shown = text.format(Locale.ROOT, least.kp)
                assertTrue(expected in shown, "$expected in ${file.parent}: $shown")
            }
        }
    }
}
