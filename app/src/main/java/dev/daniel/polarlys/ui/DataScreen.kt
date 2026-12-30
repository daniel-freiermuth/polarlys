package dev.daniel.polarlys.ui

import androidx.annotation.StringRes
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.SpaceWeatherAlert
import dev.daniel.polarlys.sky.CloudCover
import java.time.Duration
import java.time.Instant

/**
 * The underlying data, from what is measured now to ever longer forecasts, and how those turned out. Now and the next
 * hour belong together: what spacecraft measure now arrives at Earth within the hour. The numbered cards tell what has
 * to happen for an aurora, from the sun to the clouds. Kp has no number: it is no further condition, but measures what
 * the solar wind did.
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
        item { SectionHeader(R.string.section_now, R.string.section_now_text) }
        item { SpeedCard(sky) }
        item { DensityCard(sky) }
        item { MagneticFieldCard(sky, place) }
        item { EnergyCard(sky, place) }
        item { OvalCard(sky, onOpenMap) }
        item { MeasuredKpCard(sky) }
        item { SectionHeader(R.string.section_days, R.string.section_days_text) }
        if (sky.clouds != null && place != null) item { CloudsCard(sky.clouds, sky.now, place) }
        item { KpForecastCard(sky, place) }
        item { SectionHeader(R.string.section_weeks, R.string.section_weeks_text) }
        item { KpOutlookCard(sky, place) }
        item { SectionHeader(R.string.section_past, R.string.section_past_text) }
        item { PastHoursCard(sky) }
        alertItems(sky.alerts, allAlerts, onShowAllChange = { allAlerts = it })
    }
}

@Composable
private fun SectionHeader(@StringRes title: Int, @StringRes text: Int, modifier: Modifier = Modifier) {
    Column(modifier.padding(start = 4.dp, top = 16.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun OvalCard(sky: SkyData, onOpenMap: () -> Unit, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.oval_title), modifier) {
        Text(stringResource(R.string.oval_text))
        Loadable(sky.ovation) { grid ->
            Text(stringResource(R.string.map_time, clockTime(grid.observedAt), clockTime(grid.validAt)))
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
    item { SectionHeader(R.string.alerts_title, R.string.alerts_text) }
    item {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(showAll, { onShowAllChange(!showAll) }, { Text(stringResource(R.string.alerts_show_all)) })
            Loadable(load) { alerts ->
                if (alerts.none { showAll || it.geomagnetic }) Text(stringResource(R.string.alerts_none))
            }
            SourceLine(stringResource(R.string.source_noaa_alerts), Feeds.alerts.url)
        }
    }
    // With a key, an opened message stays open when others appear above it.
    items(load.valueOrNull.orEmpty().filter { showAll || it.geomagnetic }, key = { it.text }) { AlertCard(it) }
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

private const val PERCENT = 100.0
private val CLOUDS_AHEAD: Duration = Duration.ofDays(2)
private val CLOUD_STEP: Duration = Duration.ofHours(1)
