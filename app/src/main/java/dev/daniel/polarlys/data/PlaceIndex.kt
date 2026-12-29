package dev.daniel.polarlys.data

import dev.daniel.polarlys.sky.GeoPoint
import java.text.Normalizer
import java.util.Locale

data class FoundPlace(val name: String, val countryCode: String, val region: String, val point: GeoPoint) {

    fun country(locale: Locale): String = Locale.Builder().setRegion(countryCode).build().getDisplayCountry(locale)
}

/**
 * Finds places by name, offline. [file] is res/raw/places.txt, described in tools/generate_data.py. It is searched
 * as it is, because 120,000 objects would take far more memory than the few megabytes of text.
 */
class PlaceIndex(private val file: ByteArray) {

    /**
     * Places with a word starting like [query]; exact names first, then the largest places. What follows a comma
     * narrows it down to a region or country, whose name may be in [locale]'s language: "Nome, Alaska".
     */
    fun search(query: String, locale: Locale, limit: Int = 8): List<FoundPlace> {
        val typed = query.substringBefore(',').trim()
        val wanted = fold(typed)
        if (wanted.length < MIN_LENGTH) return emptyList()
        val area = fold(query.substringAfter(',', ""))
        return matchingLines(wanted.toByteArray()).asSequence()
            .flatten()
            .map { parse(it, typed, wanted) }
            .filter { place ->
                area.isEmpty() || fold(place.region).startsWith(area) || fold(place.country(locale)).startsWith(area)
            }
            .take(limit)
            .toList()
    }

    /** Where the matching lines start, by quality of the match: whole name, start of a name, start of a word. */
    private fun matchingLines(wanted: ByteArray): List<List<Int>> {
        val matches = List(NO_MATCH) { mutableListOf<Int>() }
        var line = 0
        while (line < file.size) {
            var best = NO_MATCH
            var before = SEPARATOR
            var position = line
            while (file[position] != TAB) {
                if (before == SEPARATOR || before == SPACE) best = minOf(best, quality(position, before, wanted))
                before = file[position++]
            }
            if (best < NO_MATCH) matches[best] += line
            while (file[position] != NEWLINE) position++
            line = position + 1
        }
        return matches
    }

    private fun quality(position: Int, before: Byte, wanted: ByteArray): Int {
        // Can't run past the end: no name contains the tab that ends the names.
        for (i in wanted.indices) if (file[position + i] != wanted[i]) return NO_MATCH
        val after = file[position + wanted.size]
        return when {
            before == SPACE -> WORD
            after == SEPARATOR || after == TAB -> WHOLE
            else -> START
        }
    }

    private fun parse(start: Int, typed: String, wanted: String): FoundPlace {
        var end = start
        while (file[end] != NEWLINE) end++
        val columns = String(file, start, end - start).split('\t').iterator()
        val keys = columns.next().split('|')
        // Of a place's names, the one that was searched for: Kopenhagen rather than Copenhagen. If several match, the
        // whole one, else one with the accents typed (Mün: München rather than Munich), else the main one.
        val accented = typed.any { it > '\u007f' }
        val names = keys.zip(columns.next().split('|')).filter { (key, _) -> " $key".contains(" $wanted") }
        val name = names.minBy { (key, name) ->
            when {
                key == wanted -> 0
                accented && name.contains(typed, ignoreCase = true) -> 1
                else -> 2
            }
        }.second
        return FoundPlace(
            name = name,
            countryCode = columns.next(),
            region = columns.next(),
            point = GeoPoint(latitude = columns.next().toDouble(), longitude = columns.next().toDouble()),
        )
    }

    private companion object {
        const val MIN_LENGTH = 2
        const val TAB = '\t'.code.toByte()
        const val NEWLINE = '\n'.code.toByte()
        const val SEPARATOR = '|'.code.toByte()
        const val SPACE = ' '.code.toByte()

        const val WHOLE = 0
        const val START = 1
        const val WORD = 2
        const val NO_MATCH = 3
    }
}

private val LETTERS = mapOf(
    'ø' to "o", 'æ' to "ae", 'œ' to "oe", 'ß' to "ss", 'ł' to "l", 'đ' to "d",
    'ð' to "d", 'þ' to "th", 'ı' to "i", 'ŋ' to "n", 'ŧ' to "t",
)
private val ACCENTS = Regex("\\p{M}+")
private val OTHER = Regex("[^a-z0-9]+")

/** Without case, accents and punctuation. Must do the same as fold() in tools/generate_data.py. */
internal fun fold(name: String): String {
    val letters = buildString { name.lowercase(Locale.ROOT).forEach { append(LETTERS[it] ?: it) } }
    return Normalizer.normalize(letters, Normalizer.Form.NFD).replace(ACCENTS, "").replace(OTHER, " ").trim()
}
