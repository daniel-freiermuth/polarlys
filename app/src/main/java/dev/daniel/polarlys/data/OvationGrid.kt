@file:OptIn(ExperimentalSerializationApi::class) // Custom descriptors; stable in practice since 1.0.

package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.SIGHT_RADIUS
import dev.daniel.polarlys.sky.auroraElevation
import dev.daniel.polarlys.sky.sightWeight
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.listSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.floor

private const val LONGITUDES = 360
private const val SOUTH_POLE = 90
private const val LATITUDES = 2 * SOUTH_POLE + 1
private const val PERCENT = 100.0

/**
 * NOAA's OVATION nowcast: the probability, in percent, of a visible aurora overhead for every degree of latitude
 * and longitude. It is computed from the solar wind measured in front of Earth, so it looks as far ahead as the
 * wind takes to arrive: 30 to 90 minutes.
 */
@Serializable
class OvationGrid(
    @SerialName("Observation Time") @Serializable(UtcSerializer::class) val observedAt: Instant,
    @SerialName("Forecast Time") @Serializable(UtcSerializer::class) val validAt: Instant,
    @Serializable(CellsSerializer::class) private val coordinates: ByteArray,
) {
    /** Percent at whole degrees; [longitude] may be any value, [latitude] is from -90 to 90. */
    fun percentAt(latitude: Int, longitude: Int): Int =
        coordinates[longitude.mod(LONGITUDES) * LATITUDES + latitude + SOUTH_POLE].toInt()

    /** Percent between grid points, interpolated. */
    fun percentAt(latitude: Double, longitude: Double): Double {
        val south = floor(latitude).toInt().coerceIn(-SOUTH_POLE, SOUTH_POLE - 1)
        val west = floor(longitude).toInt()
        val up = latitude - south
        val right = longitude - west
        val lower = percentAt(south, west) * (1 - right) + percentAt(south, west + 1) * right
        val upper = percentAt(south + 1, west) * (1 - right) + percentAt(south + 1, west + 1) * right
        return lower * (1 - up) + upper * up
    }

    /** The best aurora that can be seen from [place], wherever in its sky that is; the highest of equally good ones. */
    fun viewFrom(place: GeoPoint): AuroraView {
        val overhead = percentAt(place.latitude, place.longitude)
        var best = AuroraView(overhead / PERCENT, GeoPoint.POLE, bearing = 0.0)
        val south = ceil(place.latitude - SIGHT_RADIUS).toInt().coerceAtLeast(-SOUTH_POLE)
        val north = floor(place.latitude + SIGHT_RADIUS).toInt().coerceAtMost(SOUTH_POLE)
        for (latitude in south..north) {
            for (longitude in 0 until LONGITUDES) {
                val probability = percentAt(latitude, longitude) / PERCENT
                // Distance only lowers it, so most cells need no trigonometry.
                if (probability == 0.0 || probability < best.probability) continue
                val cell = GeoPoint(latitude.toDouble(), longitude.toDouble())
                val distance = place.distanceTo(cell)
                val visible = probability * sightWeight(distance)
                val elevation = auroraElevation(distance)
                // Ties are common: the grid has whole percents, and all cells high enough count fully.
                if (visible > best.probability || (visible == best.probability && elevation > best.elevation)) {
                    best = AuroraView(visible, elevation, place.bearingTo(cell))
                }
            }
        }
        return best
    }

    /** Reads times along with the rest, so that an unreadable one fails the download, not whoever asks for it. */
    private object UtcSerializer : KSerializer<Instant> {
        override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Utc", PrimitiveKind.STRING)

        override fun serialize(encoder: Encoder, value: Instant): Unit =
            throw SerializationException("The app only reads OVATION data")

        override fun deserialize(decoder: Decoder): Instant = Feeds.parseUtc(decoder.decodeString())
    }

    /** Reads `[[longitude, latitude, percent], …]` into one byte per cell: as lists it would be 65,000 objects. */
    private object CellsSerializer : KSerializer<ByteArray> {
        override val descriptor: SerialDescriptor = listSerialDescriptor(listSerialDescriptor<Int>())

        override fun serialize(encoder: Encoder, value: ByteArray): Unit =
            throw SerializationException("The app only reads OVATION data")

        override fun deserialize(decoder: Decoder): ByteArray {
            val cells = ByteArray(LONGITUDES * LATITUDES)
            val cell = CellReader(cells)
            val list = decoder.beginStructure(descriptor)
            while (true) {
                val index = list.decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                list.decodeSerializableElement(descriptor, index, cell)
            }
            list.endStructure(descriptor)
            return cells
        }
    }

    private class CellReader(private val cells: ByteArray) : DeserializationStrategy<Unit> {
        override val descriptor: SerialDescriptor = listSerialDescriptor(Int.serializer().descriptor)

        override fun deserialize(decoder: Decoder) {
            val list = decoder.beginStructure(descriptor)
            val longitude = list.next(LONGITUDES - 1)
            val latitude = list.next(SOUTH_POLE, from = -SOUTH_POLE)
            val percent = list.next(PERCENT.toInt())
            if (list.decodeElementIndex(descriptor) != CompositeDecoder.DECODE_DONE) {
                throw SerializationException("OVATION cell has more than three values")
            }
            list.endStructure(descriptor)
            cells[longitude * LATITUDES + latitude + SOUTH_POLE] = percent.toByte()
        }

        private fun CompositeDecoder.next(max: Int, from: Int = 0): Int {
            val index = decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) throw SerializationException("OVATION cell is incomplete")
            val value = decodeIntElement(descriptor, index)
            if (value !in from..max) throw SerializationException("OVATION value $value is not in $from..$max")
            return value
        }
    }
}

/** An aurora in the sky of some place. */
data class AuroraView(
    /** From 0 to 1, with its height above the horizon already taken into account. */
    val probability: Double,
    /** Degrees above the horizon; 90 is overhead. */
    val elevation: Double,
    /** Compass direction to look in; meaningless when [isOverhead]. */
    val bearing: Double,
) {
    val isOverhead get() = elevation >= OVERHEAD

    private companion object {
        const val OVERHEAD = 60.0
    }
}
