package dev.r9.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Times as the lists show them: "now", "5 min", "3 h", "yesterday", "28 Nov", "28 Nov 2025". */
object Format {
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    fun ago(time: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val diff = now - time
        if (diff < 60_000) return "now"
        if (diff < 3_600_000) return "${diff / 60_000} min"
        val then = Instant.ofEpochMilli(time).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (diff < 6 * 3_600_000 || then.toLocalDate() == today) return "${diff / 3_600_000} h"
        if (then.toLocalDate() == today.minusDays(1)) return "yesterday"
        return if (then.year == today.year) DAY.format(then) else DAY_YEAR.format(then)
    }

    /** The full date and time, for the reader's heading. */
    fun dateTime(time: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(time).atZone(zone)
        return DAY_YEAR.format(t) + ", " + TIME.format(t)
    }

    fun megabytes(bytes: Long): String = when {
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun count(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"
}
