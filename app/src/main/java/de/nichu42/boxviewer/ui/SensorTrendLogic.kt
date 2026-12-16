package de.nichu42.boxviewer.ui

import androidx.compose.material3.SelectableDates
import de.nichu42.boxviewer.data.repository.HistoryGranularity
import de.nichu42.boxviewer.util.MeasurementTime
import java.text.DateFormat
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure decision logic for the sensor trend (history) page: time windows,
 * download-budget estimates, cadence estimation, aggregation ladder, and the
 * metered-connection warning gate. Kept Android-free so it is unit-testable.
 */

/** Hard download budget for one trend fetch, in received bytes (CSV transport). */
internal const val TREND_MAX_DOWNLOAD_BYTES = 10L * 1024 * 1024

/** Conservative planning cost per point, used for budget gating. */
internal const val TREND_PLANNING_BYTES_PER_POINT = 90L

/** Measured CSV cost per point, used as the progress-bar denominator. */
internal const val TREND_MEASURED_BYTES_PER_POINT = 73L

/** Above this estimated size, warn before downloading over a metered connection. */
internal const val TREND_MOBILE_WARN_BYTES = 2L * 1024 * 1024

/** Raw points are rendered as-is up to this count (matches the web UI threshold). */
internal const val TREND_RAW_POINT_LIMIT = 3600L

private const val DAY_MS = 86_400_000L

enum class TrendPreset(val days: Int, val rollingWindow: Boolean = false) {
    H24(1, rollingWindow = true),
    D7(7),
    D30(30),
    Y1(365)
}

sealed interface TrendRange {
    data class PresetRange(val preset: TrendPreset) : TrendRange
    data class CustomRange(val fromMs: Long, val toMs: Long) : TrendRange
}

/**
 * Epoch-millis window for [range] at [nowMs] in [zone]. Day presets align to
 * calendar days (stable cache keys within a day); the 24h preset rolls.
 */
internal fun trendWindowMs(range: TrendRange, nowMs: Long, zone: TimeZone): Pair<Long, Long> =
    when (range) {
        is TrendRange.CustomRange -> range.fromMs to range.toMs
        is TrendRange.PresetRange -> {
            val preset = range.preset
            if (preset.rollingWindow) {
                (nowMs - preset.days * DAY_MS) to nowMs
            } else {
                val todayStart = MeasurementTime.startOfDayMs(nowMs, zone)
                val from = MeasurementTime.minusDays(todayStart, preset.days - 1, zone)
                val to = MeasurementTime.endOfDayMs(todayStart, zone)
                from to to
            }
        }
    }

internal fun trendCacheKey(range: TrendRange): String = when (range) {
    is TrendRange.PresetRange -> "preset:${range.preset.name}"
    is TrendRange.CustomRange -> "custom:${range.fromMs}:${range.toMs}"
}

/** Median spacing (seconds) between consecutive timestamps, or null if unusable. */
internal fun estimateCadenceSeconds(timestampsMs: List<Long>): Double? {
    if (timestampsMs.size < 3) return null
    val deltas = timestampsMs.sorted().zipWithNext { a, b -> b - a }
        .filter { it > 0 }
        .sorted()
    if (deltas.size < 2) return null
    val medianMs = deltas[deltas.size / 2]
    return medianMs / 1000.0
}

internal fun estimateTrendPoints(spanMs: Long, cadenceSeconds: Double): Long {
    if (cadenceSeconds <= 0.0 || spanMs <= 0) return 0L
    return (spanMs / 1000.0 / cadenceSeconds).toLong()
}

internal fun estimateTrendBytes(spanMs: Long, cadenceSeconds: Double): Long =
    estimateTrendPoints(spanMs, cadenceSeconds) * TREND_PLANNING_BYTES_PER_POINT

/** Longest span whose estimated size stays within the download budget. */
internal fun trendMaxSpanMs(cadenceSeconds: Double): Long {
    if (cadenceSeconds <= 0.0) return 0L
    return (TREND_MAX_DOWNLOAD_BYTES / TREND_PLANNING_BYTES_PER_POINT) *
        (cadenceSeconds * 1000.0).toLong()
}

