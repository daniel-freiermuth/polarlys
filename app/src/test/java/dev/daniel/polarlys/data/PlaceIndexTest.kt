package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Locale

/** Searches the list the app ships. */
class PlaceIndexTest {

    private val index = PlaceIndex(File("src/main/res/raw/places.txt").readBytes())

    private fun search(query: String, locale: Locale = Locale.ENGLISH) = index.search(query, locale)

    private fun first(query: String) = search(query).first().let { it.name to it.countryCode }

    @Test
    fun `finds places whatever the accents and case`() {
        assertEquals("Tromsø" to "NO", first("tromso"))
        assertEquals("Tromsø" to "NO", first("TROMSØ"))
        assertEquals("Reykjavík" to "IS", first("reykjavik"))
        assertEquals("Kilpisjärvi" to "FI", first("Kilpisjarvi"))
        assertEquals("Kaiserslautern" to "DE", first(" kaisersl"))
        assertEquals(GeoPoint(68.35, 18.83), search("Abisko").first().point)
    }

    @Test
    fun `shows the name that was searched for`() {
        assertEquals("Kopenhagen" to "DK", first("Kopenhagen"))
        assertEquals("København" to "DK", first("københ"))
        assertEquals("München" to "DE", first("mün"))
        assertEquals(
            "Giron" to "SE",
            search("giron").first { it.countryCode == "SE" }.let { it.name to it.countryCode },
        )
    }

    @Test
    fun `puts whole names before longer ones and large places before small ones`() {
        assertEquals("Bergen" to "NO", first("bergen"))
        val london = search("London")
        assertEquals(listOf("GB", "CA"), london.take(2).map { it.countryCode })
    }

    @Test
    fun `finds later words of a name`() {
        assertTrue(search("ålesund").any { it.name == "Ny-Ålesund" })
    }

    @Test
    fun `narrows down by region or country in the user's language`() {
        assertEquals("Alaska", search("Nome, Alaska").first().region)
        assertEquals("CA", search("London, Kanada", Locale.GERMAN).first().countryCode)
        assertEquals(emptyList<FoundPlace>(), search("Nome, Sweden"))
    }

    @Test
    fun `finds nothing for too little or unknown text`() {
        listOf("", " ", "a", ",", ", Norway", "ø", "|", "\t\t", "北京", "qqqqqq").forEach { query ->
            assertEquals(emptyList<FoundPlace>(), search(query), "query '$query'")
        }
    }

    @Test
    fun `every line is complete`() {
        File("src/main/res/raw/places.txt").forEachLine { line ->
            val columns = line.split('\t')
            assertEquals(6, columns.size, line)
            assertEquals(columns[0].split('|').size, columns[1].split('|').size, line)
            assertTrue(columns[4].toDouble() in -90.0..90.0 && columns[5].toDouble() in -180.0..180.0, line)
        }
    }
}
