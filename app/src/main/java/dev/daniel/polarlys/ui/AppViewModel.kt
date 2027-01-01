package dev.daniel.polarlys.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.core.DataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.alert.AlertReceiver
import dev.daniel.polarlys.alert.SETTLING_TIME
import dev.daniel.polarlys.alertHistory
import dev.daniel.polarlys.appConfig
import dev.daniel.polarlys.data.Feed
import dev.daniel.polarlys.data.Feeds
import dev.daniel.polarlys.data.KpEstimate
import dev.daniel.polarlys.data.KpForecast
import dev.daniel.polarlys.data.Loaded
import dev.daniel.polarlys.data.OvationGrid
import dev.daniel.polarlys.data.Repository
import dev.daniel.polarlys.data.SpaceWeatherAlert
import dev.daniel.polarlys.repository
import dev.daniel.polarlys.sky.CloudCover
import dev.daniel.polarlys.sky.GeoPoint
import dev.daniel.polarlys.sky.KpPeriod
import dev.daniel.polarlys.sky.WindSample
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.minutes

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Failed(val reason: UiText) : Load<Nothing>

    /** [staleReason] is why the latest refresh failed and [data] is still that of an earlier one; null if it didn't. */
    data class Ready<T>(val data: Loaded<T>, val staleReason: UiText? = null) : Load<T>

    /** The value, if there is one. */
    val valueOrNull: T? get() = (this as? Ready)?.data?.value
}

/** Everything the screens show. */
data class SkyData(
    /** The moment the other values are looked at from. */
    val now: Instant,
    val ovation: Load<OvationGrid> = Load.Loading,
    val kp: Load<List<KpPeriod>> = Load.Loading,
    val kpBulletin: Load<KpForecast> = Load.Loading,
    val kpOutlook: Load<KpForecast> = Load.Loading,
    val currentKp: Load<KpEstimate?> = Load.Loading,
    val halfHourlyKp: Load<List<KpPeriod>> = Load.Loading,
    val solarWind: Load<List<WindSample>> = Load.Loading,
    /** Null as long as no place is set. */
    val clouds: Load<List<CloudCover>>? = null,
    /** Where [clouds] are forecast for. */
    val cloudsPlace: GeoPoint? = null,
    val alerts: Load<List<SpaceWeatherAlert>> = Load.Loading,
) {
    /** Meant to fill gaps in [kp]; empty while there is none. */
    val previousKpForecast: List<KpPeriod> get() = kpBulletin.valueOrNull?.periods.orEmpty()

    /** Of the last half hour that is over. Null if there is none from the past hour, which says little about now. */
    val measuredKp: KpPeriod?
        get() = halfHourlyKp.valueOrNull?.lastOrNull { it.end <= now }?.takeIf { it.end >= now - Duration.ofHours(1) }

    /** Drops the clouds of any other place; everything else is the same everywhere. */
    fun forPlace(place: GeoPoint?): SkyData =
        if (place == cloudsPlace) this else copy(clouds = place?.let { Load.Loading }, cloudsPlace = place)
}

class AppViewModel internal constructor(
    app: Application,
    private val store: DataStore<AppConfig>,
    private val repository: Repository,
    scheduleCheck: suspend (AppConfig) -> Unit,
) : AndroidViewModel(app) {
    /** The one Android calls. */
    constructor(app: Application) : this(
        app,
        app.appConfig,
        app.repository,
        { AlertReceiver.schedule(app, it, app.alertHistory.data.first(), SETTLING_TIME) },
    )

    /** Null until read from disk. */
    var config by mutableStateOf<AppConfig?>(null)
        private set

    var sky by mutableStateOf(SkyData(Instant.now()))
        private set

    var refreshing by mutableStateOf(false)
        private set

    /** The buffer lets [refresh] hand over its request without waiting. */
    private val refreshRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        viewModelScope.launch {
            store.data.collect {
                config = it
                scheduleCheck(it)
            }
        }
    }

    fun update(change: (AppConfig) -> AppConfig) {
        viewModelScope.launch { store.updateData(change) }
    }

    /**
     * Keeps the data current, starting over when the place changes or on [refresh]. There is never more than one
     * refresh at a time, so none can overwrite what a later one, perhaps for another place, has loaded. Runs until
     * cancelled.
     */
    suspend fun keepFresh() {
        store.data.map { it.place?.point }.distinctUntilChanged().collectLatest { place ->
            sky = sky.forPlace(place)
            refreshRequests.onStart { emit(Unit) }.collectLatest {
                while (true) {
                    refresh(place)
                    delay(REFRESH_INTERVAL)
                }
            }
        }
    }

    /** Makes [keepFresh] load everything now. */
    fun refresh() {
        refreshRequests.tryEmit(Unit)
    }

    private suspend fun refresh(place: GeoPoint?) {
        refreshing = true
        sky = sky.copy(now = Instant.now())
        try {
            coroutineScope {
                launch { load(Feeds.ovation, sky.ovation) { copy(ovation = it) } }
                launch { load(Feeds.kp, sky.kp) { copy(kp = it) } }
                launch { load(Feeds.kpBulletin, sky.kpBulletin) { copy(kpBulletin = it) } }
                launch { load(Feeds.kpOutlook, sky.kpOutlook) { copy(kpOutlook = it) } }
                launch { load(Feeds.currentKp, sky.currentKp) { copy(currentKp = it) } }
                launch { load(Feeds.halfHourlyKp(sky.now), sky.halfHourlyKp) { copy(halfHourlyKp = it) } }
                launch { load(Feeds.solarWind, sky.solarWind) { copy(solarWind = it) } }
                launch { load(Feeds.alerts, sky.alerts) { copy(alerts = it) } }
                if (place != null) launch { load(Feeds.clouds(place), sky.clouds) { copy(clouds = it) } }
            }
        } finally {
            refreshing = false
        }
    }

    /** Data from earlier outlives a failure, marked with the reason. */
    private suspend fun <T> load(feed: Feed<T>, before: Load<T>?, store: SkyData.(Load<T>) -> SkyData) {
        val result = try {
            val loaded = repository.load(feed)
            Load.Ready(loaded, loaded.staleBecause?.toUiText())
        } catch (e: IOException) {
            val reason = e.toUiText()
            (before as? Load.Ready)?.copy(staleReason = reason) ?: Load.Failed(reason)
        }
        sky = sky.store(result)
    }

    private companion object {
        /** OVATION and the solar wind change every few minutes. */
        val REFRESH_INTERVAL = 5.minutes
    }
}
