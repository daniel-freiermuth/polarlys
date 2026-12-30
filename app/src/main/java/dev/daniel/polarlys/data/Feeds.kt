package dev.daniel.polarlys.data

import dev.daniel.polarlys.WireJson
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.KpPeriod
import dev.daniel.polarlys.sky.WindSample
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.serializer
import java.io.InputStream
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One document of a data provider: where it is, and how to [read] what the app needs from it. */
class Feed<T>(val url: String, val read: (InputStream) -> T)

@OptIn(ExperimentalSerializationApi::class) // decodeFromStream: megabytes of text needn't be held in memory.
internal fun <Wire, T> jsonFeed(url: String, format: DeserializationStrategy<Wire>, convert: (Wire) -> T): Feed<T> =
    Feed(url) { convert(WireJson.decodeFromStream(format, it)) }

/** One minute of the solar wind's magnetic field, in nanotesla. */
data class MagneticSample(val time: Instant, val bz: Double)

/** Earth's magnetic unrest at a moment; see [KpPeriod]. */
data class KpEstimate(val time: Instant, val kp: Double)

object Feeds {
    private const val SWPC = "https://services.swpc.noaa.gov"

    val ovation: Feed<OvationGrid> = jsonFeed("$SWPC/json/ovation_aurora_latest.json", serializer<OvationGrid>()) { it }

    /** The past week as measured, the current period and the three days ahead as forecast. */
    val kp: Feed<List<KpPeriod>> =
        jsonFeed("$SWPC/products/noaa-planetary-k-index-forecast.json", ListSerializer(serializer<KpRow>())) { rows ->
            rows.map { KpPeriod(parseUtc(it.time), it.kp) }.sortedBy { it.start }
        }

    /**
     * The same forecast as [kp] as it was issued, twice a day: what it said about hours that have passed since is
     * still in there.
     */
    val kpBulletin: Feed<KpForecast> =
        Feed("$SWPC/text/3-day-forecast.txt") { Bulletins.readThreeDays(it.readBytes().decodeToString()) }

    /** The highest Kp of each of the next 27 days, renewed every Monday. */
    val kpOutlook: Feed<KpForecast> =
        Feed("$SWPC/text/27-day-outlook.txt") { Bulletins.readOutlook(it.readBytes().decodeToString()) }

    /**
     * The Kp of right now, estimated every minute from the observatories' latest readings. NOAA starts over from
     * zero every three hours and takes a while to get back, so this is the highest estimate of the past hour.
     */
    val currentKp: Feed<KpEstimate?> =
        jsonFeed("$SWPC/json/planetary_k_index_1m.json", ListSerializer(serializer<KpMinute>())) { rows ->
            val estimates = rows.map { KpEstimate(parseUtc(it.time), it.kp) }
            estimates.maxByOrNull { it.time }?.let { latest ->
                latest.copy(kp = estimates.filter { it.time > latest.time - KP_START_UP }.maxOf { it.kp })
            }
        }

    /**
     * What was measured yesterday and today: the Hp30 index of the GFZ in Potsdam, which also determines the official
     * Kp. It is made to match Kp, but for every half hour. The last one may still be under way.
     */
    fun halfHourlyKp(now: Instant): Feed<List<KpPeriod>> {
        val today = now.truncatedTo(ChronoUnit.DAYS)
        // The same address all day, so that there is a cached copy when the network is gone.
        val range = "start=${today - Duration.ofDays(1)}&end=${today + Duration.ofDays(1)}"
        return jsonFeed("https://kp.gfz.de/app/json/?$range&index=Hp30", serializer<HalfHours>()) { all ->
            all.times.zip(all.kp) { time, kp -> kp?.let { KpPeriod(parseUtc(time), it, HALF_HOUR) } }
                // Minus one stands for missing, too.
                .filterNotNull().filter { it.kp >= 0 }
        }
    }

    /**
     * The past week by time of arrival at Earth. It ends half an hour to an hour from now: the spacecraft that
     * measure it are that far ahead.
     */
    val solarWind: Feed<List<WindSample>> =
        jsonFeed("$SWPC/products/geospace/propagated-solar-wind.json", ListSerializer(WindRow)) { rows ->
            // Fast wind overtakes slow wind on the way.
            rows.filterNotNull().sortedBy { it.arrivesAt }
        }

    /** The latest hour of [solarWind], in 2 kB instead of 320: for the background check. */
    val latestSolarWind: Feed<List<WindSample>> =
        jsonFeed("$SWPC/products/geospace/propagated-solar-wind-1-hour.json", ListSerializer(WindRow)) { rows ->
            rows.filterNotNull().sortedBy { it.arrivesAt }
        }

    /** Just the latest field of [solarWind], in 60 bytes instead of 320 kB: for the background check. */
    val latestMagneticField: Feed<MagneticSample?> = jsonFeed(
        "$SWPC/products/summary/solar-wind-mag-field.json",
        ListSerializer(serializer<MagneticSummary>()),
    ) { rows -> rows.lastOrNull()?.let { MagneticSample(parseUtc(it.time), it.bz) } }

    val alerts: Feed<List<SpaceWeatherAlert>> =
        jsonFeed("$SWPC/products/alerts.json", ListSerializer(serializer<AlertRow>())) { rows ->
            rows.map { SpaceWeatherAlert.parse(it.id, parseUtc(it.issued), it.message) }
                .sortedByDescending { it.issuedAt }
        }

    /**
     * MET Norway's forecast for [place]. Their own high-resolution model in the Nordic countries and ECMWF's
     * everywhere else.
     */
    fun clouds(place: GeoPoint): Feed<List<CloudCover>> = jsonFeed(cloudsUrl(place), serializer<CloudForecast>()) {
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
    )

    @Serializable
    private class KpMinute(
        @SerialName("time_tag") val time: String,
        @SerialName("estimated_kp") val kp: Double,
    )

    @Serializable
    private class HalfHours(
        @SerialName("datetime") val times: List<String>,
        @SerialName("Hp30") val kp: List<Double?>,
    )

    @Serializable
    private class MagneticSummary(
        @SerialName("time_tag") val time: String,
        @SerialName("bz_gsm") val bz: Double,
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

    private val KP_START_UP: Duration = Duration.ofHours(1)
    private val HALF_HOUR: Duration = Duration.ofMinutes(30)
    private const val PERCENT = 100.0
}
