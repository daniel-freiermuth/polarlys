package dev.daniel.polarlys.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

/** Times in the phone's time zone and language, with 24 or 12 hours as set on the phone. */
class TimeFormat(context: Context) {
    private val locale: Locale = context.resources.configuration.locales[0]
    private val is24Hour = DateFormat.is24HourFormat(context)
    private val clock = if (is24Hour) "Hm" else "hma"
    private val hour = if (is24Hour) "Hm" else "ha"

    fun clock(time: Instant): String = format(clock, time)

    fun weekday(time: Instant): String = format("EEE", time)

    /** As short as it gets: 5 Jan. */
    fun day(time: Instant): String = format("dMMM", time)

    fun date(time: Instant): String = format(DATE, time)

    /** The same for a day that isn't in the phone's time zone. */
    fun date(day: LocalDate): String = format(DATE, day)

    /** As short as it gets, for whole hours: 18:00 or 6 PM. */
    fun hour(time: Instant): String = format(hour, time)

    /** The same for a time that isn't in the phone's time zone. */
    fun hour(time: LocalTime): String = format(hour, time)

    fun dayAndTime(time: Instant): String = "${weekday(time)} ${clock(time)}"

    fun dateAndTime(time: Instant): String = format("dMMM$clock", time)

    /** [skeleton] says which parts to show; the language determines their order and punctuation. */
    private fun format(skeleton: String, time: TemporalAccessor): String =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
            .withZone(ZoneId.systemDefault())
            .format(time)

    private companion object {
        const val DATE = "EEEdMMM"
    }
}

private val timeFormat
    @Composable @ReadOnlyComposable
    get() = TimeFormat(LocalContext.current)

@Composable
@ReadOnlyComposable
fun clockTime(time: Instant): String = timeFormat.clock(time)

/** For whole hours that aren't in the phone's time zone. */
@Composable
@ReadOnlyComposable
fun hour(time: LocalTime): String = timeFormat.hour(time)

/** Weekday and time, for anything that may be on another day. */
@Composable
@ReadOnlyComposable
fun dayAndTime(time: Instant): String = timeFormat.dayAndTime(time)

/** Weekday and date. */
@Composable
@ReadOnlyComposable
fun date(time: Instant): String = timeFormat.date(time)

/** For days that aren't in the phone's time zone. */
@Composable
@ReadOnlyComposable
fun date(day: LocalDate): String = timeFormat.date(day)

/** Date and time, for the past. */
@Composable
@ReadOnlyComposable
fun dateAndTime(time: Instant): String = timeFormat.dateAndTime(time)
