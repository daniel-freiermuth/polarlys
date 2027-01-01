package dev.daniel.polarlys.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.alert.isCurrent
import dev.daniel.polarlys.data.AuroraView
import dev.daniel.polarlys.data.OvationGrid
import dev.daniel.polarlys.sky.Chance
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.HourOutlook
import dev.daniel.polarlys.sky.Night
import dev.daniel.polarlys.sky.arrivingKp
import dev.daniel.polarlys.sky.at
import dev.daniel.polarlys.sky.darkHours
import dev.daniel.polarlys.sky.darkness
import dev.daniel.polarlys.sky.expectedKpAt
import dev.daniel.polarlys.sky.filledFrom
import dev.daniel.polarlys.sky.kpInEffect
import dev.daniel.polarlys.sky.leastNeededKp
import dev.daniel.polarlys.sky.magneticLatitude
import dev.daniel.polarlys.sky.nightOutlook
import dev.daniel.polarlys.sky.sunElevation
import dev.daniel.polarlys.sky.trend
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/** The answer to "should I go outside?", and how it comes about. */
@Composable
fun TonightScreen(
    place: Place?,
    sky: SkyData,
    refreshing: Boolean,
    /** The user wants notifications, but Android blocks them. */
    notificationsBlocked: Boolean,
    onAllowNotifications: () -> Unit,
    /** The user wants notifications, but Android cuts the app off the network while the phone lies still. */
    batteryRestricted: Boolean,
    onLiftBatteryRestriction: () -> Unit,
    onOpenSettings: () -> Unit,
    /** To scroll to. */
    requestedCard: TonightCard?,
    onShowCard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyListState()
    val currentOnShowCard by rememberUpdatedState(onShowCard)
    LaunchedEffect(requestedCard, sky, refreshing) {
        if (requestedCard == null) return@LaunchedEffect
        val index = requestedCard.ordinal + if (notificationsBlocked || batteryRestricted) 1 else 0
        list.scrollToItem(index)
        // While the cards are still empty, the page may be too short to scroll that far, so try again with more data.
        val isLoaded = sky.kp != Load.Loading && !refreshing
        if (list.firstVisibleItemIndex == index || isLoaded) currentOnShowCard()
    }
    LazyColumn(
        modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (place == null) {
            item {
                CallToAction(
                    text = stringResource(R.string.tonight_no_place),
                    action = stringResource(R.string.tonight_set_place),
                    onAction = onOpenSettings,
                )
            }
            return@LazyColumn
        }
        if (notificationsBlocked) {
            item {
                CallToAction(
                    text = stringResource(R.string.notifications_blocked),
                    action = stringResource(R.string.notifications_allow),
                    onAction = onAllowNotifications,
                )
            }
        } else if (batteryRestricted) {
            // Only then: one request at a time.
            item {
                CallToAction(
                    text = stringResource(R.string.battery_text),
                    action = stringResource(R.string.battery_action),
                    onAction = onLiftBatteryRestriction,
                )
            }
        }
        item { NowCard(place, sky) }
        item { NightCard(place, sky) }
        item { PlaceCard(place) }
    }
}

@Composable
private fun NowCard(place: Place, sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.now_title, place.name), modifier) {
        Loadable(sky.ovation) { grid ->
            if (grid.isCurrent(sky.now)) {
                CurrentChance(place, sky, grid)
                WindNowcast(place, sky)
            } else {
                Text(stringResource(R.string.now_outdated, dayAndTime(grid.validAt)))
            }
        }
        Explanation(R.string.explain_chance)
    }
}

