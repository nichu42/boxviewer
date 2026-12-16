package de.nichu42.boxviewer

import de.nichu42.boxviewer.data.api.Measurement
import de.nichu42.boxviewer.ui.SENSOR_HISTORY_STALE_MS
import de.nichu42.boxviewer.ui.SensorHistoryEntry
import de.nichu42.boxviewer.ui.shouldRefreshSensorHistory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorHistoryRefreshTest {

    private fun entry(fetchedAtMs: Long, lastAttemptAtMs: Long = fetchedAtMs) =
        SensorHistoryEntry(
            measurements = listOf(Measurement(value = "21.5", createdAt = "2026-06-10T12:00:00Z")),
            fetchedAtMs = fetchedAtMs,
            lastAttemptAtMs = lastAttemptAtMs
        )

    @Test
    fun missingEntryAlwaysLoadsUnlessAlreadyLoading() {
        assertTrue(shouldRefreshSensorHistory(null, nowMs = 1_000L, force = false, isLoading = false))
        assertFalse(shouldRefreshSensorHistory(null, nowMs = 1_000L, force = false, isLoading = true))
    }

    @Test
    fun freshEntrySkipsUntilStale() {
        val e = entry(fetchedAtMs = 0L)
        assertFalse(shouldRefreshSensorHistory(e, nowMs = SENSOR_HISTORY_STALE_MS - 1, force = false, isLoading = false))
        assertTrue(shouldRefreshSensorHistory(e, nowMs = SENSOR_HISTORY_STALE_MS, force = false, isLoading = false))
    }

    @Test
    fun forceRefreshesEvenWhenFreshButNeverWhileLoading() {
        val e = entry(fetchedAtMs = 0L)
        assertTrue(shouldRefreshSensorHistory(e, nowMs = 1_000L, force = true, isLoading = false))
        assertFalse(shouldRefreshSensorHistory(e, nowMs = 1_000L, force = true, isLoading = true))
    }

    @Test
    fun recentFailedAttemptThrottlesRetryUntilDelayPasses() {
        // Fetched long ago (stale), but the last refresh attempt failed just now:
        // rapid collapse/re-expand must not hammer the endpoint.
        val failedAt = 10 * SENSOR_HISTORY_STALE_MS
        val e = entry(fetchedAtMs = 0L, lastAttemptAtMs = failedAt)
        assertFalse(shouldRefreshSensorHistory(e, nowMs = failedAt + 1_000L, force = false, isLoading = false))
        assertTrue(shouldRefreshSensorHistory(e, nowMs = failedAt + SENSOR_HISTORY_STALE_MS, force = false, isLoading = false))
        // A manual force still bypasses the retry throttle.
        assertTrue(shouldRefreshSensorHistory(e, nowMs = failedAt + 1_000L, force = true, isLoading = false))
    }
}
