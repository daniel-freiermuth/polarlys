package dev.daniel.polarlys.alert

import android.util.Log
import dev.daniel.polarlys.AlertHistory
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.Thresholds
import dev.daniel.polarlys.data.AuroraView
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.OvationGrid
import dev.daniel.polarlys.data.Repository
import dev.daniel.polarlys.sky.Chance
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.HourOutlook
import dev.daniel.polarlys.sky.Night
import dev.daniel.polarlys.sky.at
import dev.daniel.polarlys.sky.darkness
import dev.daniel.polarlys.sky.highestKpFrom
import dev.daniel.polarlys.sky.nightOutlook
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** Something worth a notification. */
sealed interface SkyAlert {
    /** Go outside. [view] and [chance] are null when the user's own thresholds don't involve them. */
    data class Now(val view: AuroraView?, val chance: Chance?) : SkyAlert

    /** The coming [night] looks good, most of all at [best]. */
    data class Tonight(val night: Night, val best: HourOutlook) : SkyAlert
}

/**
 * Decides whether there is something to notify about. Runs in the background many times a night, so everything
 * is checked from cheap to expensive: most runs end without any download, or with only the cloud forecast.
 */
@Suppress("ReturnCount") // Each check rules an alert out before the next, dearer one is made.
class SkyWatch(private val repository: Repository) {

    /** At most one alert: an aurora now makes the outlook for the night old news. */
    suspend fun check(config: AppConfig, history: AlertHistory, now: Instant): SkyAlert? {
        val place = config.place?.point ?: return null
        return attempt("now") { checkNow(place, config, history, now) }
            ?: attempt("tonight") { checkTonight(place, config, history, now) }
    }

    private suspend fun checkNow(place: GeoPoint, config: AppConfig, history: AlertHistory, now: Instant): SkyAlert? {
        if (!wantsNow(place, config, history, now)) return null
        val darkness = place.darkness(now)
        val clouds = clouds(place)?.at(now)
        if (config.thresholds != null) return checkThresholds(place, config.thresholds, clouds, now)

        val best = Chance(aurora = 1.0, darkness, clouds?.clearSky)
        if (!config.isWorthIt(best)) return null
        val view = currentGrid(now)?.viewFrom(place) ?: return null
        val chance = best.copy(aurora = view.probability)
        return SkyAlert.Now(view, chance).takeIf { config.isWorthIt(chance) }
    }

    private fun AppConfig.isWorthIt(chance: Chance) = chance.total * PERCENT >= minimumPercent

    private suspend fun checkThresholds(
        place: GeoPoint,
        thresholds: Thresholds,
        clouds: CloudCover?,
        now: Instant,
    ): SkyAlert? {
        val met = thresholds.allowsClouds(clouds) &&
            (thresholds.maxBz == null || currentBz(now).let { it != null && it <= thresholds.maxBz }) &&
            (thresholds.minKp == null || comingKp(now).let { it != null && it >= thresholds.minKp })
        if (!met) return null
        val minAurora = thresholds.minAurora ?: return SkyAlert.Now(view = null, chance = null)
        val view = currentGrid(now)?.viewFrom(place) ?: return null
        return SkyAlert.Now(view, chance = null).takeIf { view.probability * PERCENT >= minAurora }
    }

    private suspend fun checkTonight(
        place: GeoPoint,
        config: AppConfig,
        history: AlertHistory,
        now: Instant,
    ): SkyAlert? {
        if (!wantsTonight(place, config, history, now)) return null
        val night = Night.at(place, now)
        val clouds = clouds(place)
        val hours = nightOutlook(place, night, now, repository.loadFresh(Feeds.kp), clouds)
        val good = if (config.thresholds == null) {
            hours.filter { config.isWorthIt(it.chance) }
        } else {
            hours.filter {
                it.kp >= checkNotNull(config.thresholds.minKp) && config.thresholds.allowsClouds(
                    clouds?.at(it.time),
                )
            }
        }
        return good.maxByOrNull { it.chance.total }?.let { SkyAlert.Tonight(night, it) }
    }

    /** Null when unavailable: an unknown sky is no reason to miss an aurora. */
    private suspend fun clouds(place: GeoPoint) = attempt("clouds") { repository.loadFresh(Feeds.clouds(place)) }

    /** NOAA keeps serving the last values when a source fails, so each is checked for its age. */
    private suspend fun currentGrid(now: Instant): OvationGrid? =
        repository.loadFresh(Feeds.ovation).takeIf { it.isCurrent(now) }

