package dev.daniel.polarlys.ui

import dev.daniel.polarlys.data.Loaded
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

class SkyDataTest {
    private val now = Instant.parse("2026-12-30T20:00:00Z")
    private val oslo = GeoPoint(59.91, 10.75)
    private val overcast = Load.Ready(
        Loaded(listOf(CloudCover(now, total = 1.0, low = 1.0, medium = 0.0, high = 0.0)), now, staleBecause = null),
    )
    private val sky = SkyData(now).forPlace(oslo).copy(clouds = overcast)

    /** As when the user returns to the app or rotates the screen. */
    @Test
    fun `the clouds stay while the place does`() {
        assertEquals(overcast, sky.forPlace(oslo.copy()).clouds)
    }

    @Test
    fun `the clouds of another place are dropped`() {
        val tromso = GeoPoint(69.65, 18.96)
        assertEquals(Load.Loading, SkyData(now).forPlace(oslo).clouds, "the first place")
        assertEquals(Load.Loading, sky.forPlace(tromso).clouds)
        assertEquals(Load.Loading, sky.forPlace(tromso).forPlace(oslo).clouds, "and back")
        assertNull(sky.forPlace(null).clouds)
    }
}
