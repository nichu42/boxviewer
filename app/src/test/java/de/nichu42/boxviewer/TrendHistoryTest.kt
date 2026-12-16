package de.nichu42.boxviewer

import de.nichu42.boxviewer.data.repository.HistoryAggregator
import de.nichu42.boxviewer.data.repository.HistoryGranularity
import de.nichu42.boxviewer.data.repository.parseTrendCsvLine
import de.nichu42.boxviewer.ui.SingleDateSelectableDates
import de.nichu42.boxviewer.ui.formatLocalizedDate
import de.nichu42.boxviewer.ui.parseLocalizedDate
import de.nichu42.boxviewer.ui.TREND_MAX_DOWNLOAD_BYTES
import de.nichu42.boxviewer.ui.TrendPreset
import de.nichu42.boxviewer.ui.TrendRange
import de.nichu42.boxviewer.ui.chooseTrendGranularity
import de.nichu42.boxviewer.ui.estimateCadenceSeconds
import de.nichu42.boxviewer.ui.objectIdEarliestMs
import de.nichu42.boxviewer.ui.estimateTrendBytes
import de.nichu42.boxviewer.ui.shouldWarnMobileData
import de.nichu42.boxviewer.ui.trendMaxSpanMs
import de.nichu42.boxviewer.ui.trendWindowMs
import de.nichu42.boxviewer.util.MeasurementTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TrendHistoryTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val berlin: TimeZone = TimeZone.getTimeZone("Europe/Berlin")

    // --- MeasurementTime ---

    @Test
    fun parsesApiTimestampShapes() {
        val iso = MeasurementTime.parseToEpochMs("2026-12-16T14:21:26.079Z")
        val spaced = MeasurementTime.parseToEpochMs("2026-12-16 14:21:26.079+00")
        assertEquals(iso, spaced)
        assertEquals(iso, MeasurementTime.parseToEpochMs("2026-12-16T14:21:26.079+00:00"))
        assertNull(MeasurementTime.parseToEpochMs("not-a-date"))
        assertNull(MeasurementTime.parseToEpochMs(null))
    }

    @Test
    fun isoFormattingRoundTrips() {
        val ms = MeasurementTime.parseToEpochMs("2026-06-10T12:00:00.000Z")!!
        assertEquals("2026-06-10T12:00:00Z", MeasurementTime.formatIsoUtc(ms))
    }

    @Test
    fun dayStartHandlesDstSpringForward() {
        // 2026-03-29 is the 23-hour day in Europe/Berlin.
        val dayStart = MeasurementTime.parseToEpochMs("2026-03-29T00:00:00.000Z")!!
        val localStart = MeasurementTime.startOfDayMs(dayStart + 12 * 3_600_000L, berlin)
        val next = MeasurementTime.nextDayStartMs(localStart, berlin)
        assertEquals(23 * 3_600_000L, next - localStart)
    }

    // --- Cadence + budget estimates ---

    @Test
    fun cadenceIsMedianSpacing() {
        val base = 1_000_000_000_000L
        // 60s spacing with one 5-minute gap and one duplicate timestamp.
        val stamps = listOf(base, base + 60_000, base + 60_000, base + 120_000, base + 420_000, base + 480_000)
        assertEquals(60.0, estimateCadenceSeconds(stamps)!!, 0.001)
        assertNull(estimateCadenceSeconds(listOf(base, base + 60_000)))
    }

    @Test
    fun budgetEstimatesScaleWithDensity() {
        // 1-minute sensor, 30 days: 43,200 points.
        val bytes30d = estimateTrendBytes(30L * 86_400_000L, 60.0)
        assertEquals(43_200L * 90L, bytes30d)
        assertTrue(bytes30d < TREND_MAX_DOWNLOAD_BYTES)
        // Max span for a 1-minute sensor is roughly 80 days, well under a year.
        val maxSpanDays = trendMaxSpanMs(60.0) / 86_400_000.0
        assertTrue(maxSpanDays in 75.0..85.0)
        // A 15-minute sensor fits a full year in the budget.
        assertTrue(estimateTrendBytes(365L * 86_400_000L, 900.0) < TREND_MAX_DOWNLOAD_BYTES)
    }

    @Test
    fun granularityLadder() {
        assertEquals(HistoryGranularity.RAW, chooseTrendGranularity(3600, 7 * 86_400_000L))
        assertEquals(HistoryGranularity.HOURLY, chooseTrendGranularity(3601, 7 * 86_400_000L))
        assertEquals(HistoryGranularity.HOURLY, chooseTrendGranularity(100_000, 30 * 86_400_000L))
        assertEquals(HistoryGranularity.SIX_HOURLY, chooseTrendGranularity(100_000, 90 * 86_400_000L))
        assertEquals(HistoryGranularity.DAILY, chooseTrendGranularity(100_000, 365 * 86_400_000L))
    }

    // --- Windows ---

    @Test
    fun presetWindowsAreDayAlignedExceptRolling24h() {
        val now = MeasurementTime.parseToEpochMs("2026-12-16T14:00:00.000Z")!!
        val (d7From, d7To) = trendWindowMs(TrendRange.PresetRange(TrendPreset.D7), now, utc)
        assertEquals(MeasurementTime.parseToEpochMs("2026-12-10T00:00:00.000Z"), d7From)
        assertEquals(MeasurementTime.parseToEpochMs("2026-12-16T23:59:59.999Z"), d7To)

        val (h24From, h24To) = trendWindowMs(TrendRange.PresetRange(TrendPreset.H24), now, utc)
        assertEquals(now - 86_400_000L, h24From)
        assertEquals(now, h24To)
    }

    // --- Aggregator ---

    @Test
    fun hourlyBucketsAggregateExactly() {
        val base = MeasurementTime.parseToEpochMs("2026-12-16T14:00:00.000Z")!!
        val agg = HistoryAggregator(HistoryGranularity.HOURLY, utc)
        agg.add(base + 10 * 60_000L, 10.0)
        agg.add(base + 40 * 60_000L, 20.0)
        agg.add(base + 70 * 60_000L, 30.0)
        val result = agg.result()
        assertEquals(2, result.buckets.size)
        val first = result.buckets[0]
        assertEquals(base, first.startMs)
        assertEquals(15.0, first.avg, 0.001)
        assertEquals(10.0, first.min, 0.001)
        assertEquals(2, first.count)
        assertEquals(3L, result.stats.count)
        assertEquals(20.0, result.stats.avg!!, 0.001)
    }

    @Test
    fun dailyBucketsUseLocalCalendarDay() {
        // 2026-06-01T23:30Z is already 2026-06-02 in Europe/Berlin (CEST, UTC+2).
        val lateUtc = MeasurementTime.parseToEpochMs("2026-06-01T23:30:00.000Z")!!
        val agg = HistoryAggregator(HistoryGranularity.DAILY, berlin)
        agg.add(lateUtc, 5.0)
        val bucket = agg.result().buckets.single()
        val expectedStart = MeasurementTime.startOfDayMs(lateUtc, berlin)
        assertEquals(expectedStart, bucket.startMs)
        val localDay = java.util.Calendar.getInstance(berlin).apply { timeInMillis = bucket.startMs }
        assertEquals(2, localDay.get(java.util.Calendar.DAY_OF_MONTH))
    }

    @Test
    fun rawModeUpgradesToHourlyPastCapWithoutLosingStats() {
        val base = MeasurementTime.parseToEpochMs("2026-12-16T14:00:00.000Z")!!
        val agg = HistoryAggregator(HistoryGranularity.RAW, utc, rawCap = 3)
        agg.add(base, 1.0)
        agg.add(base + 60_000L, 2.0)
        agg.add(base + 120_000L, 3.0)
        assertEquals(HistoryGranularity.RAW, agg.granularity)
        agg.add(base + 180_000L, 4.0)
        assertEquals(HistoryGranularity.HOURLY, agg.granularity)
        val result = agg.result()
        assertEquals(4L, result.stats.count)
        assertEquals(4, result.buckets.sumOf { it.count })
        assertTrue(result.rawPoints.isEmpty())
    }

    // --- CSV parsing ---

    @Test
    fun csvLineParsingFiltersSensorsAndBadRows() {
        val line = "abc123,2026-12-16T14:21:26.079Z,9.4,52.46,13.32"
        assertEquals(9.4, parseTrendCsvLine(line, "abc123")?.second!!, 0.001)
        assertNull(parseTrendCsvLine(line, "other"))
        assertNull(parseTrendCsvLine("sensorId,createdAt,value,lat,lon", "abc123"))
        assertNull(parseTrendCsvLine("abc123,2026-12-16T14:21:26.079Z,NaN-not-a-number,52.46,13.32", "abc123"))
        assertNull(parseTrendCsvLine("garbage", "abc123"))
    }

    // --- Mobile-data gate ---

    @Test
    fun mobileWarningGate() {
        val big = 5L * 1024 * 1024
        assertTrue(shouldWarnMobileData(isMetered = true, warnEnabled = true, estimatedBytes = big))
        assertFalse(shouldWarnMobileData(isMetered = false, warnEnabled = true, estimatedBytes = big))
        assertFalse(shouldWarnMobileData(isMetered = true, warnEnabled = false, estimatedBytes = big))
        assertFalse(shouldWarnMobileData(isMetered = true, warnEnabled = true, estimatedBytes = 1024L))
        assertFalse(shouldWarnMobileData(isMetered = true, warnEnabled = true, estimatedBytes = null))
    }

    // --- Sensor existence bound (ObjectId timestamp) ---

    @Test
    fun objectIdDecodesCreationTime() {
        // Berlin Steglitz sensor id (live probe box): first 4 bytes = 2019-05-13.
        val ms = objectIdEarliestMs("5cd9440aff898b001a3ba6c1", nowMs = 1_800_000_000_000L)!!
        val cal = java.util.Calendar.getInstance(utc).apply { timeInMillis = ms }
        assertEquals(2019, cal.get(java.util.Calendar.YEAR))
        assertEquals(java.util.Calendar.MAY, cal.get(java.util.Calendar.MONTH))
        // Non-ObjectId shapes and implausible dates are rejected (no bound).
        assertNull(objectIdEarliestMs("temp"))
        assertNull(objectIdEarliestMs("zzzzzzzzzzzzzzzzzzzzzzzz"))
        assertNull(objectIdEarliestMs("ffffffffffffffffffffffff", nowMs = 1_800_000_000_000L))
    }

    @Test
    fun singleDatePickerRestrictsToWindow() {
        val start = 1_000_000_000_000L
        val today = start + 10 * 86_400_000L
        // End field: selectable from start (sensor existed) to start + 7d budget.
        val dates = SingleDateSelectableDates(
            minUtcMs = start,
            maxUtcProvider = { start + 7 * 86_400_000L },
            todayUtcMs = today
        )
        assertFalse(dates.isSelectableDate(start - 86_400_000L))
        assertTrue(dates.isSelectableDate(start))
        assertTrue(dates.isSelectableDate(start + 7 * 86_400_000L))
        assertFalse(dates.isSelectableDate(start + 8 * 86_400_000L))
        assertFalse(dates.isSelectableDate(today + 86_400_000L))
    }

    @Test
    fun localizedDateParsingRoundTrips() {
        val dayStart = MeasurementTime.parseToEpochMs("2026-12-10T00:00:00.000Z")!!
        // US short style: M/d/yy
        val us = formatLocalizedDate(dayStart, java.util.Locale.US, utc)
        assertEquals(dayStart, parseLocalizedDate(us, java.util.Locale.US, utc))
        // German short style: dd.MM.yy
        val de = formatLocalizedDate(dayStart, java.util.Locale.GERMANY, berlin)
        val berlinDayStart = MeasurementTime.startOfDayMs(dayStart, berlin)
        assertEquals(berlinDayStart, parseLocalizedDate(de, java.util.Locale.GERMANY, berlin))
        // ISO fallback is locale-independent.
        assertEquals(dayStart, parseLocalizedDate("2026-12-10", java.util.Locale.GERMANY, utc))
        // Garbage and impossible dates are rejected.
        assertNull(parseLocalizedDate("not a date", java.util.Locale.US, utc))
        assertNull(parseLocalizedDate("2026-13-40", java.util.Locale.US, utc))
        assertNull(parseLocalizedDate("", java.util.Locale.US, utc))
    }

    @Test
    fun bulkBoxDataEndpointIsStreaming() {
        val method = de.nichu42.boxviewer.data.api.OpenSenseMapApi::class.java
            .declaredMethods
            .first { it.name == "getBoxData" }
        assertTrue(
            "getBoxData must be @Streaming so the byte budget aborts before buffering",
            method.isAnnotationPresent(retrofit2.http.Streaming::class.java)
        )
    }
}
