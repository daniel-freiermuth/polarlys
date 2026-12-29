package dev.daniel.polarlys.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.MagneticSample
import dev.daniel.polarlys.data.PlasmaSample
import dev.daniel.polarlys.data.SpaceWeatherAlert
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.MAX_KP
import dev.daniel.polarlys.sky.kpForHorizonView
import dev.daniel.polarlys.sky.magneticLatitude
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil

/**
 * The underlying data, in the order things happen: from the sun, through Earth's magnetic field, to the clouds. Kp
 * comes after that: it is no further condition, but measures what the solar wind did.
 */
@Composable
fun DataScreen(place: Place?, sky: SkyData, onOpenMap: () -> Unit, modifier: Modifier = Modifier) {
    var allAlerts by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.data_intro), Modifier.padding(horizontal = 4.dp)) }
        item { SolarWindCard(sky.plasma) }
        item { MagneticFieldCard(sky.magneticField) }
        item { OvalCard(sky, onOpenMap) }
        if (sky.clouds != null && place != null) item { CloudsCard(sky.clouds, sky.now, place) }
        item { KpCard(sky, place) }
        alertItems(sky.alerts, allAlerts, onShowAllChange = { allAlerts = it })
    }
}

@Composable
private fun SolarWindCard(load: Load<List<PlasmaSample>>, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.wind_title), modifier) {
        Loadable(load) { samples ->
            val speeds = remember(samples) {
                samples.mapNotNull { sample -> sample.speed?.let { ChartValue(sample.time, it) } }
            }
            val density = samples.lastOrNull { it.density != null }?.density
            if (speeds.isEmpty()) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            Text(speedWording(speeds.last().value).resolve())
            val color = MaterialTheme.colorScheme.primary
            TimeChart(
                values = speeds,
                kind = ChartKind.Line,
                range = SPEED_AXIS.first()..maxOf(SPEED_AXIS.last(), speeds.maxOf { it.value }),
                gridLines = SPEED_AXIS,
                label = { stringResource(R.string.wind_value, clockTime(it.start), it.value) },
                description = stringResource(R.string.wind_chart),
                colorOf = { color },
            )
            if (density != null) Text(stringResource(R.string.wind_density, density))
            SourceLine(stringResource(R.string.source_noaa_wind), Feeds.plasma.url, asOf = speeds.last().start)
        }
        Explanation(R.string.explain_wind)
    }
}

@Composable
private fun MagneticFieldCard(load: Load<List<MagneticSample>>, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.bz_title), modifier) {
        Loadable(load) { samples ->
            val latest = samples.lastOrNull()
            if (latest == null) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            val values = remember(samples) { samples.map { ChartValue(it.time, it.bz) } }
            val average = remember(samples) {
                samples.filter { it.time > latest.time - BZ_AVERAGE }.map { it.bz }.average()
            }
            Text(bzWording(average).resolve())
            val limit = remember(samples) { maxOf(BZ_AXIS, samples.maxOf { maxOf(it.bz, -it.bz) }) }
            val south = MaterialTheme.colorScheme.error
            val north = MaterialTheme.colorScheme.outline
            TimeChart(
                values = values,
                kind = ChartKind.Line,
                range = -limit..limit,
                gridLines = listOf(-BZ_AXIS, 0.0, BZ_AXIS),
                label = { stringResource(R.string.bz_value, clockTime(it.start), it.value) },
                description = stringResource(R.string.bz_chart),
                colorOf = { if (it < 0) south else north },
            )
            Text(stringResource(R.string.bz_total, latest.bt))
            SourceLine(stringResource(R.string.source_noaa_wind), Feeds.magneticField.url, asOf = latest.time)
        }
        Explanation(R.string.explain_bz)
    }
}

@Composable
private fun KpCard(sky: SkyData, place: Place?, modifier: Modifier = Modifier) {
    val now = sky.now
    TitledCard(stringResource(R.string.kp_title), modifier) {
        Text(stringResource(R.string.kp_role), style = MaterialTheme.typography.bodyMedium)
        Loadable(sky.currentKp) { estimate ->
            if (estimate != null) {
                Text(kpWording(estimate.kp).resolve())
                Text(stringResource(R.string.kp_now, clockTime(estimate.time), estimate.kp))
            }
        }
        Loadable(sky.kp) { periods ->
            val shown = remember(periods, now) { periods.filter { it.end > now - KP_HISTORY } }
            val current = shown.lastOrNull { it.start <= now }
            if (current == null) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            val values = remember(shown) { shown.map { ChartValue(it.start, it.kp, it.end, it.predicted) } }
            val neededKp = remember(place) { place?.let { kpForHorizonView(magneticLatitude(it.point)) } }
                ?.takeIf { it > 0 && it <= MAX_KP }
            TimeChart(
                values = values,
                kind = ChartKind.Bars,
                range = 0.0..MAX_KP,
                gridLines = KP_AXIS,
                label = {
                    val text = if (it.predicted) R.string.kp_value_predicted else R.string.kp_value
                    stringResource(text, dayAndTime(it.start), clockTime(it.end), it.value)
                },
                description = stringResource(R.string.kp_chart),
                colorOf = ::kpColor,
                current = values[shown.indexOf(current)],
                now = now,
                threshold = neededKp,
            )
            if (neededKp != null) Text(stringResource(R.string.kp_needed, ceil(neededKp).toInt()))
            SourceLine(stringResource(R.string.source_noaa_kp), Feeds.kp.url)
        }
        Explanation(R.string.explain_kp)
    }
}

