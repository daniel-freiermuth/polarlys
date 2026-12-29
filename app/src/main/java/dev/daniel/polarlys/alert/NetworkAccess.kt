package dev.daniel.polarlys.alert

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Waits until the app may use the network; false if it doesn't get to. That is so without a connection, but also in
 * Doze unless the user has exempted the app from battery optimisation: then trying would be in vain.
 */
suspend fun awaitNetwork(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val usable = CompletableDeferred<Unit>()
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // Followed by onBlockedStatusChanged where that exists.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) usable.complete(Unit)
        }

        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
            if (!blocked) usable.complete(Unit)
        }
    }
    connectivity.registerDefaultNetworkCallback(callback)
    return try {
        withTimeoutOrNull(TIMEOUT) { usable.await() } != null
    } finally {
        connectivity.unregisterNetworkCallback(callback)
    }
}

private val TIMEOUT = 5.seconds
