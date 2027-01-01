package dev.daniel.polarlys.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.BuildConfig
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R
import dev.daniel.polarlys.Sensitivity
import dev.daniel.polarlys.sky.Night
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    config: AppConfig,
    /** Called with the change to apply, e.g. `{ it.copy(notifyNow = false) }`. */
    onChange: ((AppConfig) -> AppConfig) -> Unit,
    /** Android cuts the background check off the network while the phone lies still. */
    batteryRestricted: Boolean,
    onLiftBatteryRestriction: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.action_settings)) },
                navigationIcon = { ResourceIconButton(R.drawable.ic_arrow_back, R.string.action_back, onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PlaceSettings(config.place, onSave = { place -> onChange { it.copy(place = place) } })
            NotificationSettings(config, onChange)
            if (batteryRestricted) {
                CallToAction(
                    text = stringResource(R.string.battery_text),
                    action = stringResource(R.string.battery_action),
                    onAction = onLiftBatteryRestriction,
                )
            }
            AboutCard()
        }
    }
}

@Composable
private fun NotificationSettings(
    config: AppConfig,
    onChange: ((AppConfig) -> AppConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    TitledCard(stringResource(R.string.settings_notifications), modifier) {
        SwitchRow(
            title = stringResource(R.string.channel_now),
            description = stringResource(R.string.settings_now_description),
            checked = config.notifyNow,
            onCheckedChange = { on -> onChange { it.copy(notifyNow = on) } },
        )
        SwitchRow(
            title = stringResource(R.string.channel_tonight),
            description = stringResource(R.string.settings_tonight_description),
            checked = config.notifyTonight,
            onCheckedChange = { on -> onChange { it.copy(notifyTonight = on) } },
        )
        if (config.notifyTonight) {
            AnnouncementWindow(
                from = config.tonightFrom,
                until = config.tonightUntil,
                place = config.place,
                onSet = { from, until -> onChange { it.copy(tonightFrom = from, tonightUntil = until) } },
            )
        }
        MinimumChance(
            percent = config.minimumPercent,
            onSelect = { choice -> onChange { it.copy(sensitivity = choice, ownPercent = null) } },
            onSet = { percent -> onChange { it.copy(ownPercent = percent) } },
        )
    }
}

/** When the night ahead may be announced, in hours after solar noon at [place]. */
@Composable
private fun AnnouncementWindow(
    from: Int,
    until: Int,
    place: Place?,
    onSet: (from: Int, until: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Follows the fingers, from hour to hour; stored only once they let go.
    val state = remember(from, until) {
        RangeSliderState(
            startValue = from.toFloat(),
            endValue = until.toFloat(),
            steps = LAST_ANNOUNCEMENT - 1,
            trackRange = 0f..LAST_ANNOUNCEMENT.toFloat(),
        )
    }
    val shownFrom = state.startValue.roundToInt()
    val shownUntil = state.endValue.roundToInt()
    val noon = remember(place) { place?.let { Night.at(it.point, Instant.now()).start } }
    val name = stringResource(R.string.settings_window)
    Column(modifier) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.settings_window_solar, solarTime(shownFrom), solarTime(shownUntil)),
            style = MaterialTheme.typography.bodySmall,
        )
        if (noon != null) {
            val start = noon + Duration.ofHours(shownFrom.toLong())
            val end = noon + Duration.ofHours(shownUntil.toLong())
            Text(
                stringResource(R.string.settings_window_phone, clockTime(start), clockTime(end)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        RangeSlider(
            state = state,
            onValueChange = {
                if (it.endInclusive.roundToInt() - it.start.roundToInt() >= SHORTEST_WINDOW) {
                    state.startValue = it.start
                    state.endValue = it.endInclusive
                }
            },
            modifier = Modifier.semantics { contentDescription = name },
            onValueChangeFinished = { onSet(state.startValue.roundToInt(), state.endValue.roundToInt()) },
        )
    }
}

@Composable
@ReadOnlyComposable
private fun solarTime(hoursAfterNoon: Int): String = hour(LocalTime.NOON.plusHours(hoursAfterNoon.toLong()))

/** In hours. After a long wait, Android may deliver the alarm for the first check an hour late. */
private const val SHORTEST_WINDOW = 2

/** At six in the morning, hardly anything is left of the night. In hours after solar noon. */
private const val LAST_ANNOUNCEMENT = 18

/** Common choices, and a slider for any other. */
@Composable
private fun MinimumChance(
    percent: Int,
    onSelect: (Sensitivity) -> Unit,
    onSet: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Follows the finger, from step to step; stored only once it lets go.
    val state = remember(percent) {
        SliderState(
            value = percent.toFloat(),
            steps = (CHANCES.last - CHANCES.first) / CHANCES.step - 1,
            trackRange = CHANCES.first.toFloat()..CHANCES.last.toFloat(),
        )
    }
    val shown = state.value.roundToInt()
    val name = stringResource(R.string.settings_sensitivity)
    Column(modifier) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.settings_sensitivity_description, shown),
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Sensitivity.entries.forEach { choice ->
                val label = when (choice) {
                    Sensitivity.Eager -> R.string.sensitivity_eager
                    Sensitivity.Balanced -> R.string.sensitivity_balanced
                    Sensitivity.Picky -> R.string.sensitivity_picky
                }
                FilterChip(choice.percent == shown, { onSelect(choice) }, { Text(stringResource(label)) })
            }
        }
        Slider(
            state = state,
            onValueChange = { state.value = it },
            modifier = Modifier.semantics { contentDescription = name },
            onValueChangeFinished = { onSet(state.value.roundToInt()) },
        )
    }
}

@Suppress("MagicNumber") // From nearly always to nearly never, in percent.
private val CHANCES = 5..90 step 5

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
        // The whole row is the switch.
        Switch(checked, onCheckedChange = null)
    }
}

/** Credits: MET Norway and GeoNames demand theirs, with a link (CC BY 4.0); the others are due anyway. */
@Composable
private fun AboutCard(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    TitledCard(stringResource(R.string.about_title), modifier) {
        Text(stringResource(R.string.about_text, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.about_privacy), style = MaterialTheme.typography.bodyMedium)
        LINKS.forEach { (label, url) ->
            TextButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(label)) }
        }
    }
}

private val LINKS = listOf(
    R.string.about_noaa to "https://www.swpc.noaa.gov/",
    R.string.about_gfz to "https://kp.gfz.de/en/",
    R.string.about_metno to "https://api.met.no/doc/License",
    R.string.about_geonames to "https://www.geonames.org/",
    R.string.about_natural_earth to "https://www.naturalearthdata.com/",
)
