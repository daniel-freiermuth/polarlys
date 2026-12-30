package dev.daniel.polarlys.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import dev.daniel.polarlys.Place
import dev.daniel.polarlys.R

private enum class Tab(@param:DrawableRes val icon: Int, @param:StringRes val label: Int) {
    Tonight(R.drawable.ic_nightlight, R.string.tab_tonight),
    Map(R.drawable.ic_public, R.string.tab_map),
    Data(R.drawable.ic_monitoring, R.string.tab_data),
}

@Composable
fun App(
    vm: AppViewModel,
    notificationsAllowed: Boolean,
    onAllowNotifications: () -> Unit,
    batteryRestricted: Boolean,
    onLiftBatteryRestriction: () -> Unit,
    /** To be brought on screen, whatever is there now. */
    requestedCard: TonightCard?,
    onShowCard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var inSettings by rememberSaveable { mutableStateOf(false) }
    SideEffect(requestedCard) { if (requestedCard != null) inSettings = false }
    // Nothing to show before the settings are read (one small file), so no screen ever shows the defaults instead.
    val config = vm.config ?: return
    val wantsNotifications = config.notifyNow || config.notifyTonight
    // Keeps the selected tab and the state of each while the settings are shown.
    val stateHolder = rememberSaveableStateHolder()
    if (inSettings) {
        BackHandler { inSettings = false }
        SettingsScreen(
            config = config,
            onChange = vm::update,
            batteryRestricted = batteryRestricted && wantsNotifications,
            onLiftBatteryRestriction = onLiftBatteryRestriction,
            onBack = { inSettings = false },
            modifier = modifier,
        )
    } else {
        stateHolder.SaveableStateProvider("tabs") {
            Tabs(
                place = config.place,
                sky = vm.sky,
                refreshing = vm.refreshing,
                onRefresh = vm::refresh,
                notificationsBlocked = !notificationsAllowed && wantsNotifications,
                onAllowNotifications = onAllowNotifications,
                batteryRestricted = batteryRestricted && wantsNotifications,
                onLiftBatteryRestriction = onLiftBatteryRestriction,
                onOpenSettings = { inSettings = true },
                requestedCard = requestedCard,
                onShowCard = onShowCard,
                modifier = modifier,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tabs(
    place: Place?,
    sky: SkyData,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    notificationsBlocked: Boolean,
    onAllowNotifications: () -> Unit,
    batteryRestricted: Boolean,
    onLiftBatteryRestriction: () -> Unit,
    onOpenSettings: () -> Unit,
    requestedCard: TonightCard?,
    onShowCard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Tonight) }
    SideEffect(requestedCard) { if (requestedCard != null) tab = Tab.Tonight }
    BackHandler(enabled = tab != Tab.Tonight) { tab = Tab.Tonight }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    ResourceIconButton(R.drawable.ic_refresh, R.string.action_refresh, onRefresh)
                    ResourceIconButton(R.drawable.ic_settings, R.string.action_settings, onOpenSettings)
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = entry == tab,
                        onClick = { tab = entry },
                        icon = { Icon(painterResource(entry.icon), contentDescription = null) },
                        label = { Text(stringResource(entry.label)) },
                    )
                }
            }
        },
    ) { padding ->
        val content = Modifier.padding(padding)
        // Keeps each tab's scroll position and open explanations while another one is shown.
        rememberSaveableStateHolder().SaveableStateProvider(tab) {
            when (tab) {
                Tab.Tonight -> TonightScreen(
                    place = place,
                    sky = sky,
                    refreshing = refreshing,
                    notificationsBlocked = notificationsBlocked,
                    onAllowNotifications = onAllowNotifications,
                    batteryRestricted = batteryRestricted,
                    onLiftBatteryRestriction = onLiftBatteryRestriction,
                    onOpenSettings = onOpenSettings,
                    requestedCard = requestedCard,
                    onShowCard = onShowCard,
                    modifier = content,
                )

                Tab.Map -> MapScreen(place, sky, content)

                Tab.Data -> DataScreen(place, sky, onOpenMap = { tab = Tab.Map }, content)
            }
        }
        if (refreshing) LinearProgressIndicator(content.fillMaxWidth())
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

        dark -> darkColorScheme()

        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}
