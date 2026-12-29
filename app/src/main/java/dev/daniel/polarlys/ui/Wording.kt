@file:Suppress("MagicNumber") // Rules of thumb: each number is next to the words it stands for.

package dev.daniel.polarlys.ui

import dev.daniel.polarlys.R
import dev.daniel.polarlys.data.AuroraView
import dev.daniel.polarlys.sky.Chance
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.WindTrend
import kotlin.math.roundToInt

// What the numbers mean, in words. Shared by the screens and the notifications.

fun Double.toPercent(): Int = (this * 100).roundToInt()

private val COMPASS = listOf(
    R.string.direction_north,
    R.string.direction_northeast,
    R.string.direction_east,
    R.string.direction_southeast,
    R.string.direction_south,
    R.string.direction_southwest,
    R.string.direction_west,
    R.string.direction_northwest,
)

/** Where to look, e.g. "look north, low above the horizon". */
fun AuroraView.toUiText(): UiText {
    if (isOverhead) return UiText(R.string.view_overhead)
    val sector = (bearing / (GeoPoint.FULL_CIRCLE / COMPASS.size)).roundToInt() % COMPASS.size
    val height = if (elevation < 15) R.string.view_low else R.string.view_high
    return UiText(height, UiText(COMPASS[sector]))
}

fun Chance.verdict(): UiText = UiText(
    when {
        total >= 0.5 -> R.string.verdict_go

        total >= 0.25 -> R.string.verdict_worth_a_look

        total >= 0.1 -> R.string.verdict_slim

        else -> when (limit) {
            Chance.Limit.Daylight -> R.string.verdict_no_daylight
            Chance.Limit.Clouds -> R.string.verdict_no_clouds
            Chance.Limit.Aurora -> R.string.verdict_no_aurora
        }
    },
)

fun auroraWording(probability: Double): UiText = UiText(
    when {
        probability >= 0.5 -> R.string.aurora_strong
        probability >= 0.2 -> R.string.aurora_moderate
        probability >= 0.05 -> R.string.aurora_weak
        else -> R.string.aurora_none
    },
)

fun darknessWording(sunElevation: Double): UiText = UiText(
    when {
        sunElevation > 0 -> R.string.darkness_day
        sunElevation > -6 -> R.string.darkness_civil
        sunElevation > -12 -> R.string.darkness_nautical
        else -> R.string.darkness_night
    },
)

fun clearSkyWording(clearSky: Double): UiText = UiText(
    when {
        clearSky >= 0.8 -> R.string.sky_clear
        clearSky >= 0.5 -> R.string.sky_gaps
        clearSky >= 0.2 -> R.string.sky_mostly_cloudy
        else -> R.string.sky_overcast
    },
)

// Where values get from quiet to active, strong and severe. The charts' background colours change there, too.
internal val SPEED_STEPS = listOf(400.0, 500.0, 700.0)
internal val BZ_STEPS = listOf(-1.0, -5.0, -10.0)
internal val KP_STEPS = listOf(4.0, 5.0, 7.0)

/** For Bz averaged over some minutes. */
fun bzWording(bz: Double): UiText = UiText(
    when {
        bz <= BZ_STEPS[2] -> R.string.bz_strong_south
        bz <= BZ_STEPS[1] -> R.string.bz_south
        bz < BZ_STEPS[0] -> R.string.bz_slight_south
        bz <= 1 -> R.string.bz_neutral
        else -> R.string.bz_north
    },
)

fun speedWording(speed: Double): UiText = UiText(
    when {
        speed >= SPEED_STEPS[2] -> R.string.speed_very_fast
        speed >= SPEED_STEPS[1] -> R.string.speed_fast
        speed >= SPEED_STEPS[0] -> R.string.speed_normal
        else -> R.string.speed_slow
    },
)

/** For the Kp the solar wind leads to; see [dev.daniel.polarlys.sky.SolarWind.expectedKp]. */
fun energyWording(kp: Double): UiText = UiText(
    when {
        kp >= KP_STEPS[2] -> R.string.energy_strong_storm
        kp >= KP_STEPS[1] -> R.string.energy_storm
        kp >= KP_STEPS[0] -> R.string.energy_active
        else -> R.string.energy_quiet
    },
)

fun WindTrend.toUiText(until: String): UiText = UiText(
    when (direction) {
        WindTrend.Direction.Weaker -> R.string.trend_weaker
        WindTrend.Direction.Steady -> R.string.trend_steady
        WindTrend.Direction.Stronger -> R.string.trend_stronger
    },
    until,
    kp,
)

fun kpWording(kp: Double): UiText = UiText(
    when {
        kp >= KP_STEPS[2] -> R.string.kp_strong_storm
        kp >= KP_STEPS[1] -> R.string.kp_storm
        kp >= KP_STEPS[0] -> R.string.kp_active
        kp >= 2 -> R.string.kp_unsettled
        else -> R.string.kp_quiet
    },
)
