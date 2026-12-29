package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.KpPeriod
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.Instant
import java.util.Locale

/** One JSON document of a data provider: where it is, how to read it, and what the app makes of it. */
class Feed<Wire, T>(
    val url: String,
    val format: DeserializationStrategy<Wire>,
    val convert: (Wire) -> T,
)

/** One minute of the solar wind's magnetic field, in nanotesla. */
data class MagneticSample(val time: Instant, val bz: Double, val bt: Double)

/** One minute of the solar wind itself: speed in km/s, density in protons per cm³. */
data class PlasmaSample(val time: Instant, val speed: Double?, val density: Double?)

/** Earth's magnetic unrest at a moment; see [KpPeriod]. */
data class KpEstimate(val time: Instant, val kp: Double)

object Feeds {
    private const val SWPC = "https://services.swpc.noaa.gov"

    val ovation: Feed<*, OvationGrid> = Feed("$SWPC/json/ovation_aurora_latest.json", OvationGrid.serializer()) { it }

    /** The past week as measured, the current period and the three days ahead as forecast. */
    val kp: Feed<*, List<KpPeriod>> =
        Feed("$SWPC/products/noaa-planetary-k-index-forecast.json", ListSerializer(KpRow.serializer())) { rows ->
            rows.map { KpPeriod(parseUtc(it.time), it.kp, predicted = it.status != "observed") }.sortedBy { it.start }
        }

    /** The Kp of right now, estimated every minute from the observatories' latest readings. */
    val currentKp: Feed<*, KpEstimate?> =
        Feed("$SWPC/json/planetary_k_index_1m.json", ListSerializer(KpMinute.serializer())) { rows ->
            rows.maxByOrNull { it.time }?.let { KpEstimate(parseUtc(it.time), it.kp) }
        }

    /** The past day, oldest first, from whichever spacecraft is NOAA's current source. */
    val magneticField: Feed<*, List<MagneticSample>> =
        Feed("$SWPC/json/rtsw/rtsw_mag_1m.json", ListSerializer(MagneticRow.serializer())) { rows ->
            rows.mapNotNull { row ->
                if (!row.active || row.bz == null || row.bt == null) return@mapNotNull null
                MagneticSample(parseUtc(row.time), row.bz, row.bt)
            }.sortedBy { it.time }
        }

    /** The past day, oldest first, from whichever spacecraft is NOAA's current source. */
    val plasma: Feed<*, List<PlasmaSample>> =
        Feed("$SWPC/json/rtsw/rtsw_wind_1m.json", ListSerializer(PlasmaRow.serializer())) { rows ->
            rows.filter { it.active && (it.speed != null || it.density != null) }
                .map { PlasmaSample(parseUtc(it.time), it.speed, it.density) }
                .sortedBy { it.time }
        }

    /** Just the latest value of [magneticField], in 60 bytes instead of 150 kB: for the background check. */
    val latestMagneticField: Feed<*, MagneticSample?> = Feed(
        "$SWPC/products/summary/solar-wind-mag-field.json",
        ListSerializer(MagneticSummary.serializer()),
    ) { rows -> rows.lastOrNull()?.let { MagneticSample(parseUtc(it.time), it.bz, it.bt) } }

    val alerts: Feed<*, List<SpaceWeatherAlert>> =
        Feed("$SWPC/products/alerts.json", ListSerializer(AlertRow.serializer())) { rows ->
            rows.map { SpaceWeatherAlert.parse(it.id, parseUtc(it.issued), it.message) }
                .sortedByDescending { it.issuedAt }
        }

    /**
     * MET Norway's forecast for [place]. Their own high-resolution model in the Nordic countries and ECMWF's
     * everywhere else.
     */
    fun clouds(place: GeoPoint): Feed<*, List<CloudCover>> = Feed(cloudsUrl(place), CloudForecast.serializer()) {
        it.properties.timeseries.mapNotNull { step -> step.toCloudCover() }
    }

    /** Two decimals (about a kilometre) are plenty for clouds, and MET Norway needn't know more. */
    private fun cloudsUrl(place: GeoPoint) = String.format(
        Locale.ROOT,
        "https://api.met.no/weatherapi/locationforecast/2.0/complete?lat=%.2f&lon=%.2f",
        place.latitude,
        place.longitude,
    )

    /** NOAA writes UTC in several ways: `2026-12-29T09:00:00`, with a trailing `Z`, or `2026-12-29 09:00:00.123`. */
    internal fun parseUtc(time: String): Instant = Instant.parse(time.replace(' ', 'T').removeSuffix("Z") + "Z")

    @Serializable
    private class KpRow(
        @SerialName("time_tag") val time: String,
        val kp: Double,
        @SerialName("observed") val status: String,
    )

    @Serializable
    private class KpMinute(
        @SerialName("time_tag") val time: String,
        @SerialName("estimated_kp") val kp: Double,
    )

    @Serializable
    private class MagneticRow(
        @SerialName("time_tag") val time: String,
        val active: Boolean,
        @SerialName("bz_gsm") val bz: Double? = null,
        val bt: Double? = null,
    )

    @Serializable
    private class MagneticSummary(
        @SerialName("time_tag") val time: String,
        @SerialName("bz_gsm") val bz: Double,
        val bt: Double,
    )

    @Serializable
    private class PlasmaRow(
        @SerialName("time_tag") val time: String,
        val active: Boolean,
        @SerialName("proton_speed") val speed: Double? = null,
        @SerialName("proton_density") val density: Double? = null,
    )

    @Serializable
    private class AlertRow(
        @SerialName("product_id") val id: String,
        @SerialName("issue_datetime") val issued: String,
        val message: String,
    )

    @Serializable
    private class CloudForecast(val properties: Properties) {
        @Serializable
        class Properties(val timeseries: List<Step>)

        @Serializable
        class Step(val time: String, val data: Data) {
            fun toCloudCover(): CloudCover? {
                val details = data.instant.details
                val total = details.total ?: return null
                // Without layers, treat everything as low cloud: rather miss a veil than promise a clear sky.
                return CloudCover(
                    time = parseUtc(time),
                    total = total / PERCENT,
                    low = (details.low ?: total) / PERCENT,
                    medium = (details.medium ?: 0.0) / PERCENT,
                    high = (details.high ?: 0.0) / PERCENT,
                )
            }
        }

        @Serializable
        class Data(val instant: At)

        @Serializable
        class At(val details: Details)

        @Serializable
        class Details(
            @SerialName("cloud_area_fraction") val total: Double? = null,
            @SerialName("cloud_area_fraction_low") val low: Double? = null,
            @SerialName("cloud_area_fraction_medium") val medium: Double? = null,
            @SerialName("cloud_area_fraction_high") val high: Double? = null,
        )
    }

    private const val PERCENT = 100.0
}
