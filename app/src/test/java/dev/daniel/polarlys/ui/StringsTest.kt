package dev.daniel.polarlys.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

class StringsTest {
    /** A text decoded with the wrong charset shows up as pairs like "Â " or "Ã¼"; lint doesn't notice. */
    @Test
    fun `no translation is garbled`() {
        val files = File("src/main/res").walk().filter { it.name == "strings.xml" }.toList()
        assertEquals(6, files.size)
        val garbled = Regex("[\u00C2\u00C3\u00E2][\u0080-\u00BF]|\uFFFD")
        val found = files.flatMap { file -> file.readLines().filter { garbled.containsMatchIn(it) } }
        assertEquals(emptyList<String>(), found)
    }
}
