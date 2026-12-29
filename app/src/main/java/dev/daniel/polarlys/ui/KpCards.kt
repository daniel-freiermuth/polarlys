package dev.daniel.polarlys.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.sky.MAX_KP
import kotlin.math.ceil

/** What the solar wind did to Earth's magnetic field, as measured on the ground. */
@Composable
internal fun MeasuredKpCard(sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.kp_title), modifier) {
        Loadable(sky.currentKp) { estimate ->
            if (estimate == null) {
                Text(stringResource(R.string.data_empty))
            } else {
                Text(stringResource(R.string.kp_now, clockTime(estimate.time), estimate.kp))
                Text(kpWording(estimate.kp).resolve())
            }
            SourceLine(stringResource(R.string.source_noaa_kp), Feeds.currentKp.url)
        }
        Text(stringResource(R.string.kp_role), style = MaterialTheme.typography.bodyMedium)
        Explanation(R.string.explain_kp)
    }
}

/** NOAA's forecast for the next three days. */
@Composable
internal fun KpForecastCard(sky: SkyData, place: Place?, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.kp_forecast_title), modifier) {
        Loadable(sky.kp) { periods ->
            val values = remember(periods, sky.now) {
                periods.filter { it.end > sky.now }.map { ChartValue(it.start, it.kp, it.end) }
            }
            if (values.isEmpty()) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            val neededKp = rememberNeededKp(place)?.takeIf { it > 0 && it <= MAX_KP }
            TimeChart(
                values = values,
                kind = ChartKind.Bars,
                range = 0.0..MAX_KP,
                gridLines = KP_AXIS,
                label = { stringResource(R.string.kp_value, dayAndTime(it.start), clockTime(it.end), it.value) },
                description = stringResource(R.string.kp_forecast_chart),
                colorOf = { activityColor(it, KP_STEPS) },
                current = values.first(),
                threshold = neededKp,
            )
            if (neededKp != null) Text(stringResource(R.string.kp_needed, ceil(neededKp).toInt()))
            SourceLine(stringResource(R.string.source_noaa_kp), Feeds.kp.url)
        }
    }
}

@Suppress("MagicNumber") // Axis labels: G1, G3 and G5 storms.
internal val KP_AXIS = listOf(0.0, 5.0, 7.0, 9.0)