/** The solar wind in effect now and the one to come in the next half hour or so, as the Kp it leads to. */
@Composable
private fun WindNowcast(place: Place, sky: SkyData, modifier: Modifier = Modifier) {
    val wind = sky.solarWind.valueOrNull ?: return
    // NOAA keeps serving old values when the spacecraft fall silent; they say nothing about now.
    if (remember(wind, sky.now) { wind.expectedKpAt(sky.now) } == null) return
    val values = remember(wind, sky.now) {
        wind.arrivingKp(after = sky.now - NOWCAST_HISTORY).map { (time, kp) -> ChartValue(time, kp) }
    }
    val inEffect = remember(wind, sky.now) { wind.kpInEffect(sky.now) }
    val trend = remember(wind, sky.now) { wind.trend(sky.now) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.now_wind), style = MaterialTheme.typography.labelLarge)
        ExpectedKpChart(values, inEffect, place, sky.now)
        if (trend != null) {
            Text(trend.toUiText(clockTime(trend.until)).resolve(), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun CurrentChance(place: Place, sky: SkyData, grid: OvationGrid, modifier: Modifier = Modifier) {
    val view = remember(grid, place) { grid.viewFrom(place.point) }
    val clouds = sky.clouds?.valueOrNull?.at(sky.now)
    val chance = Chance(view.probability, place.point.darkness(sky.now), clouds?.clearSky)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.percent, chance.total.toPercent()),
            style = MaterialTheme.typography.displayMedium,
        )
        Text(chance.verdict().resolve(), style = MaterialTheme.typography.titleMedium)
        AuroraFactor(view)
        Factor(
            name = stringResource(R.string.factor_darkness),
            value = chance.darkness,
            meaning = darknessWording(place.point.sunElevation(sky.now)).resolve(),
        )
        Factor(
            name = stringResource(R.string.factor_clear_sky),
            value = chance.clearSky,
            meaning = skyWording(sky.clouds, sky.now).resolve(),
        )
        // Without clouds for now, nothing here is from the old forecast, and the reason is given above.
        if (sky.clouds is Load.Ready && clouds != null) StaleNote(sky.clouds, subject = R.string.sky_stale)
    }
}

/** What [clouds] say about the sky at [now], or why they say nothing. */
internal fun skyWording(clouds: Load<List<CloudCover>>?, now: Instant): UiText {
    val current = clouds?.valueOrNull?.at(now)
    return when {
        current != null -> clearSkyWording(current.clearSky)
        clouds is Load.Failed -> UiText(R.string.sky_unknown, clouds.reason)
        clouds is Load.Ready -> UiText(R.string.sky_unknown, clouds.staleReason ?: UiText(R.string.data_empty))
        else -> UiText(R.string.sky_loading)
    }
}

@Composable
private fun AuroraFactor(view: AuroraView, modifier: Modifier = Modifier) {
    val meaning = auroraWording(view.probability).resolve()
    Factor(
        name = stringResource(R.string.factor_aurora),
        value = view.probability,
        // Where to look is only worth saying when there is something.
        meaning = if (view.probability < MENTIONABLE) meaning else "$meaning ${view.toUiText().resolve()}",
        modifier = modifier,
    )
}

