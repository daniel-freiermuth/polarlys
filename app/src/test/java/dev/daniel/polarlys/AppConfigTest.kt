package dev.daniel.polarlys

import androidx.datastore.core.CorruptionException
import dev.daniel.polarlys.sky.GeoPoint
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream

class AppConfigTest {
    private val serializer = JsonSerializer(AppConfig.serializer(), AppConfig())

    private suspend fun read(json: String) = serializer.readFrom(json.byteInputStream())

    @Test
    fun `settings survive a restart`() = runTest {
        val config = AppConfig(
            place = Place("Hütte", GeoPoint(-45.87, 170.5)),
            notifyNow = false,
            tonightFrom = 6,
            tonightUntil = 9,
            sensitivity = Sensitivity.Picky,
            ownPercent = 35,
        )
        val file = ByteArrayOutputStream().also { serializer.writeTo(config, it) }.toByteArray()
        assertEquals(config, serializer.readFrom(file.inputStream()))
    }

    @Test
    fun `settings of other versions are readable, garbage is reported as corrupt`() = runTest {
        assertEquals(AppConfig(notifyTonight = false), read("""{"notifyTonight": false, "fromTheFuture": 1}"""))
        // Version 0.1.0 had limits for the raw data.
        val old = read("""{"sensitivity": "Picky", "thresholds": {"minKp": null, "maxBz": -8}}""")
        assertEquals(AppConfig(sensitivity = Sensitivity.Picky), old)
        assertEquals(50, old.minimumPercent)
        assertThrows<CorruptionException> { read("") }
        assertThrows<CorruptionException> { read("""{"sensitivity": "Unknown"}""") }
    }
}
