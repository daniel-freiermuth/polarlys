package dev.daniel.polarlys.alert

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import dev.daniel.polarlys.AlertHistory
import dev.daniel.polarlys.AppConfig
import dev.daniel.polarlys.alertHistory
import dev.daniel.polarlys.appConfig
import dev.daniel.polarlys.repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * The background check. There is no server that could push, so the phone wakes up and looks by itself.
 *
 * What matters is a phone lying still at night, just when auroras happen, so in Doze. That takes two things: alarms
 * that are allowed while idle, as WorkManager's jobs are held back then once the app's process is gone, and the
 * user's exemption from battery optimisation, as there is no network without it.
 */
class AlertReceiver : BroadcastReceiver() {

    /** Also receives the end of a reboot and of an app update, which both delete alarms. */
    @SuppressLint("UnsafeProtectedBroadcastReceiver") // Not exported, so only the system and the app itself get here.
    @Suppress("InjectDispatcher") // Android creates the receiver.
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeoutOrNull(TIMEOUT) { check(context.applicationContext) }
                    ?: Log.w(SkyWatch.TAG, "Check cut off after $TIMEOUT")
            } finally {
                pending.finish()
            }
        }
    }

    @Suppress("ReturnCount") // Only a missing network is worth a log line; not being due is the normal case.
    private suspend fun check(context: Context) {
        val config = context.appConfig.data.first()
        val place = config.place?.point ?: return
        val history = context.alertHistory.data.first()
        // First of all, so that nothing that goes wrong below can break the chain.
        schedule(context, config, history)
        val now = Instant.now()
        // An aurora that can't be shown must not count as notified of: that would silence the outlook for the night.
        val allowed = config.copy(notifyNow = config.notifyNow && Notifications.isNowEnabled(context))
        if (!isDue(allowed, history, now) || !Notifications.areEnabled(context)) return
        if (!awaitNetwork(context)) {
            Log.i(SkyWatch.TAG, "Check skipped: no usable network")
            return
        }
        val alert = SkyWatch(context.repository).check(allowed, history, now) ?: return
        Notifications.show(context, alert)
        val updated = context.alertHistory.updateData { it.after(alert, place, now) }
        // Read again: this replaces the alarm set for any change the user made meanwhile, so it has to be as good.
        val latest = context.appConfig.data.first()
        schedule(context, latest, updated, if (latest == config) CHECK_INTERVAL else SETTLING_TIME)
    }

    companion object {
        /** Android gives a background broadcast a minute. */
        private val TIMEOUT = 40.seconds

        /** Sets the alarm for the [nextCheck], replacing the current one, or removes it if there is none. */
        fun schedule(
            context: Context,
            config: AppConfig,
            history: AlertHistory,
            delay: Duration = CHECK_INTERVAL,
        ) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val check = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, AlertReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val now = Instant.now()
            val next = nextCheck(config, history, now, delay)
            if (next == null) {
                alarms.cancel(check)
            } else {
                alarms.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + Duration.between(now, next).toMillis(),
                    check,
                )
            }
        }
    }
}
