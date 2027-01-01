package dev.daniel.polarlys.alert

import android.util.Log
import dev.daniel.polarlys.AlertHistory
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.data.AuroraView
import dev.daniel.polarlys.data.Feed
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.OvationGrid
import dev.daniel.polarlys.data.Repository
import dev.daniel.polarlys.sky.Chance
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.EFFECT_DELAY
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.HourOutlook
import dev.daniel.polarlys.sky.Night
import dev.daniel.polarlys.sky.at
import dev.daniel.polarlys.sky.darkHours
import dev.daniel.polarlys.sky.darkness
import dev.daniel.polarlys.sky.filledFrom
import dev.daniel.polarlys.sky.nightOutlook
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Something worth a notification. */
sealed interface SkyAlert {
    /** Go outside. */
    data class Now(val view: AuroraView, val chance: Chance) : SkyAlert

    /** The coming [night] looks good, most of all at [best]. */
    data class Tonight(val night: Night, val best: HourOutlook) : SkyAlert
}

/**
 * Decides whether there is something to notify about. Runs in the background many times a night, so everything
 * is checked from cheap to expensive: most runs end without any download, or with only the cloud forecast.
 */
@Suppress("ReturnCount") // Each check rules an alert out before the next, dearer one is made.
class SkyWatch(private val repository: Repository, private val timeSource: TimeSource = TimeSource.Monotonic) {

    /** At most one alert: an aurora now makes the outlook for the night old news. */
    suspend fun check(config: AppConfig, history: AlertHistory, now: Instant): SkyAlert? {
        val place = config.place?.point ?: return null
        if (!isDue(config, history, now)) return null
        val start = timeSource.markNow()
        // Null when unavailable: an unknown sky is no reason to miss an aurora. Loaded once for both, as a provider
        // that hangs takes half of the time a check has.
        val clouds = attempt("clouds") { loadBy(start + CLOUDS_DEADLINE, Feeds.clouds(place)) }
        return channelFlow {
            val outlook = async {
                if (!wantsTonight(place, config, history, now)) return@async null
                attempt("tonight") { checkTonight(place, clouds, config, now, start + PREVIOUS_KP_DEADLINE) }
            }
            // Both come over the same connection, where the tiny Kp forecast would get stuck behind a slow aurora map.
            withTimeoutOrNull(KP_HEAD_START) { outlook.join() }
            val aurora = async { attempt("now") { checkNow(place, clouds, config, history, now) }?.also { send(it) } }
            // Only held back for a while: the map may take longer than the check.
            val found = withTimeoutOrNull(OUTLOOK_HELD_BACK - start.elapsedNow()) { aurora.await() }
            if (found == null) outlook.await()?.let { send(it) }
        }.firstOrNull()
    }

    private suspend fun checkNow(
        place: GeoPoint,
        clouds: List<CloudCover>?,
        config: AppConfig,
        history: AlertHistory,
        now: Instant,
    ): SkyAlert? {
        if (!wantsNow(place, config, history, now)) return null
        val due = now + EFFECT_DELAY
        val best = Chance(aurora = 1.0, place.darkness(due), clouds?.at(due)?.clearSky)
        if (!config.isWorthIt(best)) return null
        val view = currentGrid(now)?.viewFrom(place) ?: return null
        val chance = best.copy(aurora = view.probability)
        return SkyAlert.Now(view, chance).takeIf { config.isWorthIt(chance) }
    }

    private fun AppConfig.isWorthIt(chance: Chance) = chance.total * PERCENT >= minimumPercent

    private suspend fun checkTonight(
        place: GeoPoint,
        clouds: List<CloudCover>?,
        config: AppConfig,
        now: Instant,
        previousKpDeadline: TimeMark,
    ): SkyAlert? {
        val night = Night.at(place, now)
        return outlook(place, night, clouds, now, previousKpDeadline).maxByOrNull { it.chance.total }
            ?.takeIf { config.isWorthIt(it.chance) }
            ?.let { SkyAlert.Tonight(night, it) }
    }

    /** Asks for the previous Kp forecast only if the newest one has a gap in [night], and does without if need be. */
    private suspend fun outlook(
        place: GeoPoint,
        night: Night,
        clouds: List<CloudCover>?,
        now: Instant,
        previousKpDeadline: TimeMark,
    ): List<HourOutlook> {
        val latest = repository.loadFresh(Feeds.kp)
        val hours = nightOutlook(place, night, now, latest, clouds)
        if (hours.size == darkHours(place, night, now).count()) return hours
        val previous = attempt("previous Kp forecast") { loadBy(previousKpDeadline, Feeds.kpBulletin) } ?: return hours
        return nightOutlook(place, night, now, latest.filledFrom(previous.periods), clouds)
    }

