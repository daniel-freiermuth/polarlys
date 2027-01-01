package dev.daniel.polarlys.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.sky.EFFECT_DELAY
import dev.daniel.polarlys.sky.EFFECT_ENDS
import dev.daniel.polarlys.sky.EFFECT_STARTS
import dev.daniel.polarlys.sky.LeastKp
import dev.daniel.polarlys.sky.MAX_KP
import dev.daniel.polarlys.sky.RESPONSE
import dev.daniel.polarlys.sky.SolarWind
import dev.daniel.polarlys.sky.WindSample
import dev.daniel.polarlys.sky.arrivingKp
import dev.daniel.polarlys.sky.fromMidnight
import dev.daniel.polarlys.sky.kpInEffect
import dev.daniel.polarlys.sky.leastNeededKp
import dev.daniel.polarlys.sky.magneticLatitude
import dev.daniel.polarlys.sky.neededKp
import dev.daniel.polarlys.sky.trend
import dev.daniel.polarlys.sky.windAt
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/** Step 1 of the data screen: how fast the solar wind is. */
@Composable
internal fun SpeedCard(sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.wind_title), modifier) {
        RecentWind(sky) { recent ->
            val values = remember(recent) { recent.samples.map { ChartValue(it.arrivesAt, it.wind.speed) } }
            Text(speedWording(recent.current.speed).resolve())
            val color = MaterialTheme.colorScheme.onSurface
            val top = maxOf(SPEED_AXIS.last(), values.maxOf { it.value })
            TimeChart(
                values = values,
                kind = ChartKind.Line,
                range = SPEED_AXIS.first()..top,
                gridLines = SPEED_AXIS,
                description = stringResource(R.string.wind_chart),
                colorOf = { color },
                current = values.asOf(sky.now),
                now = sky.now,
                bands = activityBands(SPEED_AXIS.first(), SPEED_STEPS, top),
            ) { stringResource(R.string.wind_value, clockTime(it.start), it.value) }
            Text(stringResource(R.string.wind_arrival), style = MaterialTheme.typography.bodySmall)
            WindSource(recent)
        }
        Explanation(R.string.explain_wind)
    }
}

/** How much wind there is. Without a number: it helps, but nothing depends on it. */
@Composable
internal fun DensityCard(sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.density_title), modifier) {
        RecentWind(sky) { recent ->
            val values = remember(recent) { recent.samples.map { ChartValue(it.arrivesAt, it.wind.density) } }
            Text(densityWording(recent.current.density).resolve())
            val color = MaterialTheme.colorScheme.onSurface
            val top = maxOf(DENSITY_AXIS.last(), values.maxOf { it.value })
            TimeChart(
                values = values,
                kind = ChartKind.Line,
                range = 0.0..top,
                gridLines = DENSITY_AXIS,
                description = stringResource(R.string.density_chart),
                colorOf = { color },
                current = values.asOf(sky.now),
                now = sky.now,
                bands = activityBands(0.0, DENSITY_STEPS, top),
            ) { stringResource(R.string.density_value, clockTime(it.start), it.value) }
            WindSource(recent)
        }
        Explanation(R.string.explain_density)
    }
}

@Suppress("MagicNumber") // Where the wind gets from thin to ordinary and dense.
private fun densityWording(density: Double): UiText = UiText(
    when {
        density >= DENSITY_STEPS.first() -> R.string.density_high
        density >= 3 -> R.string.density_ordinary
        else -> R.string.density_low
    },
)

/** Step 2: whether its magnetic field lets the wind's energy in. */
@Composable
internal fun MagneticFieldCard(sky: SkyData, place: Place?, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.bz_title), modifier) {
        RecentWind(sky) { recent ->
            val values = remember(recent) { recent.samples.map { ChartValue(it.arrivesAt, it.wind.bz) } }
            val strengths = remember(recent) { recent.samples.map { ChartValue(it.arrivesAt, it.bt) } }
            val limits = listOf(strengths, strengths.map { it.copy(value = -it.value) })
                .map { ChartLine(it, MaterialTheme.colorScheme.onSurfaceVariant, 0.75.dp) }
            Text(stringResource(R.string.bz_recent, bzWording(recent.current.bz).resolve()))
            val neededBz = remember(recent, place) {
                place?.let { neededKp(magneticLatitude(it.point), it.point.fromMidnight(sky.now)) }
                    ?.let { recent.current.bzForKp(it) }
            }
            // Beyond these it either doesn't matter or won't happen, and would squeeze the curve into a flat line.
            val shownBz = neededBz?.takeIf { abs(it) <= BZ_CHART_LIMIT }
            val limit = maxOf(BZ_AXIS, strengths.maxOf { it.value }, abs(shownBz ?: 0.0))
            // Leaves the chart where more was needed than fits, rather than running along its edge.
            val needed = remember(recent, place, limit) {
                place?.let { recent.neededBz(it, limit) }.orEmpty()
            }
            val color = MaterialTheme.colorScheme.onSurface
            TimeChart(
                values = values,
                kind = ChartKind.Line,
                range = -limit..limit,
                gridLines = listOf(-BZ_AXIS, 0.0, BZ_AXIS),
                description = stringResource(R.string.bz_chart),
                colorOf = { color },
                current = values.asOf(sky.now),
                now = sky.now,
                bands = activityBands(limit, BZ_STEPS, -limit),
                lines = limits + ChartLine(needed, color, 1.dp, dashed = true),
            ) { value ->
                val bt = recent.samples.first { it.arrivesAt == value.start }.bt
                stringResource(R.string.bz_value, clockTime(value.start), value.value, bt)
            }
            Text(stringResource(R.string.bz_limits), style = MaterialTheme.typography.bodySmall)
            if (needed.isNotEmpty()) {
                Text(stringResource(R.string.bz_needed_line), style = MaterialTheme.typography.bodySmall)
            }
            if (place != null) {
                // Without a needed Bz, not even the strongest storm is enough at this time of day.
                Text(
                    when {
                        shownBz != null -> stringResource(R.string.bz_needed, shownBz.roundToInt())
                        neededBz == null || neededBz < 0 -> stringResource(R.string.bz_out_of_reach)
                        else -> stringResource(R.string.bz_not_needed)
                    },
                )
            }
            WindSource(recent)
        }
        Explanation(R.string.explain_bz)
    }
}

