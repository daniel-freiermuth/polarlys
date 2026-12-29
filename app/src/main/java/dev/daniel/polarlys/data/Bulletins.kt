package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.KpPeriod
import kotlinx.serialization.SerializationException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** One of NOAA's forecasts. */
data class KpForecast(val issuedAt: Instant, val periods: List<KpPeriod>)

/** Reads the forecasts that NOAA publishes as text for people only. */
internal object Bulletins {
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val ISSUED = Regex("""^:Issued: (\d{4}) (\w{3}) (\d\d) (\d\d)(\d\d) UTC""", RegexOption.MULTILINE)

    /** Date, radio flux, A index and largest Kp. */
    private val OUTLOOK_DAY = Regex("""^(\d{4}) (\w{3}) (\d\d) +\d+ +\d+ +(\d) *$""", RegexOption.MULTILINE)

    /** The highest Kp of each day in UTC. */
    fun readOutlook(text: String): KpForecast {
        val days = OUTLOOK_DAY.findAll(text).map {
            val (year, month, day, kp) = it.destructured
            val start = date(year.toInt(), month, day).atStartOfDay().toInstant(ZoneOffset.UTC)
            KpPeriod(start, kp.toDouble(), Duration.ofDays(1))
        }.toList()
        if (days.isEmpty()) throw SerializationException("No days in the outlook")
        return KpForecast(issuedAt(text), days)
    }

    private fun issuedAt(text: String): Instant {
        val issued = ISSUED.find(text) ?: throw SerializationException("Bulletin without time of issue")
        val (year, month, day, hour, minute) = issued.destructured
        return date(year.toInt(), month, day).atTime(LocalTime.of(hour.toInt(), minute.toInt()))
            .toInstant(ZoneOffset.UTC)
    }

    private fun date(year: Int, month: String, day: String): LocalDate {
        val number = MONTHS.indexOf(month) + 1
        if (number == 0) throw SerializationException("Unknown month $month")
        return LocalDate.of(year, number, day.toInt())
    }
}
