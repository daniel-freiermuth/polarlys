package dev.daniel.polarlys.ui

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dev.daniel.polarlys.sky.GeoPoint
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.Duration
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** What the location button has to ask for: before Android 12, satellite positioning requires the precise one. */
val locationPermission: String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Manifest.permission.ACCESS_COARSE_LOCATION
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }

/**
 * Where the phone is right now, to about a kilometre, or null if it can't tell. Asks Android itself, not Google
 * services. All providers search at once and the first to answer wins; they give up after half a minute.
 */
@RequiresPermission(anyOf = [Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION])
suspend fun currentLocation(context: Context): GeoPoint? {
    val manager = context.getSystemService(LocationManager::class.java)
    val providers = PROVIDERS.filter { it in manager.allProviders && manager.isProviderEnabled(it) }
    // Android lets apps without the precise permission search only every ten minutes and until then answers with
    // nothing, even if the last search was another app's. What that one found is still good.
    providers.mapNotNull { manager.getLastKnownLocation(it) }
        .maxByOrNull { it.elapsedRealtimeNanos }
        ?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < RECENT.toNanos() }
        ?.let { return it.toPoint() }
    return providers.map { provider -> flow { emit(locate(context, manager, provider)) } }
        .merge()
        .firstOrNull { it != null }
}

private val RECENT: Duration = Duration.ofMinutes(15)

private val PROVIDERS = listOfNotNull(
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) LocationManager.FUSED_PROVIDER else null,
    LocationManager.NETWORK_PROVIDER,
    LocationManager.GPS_PROVIDER,
)

@RequiresPermission(anyOf = [Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION])
private suspend fun locate(context: Context, manager: LocationManager, provider: String): GeoPoint? =
    suspendCancellableCoroutine { continuation ->
        val cancellation = CancellationSignal()
        continuation.invokeOnCancellation { cancellation.cancel() }
        LocationManagerCompat.getCurrentLocation(
            manager,
            provider,
            cancellation,
            ContextCompat.getMainExecutor(context),
        ) { location -> continuation.resume(location?.toPoint()) }
    }

/** To two decimals, about a kilometre: more would be of no use here, so the app doesn't keep it. */
private fun Location.toPoint() = GeoPoint(round(latitude), round(longitude))

private const val DECIMALS = 100.0

private fun round(degrees: Double) = (degrees * DECIMALS).roundToInt() / DECIMALS