    /** NOAA keeps serving the last map when its source fails, so it is checked for its age. */
    private suspend fun currentGrid(now: Instant): OvationGrid? {
        val grid = repository.loadFresh(Feeds.ovation)
        if (grid.isCurrent(now)) return grid
        if (Log.isLoggable(TAG, Log.INFO)) Log.i(TAG, "Aurora map outdated, from ${grid.validAt}")
        return null
    }

    /** OkHttp's own timeouts start anew with every address and every read, so they don't limit the whole. */
    private suspend fun <T : Any> loadBy(deadline: TimeMark, feed: Feed<T>): T {
        val limit = -deadline.elapsedNow()
        return withTimeoutOrNull(limit) { repository.loadFresh(feed) } ?: throw IOException("Not loaded within $limit")
    }

    private suspend fun <T> attempt(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: IOException) {
        if (Log.isLoggable(TAG, Log.INFO)) Log.i(TAG, "Could not check $what, trying again next time", e)
        null
    }

    companion object {
        /** Everything about the background check is logged under this tag. */
        internal const val TAG = "SkyWatch"
        private const val PERCENT = 100

        /*
         * From the start of the check, of which 35 seconds remain after the longest wait for the network. They leave
         * time for what comes after: the Kp forecast, the aurora map and the notification.
         */
        private val CLOUDS_DEADLINE = 20.seconds
        private val OUTLOOK_HELD_BACK = 25.seconds
        private val PREVIOUS_KP_DEADLINE = 32.seconds

        /** Enough even at 4 kB/s. If it isn't, the provider hangs, and the aurora map shouldn't wait for long. */
        private val KP_HEAD_START = 5.seconds
    }
}

/** An active night has several bursts; one notification is enough to get the user outside. */
private val COOL_DOWN: Duration = Duration.ofHours(3)

/** Whether an aurora announced at [time] would be news, and dark both then and when it is due. Needs no data. */
internal fun wantsNow(place: GeoPoint, config: AppConfig, history: AlertHistory, time: Instant): Boolean {
    val last = history.at(place).nowAt
    return config.notifyNow &&
        (last == null || time >= Instant.ofEpochSecond(last) + COOL_DOWN) &&
        place.darkness(time) > 0 &&
        place.darkness(time + EFFECT_DELAY) > 0
}

/** Whether the night ahead is still to be judged at [time]: not after an aurora in the same night. Needs no data. */
internal fun wantsTonight(place: GeoPoint, config: AppConfig, history: AlertHistory, time: Instant): Boolean {
    val night = Night.at(place, time)
    val (lastAurora, lastNight) = history.at(place)
    val hadAurora = lastAurora != null && Instant.ofEpochSecond(lastAurora) >= night.start
    if (!config.notifyTonight || hadAurora || lastNight == night.date.toEpochDay()) return false
    val sinceNoon = Duration.between(night.start, time)
    return sinceNoon >= Duration.ofHours(config.tonightFrom.toLong()) &&
        sinceNoon < Duration.ofHours(config.tonightUntil.toLong()) &&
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
internal val CHECK_INTERVAL: Duration = Duration.ofMinutes(10)
private const val CHECKS_PER_DAY = 144

/** To the first check after the user changed something: soon, but after the last of several changes. */
val SETTLING_TIME: Duration = Duration.ofMinutes(1)

/**
 * When to look next: after [delay] if there is anything to look for by then, else when there is, e.g. at
 * dusk. Null if [config] never asks for a notification.
 */
fun nextCheck(
    config: AppConfig,
    history: AlertHistory,
    now: Instant,
    delay: Duration = CHECK_INTERVAL,
): Instant? {
    if (config.place == null || !(config.notifyNow || config.notifyTonight)) return null
    val times = generateSequence(now + delay) { it + CHECK_INTERVAL }.take(CHECKS_PER_DAY)
    return times.firstOrNull { isDue(config, history, it) }
        // Midsummer. The next days are likely the same, but it costs nothing to look.
        ?: times.last()
}

private val MAX_AGE: Duration = Duration.ofMinutes(90)

/** Whether the nowcast is about now, rather than a leftover of an outage at NOAA. */
fun OvationGrid.isCurrent(now: Instant): Boolean = Duration.between(validAt, now) <= MAX_AGE

/** What to remember once [alert] for [place] was shown at [now]. */
fun AlertHistory.after(alert: SkyAlert, place: GeoPoint, now: Instant): AlertHistory {
    val known = at(place).copy(place = place)
    return when (alert) {
        is SkyAlert.Now -> known.copy(nowAt = now.epochSecond)
        is SkyAlert.Tonight -> known.copy(tonight = alert.night.date.toEpochDay())
    }
}