/** One of the three things that must come together; [value] is null when unknown. */
@Composable
private fun Factor(name: String, value: Double?, meaning: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(
                if (value == null) "?" else stringResource(R.string.percent, value.toPercent()),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        LinearProgressIndicator(progress = { value?.toFloat() ?: 0f }, modifier = Modifier.fillMaxWidth())
        Text(meaning, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun NightCard(place: Place, sky: SkyData, modifier: Modifier = Modifier) {
    TitledCard(stringResource(R.string.night_title), modifier) {
        Loadable(sky.kp) { latest ->
            val clouds = sky.clouds?.valueOrNull
            val outlook = remember(place, sky.now, latest, sky.previousKpForecast, clouds) {
                val periods = latest.filledFrom(sky.previousKpForecast)
                val night = Night.at(place.point, sky.now)
                // In the morning, once this night has no dark hour left, the next one is the night ahead.
                sequenceOf(night, night.next())
                    .map { it to nightOutlook(place.point, it, sky.now, periods, clouds) }
                    .firstOrNull { (_, hours) -> hours.isNotEmpty() }
            }
            if (outlook == null) {
                Text(noOutlookWording(place.point, sky.now).resolve())
            } else {
                val (night, hours) = outlook
                NightDates(place.point, night)
                NightHours(hours, hours.maxBy { it.chance.total })
                if (sky.clouds is Load.Ready) StaleNote(sky.clouds, subject = R.string.sky_stale)
            }
        }
        Explanation(R.string.explain_night)
    }
}

/**
 * When it is dark in [night], also in the hours already gone: a single date if that is one day on the phone's clock,
 * like for a place on the other side of the world.
 */
@Composable
private fun NightDates(place: GeoPoint, night: Night, modifier: Modifier = Modifier) {
    val dark = remember(place, night) { darkHours(place, night, night.start).toList() }
    val first = date(dark.first())
    val last = date(dark.last())
    Text(
        if (first == last) first else stringResource(R.string.night_dates, first, last),
        modifier,
        style = MaterialTheme.typography.labelLarge,
    )
}

/** Why there is no outlook for the night ahead: it stays bright, or the Kp forecast doesn't reach there. */
internal fun noOutlookWording(place: GeoPoint, now: Instant): UiText {
    val night = Night.at(place, now)
    val getsDark = listOf(night, night.next()).any { darkHours(place, it, now).any() }
    return UiText(if (getsDark) R.string.data_empty else R.string.night_no_darkness)
}

@Composable
private fun NightHours(hours: List<HourOutlook>, best: HourOutlook, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (best.chance.total < MENTIONABLE) {
                stringResource(R.string.night_hopeless, best.chance.verdict().resolve())
            } else {
                stringResource(R.string.night_best, clockTime(best.time), best.chance.total.toPercent())
            },
        )
        val values = remember(hours) {
            hours.map { ChartValue(it.time, it.chance.total * PERCENT, it.time + HOUR) }
        }
        val barColor = MaterialTheme.colorScheme.primary
        TimeChart(
            values = values,
            kind = ChartKind.Bars,
            range = 0.0..PERCENT,
            gridLines = listOf(0.0, PERCENT / 2, PERCENT),
            label = { value ->
                val hour = hours.first { it.time == value.start }
                val clouds = hour.chance.clearSky
                if (clouds == null) {
                    stringResource(
                        R.string.night_hour_no_clouds,
                        clockTime(hour.time),
                        value.value.roundToInt(),
                        hour.kp,
                    )
                } else {
                    stringResource(
                        R.string.night_hour,
                        clockTime(hour.time),
                        value.value.roundToInt(),
                        hour.kp,
                        clouds.toPercent(),
                    )
                }
            },
            description = stringResource(R.string.night_chart),
            colorOf = { barColor },
            current = values[hours.indexOf(best)],
        )
    }
}

/** What to expect at this place in general: it depends on the magnetic latitude alone. */
@Composable
private fun PlaceCard(place: Place, modifier: Modifier = Modifier) {
    val latitude = remember(place) { magneticLatitude(place.point) }
    val least = remember(latitude) { leastNeededKp(latitude) }
    TitledCard(stringResource(R.string.place_title), modifier) {
        Text(stringResource(R.string.place_latitudes, abs(place.point.latitude), abs(latitude)))
        Text(
            when {
                least == null -> stringResource(R.string.place_never)
                least.kp == 0.0 -> stringResource(R.string.place_always)
                least.atMidnight -> stringResource(R.string.place_kp, least.kp)
                else -> stringResource(R.string.place_kp_polar, least.kp)
            },
        )
        Explanation(R.string.explain_magnetic_latitude)
    }
}

private const val PERCENT = 100.0

/** Below this, neither a direction nor a best hour is worth naming. */
private const val MENTIONABLE = 0.05
private val HOUR: Duration = Duration.ofHours(1)

/** Just long enough for all the wind in effect, so that the half hour to come takes up much of the chart. */
private val NOWCAST_HISTORY: Duration = Duration.ofMinutes(90)
