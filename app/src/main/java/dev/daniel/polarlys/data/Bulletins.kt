package dev.daniel.polarlys.data

import kotlinx.serialization.SerializationException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** The highest Kp expected on the day in UTC that begins at [start]. */
data class KpDay(val start: Instant, val kp: Double) {
    val end: Instant get() = start + Duration.ofDays(1)
}

/** NOAA's view of the next four weeks. */
data class KpOutlook(val issuedAt: Instant, val days: List<KpDay>)

/** Reads the forecasts that NOAA publishes as text for people only. */
internal object Bulletins {
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val ISSUED = Regex("""^:Issued: (\d{4}) (\w{3}) (\d\d) (\d\d)(\d\d) UTC""", RegexOption.MULTILINE)

    /** Date, radio flux, A index and largest Kp. */
    private val OUTLOOK_DAY = Regex("""^(\d{4}) (\w{3}) (\d\d) +\d+ +\d+ +(\d) *$""", RegexOption.MULTILINE)

    fun readOutlook(text: String): KpOutlook {
        val days = OUTLOOK_DAY.findAll(text).map {
            val (year, month, day, kp) = it.destructured
            KpDay(date(year.toInt(), month, day).atStartOfDay().toInstant(ZoneOffset.UTC), kp.toDouble())
        }.toList()
        if (days.isEmpty()) throw SerializationException("No days in the outlook")
        return KpOutlook(issuedAt(text), days)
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
