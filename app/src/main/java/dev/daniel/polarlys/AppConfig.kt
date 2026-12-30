package dev.daniel.polarlys

import android.content.Context
import android.util.Log
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import dev.daniel.polarlys.sky.GeoPoint
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import java.io.InputStream
import java.io.OutputStream

/** Server responses and stored settings. Unknown keys are skipped, so newer servers and versions stay readable. */
internal val WireJson = Json { ignoreUnknownKeys = true }

/** Where the user watches the sky. */
@Serializable
data class Place(val name: String, val point: GeoPoint)

/** What the user set up. */
@Serializable
data class AppConfig(
    val place: Place? = null,
    /** Notify when an aurora may be visible within the hour. */
    val notifyNow: Boolean = true,
    /** Notify when the night ahead looks good. */
    val notifyTonight: Boolean = true,
    /**
     * From when on to announce the night, in hours after solar noon at [place]. By default, late enough for a good
     * forecast and early enough to make plans.
     */
    val tonightFrom: Int = 3,
    /** Until when, likewise, and later than [tonightFrom]. */
    val tonightUntil: Int = 12,
    val sensitivity: Sensitivity = Sensitivity.Balanced,
    /** The user's own choice of [minimumPercent], if none of [Sensitivity] fits. */
    val ownPercent: Int? = null,
) {
    /** The least [dev.daniel.polarlys.sky.Chance.total] worth a notification, in percent. */
    val minimumPercent: Int get() = ownPercent ?: sensitivity.percent
}

/** Common choices of [AppConfig.minimumPercent]. */
@Serializable
enum class Sensitivity(val percent: Int) {
    Eager(percent = 10),
    Balanced(percent = 25),
    Picky(percent = 50),
}

/** What was last notified about, so nothing is repeated. Kept apart from [AppConfig]: it is not a setting. */
@Serializable
data class AlertHistory(
    /** Epoch seconds of the last notification of an aurora now. */
    val nowAt: Long? = null,
    /** Epoch day of the last night announced. */
    val tonight: Long? = null,
    /**
     * Where both were. Null before the first notification, and in the files of versions up to 0.3.0: they may have
     * been about any place, and one notification too many beats missing an aurora.
     */
    val place: GeoPoint? = null,
) {
    /** What counts at [place]: an aurora somewhere else is no reason to stay silent here. */
    fun at(place: GeoPoint): AlertHistory = if (this.place == place) this else AlertHistory()
}

/** DataStore allows a single instance per file, hence process-wide delegates. */
val Context.appConfig: DataStore<AppConfig> by jsonStore("config.json", serializer<AppConfig>(), AppConfig())
val Context.alertHistory: DataStore<AlertHistory> by
    jsonStore("alerts.json", serializer<AlertHistory>(), AlertHistory())

private fun <T> jsonStore(fileName: String, format: KSerializer<T>, default: T) = dataStore(
    fileName = fileName,
    serializer = JsonSerializer(format, default),
    // Starting over beats crashing on every start.
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        Log.w("AppConfig", "$fileName is unreadable, starting over", e)
        default
    },
)

internal class JsonSerializer<T>(private val format: KSerializer<T>, override val defaultValue: T) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T = try {
        WireJson.decodeFromString(format, input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Not the expected JSON", e)
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(WireJson.encodeToString(format, t).encodeToByteArray())
    }
}
