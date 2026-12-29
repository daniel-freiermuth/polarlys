package dev.daniel.polarlys

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.daniel.polarlys.alert.Notifications
import dev.daniel.polarlys.ui.App
import dev.daniel.polarlys.ui.AppTheme
import dev.daniel.polarlys.ui.AppViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    // Both are changed outside the app, so they are read again whenever it comes back to the front.
    private var notificationsAllowed by mutableStateOf(true)
    private var batteryRestricted by mutableStateOf(false)

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsAllowed = Notifications.areEnabled(this)
            // Android stops asking after two refusals; its settings are then the only way.
            if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                openNotificationSettings()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.keepFresh() } }
        setContent {
            AppTheme {
                App(
                    vm = vm,
                    notificationsAllowed = notificationsAllowed,
                    onAllowNotifications = ::allowNotifications,
                    batteryRestricted = batteryRestricted,
                    onLiftBatteryRestriction = ::liftBatteryRestriction,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        notificationsAllowed = Notifications.areEnabled(this)
        batteryRestricted = !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }

    private fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    // Google Play reserves this dialog for certain kinds of apps; F-Droid doesn't. Without the exemption, the
    // app has no network while the phone lies still at night, just when auroras happen.
    @SuppressLint("BatteryLife")
    private fun liftBatteryRestriction() {
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
    }
}
