package dev.daniel.polarlys.data

import java.time.Instant

/** A message NOAA's forecasters sent out, in their own words. */
data class SpaceWeatherAlert(
    /** The kind of message, e.g. "K05W"; many share it. */
    val id: String,
    val issuedAt: Instant,
    /** The line that says what it is about, e.g. "WARNING: Geomagnetic K-index of 5 expected". */
    val headline: String,
    /** All of it, with serial number and time of issue, so no two messages share it. */
    val text: String,
    /** About Earth's magnetic field, and so about auroras; the others are about radio and radiation. */
    val geomagnetic: Boolean,
) {
    companion object {
        /** `WARNING: …`, `EXTENDED WARNING: …`, `CANCEL WATCH: …`, `CONTINUED ALERT: …` and the like. */
        private val HEADLINE = Regex("""^(?:[A-Z]+ )*(?:ALERT|WARNING|WATCH|SUMMARY): .+""", RegexOption.MULTILINE)
        private val CODE = Regex("""Space Weather Message Code: (\w+)""")

        /** K-index alerts and warnings, storm watches (Kp-based "A" watches) and sudden impulses. */
        private val GEOMAGNETIC_CODE = Regex("""(?:ALT|WAR)K\d+|WATA\d+|(?:WAR|SUM)SUD""")

        fun parse(id: String, issuedAt: Instant, message: String): SpaceWeatherAlert {
            val text = message.replace("\r\n", "\n").trim()
            val code = CODE.find(text)?.groupValues?.get(1)
            return SpaceWeatherAlert(
                id = id,
                issuedAt = issuedAt,
                headline = HEADLINE.find(text)?.value?.trim() ?: text.lineSequence().first(),
                text = text,
                geomagnetic = code != null && GEOMAGNETIC_CODE.matches(code),
            )
        }
    }
}
