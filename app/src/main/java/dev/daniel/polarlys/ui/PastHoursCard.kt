package dev.daniel.polarlys.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.sky.KpPeriod
import dev.daniel.polarlys.sky.MAX_KP
import dev.daniel.polarlys.sky.WindSample
import dev.daniel.polarlys.sky.expectedKp
import java.time.Duration
import java.time.Instant

/** What was forecast for the past hours, at ever longer range, and what came of it. */
@Composable
internal fun PastHoursCard(sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.past_title), modifier) {
        Loadable(sky.halfHourlyKp) { halfHours ->
            val measured = remember(halfHours, sky.now) {
                // The current one is still being measured.
                halfHours.filter { it.start > sky.now - KP_HISTORY && it.end <= sky.now }
            }
            if (measured.isEmpty()) {
                Text(stringResource(R.string.data_empty))
            } else {
                ComparisonChart(
                    measured,
                    wind = sky.solarWind.valueOrNull.orEmpty(),
                    bulletin = sky.kpBulletin.valueOrNull?.periods.orEmpty(),
                    outlook = sky.kpOutlook.valueOrNull?.periods.orEmpty(),
                )
            }
            SourceLine(stringResource(R.string.source_gfz), GFZ_PAGE)
        }
        val bulletin = sky.kpBulletin.valueOrNull
        if (bulletin != null) {
            SourceLine(
                stringResource(R.string.source_noaa_bulletin),
                Feeds.kpBulletin.url,
                asOf = bulletin.issuedAt,
            )
        }
        Explanation(R.string.explain_past)
    }
}

@Composable
private fun ComparisonChart(
    measured: List<KpPeriod>,
    wind: List<WindSample>,
    bulletin: List<KpPeriod>,
    outlook: List<KpPeriod>,
    modifier: Modifier = Modifier,
) {
    val from = measured.first().start
    val to = measured.last().end
    val expected = remember(wind, from, to) {
        wind.filter { it.arrivesAt in from..to }.expectedKp().map { (time, kp) -> ChartValue(time, kp) }
    }
    val lines = listOf(
        ChartLine(outlook.within(from, to), OUTLOOK_COLOR),
        ChartLine(bulletin.within(from, to), BULLETIN_COLOR),
        ChartLine(expected, WIND_COLOR),
    )
    val barColor = MaterialTheme.colorScheme.outline
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeChart(
            values = measured.within(from, to),
            kind = ChartKind.Bars,
            range = 0.0..MAX_KP,
            gridLines = KP_AXIS,
            description = stringResource(R.string.past_chart),
            colorOf = { barColor },
            lines = lines,
        ) { stringResource(R.string.past_value, clockTime(it.start), clockTime(it.end), it.value) }
        Column {
            LegendItem(barColor, stringResource(R.string.past_measured))
            LegendItem(WIND_COLOR, stringResource(R.string.past_wind))
            LegendItem(BULLETIN_COLOR, stringResource(R.string.past_bulletin))
            LegendItem(OUTLOOK_COLOR, stringResource(R.string.past_outlook))
        }
    }
}

@Composable
private fun LegendItem(color: Color, text: String, modifier: Modifier = Modifier) {
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

/** The parts of these periods between [from] and [to]. */
private fun List<KpPeriod>.within(from: Instant, to: Instant): List<ChartValue> =
    filter { it.end > from && it.start < to }.map { ChartValue(maxOf(it.start, from), it.kp, minOf(it.end, to)) }

private const val GFZ_PAGE = "https://kp.gfz.de/en/hp30-hp60"
private val KP_HISTORY: Duration = Duration.ofHours(12)

// Readable on light and dark cards, and distinguishable for the colour-blind.
private val WIND_COLOR = Color(0xFF1E88E5)
private val BULLETIN_COLOR = Color(0xFFF57C00)
private val OUTLOOK_COLOR = Color(0xFFBA68C8)
