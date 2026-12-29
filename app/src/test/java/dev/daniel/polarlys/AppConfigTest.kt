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
            sensitivity = Sensitivity.Picky,
            thresholds = Thresholds(minKp = null, maxBz = -8),
        )
        val file = ByteArrayOutputStream().also { serializer.writeTo(config, it) }.toByteArray()
        assertEquals(config, serializer.readFrom(file.inputStream()))
    }

    @Test
    fun `settings of other versions are readable, garbage is reported as corrupt`() = runTest {
        assertEquals(AppConfig(notifyTonight = false), read("""{"notifyTonight": false, "fromTheFuture": 1}"""))
        assertThrows<CorruptionException> { read("") }
        assertThrows<CorruptionException> { read("""{"sensitivity": "Unknown"}""") }
    }
}
