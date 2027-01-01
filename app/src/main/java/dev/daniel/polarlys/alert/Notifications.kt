package dev.daniel.polarlys.alert

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.daniel.polarlys.MainActivity
import dev.daniel.polarlys.R
import dev.daniel.polarlys.ui.TimeFormat
import dev.daniel.polarlys.ui.TonightCard
import dev.daniel.polarlys.ui.UiText
import dev.daniel.polarlys.ui.toPercent
import dev.daniel.polarlys.ui.toUiText
import java.time.Duration
import java.time.Instant

object Notifications {
    /** One channel per kind, so each can be silenced or made loud in the system settings. */
    private enum class Kind(
        val channel: String,
        @param:StringRes val title: Int,
        val importance: Int,
        /** What a tap on the notification opens. */
        val card: TonightCard,
    ) {
        Now("now", R.string.channel_now, NotificationManagerCompat.IMPORTANCE_HIGH, TonightCard.Now),
        Tonight("tonight", R.string.channel_tonight, NotificationManagerCompat.IMPORTANCE_DEFAULT, TonightCard.Night),
    }

    /** As long as the text says an aurora is most likely; after that the notification is outdated. */
    private val NOW_LIFETIME: Duration = Duration.ofMinutes(90)

    fun createChannels(context: Context) {
        val channels = Kind.entries.map {
            NotificationChannelCompat.Builder(it.channel, it.importance).setName(context.getString(it.title)).build()
        }
        NotificationManagerCompat.from(context).createNotificationChannelsCompat(channels)
    }

    fun areEnabled(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Whether the user left the channel for an aurora now turned on in the system settings. */
    fun isNowEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).getNotificationChannelCompat(Kind.Now.channel)?.importance !=
            NotificationManagerCompat.IMPORTANCE_NONE

    fun show(context: Context, alert: SkyAlert) = when (alert) {
        is SkyAlert.Now -> post(context, Kind.Now, nowText(alert), NOW_LIFETIME)

        is SkyAlert.Tonight ->
            post(context, Kind.Tonight, tonightText(context, alert), Duration.between(Instant.now(), alert.night.end))
    }

    private fun nowText(alert: SkyAlert.Now): UiText {
        val chance = alert.chance
        val text = if (chance.clearSky == null) R.string.alert_now_clouds_unknown else R.string.alert_now_view
        return UiText(text, chance.total.toPercent(), alert.view.toUiText())
    }

    private fun tonightText(context: Context, alert: SkyAlert.Tonight): UiText {
        val chance = alert.best.chance
        val text = if (chance.clearSky == null) R.string.alert_tonight_clouds_unknown else R.string.night_best
        return UiText(text, TimeFormat(context).clock(alert.best.time), chance.total.toPercent())
    }

    @SuppressLint("MissingPermission") // AlertReceiver checks areEnabled first; without permission this does nothing.
    private fun post(context: Context, kind: Kind, text: UiText, lifetime: Duration) {
        val open = PendingIntent.getActivity(
            context,
            // One each: Android takes two that differ only in their extras for the same.
            kind.ordinal,
            MainActivity.intentFor(context, kind.card),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = text.resolve(context)
        val title = if (kind == Kind.Now) R.string.alert_now_title else R.string.alert_tonight_title
        val notification = NotificationCompat.Builder(context, kind.channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(lifetime.toMillis())
            .build()
        NotificationManagerCompat.from(context).notify(kind.ordinal, notification)
    }
}
