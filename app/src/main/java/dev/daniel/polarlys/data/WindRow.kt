package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.SolarWind
import dev.daniel.polarlys.sky.WindSample
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A row of NOAA's table of the propagated solar wind. Null for the first one, which holds the column names, and for
 * incomplete ones. Converts each row as it is read: a week of minutes would otherwise be 120,000 objects.
 */
internal object WindRow : KSerializer<WindSample?> {
    private val COLUMNS = listOf(
        "time_tag", "speed", "density", "temperature", "bx", "by", "bz", "bt", "vx", "vy", "vz", "propagated_time_tag",
    )

    /** The others may be missing. */
    private val NEEDED = listOf("time_tag", "speed", "density", "by", "bz", "bt", "propagated_time_tag")

    override val descriptor: SerialDescriptor = JsonArray.serializer().descriptor

    override fun serialize(encoder: Encoder, value: WindSample?): Unit =
        throw SerializationException("The app only reads solar wind data")

    override fun deserialize(decoder: Decoder): WindSample? {
        val row = (decoder as JsonDecoder).decodeJsonElement() as? JsonArray
        if (row?.size != COLUMNS.size) throw SerializationException("Solar wind table has other columns")
        val cells = COLUMNS.zip(row) { column, cell -> column to (cell as? JsonPrimitive)?.contentOrNull }.toMap()
        val isHeader = cells["time_tag"] == "time_tag"
        if (isHeader && cells.any { (column, name) -> name != column }) {
            throw SerializationException("Solar wind table has other columns")
        }
        return if (isHeader || NEEDED.any { cells[it] == null }) null else sample(cells)
    }

    private fun sample(cells: Map<String, String?>): WindSample {
        fun text(column: String) = cells.getValue(column).orEmpty()
        fun number(column: String) =
            text(column).toDoubleOrNull() ?: throw SerializationException("Solar wind $column is not a number")
        return WindSample(
            measuredAt = Feeds.parseUtc(text("time_tag")),
            arrivesAt = Feeds.parseUtc(text("propagated_time_tag")),
            wind = SolarWind(number("speed"), number("density"), by = number("by"), bz = number("bz")),
            bt = number("bt"),
        )
    }
}