internal fun trendWithinBudget(estimatedBytes: Long): Boolean =
    estimatedBytes <= TREND_MAX_DOWNLOAD_BYTES

/**
 * Aggregation ladder: raw while the estimated point count is small, then the
 * coarser bucket that keeps the chart phone-readable for the span.
 */
internal fun chooseTrendGranularity(estimatedPoints: Long, spanMs: Long): HistoryGranularity {
    if (estimatedPoints <= TREND_RAW_POINT_LIMIT) return HistoryGranularity.RAW
    val spanDays = spanMs.toDouble() / DAY_MS
    return when {
        spanDays <= 31.0 -> HistoryGranularity.HOURLY
        spanDays <= 100.0 -> HistoryGranularity.SIX_HOURLY
        else -> HistoryGranularity.DAILY
    }
}

/**
 * Earliest plausible data time for a sensor, decoded from its Mongo ObjectId
 * (first 4 bytes = creation epoch seconds). The API exposes no
 * first-measurement field, so this is the only free bound available; picker
 * restriction sanity-checks it (24-hex shape, plausible date range) and falls
 * back to unbounded when the ID scheme ever changes. Gaps after creation and
 * any server-side retention purge still surface as the empty state.
 */
internal fun objectIdEarliestMs(sensorId: String, nowMs: Long = System.currentTimeMillis()): Long? {
    if (sensorId.length != 24) return null
    val hexPrefix = sensorId.substring(0, 8)
    if (!hexPrefix.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val epochMs = hexPrefix.toLong(16) * 1000L
    val minPlausible = 1_325_376_000_000L // 2012-01-01T00:00:00Z (openSenseMap's founding era)
    return if (epochMs in minPlausible..(nowMs + 86_400_000L)) epochMs else null
}

/** Formats a local day start in the locale's short date style (for typed fields). */
internal fun formatLocalizedDate(dayStartMs: Long, locale: Locale, zone: TimeZone): String {
    val format = DateFormat.getDateInstance(DateFormat.SHORT, locale)
    format.timeZone = zone
    return format.format(Date(dayStartMs))
}

/**
 * Parses a typed date in the locale's short style (or ISO `yyyy-MM-dd`) to the
 * local day start in [zone]. Strict full-string matching; null when invalid.
 */
internal fun parseLocalizedDate(text: String, locale: Locale, zone: TimeZone): Long? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    // Locale short format first.
    val shortFormat = DateFormat.getDateInstance(DateFormat.SHORT, locale).apply {
        timeZone = zone
        isLenient = false
    }
    val shortPos = ParsePosition(0)
    val shortDate = shortFormat.parse(trimmed, shortPos)
    if (shortDate != null && shortPos.index == trimmed.length) {
        return MeasurementTime.startOfDayMs(shortDate.time, zone)
    }
    // Unambiguous ISO fallback (yyyy-MM-dd), read as a plain calendar date.
    val isoFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
        isLenient = false
    }
    val isoPos = ParsePosition(0)
    val isoDate = isoFormat.parse(trimmed, isoPos)
    if (isoDate != null && isoPos.index == trimmed.length) {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply {
            timeInMillis = isoDate.time
        }
        val local = Calendar.getInstance(zone, Locale.US)
        local.clear()
        local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
        return local.timeInMillis
    }
    return null
}

/**
 * Date restriction for one field of the custom-range sheet: selectable range
 * is [minUtcMs, min(maxUtcProvider(), todayUtcMs)] in picker UTC millis.
 */
internal class SingleDateSelectableDates(
    private val minUtcMs: Long,
    private val maxUtcProvider: () -> Long,
    private val todayUtcMs: Long
) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long): Boolean =
        utcTimeMillis in minUtcMs..minOf(maxUtcProvider(), todayUtcMs)
}

/** Whether to show the mobile-data confirmation before a download. */
internal fun shouldWarnMobileData(
    isMetered: Boolean,
    warnEnabled: Boolean,
    estimatedBytes: Long?
): Boolean = isMetered && warnEnabled && (estimatedBytes ?: 0L) > TREND_MOBILE_WARN_BYTES