/** Step 3: what speed, density and magnetic field add up to, and what is on its way. */
@Composable
internal fun EnergyCard(sky: SkyData, place: Place?, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.energy_title), modifier) {
        RecentWind(sky) { recent ->
            val values = remember(recent) {
                recent.arrivingKp().map { (time, kp) -> ChartValue(time, kp) }
            }
            val inEffect = remember(recent, sky.now) { recent.kpInEffect(sky.now) }
            if (inEffect != null) Text(energyWording(inEffect).resolve())
            val trend = remember(recent, sky.now) { recent.samples.trend(sky.now, inEffect) }
            if (trend != null) Text(trend.toUiText(clockTime(trend.until)).resolve())
            ExpectedKpChart(values, place, sky.now, showEffect = true, inEffect = inEffect)
        }
        Explanation(R.string.explain_energy) {
            Text(expectedKpFormula(), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.energy_symbols), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What [SolarWind.expectedKp] computes, a term per line. */
@Suppress("MagicNumber") // The powers of ten are written out next to them.
@Composable
private fun expectedKpFormula(): AnnotatedString {
    val locale = LocalConfiguration.current.locales[0]
    return buildAnnotatedString {
        append(String.format(locale, "Kp = %.2f\n", SolarWind.BASE))
        append(String.format(locale, "+ %.3f · 10", SolarWind.PER_MERGING * 1e4))
        superscript("−4")
        append(" · v")
        superscript("4/3")
        append(" · B")
        superscript("2/3")
        append(" · sin")
        superscript("8/3")
        append("(θ/2)\n")
        append(String.format(locale, "+ %.3f · 10", SolarWind.PER_PUSH * 1e6))
        superscript("−6")
        append(" · v² · √n")
    }
}

private fun AnnotatedString.Builder.superscript(text: String) {
    withStyle(SpanStyle(fontSize = 0.7.em, baselineShift = BaselineShift.Superscript)) { append(text) }
}

/**
 * The Kp to expect from the solar wind, next to what [place] needs at that time of day. Some of [values] must be from
 * before [now]. With [showEffect], it highlights the wind that is in effect now and sums it up as the Kp [inEffect].
 */
@Composable
internal fun ExpectedKpChart(
    values: List<ChartValue>,
    place: Place?,
    now: Instant,
    modifier: Modifier = Modifier,
    showEffect: Boolean = false,
    inEffect: Double? = null,
) {
    val needed = remember(values, place, showEffect) {
        val (start, end) = values.first().start to values.last().start
        place?.let { if (showEffect) neededKpOnArrival(it, start, end) else neededKp(it, start, end) }
    }
    val color = MaterialTheme.colorScheme.onSurface
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeChart(
            values = values,
            kind = ChartKind.Line,
            range = 0.0..MAX_KP,
            gridLines = KP_AXIS,
            description = stringResource(R.string.energy_chart),
            colorOf = { color },
            current = values.asOf(now),
            summary = inEffect?.let { stringResource(R.string.energy_in_effect, it) },
            now = now,
            nowText = stringResource(if (showEffect) R.string.chart_arrival else R.string.chart_now),
            span = if (showEffect) {
                ChartSpan(now - EFFECT_ENDS, now - EFFECT_STARTS, stringResource(R.string.chart_in_effect))
            } else {
                null
            },
            bands = activityBands(0.0, KP_STEPS, MAX_KP),
            lines = listOfNotNull(needed?.let { ChartLine(it, color, 1.dp, dashed = true) }),
        ) {
            val text = if (showEffect) R.string.energy_arriving else R.string.energy_value
            stringResource(text, clockTime(it.start), it.value)
        }
        val explanation = when {
            needed == null -> null
            needed.isEmpty() -> R.string.energy_out_of_reach
            rememberLeastNeededKp(place)?.atMidnight == true -> R.string.energy_needed
            else -> R.string.energy_needed_polar
        }
        if (explanation != null) Text(stringResource(explanation), style = MaterialTheme.typography.bodySmall)
        if (showEffect) Text(stringResource(R.string.energy_box), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * What the wind that arrives from [start] to [end] must achieve for an aurora in sight of [place]: what it takes when
 * that wind is in effect, [EFFECT_DELAY] later.
 */
internal fun neededKpOnArrival(place: Place, start: Instant, end: Instant): List<ChartValue> =
    neededKp(place, start + EFFECT_DELAY, end + EFFECT_DELAY).map { ChartValue(it.start - EFFECT_DELAY, it.value) }

/** What an aurora in sight of [place] takes from [start] to [end], without the times at which no storm is enough. */
internal fun neededKp(
    place: Place,
    start: Instant,
    end: Instant,
    step: Duration = NEEDED_KP_STEP,
): List<ChartValue> {
    val latitude = magneticLatitude(place.point)
    val times = generateSequence(start) { it + step }.takeWhile { it < end } + end
    return times
        .mapNotNull { time -> neededKp(latitude, place.point.fromMidnight(time))?.let { ChartValue(time, it) } }
        .toList()
}

/**
 * The Bz at which the wind of each moment would have brought an aurora within sight of [place], without the times at
 * which it lies beyond ±[limit] or either doesn't matter or won't happen. Covers the [samples] that arrive [after] a
 * time; the first moments need wind from before that time, so don't cut it off.
 */
internal fun neededBz(place: Place, samples: List<WindSample>, after: Instant, limit: Double): List<ChartValue> {
    val wind = samples.filter { it.arrivesAt > after - RESPONSE }
    return neededKp(place, wind.first { it.arrivesAt > after }.arrivesAt, wind.last().arrivesAt)
        .mapNotNull { (time, kp) -> wind.windAt(time)?.let { ChartValue(time, it.bzForKp(kp)) } }
        .filter { abs(it.value) <= minOf(limit, BZ_CHART_LIMIT) }
}

/** Short enough for a smooth curve, and for the chart not to take it for a gap. */
private val NEEDED_KP_STEP: Duration = Duration.ofMinutes(5)

/** The Kp at which auroras come within sight of [place] at the best time of day; see [leastNeededKp]. */
@Composable
internal fun rememberLeastNeededKp(place: Place?): LeastKp? =
    remember(place) { place?.let { leastNeededKp(magneticLatitude(it.point)) } }

/** What the charts show of [all] the solar wind, from [start] on, and its half-hour average up to now. */
private class RecentWind(private val all: List<WindSample>, private val start: Instant, val current: SolarWind) {
    val samples = all.filter { it.arrivesAt > start }

    fun arrivingKp() = all.arrivingKp(after = start)

    fun kpInEffect(now: Instant) = all.kpInEffect(now)

    fun neededBz(place: Place, limit: Double) = neededBz(place, all, after = start, limit)
}

@Composable
private fun RecentWind(sky: SkyData, content: @Composable (RecentWind) -> Unit) {
    Loadable(sky.solarWind) { all ->
        val recent = remember(all, sky.now) {
            all.windAt(sky.now)?.let { current ->
                RecentWind(all, sky.now - WIND_HISTORY, current)
            }
        }
        // NOAA keeps serving old values when the spacecraft fall silent; they say nothing about now.
        if (recent == null) Text(stringResource(R.string.data_empty)) else content(recent)
    }
}

@Composable
private fun WindSource(recent: RecentWind, modifier: Modifier = Modifier) {
    val latest = recent.samples.maxOf { it.measuredAt }
    SourceLine(stringResource(R.string.source_noaa_wind), Feeds.solarWind.url, modifier, asOf = latest)
}

/** The last value up to [now]; there is one, or else there would be no [RecentWind]. */
private fun List<ChartValue>.asOf(now: Instant): ChartValue = last { it.start <= now }

@Suppress("MagicNumber") // Axis labels.
private val SPEED_AXIS = listOf(200.0, 400.0, 600.0, 800.0)

@Suppress("MagicNumber") // Axis labels.
private val DENSITY_AXIS = listOf(0.0, 10.0, 20.0, 30.0)

/**
 * Compared with an ordinary density of 5, these add about half a Kp step and more than one at an ordinary speed; see
 * [SolarWind.expectedKp]. There is no severe level: density alone never makes a storm.
 */
@Suppress("MagicNumber")
private val DENSITY_STEPS = listOf(10.0, 20.0)
private const val BZ_AXIS = 10.0
private const val BZ_CHART_LIMIT = 30.0

/** Short enough for the half hour to come to be visible. */
private val WIND_HISTORY: Duration = Duration.ofHours(6)