/** NOAA's colours: green when quiet, yellow when active, red shades for storms. */
@Suppress("MagicNumber") // The colours and the Kp steps they start at.
private fun kpColor(kp: Double): Color = when {
    kp >= 7 -> Color(0xFFD32F2F)
    kp >= 5 -> Color(0xFFF57C00)
    kp >= 4 -> Color(0xFFFBC02D)
    else -> Color(0xFF43A047)
}

@Composable
private fun OvalCard(sky: SkyData, onOpenMap: () -> Unit, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.oval_title), modifier) {
        Text(stringResource(R.string.oval_text))
        Loadable(sky.ovation) { grid ->
            SourceLine(stringResource(R.string.source_ovation), Feeds.ovation.url, asOf = grid.observedAt)
        }
        OutlinedButton(onOpenMap) { Text(stringResource(R.string.oval_open_map)) }
    }
}

@Composable
private fun CloudsCard(load: Load<List<CloudCover>>, now: Instant, place: Place, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.clouds_title, place.name), modifier) {
        Loadable(load) { covers ->
            val values = remember(covers, now) {
                covers.filter { it.time > now - CLOUD_STEP && it.time < now + CLOUDS_AHEAD }
                    .map { ChartValue(it.time, it.total * PERCENT, it.time + CLOUD_STEP) }
            }
            if (values.isEmpty()) {
                Text(stringResource(R.string.data_empty))
                return@Loadable
            }
            val byTime = remember(covers) { covers.associateBy { it.time } }
            val color = MaterialTheme.colorScheme.secondary
            TimeChart(
                values = values,
                kind = ChartKind.Bars,
                range = 0.0..PERCENT,
                gridLines = listOf(0.0, PERCENT / 2, PERCENT),
                label = {
                    val cover = byTime.getValue(it.start)
                    stringResource(
                        R.string.clouds_value,
                        dayAndTime(it.start),
                        cover.low.toPercent(),
                        cover.medium.toPercent(),
                        cover.high.toPercent(),
                    )
                },
                description = stringResource(R.string.clouds_chart),
                colorOf = { color },
                current = values.first(),
            )
            SourceLine(stringResource(R.string.source_metno), Feeds.clouds(place.point).url)
        }
        Explanation(R.string.explain_clouds)
    }
}

private fun LazyListScope.alertItems(
    load: Load<List<SpaceWeatherAlert>>,
    showAll: Boolean,
    onShowAllChange: (Boolean) -> Unit,
) {
    item {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.alerts_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(R.string.alerts_text), style = MaterialTheme.typography.bodyMedium)
            FilterChip(showAll, { onShowAllChange(!showAll) }, { Text(stringResource(R.string.alerts_show_all)) })
            Loadable(load) { alerts ->
                if (alerts.none { showAll || it.geomagnetic }) Text(stringResource(R.string.alerts_none))
            }
            SourceLine(stringResource(R.string.source_noaa_alerts), Feeds.alerts.url)
        }
    }
    items(load.valueOrNull.orEmpty().filter { showAll || it.geomagnetic }) { AlertCard(it) }
}

@Composable
private fun AlertCard(alert: SpaceWeatherAlert, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.clickable { expanded = !expanded }.fillMaxWidth().padding(12.dp)) {
            Text(dateAndTime(alert.issuedAt), style = MaterialTheme.typography.labelMedium)
            Text(alert.headline, style = MaterialTheme.typography.bodyMedium)
            AnimatedVisibility(expanded) {
                Text(
                    alert.text,
                    Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Suppress("MagicNumber") // Axis labels.
private val SPEED_AXIS = listOf(200.0, 400.0, 600.0, 800.0)

@Suppress("MagicNumber") // Axis labels: G1, G3 and G5 storms.
private val KP_AXIS = listOf(0.0, 5.0, 7.0, 9.0)
private const val BZ_AXIS = 10.0
private const val PERCENT = 100.0

/** A single minute says little: the field has to point south for a while. */
private val BZ_AVERAGE: Duration = Duration.ofMinutes(15)
private val KP_HISTORY: Duration = Duration.ofDays(2)
private val CLOUDS_AHEAD: Duration = Duration.ofDays(2)
private val CLOUD_STEP: Duration = Duration.ofHours(1)
