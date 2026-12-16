package de.nichu42.boxviewer.data.repository

import de.nichu42.boxviewer.util.MeasurementTime
import java.io.IOException
import java.util.TimeZone
import kotlin.math.floor

/** Thrown when a streamed trend download exceeds the byte budget. */
class HistoryBudgetExceededException : IOException("Trend download exceeded byte budget")

enum class HistoryGranularity { RAW, HOURLY, SIX_HOURLY, DAILY }

data class HistoryBucket(
    val startMs: Long,
    /** Exclusive bucket end. */
    val endMs: Long,
    val avg: Double,
    val min: Double,
    val max: Double,
    val count: Int
)

data class HistoryRawStats(
    val min: Double,
    val max: Double,
    val sum: Double,
    val count: Long
) {
    val avg: Double? get() = if (count > 0) sum / count else null
}

data class HistoryAggregateResult(
    val granularity: HistoryGranularity,
    /** Populated only in RAW mode (capped by the aggregator), ascending by time. */
    val rawPoints: List<Pair<Long, Double>>,
    val buckets: List<HistoryBucket>,
    val stats: HistoryRawStats
)

/**
 * Streaming aggregator for trend-history downloads: points are folded into
 * time buckets as they arrive, so even a year of minute data costs O(buckets)
 * memory. In RAW mode points are retained up to [rawCap]; past that the
 * aggregator upgrades to hourly buckets mid-stream (the estimate was wrong,
 * but memory stays bounded and no data is lost — stats remain exact).
 *
 * Raw overall stats (min/max/sum/count) are always exact regardless of mode.
 */
class HistoryAggregator(
    initialGranularity: HistoryGranularity,
    private val zone: TimeZone = TimeZone.getDefault(),
    private val rawCap: Int = RAW_POINT_CAP
) {
    var granularity: HistoryGranularity = initialGranularity
        private set

    private val rawPoints = mutableListOf<Pair<Long, Double>>()
    private val buckets = linkedMapOf<Long, BucketBuilder>()

    private var statMin = Double.POSITIVE_INFINITY
    private var statMax = Double.NEGATIVE_INFINITY
    private var statSum = 0.0
    private var statCount = 0L

    val pointCount: Long get() = statCount

    fun add(epochMs: Long, value: Double) {
        if (value < statMin) statMin = value
        if (value > statMax) statMax = value
        statSum += value
        statCount++

        if (granularity == HistoryGranularity.RAW) {
            rawPoints.add(epochMs to value)
            if (rawPoints.size > rawCap) upgradeToHourly()
        } else {
            bucketFor(epochMs).add(value)
        }
    }

    private fun upgradeToHourly() {
        granularity = HistoryGranularity.HOURLY
        rawPoints.forEach { (epochMs, value) -> bucketFor(epochMs).add(value) }
        rawPoints.clear()
    }

    private fun bucketFor(epochMs: Long): BucketBuilder {
        val start = bucketStartMs(epochMs)
        return buckets.getOrPut(start) { BucketBuilder(start, bucketEndMs(start)) }
    }

    private fun bucketStartMs(epochMs: Long): Long = when (granularity) {
        HistoryGranularity.RAW -> epochMs
        HistoryGranularity.HOURLY -> floorDiv(epochMs, HOUR_MS) * HOUR_MS
        HistoryGranularity.SIX_HOURLY -> floorDiv(epochMs, SIX_HOURS_MS) * SIX_HOURS_MS
        HistoryGranularity.DAILY -> MeasurementTime.startOfDayMs(epochMs, zone)
    }

    private fun bucketEndMs(startMs: Long): Long = when (granularity) {
        HistoryGranularity.RAW -> startMs
        HistoryGranularity.HOURLY -> startMs + HOUR_MS
        HistoryGranularity.SIX_HOURLY -> startMs + SIX_HOURS_MS
        HistoryGranularity.DAILY -> MeasurementTime.nextDayStartMs(startMs, zone)
    }

    fun result(): HistoryAggregateResult {
        val stats = HistoryRawStats(
            min = if (statCount > 0) statMin else 0.0,
            max = if (statCount > 0) statMax else 0.0,
            sum = statSum,
            count = statCount
        )
        return if (granularity == HistoryGranularity.RAW) {
            HistoryAggregateResult(
                granularity = granularity,
                rawPoints = rawPoints.sortedBy { it.first },
                buckets = emptyList(),
                stats = stats
            )
        } else {
            HistoryAggregateResult(
                granularity = granularity,
                rawPoints = emptyList(),
                buckets = buckets.values.sortedBy { it.startMs }.map { it.build() },
                stats = stats
            )
        }
    }

    private class BucketBuilder(val startMs: Long, val endMs: Long) {
        private var sum = 0.0
        private var count = 0
        private var min = Double.POSITIVE_INFINITY
        private var max = Double.NEGATIVE_INFINITY

        fun add(value: Double) {
            sum += value
            count++
            if (value < min) min = value
            if (value > max) max = value
        }

        fun build(): HistoryBucket = HistoryBucket(
            startMs = startMs,
            endMs = endMs,
            avg = if (count > 0) sum / count else 0.0,
            min = if (count > 0) min else 0.0,
            max = if (count > 0) max else 0.0,
            count = count
        )
    }

    companion object {
        const val RAW_POINT_CAP = 3600
        private const val HOUR_MS = 3_600_000L
        private const val SIX_HOURS_MS = 6 * HOUR_MS

        private fun floorDiv(value: Long, divisor: Long): Long =
            floor(value.toDouble() / divisor).toLong()
    }
}