    private suspend fun currentBz(now: Instant): Double? =
        repository.loadFresh(Feeds.latestMagneticField)?.takeIf { Duration.between(it.time, now) <= MAX_AGE }?.bz

    /**
     * The Kp the solar wind leads to within the next half hour or so. The measured one looks back over up to three
     * hours, so it often comes too late; it steps in when there are no data of the wind.
     */
    private suspend fun comingKp(now: Instant): Double? =
        attempt("solar wind") { repository.loadFresh(Feeds.latestSolarWind).highestKpFrom(now) } ?: currentKp(now)

    private suspend fun currentKp(now: Instant): Double? =
        repository.loadFresh(Feeds.currentKp)?.takeIf { Duration.between(it.time, now) <= MAX_AGE }?.kp

    /** A cloud limit that can't be checked isn't met: unlike the combined chance, thresholds are taken literally. */
    private fun Thresholds.allowsClouds(clouds: CloudCover?) =
        maxClouds == null || (clouds != null && clouds.total * PERCENT <= maxClouds)

    private suspend fun <T> attempt(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: IOException) {
        if (Log.isLoggable(TAG, Log.INFO)) Log.i(TAG, "Could not check $what, trying again next time", e)
        null
    }

    private companion object {
        const val TAG = "SkyWatch"
        const val PERCENT = 100
    }
}

/** An active night has several bursts; one notification is enough to get the user outside. */
private val COOL_DOWN: Duration = Duration.ofHours(3)

/** After solar noon: late enough for a good forecast, early enough to make plans, and not after midnight. */
private val EVENING_START: Duration = Duration.ofHours(3)
private val EVENING_END: Duration = Duration.ofHours(12)

/** Whether an aurora at [time] would be news. Needs no data. */
internal fun wantsNow(place: GeoPoint, config: AppConfig, history: AlertHistory, time: Instant): Boolean =
    config.notifyNow &&
        config.thresholds?.isMeaningful != false &&
        (history.nowAt == null || time >= Instant.ofEpochSecond(history.nowAt) + COOL_DOWN) &&
        place.darkness(time) > 0

/** Whether the night ahead is still to be judged at [time]. Needs no data. */
internal fun wantsTonight(place: GeoPoint, config: AppConfig, history: AlertHistory, time: Instant): Boolean {
    // Of the thresholds, only Kp and clouds can be forecast, and clouds alone mean nothing.
    val possible = config.notifyTonight && (config.thresholds == null || config.thresholds.minKp != null)
    val night = Night.at(place, time)
    if (!possible || history.tonight == night.date.toEpochDay()) return false
    val sinceNoon = Duration.between(night.start, time)
    return sinceNoon >= EVENING_START &&
        sinceNoon < EVENING_END &&
        // Not so in midsummer.
        generateSequence(time) { it + Duration.ofHours(1) }.takeWhile { it < night.end }.any { place.darkness(it) > 0 }
}

/** Whether there is anything to look for at [time]. Needs no data. */
fun isDue(config: AppConfig, history: AlertHistory, time: Instant): Boolean {
    val place = config.place?.point ?: return false
    return wantsNow(place, config, history, time) || wantsTonight(place, config, history, time)
}

/**
 * Android may add up to three quarters to this, so it is 17 minutes at worst. The nowcast reaches about an hour
 * ahead, which leaves enough time to get outside.
 */
private val CHECK_INTERVAL: Duration = Duration.ofMinutes(10)
private const val CHECKS_PER_DAY = 144

/**
 * When to look next: in ten minutes if there is anything to look for by then, else when there is, e.g. at
 * dusk. Null if [config] never asks for a notification.
 */
fun nextCheck(config: AppConfig, history: AlertHistory, now: Instant): Instant? {
    if (config.place == null || !(config.notifyNow || config.notifyTonight)) return null
    val times = generateSequence(now + CHECK_INTERVAL) { it + CHECK_INTERVAL }.take(CHECKS_PER_DAY)
    return times.firstOrNull { isDue(config, history, it) }
        // Midsummer. The next days are likely the same, but it costs nothing to look.
        ?: times.last()
}

private val MAX_AGE: Duration = Duration.ofMinutes(90)

/** Whether the nowcast is about now, rather than a leftover of an outage at NOAA. */
fun OvationGrid.isCurrent(now: Instant): Boolean = Duration.between(validAt, now) <= MAX_AGE

/** What to remember once [alert] was shown at [now]. */
fun AlertHistory.after(alert: SkyAlert, now: Instant): AlertHistory = when (alert) {
    is SkyAlert.Now -> copy(nowAt = now.epochSecond)
    is SkyAlert.Tonight -> copy(tonight = alert.night.date.toEpochDay())
}
