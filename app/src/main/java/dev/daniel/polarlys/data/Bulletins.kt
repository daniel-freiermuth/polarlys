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

    private const val BREAKDOWN = "NOAA Kp index breakdown"
    private const val DAYS = 3
    private const val PERIODS_PER_DAY = 8
    private val DATE = Regex("""\b([A-Z][a-z]{2}) (\d\d)\b""")
    private val THREE_HOURS = Regex("""^(\d\d)-\d\dUT +(.*)$""")

    /** Storms have their class next to them: `4.67 (G1)`. */
    private val KP = Regex("""\d\.\d\d""")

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

    /** Leaves out the periods that were over when the forecast was issued: those are measurements. */
    fun readThreeDays(text: String): KpForecast {
        val issued = issuedAt(text)
        val lines = text.substringAfter(BREAKDOWN).lines()
        val dates = lines.firstNotNullOfOrNull { line -> DATE.findAll(line).toList().takeIf { it.size == DAYS } }
            ?: throw SerializationException("No dates in the three-day forecast")
        val days = dates.map {
            val (month, day) = it.destructured
            dateAfter(issued, month, day)
        }
        val periods = lines.mapNotNull(THREE_HOURS::find).flatMap { row ->
            val (hour, values) = row.destructured
            days.zip(KP.findAll(values).toList()) { day, kp ->
                KpPeriod(day.atTime(hour.toInt(), 0).toInstant(ZoneOffset.UTC), kp.value.toDouble())
            }
        }
        if (periods.size != DAYS * PERIODS_PER_DAY) throw SerializationException("Incomplete three-day forecast")
        return KpForecast(issued, periods.filter { it.end > issued }.sortedBy { it.start })
    }

    /** The bulletin leaves out the year, which may have turned since it was [issued]. */
    private fun dateAfter(issued: Instant, month: String, day: String): LocalDate {
        val issuedOn = issued.atOffset(ZoneOffset.UTC).toLocalDate()
        val date = date(issuedOn.year, month, day)
        return if (date < issuedOn.minusDays(1)) date.plusYears(1) else date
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
