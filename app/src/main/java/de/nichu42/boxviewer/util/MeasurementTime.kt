package de.nichu42.boxviewer.util

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Timestamp helpers shared by the trend-history feature.
 *
 * openSenseMap returns several timestamp shapes: ISO-8601 `...Z` (bulk CSV export)
 * and `yyyy-MM-dd HH:mm:ss.SSS+00` (single-sensor JSON). `java.time` is unavailable
 * at minSdk 24 without desugaring, so everything here is `java.util` based.
 */
object MeasurementTime {

    private val PARSE_PATTERNS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSX",
        "yyyy-MM-dd'T'HH:mm:ssX",
        "yyyy-MM-dd HH:mm:ss.SSSXXX",
        "yyyy-MM-dd HH:mm:ssXXX",
        "yyyy-MM-dd HH:mm:ss.SSSX",
        "yyyy-MM-dd HH:mm:ssX",
        "yyyy-MM-dd HH:mm:ss.SSS",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ss.SSS",
        "yyyy-MM-dd'T'HH:mm:ss"
    )

    private val UTC: TimeZone = TimeZone.getTimeZone("UTC")
    private val FRACTIONAL_SECONDS_REGEX = Regex("(\\.\\d{3})\\d+")

    private val PARSE_FORMATS: ThreadLocal<List<SimpleDateFormat>> =
        object : ThreadLocal<List<SimpleDateFormat>>() {
            override fun initialValue(): List<SimpleDateFormat> =
                PARSE_PATTERNS.map { pattern ->
                    SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = UTC
                        isLenient = false
                    }
                }
        }

    private val ISO_UTC_FORMAT: ThreadLocal<SimpleDateFormat> =
        object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = UTC
                }
        }

    /** Parses an API timestamp to epoch millis, or null when unrecognised. */
    fun parseToEpochMs(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        // (ApiTimestamps.parse is the fallback below: its lenient prefix
        // parsing can silently drop fractional seconds on offset formats.)
        // Normalise fractional seconds longer than 3 digits (SimpleDateFormat SSS
        // misreads longer fractions), then try every known shape strictly.
        val formats = PARSE_FORMATS.get()!!
        val normalized = FRACTIONAL_SECONDS_REGEX.replace(value, "$1")
        val pos = ParsePosition(0)
        for (i in 0 until if (normalized == value) 1 else 2) {
            val candidate = if (i == 0) value else normalized
            for (format in formats) {
                pos.index = 0
                pos.errorIndex = -1
                val date = format.parse(candidate, pos)
                if (date != null && pos.index == candidate.length) return date.time
            }
        }
        return ApiTimestamps.parse(value)?.time
    }

    /** Formats epoch millis as the ISO-8601 UTC shape the bulk endpoint expects. */
    fun formatIsoUtc(epochMs: Long): String =
        ISO_UTC_FORMAT.get()!!.format(Date(epochMs))

    /** Start (local midnight) of the calendar day containing [epochMs] in [zone]. */
    fun startOfDayMs(epochMs: Long, zone: TimeZone): Long {
        val cal = Calendar.getInstance(zone, Locale.US)
        cal.timeInMillis = epochMs
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Start of the day after the day starting at [dayStartMs]. */
    fun nextDayStartMs(dayStartMs: Long, zone: TimeZone): Long {
        val cal = Calendar.getInstance(zone, Locale.US)
        cal.timeInMillis = dayStartMs
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /** Last millisecond of the calendar day starting at [dayStartMs]. */
    fun endOfDayMs(dayStartMs: Long, zone: TimeZone): Long =
        nextDayStartMs(dayStartMs, zone) - 1L

    /** Epoch millis [days] calendar days before [epochMs] (same wall-clock time). */
    fun minusDays(epochMs: Long, days: Int, zone: TimeZone): Long {
        val cal = Calendar.getInstance(zone, Locale.US)
        cal.timeInMillis = epochMs
        cal.add(Calendar.DAY_OF_YEAR, -days)
        return cal.timeInMillis
    }
}
