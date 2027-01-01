package dev.daniel.polarlys.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.KpEstimate
import dev.daniel.polarlys.sky.KP_DELAY
import dev.daniel.polarlys.sky.KpPeriod
import dev.daniel.polarlys.sky.MAX_KP
import dev.daniel.polarlys.sky.WindSample
import dev.daniel.polarlys.sky.expectedKp
import dev.daniel.polarlys.sky.expectedKpAt
import dev.daniel.polarlys.sky.filledFrom
import java.time.Duration
import java.time.Instant

/** What the solar wind did to Earth's magnetic field, as measured on the ground. */
@Composable
internal fun MeasuredKpCard(sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.kp_title), modifier) {
        val measured = sky.measuredKp
        if (measured != null) {
            Text(kpWording(measured.kp).resolve())
            MeasuredKpChart(
                measured = remember(sky.halfHourlyKp, measured) {
                    sky.halfHourlyKp.valueOrNull.orEmpty()
                        .filter { it.start >= measured.end - KP_HISTORY && it.end <= measured.end }
                },
                wind = sky.solarWind.valueOrNull.orEmpty(),
            )
            SourceLine(stringResource(R.string.source_gfz), GFZ_PAGE)
        } else {
            EstimatedKp(sky.currentKp)
        }
        Text(stringResource(R.string.kp_role), style = MaterialTheme.typography.bodyMedium)
        Explanation(R.string.explain_kp)
    }
}

/** The [measured] half hours next to what the solar wind had led to expect. */
@Composable
private fun MeasuredKpChart(measured: List<KpPeriod>, wind: List<WindSample>, modifier: Modifier = Modifier) {
    val expected = remember(measured, wind) { wind.delayedKp(measured.first().start, measured.last().end) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeChart(
            values = remember(measured) { measured.map { ChartValue(it.start, it.kp, it.end) } },
            kind = ChartKind.Bars,
            range = 0.0..MAX_KP,
            gridLines = KP_AXIS,
            description = stringResource(R.string.kp_measured_chart),
            colorOf = { activityColor(it, KP_STEPS) },
            lines = listOf(ChartLine(expected, MaterialTheme.colorScheme.onSurface, 1.5.dp)),
        ) {
            val before = wind.expectedKpAt(it.middle - KP_DELAY)
            if (before == null) {
                stringResource(R.string.kp_value, clockTime(it.start), clockTime(it.end), it.value)
            } else {
                stringResource(R.string.kp_measured, clockTime(it.start), clockTime(it.end), it.value, before)
            }
        }
        if (expected.isNotEmpty()) {
            Text(stringResource(R.string.kp_measured_lines), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The Kp to expect from the solar wind, by when it shows on the ground. */
internal fun List<WindSample>.delayedKp(start: Instant, end: Instant): List<ChartValue> =
    expectedKp(after = start - KP_DELAY)
        .map { (time, kp) -> ChartValue(time + KP_DELAY, kp) }
        .takeWhile { it.start <= end }

private val KP_HISTORY: Duration = Duration.ofHours(12)

@Composable
private fun EstimatedKp(load: Load<KpEstimate?>) {
    Loadable(load) { estimate ->
        if (estimate == null) {
            Text(stringResource(R.string.data_empty))
        } else {
            Text(stringResource(R.string.kp_now, clockTime(estimate.time), estimate.kp))
            Text(kpWording(estimate.kp).resolve())
        }
        SourceLine(stringResource(R.string.source_noaa_kp), Feeds.currentKp.url)
    }
}

private const val GFZ_PAGE = "https://kp.gfz.de/en/hp30-hp60"

/** NOAA's forecast for the next three days. */
@Composable
internal fun KpForecastCard(sky: SkyData, place: Place?, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.kp_forecast_title), modifier) {
        Loadable(sky.kp) { periods ->
            val values = remember(periods, sky.previousKpForecast, sky.now) {
                periods.filledFrom(sky.previousKpForecast).filter { it.end > sky.now }
                    .map { ChartValue(it.start, it.kp, it.end) }
            }
            if (values.isEmpty()) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            val needed = remember(values, place) {
                place?.let { neededKp(it, values.first().start, values.last().end, FORECAST_STEP) }.orEmpty()
            }
            TimeChart(
                values = values,
                kind = ChartKind.Bars,
                range = 0.0..MAX_KP,
                gridLines = KP_AXIS,
                label = { stringResource(R.string.kp_value, dayAndTime(it.start), clockTime(it.end), it.value) },
                description = stringResource(R.string.kp_forecast_chart),
                colorOf = { activityColor(it, KP_STEPS) },
                current = values.first(),
                lines = listOf(ChartLine(needed, MaterialTheme.colorScheme.onSurface, 1.dp, dashed = true)),
            )
            val least = rememberLeastNeededKp(place)
            if (needed.isNotEmpty() && least != null) {
                Text(
                    stringResource(
                        if (least.atMidnight) R.string.kp_needed else R.string.kp_needed_polar,
                        least.kp,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            SourceLine(stringResource(R.string.source_noaa_kp), Feeds.kp.url)
        }
    }
}

/** About a pixel's width over three days, and just short enough for the chart not to take it for a gap. */
private val FORECAST_STEP: Duration = Duration.ofMinutes(15)

/** NOAA's outlook for the next four weeks, day by day. */
@Composable
internal fun KpOutlookCard(sky: SkyData, place: Place?, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.outlook_title), modifier) {
        Loadable(sky.kpOutlook) { outlook ->
            val values = remember(outlook, sky.now) {
                outlook.periods.filter { it.end > sky.now }.map { ChartValue(it.start, it.kp, it.end) }
            }
            if (values.isEmpty()) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            TimeChart(
                values = values,
                kind = ChartKind.Bars,
                range = 0.0..MAX_KP,
                gridLines = KP_AXIS,
                // The middle of a day in UTC has the same date nearly everywhere.
                label = { stringResource(R.string.outlook_value, date(it.middle), it.value) },
                description = stringResource(R.string.outlook_chart),
                colorOf = { activityColor(it, KP_STEPS) },
                current = values.maxBy { it.value },
                threshold = rememberLeastNeededKp(place)?.kp?.takeIf { it > 0 },
            )
            SourceLine(stringResource(R.string.source_noaa_outlook), Feeds.kpOutlook.url, asOf = outlook.issuedAt)
        }
        Explanation(R.string.explain_outlook)
    }
}

@Suppress("MagicNumber") // Axis labels: G1, G3 and G5 storms.
internal val KP_AXIS = listOf(0.0, 5.0, 7.0, 9.0)
