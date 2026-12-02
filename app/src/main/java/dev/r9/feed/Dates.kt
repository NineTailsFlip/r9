package dev.r9.feed

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoField
import java.util.Locale

/** Feed dates as they really come: RFC 822 with or without the day name, one-digit days, named
 *  zones ("GMT", "EST", "MSK"), "-0000"; ISO 8601 with or without seconds, fractions and zone, or
 *  just a date. Returns epoch milliseconds, or null. */
object Dates {
    private val RFC822: DateTimeFormatter = DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .parseLenient()
        .appendPattern("d MMM yyyy H:mm")
        .optionalStart().appendPattern(":ss").optionalEnd()
        .appendPattern(" ")
        .appendOffset("+HHMM", "Z")
        .toFormatter(Locale.US)

    private val ZONES = mapOf(
        "UT" to "+0000", "UTC" to "+0000", "GMT" to "+0000", "Z" to "+0000",
        "EST" to "-0500", "EDT" to "-0400", "CST" to "-0600", "CDT" to "-0500",
        "MST" to "-0700", "MDT" to "-0600", "PST" to "-0800", "PDT" to "-0700",
        "BST" to "+0100", "CET" to "+0100", "CEST" to "+0200", "MSK" to "+0300", "JST" to "+0900", "KST" to "+0900",
    )

    private val ISO_LOCAL: DateTimeFormatter = DateTimeFormatterBuilder()
        .append(DateTimeFormatter.ISO_LOCAL_DATE)
        .appendLiteral('T')
        .appendValue(ChronoField.HOUR_OF_DAY, 2).appendLiteral(':').appendValue(ChronoField.MINUTE_OF_HOUR, 2)
        .optionalStart().appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2).optionalEnd()
        .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
        .toFormatter(Locale.US)

    fun parse(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (text.length >= 10 && text[4] == '-' && text[7] == '-') iso(text) else rfc822(text) ?: iso(text)
    }

    private fun rfc822(input: String): Long? {
        var s = input.replace(Regex("\\s+"), " ").trim()
        // The day name is optional and sometimes wrong; drop it.
        s = s.replace(Regex("^[A-Za-z]{2,9},?\\s*"), "")
        // A named zone, or none (taken as UTC).
        val parts = s.split(' ').toMutableList()
        if (parts.size < 4) return null
        val last = parts.last()
        when {
            last.uppercase() in ZONES -> parts[parts.size - 1] = ZONES.getValue(last.uppercase())
            Regex("[+-]\\d{2}:?\\d{2}").matches(last) -> parts[parts.size - 1] = last.replace(":", "")
            Regex("\\d{1,2}:\\d{2}(:\\d{2})?").matches(last) -> parts += "+0000"
            else -> parts[parts.size - 1] = "+0000"
        }
        // Two-digit years.
        if (parts.size >= 3 && parts[2].length == 2) parts[2] = "20" + parts[2]
        // "Sept", "June" and other spelled-out months.
        parts[1] = parts[1].take(3)
        return try {
            ZonedDateTime.parse(parts.joinToString(" "), RFC822).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun iso(input: String): Long? {
        val s = input.trim().replace(' ', 'T')
        try {
            return OffsetDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
        }
        val zone = Regex("(Z|[+-]\\d{2}:?\\d{2})$").find(s)
        if (zone != null) {
            val offsetText = zone.value.let { if (it == "Z") "+00:00" else if (it.length == 5) it.substring(0, 3) + ":" + it.substring(3) else it }
            try {
                val local = LocalDateTime.parse(s.removeSuffix(zone.value), ISO_LOCAL)
                return local.toInstant(ZoneOffset.of(offsetText)).toEpochMilli()
            } catch (_: Exception) {
            }
        }
        try {
            return LocalDateTime.parse(s, ISO_LOCAL).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (_: DateTimeParseException) {
        }
        return try {
            LocalDate.parse(s.take(10)).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
