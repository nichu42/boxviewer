package de.nichu42.boxviewer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.nichu42.boxviewer.data.api.Measurement
import de.nichu42.boxviewer.data.api.SenseBox
import de.nichu42.boxviewer.data.db.SenseBoxDatabase
import de.nichu42.boxviewer.data.db.SensorCacheEntity
import de.nichu42.boxviewer.data.repository.HistoryAggregateResult
import de.nichu42.boxviewer.data.repository.HistoryBudgetExceededException
import de.nichu42.boxviewer.data.repository.SenseBoxRepository
import de.nichu42.boxviewer.util.AqiSystem
import de.nichu42.boxviewer.util.MeasurementTime
import de.nichu42.boxviewer.util.SensorDisplayConverter
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import de.nichu42.boxviewer.util.AqiCalculator
import de.nichu42.boxviewer.util.AqiResult
import de.nichu42.boxviewer.util.SensorSortKey
import de.nichu42.boxviewer.R
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import androidx.core.content.edit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import de.nichu42.boxviewer.widget.SenseBoxWidgetProvider

// Start close to the user so the API's 20-result cap cannot crowd out the nearest stations.
private const val NEARBY_MIN_RADIUS_METERS = 2_000
private const val MIN_NEARBY_RESULTS = 5
private val NEARBY_RADIUS_STEPS_METERS = listOf(
    2_000, 5_000, 10_000, 25_000, 50_000, 100_000, 250_000, 500_000
)

/** How long a cached sensor history stays fresh (matches the 60s latest-value cache window). */
internal const val SENSOR_HISTORY_STALE_MS = 60_000L

/**
 * One sensor's cached chart history plus when it was fetched. [fetchedAtMs]
 * drives stale-on-re-expand; [lastAttemptAtMs] throttles retries after a
 * failed refresh (which keeps the old measurements).
 */
data class SensorHistoryEntry(
    val measurements: List<Measurement>,
    val fetchedAtMs: Long,
    val lastAttemptAtMs: Long = fetchedAtMs
)

/**
 * Whether a (re)fetch should happen now: always when there is no entry or the
 * caller forces it (manual refresh), otherwise only once the entry is stale
 * and the last attempt wasn't a recent failure. Never while already loading.
 */
internal fun shouldRefreshSensorHistory(
    entry: SensorHistoryEntry?,
    nowMs: Long,
    force: Boolean,
    isLoading: Boolean
): Boolean {
    if (isLoading) return false
    if (entry == null || force) return true
    if (nowMs - entry.fetchedAtMs < SENSOR_HISTORY_STALE_MS) return false
    return nowMs - entry.lastAttemptAtMs >= SENSOR_HISTORY_STALE_MS
}

/** One chart point on the trend page; bucket fields are set for aggregated tiers. */
data class TrendPoint(
    val value: Double,
    val epochMs: Long,
    val bucketStartMs: Long? = null,
    val bucketEndMs: Long? = null,
    val bucketMin: Double? = null,
    val bucketMax: Double? = null,
    val bucketCount: Int? = null
)

data class TrendStats(
    val min: Double,
    val max: Double,
    val avg: Double?,
    val rawCount: Long,
    val chartPointCount: Int
)

enum class TrendError { NETWORK, BUDGET_EXCEEDED, UNAVAILABLE_SENSOR }

/** Immutable snapshot of the trend page; [pendingRange] awaits mobile-data consent. */
data class TrendUiState(
    val boxId: String = "",
    val sensorId: String = "",
    val cadenceSeconds: Double? = null,
    val maxSpanMs: Long? = null,
    val earliestDataMs: Long? = null,
    val activeRange: TrendRange? = null,
    val pendingRange: TrendRange? = null,
    val pendingEstimatedBytes: Long? = null,
    val pendingExpectedBytes: Long? = null,
    val lastRequestedRange: TrendRange? = null,
    val lastRequestedWindowToMs: Long? = null,
    val isLoading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val displayPoints: List<TrendPoint> = emptyList(),
    val displayUnit: String? = null,
    val stats: TrendStats? = null,
    val error: TrendError? = null,
    val isEmptyResult: Boolean = false
)

private data class TrendCacheEntry(
    val points: List<TrendPoint>,
    val stats: TrendStats?,
    val displayUnit: String?,
    val fetchedAtMs: Long,
    val windowToMs: Long
)

class SenseBoxViewModel(application: Application) : AndroidViewModel(application) {

    private val db = SenseBoxDatabase.getDatabase(application)
    private val repository = SenseBoxRepository(application, db)

    val savedBoxes: StateFlow<List<de.nichu42.boxviewer.data.db.SavedBoxEntity>> = repository.savedBoxes
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    enum class AppTheme(val label: String) {
        SYSTEM("System"),
        LIGHT("Light"),
        DARK("Dark")
    }

    private val _useConditionalFormatting = MutableStateFlow(true)
    val useConditionalFormatting: StateFlow<Boolean> = _useConditionalFormatting.asStateFlow()

    private val _hapticChartFeedback = MutableStateFlow(true)
    val hapticChartFeedback: StateFlow<Boolean> = _hapticChartFeedback.asStateFlow()

    private val _warnLargeDownloadsOnMobileData = MutableStateFlow(true)
    val warnLargeDownloadsOnMobileData: StateFlow<Boolean> = _warnLargeDownloadsOnMobileData.asStateFlow()

    private val _temperatureUnit = MutableStateFlow("°C")
    val temperatureUnit: StateFlow<String> = _temperatureUnit.asStateFlow()

    private val _pressureUnit = MutableStateFlow("hPa")
    val pressureUnit: StateFlow<String> = _pressureUnit.asStateFlow()

    private val _windUnit = MutableStateFlow("m/s")
    val windUnit: StateFlow<String> = _windUnit.asStateFlow()

    private val _formatPressure = MutableStateFlow(true)
    val formatPressure: StateFlow<Boolean> = _formatPressure.asStateFlow()

    private val _appTheme = MutableStateFlow(AppTheme.SYSTEM)
    val appTheme: StateFlow<AppTheme> = _appTheme.asStateFlow()

    private val _aqiSystem = MutableStateFlow(AqiSystem.US_EPA)
    val aqiSystem: StateFlow<AqiSystem> = _aqiSystem.asStateFlow()

    private val _lastUpdatedMinutes = MutableStateFlow(60) // Default 60 minutes (1 hour)
    val lastUpdatedMinutes: StateFlow<Int> = _lastUpdatedMinutes.asStateFlow()

    fun setLastUpdatedMinutes(minutes: Int) {
        _lastUpdatedMinutes.value = minutes
    }

    fun toggleSensorExpanded(sensorId: String) {
        val current = _expandedSensorIds.value
        _expandedSensorIds.value = if (sensorId in current) current - sensorId else current + sensorId
    }

    /** Expands a sensor without toggling it off — used for widget deep links (#61). */
    fun expandSensor(sensorId: String) {
        _expandedSensorIds.value = _expandedSensorIds.value + sensorId
    }

    /**
     * Loads a sensor's history when it is missing or stale (>60s old) — so
     * re-expanding a card refreshes its chart, while a fresh one is a no-op.
     */
    fun loadSensorHistoryIfNeeded(boxId: String, sensorId: String, limit: Int) {
        fetchSensorHistory(boxId, sensorId, limit, force = false)
    }

    /** Manual refresh: force-refetches every currently expanded sensor's chart, in place. */
    fun refreshExpandedSensorHistories(boxId: String) {
        _expandedSensorIds.value.forEach { sensorId ->
            fetchSensorHistory(boxId, sensorId, historyLimit(sensorId), force = true)
        }
    }

    private fun historyLimit(sensorId: String): Int =
        if (sensorId == "virtual_aqi") 150 else 30

    private fun fetchSensorHistory(boxId: String, sensorId: String, limit: Int, force: Boolean) {
        val key = "$boxId/$sensorId"
        val nowMs = System.currentTimeMillis()
        val isLoading = key in _sensorHistoryLoading.value
        if (!shouldRefreshSensorHistory(_sensorHistoryCache.value[key], nowMs, force, isLoading)) return
        // Mark loading synchronously so back-to-back triggers cannot double-fetch.
        _sensorHistoryLoading.value += key
        viewModelScope.launch {
            try {
                val measurements = getSensorData(boxId, sensorId, limit).reversed()
                val fetchedAtMs = System.currentTimeMillis()
                val existing = _sensorHistoryCache.value[key]
                _sensorHistoryCache.value += key to if (existing != null && existing.measurements == measurements) {
                    // Identical points: keep the existing list instance so the chart
                    // (and any scrub selection on it) is not reset for no change.
                    existing.copy(fetchedAtMs = fetchedAtMs, lastAttemptAtMs = fetchedAtMs)
                } else {
                    SensorHistoryEntry(measurements, fetchedAtMs, fetchedAtMs)
                }
            } catch (e: Exception) {
                // Keep any existing chart; only advance the attempt time so rapid
                // collapse/re-expand cycles do not hammer a failing endpoint.
                _sensorHistoryCache.value[key]?.let { existing ->
                    _sensorHistoryCache.value += key to existing.copy(
                        lastAttemptAtMs = System.currentTimeMillis()
                    )
                }
                e.printStackTrace()
            } finally {
                _sensorHistoryLoading.value -= key
            }
        }
    }

    fun clearDetailScreenCache() {
        _sensorHistoryCache.value = emptyMap()
        _sensorHistoryLoading.value = emptySet()
        _expandedSensorIds.value = emptySet()
        trendCache.clear()
    }

    // ---- Sensor trend (history exploration) page state ----

    private val _trendState = MutableStateFlow(TrendUiState())
    val trendState: StateFlow<TrendUiState> = _trendState.asStateFlow()

    private val trendCache = mutableMapOf<String, TrendCacheEntry>()
    private var trendJob: Job? = null

    private data class TrendSensorRef(
        val phenomenon: String,
        val targetSensorId: String,
        val sourceUnit: String?
    )

    /**
     * (Re)derives the sensor's cadence from its cached 48h history and updates
     * the budget-derived limits. Safe to call repeatedly; never touches the
     * active/pending range or already-loaded points.
     */
    fun prepareTrend(boxId: String, sensorId: String) {
        val current = _trendState.value
        if (current.boxId != boxId || current.sensorId != sensorId) {
            _trendState.value = TrendUiState(boxId = boxId, sensorId = sensorId)
        }
        val history = _sensorHistoryCache.value["$boxId/$sensorId"]?.measurements.orEmpty()
        val timestamps = history.mapNotNull { MeasurementTime.parseToEpochMs(it.createdAt) }
        val cadence = estimateCadenceSeconds(timestamps)
        val maxSpan = cadence?.let { trendMaxSpanMs(it) } ?: (30L * 86_400_000L)
        _trendState.value = _trendState.value.copy(
            boxId = boxId,
            sensorId = sensorId,
            cadenceSeconds = cadence,
            maxSpanMs = maxSpan,
            earliestDataMs = trendEarliestDataMs(sensorId)
        )
    }

    /** Stages [range] as pending; the UI may gate it behind the mobile-data warning. */
    fun requestTrendRange(range: TrendRange) {
        val state = _trendState.value
        val now = System.currentTimeMillis()
        val (fromMs, toMs) = trendWindowMs(range, now, TimeZone.getDefault())
        val cadence = state.cadenceSeconds ?: 60.0
        val spanMs = (toMs - fromMs).coerceAtLeast(0)
        val estimated = estimateTrendBytes(spanMs, cadence)
        val expected = estimateTrendPoints(spanMs, cadence) * TREND_MEASURED_BYTES_PER_POINT
        _trendState.value = state.copy(
            pendingRange = range,
            pendingEstimatedBytes = estimated,
            pendingExpectedBytes = expected,
            error = null
        )
    }

    fun cancelTrendPending() {
        _trendState.value = _trendState.value.copy(pendingRange = null, pendingEstimatedBytes = null, pendingExpectedBytes = null)
    }

    fun cancelTrendDownload() {
        trendJob?.cancel()
        trendJob = null
        _trendState.value = _trendState.value.copy(
            isLoading = false,
            pendingRange = null,
            pendingEstimatedBytes = null, pendingExpectedBytes = null
        )
    }

    /** Requests the longest range the download budget allows, ending at the last requested end. */
    fun useLongestAllowedTrendRange() {
        val state = _trendState.value
        val toMs = state.lastRequestedWindowToMs ?: System.currentTimeMillis()
        val span = state.maxSpanMs ?: (30L * 86_400_000L)
        requestTrendRange(TrendRange.CustomRange(fromMs = toMs - span, toMs = toMs))
    }

    fun confirmTrendDownload(dontAskAgain: Boolean) {
        if (dontAskAgain) setWarnLargeDownloadsOnMobileData(false)
        val state = _trendState.value
        val range = state.pendingRange ?: return
        trendJob?.cancel()
        trendJob = viewModelScope.launch {
            val zone = TimeZone.getDefault()
            val now = System.currentTimeMillis()
            val requestedWindow = trendWindowMs(range, now, zone)
            // Never ask the API for time before the sensor existed.
            val fromMs = _trendState.value.earliestDataMs?.let {
                maxOf(requestedWindow.first, it)
            } ?: requestedWindow.first
            val toMs = requestedWindow.second
            val spanMs = (toMs - fromMs).coerceAtLeast(0)
            val cadence = _trendState.value.cadenceSeconds ?: 60.0
            val estimatedPoints = estimateTrendPoints(spanMs, cadence)
            val granularity = chooseTrendGranularity(estimatedPoints, spanMs)
            val cacheKey = "${state.boxId}/${state.sensorId}/${trendCacheKey(range)}/" +
                "${_temperatureUnit.value}|${_pressureUnit.value}|${_windUnit.value}|${_formatPressure.value}|${_aqiSystem.value.name}"
            val todayStart = MeasurementTime.startOfDayMs(now, zone)
            val immutablePast = toMs < todayStart
            val cached = trendCache[cacheKey]
            if (cached != null && (immutablePast || now - cached.fetchedAtMs < SENSOR_HISTORY_STALE_MS)) {
                _trendState.value = _trendState.value.copy(
                    activeRange = range,
                    pendingRange = null,
                    pendingEstimatedBytes = null, pendingExpectedBytes = null,
                    isLoading = false,
                    displayPoints = cached.points,
                    displayUnit = cached.displayUnit,
                    stats = cached.stats,
                    isEmptyResult = cached.points.isEmpty(),
                    error = null
                )
                return@launch
            }
            _trendState.value = _trendState.value.copy(
                isLoading = true,
                downloadedBytes = 0L,
                error = null,
                lastRequestedRange = range,
                lastRequestedWindowToMs = toMs
            )
            try {
                val resolved = resolveTrendSensor(state.boxId, state.sensorId)
                if (resolved == null) {
                    _trendState.value = _trendState.value.copy(
                        isLoading = false,
                        pendingRange = null,
                        pendingEstimatedBytes = null, pendingExpectedBytes = null,
                        error = TrendError.UNAVAILABLE_SENSOR
                    )
                    return@launch
                }
                val result = repository.fetchTrendHistory(
                    boxId = state.boxId,
                    phenomenon = resolved.phenomenon,
                    targetSensorId = resolved.targetSensorId,
                    fromIso = MeasurementTime.formatIsoUtc(fromMs),
                    toIso = MeasurementTime.formatIsoUtc(toMs),
                    granularity = granularity,
                    zone = zone,
                    maxBytes = TREND_MAX_DOWNLOAD_BYTES,
                    onBytesReceived = { bytes ->
                        _trendState.update { it.copy(downloadedBytes = bytes) }
                    }
                )
                val (points, stats, displayUnit) = buildTrendDisplay(result, state.sensorId, resolved.sourceUnit)
                trendCache[cacheKey] = TrendCacheEntry(
                    points = points,
                    stats = stats,
                    displayUnit = displayUnit,
                    fetchedAtMs = System.currentTimeMillis(),
                    windowToMs = toMs
                )
                _trendState.value = _trendState.value.copy(
                    activeRange = range,
                    pendingRange = null,
                    pendingEstimatedBytes = null, pendingExpectedBytes = null,
                    isLoading = false,
                    displayPoints = points,
                    displayUnit = displayUnit,
                    stats = stats,
                    isEmptyResult = result.stats.count == 0L,
                    error = null
                )
            } catch (e: HistoryBudgetExceededException) {
                _trendState.value = _trendState.value.copy(
                    isLoading = false,
                    pendingRange = null,
                    pendingEstimatedBytes = null, pendingExpectedBytes = null,
                    error = TrendError.BUDGET_EXCEEDED
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                _trendState.value = _trendState.value.copy(
                    isLoading = false,
                    pendingRange = null,
                    pendingEstimatedBytes = null, pendingExpectedBytes = null,
                    error = TrendError.NETWORK
                )
            }
        }
    }

    private fun findPmSensor(sensors: List<SensorCacheEntity>): SensorCacheEntity? {
        val pm25 = sensors.firstOrNull {
            val title = it.sensorTitle.lowercase()
            title.contains("pm2.5") || title.contains("pm25") || (it.sensorUnit?.contains("g/m") == true && !title.contains("pm10"))
        }
        val pm10 = sensors.firstOrNull {
            val title = it.sensorTitle.lowercase()
            title.contains("pm10") || (it.sensorUnit?.contains("g/m") == true && title.contains("pm10"))
        }
        return pm25 ?: pm10
    }

    /** Earliest selectable date for the picker, from the sensor's ObjectId timestamp. */
    private fun trendEarliestDataMs(sensorId: String): Long? {
        val targetId = if (sensorId == "virtual_aqi") {
            findPmSensor(_cachedSensors.value)?.sensorId
        } else {
            sensorId
        }
        return targetId?.let { objectIdEarliestMs(it) }
    }

    private suspend fun resolveTrendSensor(boxId: String, sensorId: String): TrendSensorRef? {
        val sensors = repository.getCachedSensors(boxId)
        if (sensorId == "virtual_aqi") {
            val target = findPmSensor(sensors) ?: return null
            if (target.sensorTitle.isBlank()) return null
            return TrendSensorRef(target.sensorTitle, target.sensorId, target.sensorUnit)
        }
        val entity = sensors.firstOrNull { it.sensorId == sensorId } ?: return null
        if (entity.sensorTitle.isBlank()) return null
        return TrendSensorRef(entity.sensorTitle, entity.sensorId, entity.sensorUnit)
    }

    private fun buildTrendDisplay(
        result: HistoryAggregateResult,
        sensorId: String,
        sourceUnit: String?
    ): Triple<List<TrendPoint>, TrendStats?, String?> {
        val isAqi = sensorId == "virtual_aqi"
        fun hardware(v: Double) = SensorDisplayConverter.convert(
            rawValue = v.toString(),
            sourceUnit = sourceUnit,
            temperatureUnit = _temperatureUnit.value,
            pressureUnit = _pressureUnit.value,
            windUnit = _windUnit.value,
            formatPressure = _formatPressure.value
        )
        fun displayValue(raw: Double): Double? = if (isAqi) {
            aqiChartDisplayValue(calculateInstantCastForBox(raw)).toDoubleOrNull()
        } else {
            hardware(raw).numericValue
        }
        val displayUnit = if (isAqi) null else (hardware(0.0).unit ?: sourceUnit)

        val points = mutableListOf<TrendPoint>()
        if (result.rawPoints.isNotEmpty()) {
            result.rawPoints.forEach { (epochMs, raw) ->
                displayValue(raw)?.let { points.add(TrendPoint(value = it, epochMs = epochMs)) }
            }
        } else {
            result.buckets.forEach { bucket ->
                val avg = displayValue(bucket.avg) ?: return@forEach
                points.add(
                    TrendPoint(
                        value = avg,
                        epochMs = bucket.startMs,
                        bucketStartMs = bucket.startMs,
                        bucketEndMs = bucket.endMs,
                        bucketMin = displayValue(bucket.min),
                        bucketMax = displayValue(bucket.max),
                        bucketCount = bucket.count
                    )
                )
            }
        }
        val rawStats = result.stats
        val stats = if (rawStats.count == 0L) null else {
            val min = displayValue(rawStats.min)
            val max = displayValue(rawStats.max)
            if (min == null || max == null) null else TrendStats(
                min = min,
                max = max,
                avg = if (isAqi) null else rawStats.avg?.let { displayValue(it) },
                rawCount = rawStats.count,
                chartPointCount = points.size
            )
        }
        return Triple(points, stats, displayUnit)
    }

    data class OpenSenseMapStats(
        val boxesCount: String,
        val measurementsCount: String,
        val measurementsLastMinute: String
    )

    private val _globalStats = MutableStateFlow<OpenSenseMapStats?>(null)
    val globalStats: StateFlow<OpenSenseMapStats?> = _globalStats.asStateFlow()

    private val _isLoadingStats = MutableStateFlow(false)
    val isLoadingStats: StateFlow<Boolean> = _isLoadingStats.asStateFlow()

    private val _statsError = MutableStateFlow<String?>(null)
    val statsError: StateFlow<String?> = _statsError.asStateFlow()

    fun fetchGlobalStats() {
        viewModelScope.launch {
            _isLoadingStats.value = true
            _statsError.value = null
            try {
                val response = repository.getStats(human = true)
                if (response.size >= 3) {
                    _globalStats.value = OpenSenseMapStats(
                        boxesCount = response[0],
                        measurementsCount = response[1],
                        measurementsLastMinute = response[2]
                    )
                } else {
                    _statsError.value = getApplication<Application>().getString(R.string.error_invalid_stats_format)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _statsError.value = getApplication<Application>().getString(R.string.error_failed_to_load_stats, e.localizedMessage ?: e.message ?: "")
            } finally {
                _isLoadingStats.value = false
            }
        }
    }

    init {
        // Register in-memory caches for OS memory pressure callbacks (Play Feb 2027 Anon RSS/Bitmap thresholds).
        // Sensor history is deliberately NOT cleared here: the lists are tiny (30-150
        // measurements per sensor), and clearing them while a sensor card is expanded
        // left the trend chart stuck on the single-point fallback with no reload
        // trigger (#60). History is cleared on box switch, pull-to-refresh, and
        // onCleared() instead.
        de.nichu42.boxviewer.util.MemoryTrimmer.register {
            boxLastUpdatedCache.clear()
            boxLastUpdatedTextCache.clear()
            boxAddressCache.clear()
            boxFullAddressCache.clear()
            _boxLocations.value = emptyMap()
            trendCache.clear()
        }

        val prefs = getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
        _useConditionalFormatting.value = prefs.getBoolean("use_conditional_formatting", true)
        _hapticChartFeedback.value = prefs.getBoolean("haptic_chart_feedback", true)
        _warnLargeDownloadsOnMobileData.value = prefs.getBoolean("warn_large_downloads_on_mobile_data", true)

        val oldFahrenheit = prefs.getBoolean("use_fahrenheit", false)
        val defaultTemp = if (oldFahrenheit) "°F" else "°C"
        _temperatureUnit.value = prefs.getString("temperature_unit", defaultTemp) ?: defaultTemp
        _pressureUnit.value = prefs.getString("pressure_unit", "hPa") ?: "hPa"
        _windUnit.value = prefs.getString("wind_unit", "m/s") ?: "m/s"

        _formatPressure.value = prefs.getBoolean("format_pressure", true)
        val themeStr = prefs.getString("app_theme", AppTheme.SYSTEM.name) ?: AppTheme.SYSTEM.name
        _appTheme.value = try { AppTheme.valueOf(themeStr) } catch (e: Exception) { AppTheme.SYSTEM }

        val aqiStr = prefs.getString("aqi_system", AqiSystem.US_EPA.name) ?: AqiSystem.US_EPA.name
        _aqiSystem.value = try { AqiSystem.valueOf(aqiStr) } catch(e: Exception) { AqiSystem.US_EPA }

        // No automatic nearby search on startup, but sync saved boxes to make sure their values are up to date!
        viewModelScope.launch {
            try {
                repository.refreshAllSavedBoxes()
                SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // ViewModelStore is clearing (activity finished) — drop history to avoid leaking Bitmaps/sensors in cached state.
        _sensorHistoryCache.value = emptyMap()
        _sensorHistoryLoading.value = emptySet()
        _expandedSensorIds.value = emptySet()
        trendCache.clear()
    }

    fun setUseConditionalFormatting(use: Boolean) {
        _useConditionalFormatting.value = use
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putBoolean("use_conditional_formatting", use)
        }
        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
    }

    fun setHapticChartFeedback(enabled: Boolean) {
        _hapticChartFeedback.value = enabled
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putBoolean("haptic_chart_feedback", enabled)
        }
    }

    fun setWarnLargeDownloadsOnMobileData(enabled: Boolean) {
        _warnLargeDownloadsOnMobileData.value = enabled
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putBoolean("warn_large_downloads_on_mobile_data", enabled)
        }
    }

    fun setTemperatureUnit(unit: String) {
        _temperatureUnit.value = unit
        trendCache.clear()
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("temperature_unit", unit)
        }
        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
    }

    fun setPressureUnit(unit: String) {
        _pressureUnit.value = unit
        trendCache.clear()
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("pressure_unit", unit)
        }
        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
    }

    fun setWindUnit(unit: String) {
        _windUnit.value = unit
        trendCache.clear()
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("wind_unit", unit)
        }
        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
    }

    fun setFormatPressure(format: Boolean) {
        _formatPressure.value = format
        trendCache.clear()
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putBoolean("format_pressure", format)
        }
        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
    }

    fun setAppTheme(theme: AppTheme) {
        _appTheme.value = theme
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("app_theme", theme.name)
        }
    }

    fun setAqiSystem(system: AqiSystem) {
        _aqiSystem.value = system
        trendCache.clear()
        getApplication<Application>().getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("aqi_system", system.name)
        }
        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
    }

    enum class ExposureFilter(val label: String) {
        OUTDOOR("Outdoor"),
        INDOOR("Indoor"),
        ALL("All")
    }

    private val _rawDiscoveredBoxes = MutableStateFlow<List<SenseBox>>(emptyList())
    val rawDiscoveredBoxes: StateFlow<List<SenseBox>> = _rawDiscoveredBoxes.asStateFlow()
    
    val selectedExposure = MutableStateFlow(ExposureFilter.OUTDOOR)
    


    // Reverse-geocoded locations cache mapping boxId -> "City, State, Country"
    private val _boxLocations = MutableStateFlow<Map<String, String>>(emptyMap())
    val boxLocations: StateFlow<Map<String, String>> = _boxLocations.asStateFlow()

    private val _searchRadiusKm = MutableStateFlow(25)
    val searchRadiusKm: StateFlow<Int> = _searchRadiusKm.asStateFlow()

    fun setSearchRadiusKm(km: Int) {
        _searchRadiusKm.value = km
    }

    private val boxLastUpdatedCache = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val boxLastUpdatedTextCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val boxAddressCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val boxFullAddressCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Test seam: when false, reverse geocoding is skipped so callers deterministically
     * fall back to raw coordinate labels (keeps screenshot tests offline and stable).
     */
    @androidx.annotation.VisibleForTesting
    var isGeocodingEnabled = true

    /**
     * Test seam: when false, selectBox skips its network refresh and renders purely
     * from the local cache (screenshot tests must not race a live API call).
     */
    @androidx.annotation.VisibleForTesting
    var isAutoRefreshEnabled = true

    // Per-box sensor history cache: key = "$boxId/$sensorId" -> entry (measurements + fetch time)
    // Survives LazyColumn item disposal and back-and-forth navigation within the same box.
    private val _sensorHistoryCache = MutableStateFlow<Map<String, SensorHistoryEntry>>(emptyMap())
    val sensorHistoryCache: StateFlow<Map<String, SensorHistoryEntry>> = _sensorHistoryCache.asStateFlow()

    private val _sensorHistoryLoading = MutableStateFlow<Set<String>>(emptySet())
    val sensorHistoryLoading: StateFlow<Set<String>> = _sensorHistoryLoading.asStateFlow()

    // Track which sensor cards are expanded
    private val _expandedSensorIds = MutableStateFlow<Set<String>>(emptySet())
    val expandedSensorIds: StateFlow<Set<String>> = _expandedSensorIds.asStateFlow()

    private val _isLocationSearch = MutableStateFlow(true)
    val isLocationSearch: StateFlow<Boolean> = _isLocationSearch.asStateFlow()

    fun clearSearch() {
        _rawDiscoveredBoxes.value = emptyList()
        _hasSearchBeenDone.value = false
        _errorMessage.value = null
        _searchRadiusUsed.value = null
        lastSearchedCoords.value = null
        _autocompleteResults.value = emptyList()
    }

    fun setIsLocationSearch(isLocation: Boolean) {
        _isLocationSearch.value = isLocation
        clearSearch()
    }

    val discoveredBoxes: StateFlow<List<SenseBox>> = combine(
        _rawDiscoveredBoxes,
        selectedExposure,
        _lastUpdatedMinutes,
        _searchRadiusKm,
        _isLocationSearch
    ) { rawList, exposure, lastMinutes, radiusKm, isLocSearch ->
        val filtered = if (!isLocSearch) {
            rawList
        } else {
            filterBoxes(rawList, exposure, lastMinutes, radiusKm)
        }
        filtered.distinctBy { it.id }
    }
    .flowOn(kotlinx.coroutines.Dispatchers.Default)
    .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _searchRadiusUsed = MutableStateFlow<Int?>(null)
    val searchRadiusUsed: StateFlow<Int?> = _searchRadiusUsed.asStateFlow()

    val lastSearchedCoords = MutableStateFlow<Pair<Double, Double>?>(null)

    private val _autocompleteResults = MutableStateFlow<List<android.location.Address>>(emptyList())
    val autocompleteResults: StateFlow<List<android.location.Address>> = _autocompleteResults.asStateFlow()

    private var autocompleteJob: kotlinx.coroutines.Job? = null

    fun onLocationQueryChanged(query: String) {
        autocompleteJob?.cancel()
        if (query.trim().length < 3) {
            _autocompleteResults.value = emptyList()
            return
        }
        autocompleteJob = viewModelScope.launch {
            kotlinx.coroutines.delay(400.milliseconds) // Debounce typing
            try {
                // 1. Native Geocoder query (run in background IO dispatcher)
                val geocoder = android.location.Geocoder(getApplication(), java.util.Locale.getDefault())
                val nativeAddresses = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocationName(query, 5)
                    } catch (e: Exception) {
                        e.printStackTrace()
                        null
                    }
                }

                // 2. Photon (EU-based) OSM geocoder as the primary fallback, then Nominatim.
                // Photon (photon.komoot.io) is currently timing out (Dec 2026 canary SKIP),
                // so bound it to 4s — otherwise autocomplete waits 15s before Nominatim runs.
                val photonAddresses = try {
                    kotlinx.coroutines.withTimeoutOrNull(4000) { photonForwardGeocode(query) } ?: emptyList()
                } catch (e: Exception) {
                    e.printStackTrace()
                    emptyList()
                }
                val osmAddresses = photonAddresses.ifEmpty { nominatimForwardGeocode(query) }

                // 3. Combine all lists, filter duplicates by label, and take up to 3-5 results
                val combined = (nativeAddresses ?: emptyList()) + osmAddresses
                val distinct = combined.distinctBy { addr ->
                    val line = addr.getAddressLine(0) ?: addr.locality ?: ""
                    line.lowercase().trim()
                }.take(5)

                _autocompleteResults.value = distinct
            } catch (e: Exception) {
                e.printStackTrace()
                _autocompleteResults.value = emptyList()
            }
        }
    }

    fun clearAutocomplete() {
        _autocompleteResults.value = emptyList()
    }

    fun searchByAddress(address: android.location.Address) {
        val lat = address.latitude
        val lng = address.longitude
        val cityName = address.locality ?: address.subAdminArea ?: address.subLocality ?: address.getAddressLine(0) ?: getApplication<Application>().getString(R.string.selected_location)
        lastSearchedCoords.value = Pair(lng, lat)
        
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            _searchRadiusUsed.value = null
            _autocompleteResults.value = emptyList()
            _hasSearchBeenDone.value = true
            try {
                val (results, radius) = findNearbyBoxesInEscalatingRadius(lng, lat, NEARBY_MIN_RADIUS_METERS)
                if (results.isNotEmpty()) {
                    _rawDiscoveredBoxes.value = results
                    resolveLocationsFor(results)
                    _searchRadiusUsed.value = radius
                    _searchRadiusKm.value = radius / 1000
                } else {
                    _rawDiscoveredBoxes.value = emptyList()
                    _errorMessage.value = "No senseBoxes found within 500 km of \"$cityName\"."
                    _searchRadiusUsed.value = 500000
                    _searchRadiusKm.value = 500
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_search_location, e.message ?: "")
            } finally {
                _isLoading.value = false
            }
        }
    }

    private val _hasSearchBeenDone = MutableStateFlow(false)
    val hasSearchBeenDone: StateFlow<Boolean> = _hasSearchBeenDone.asStateFlow()

    private val _selectedBox = MutableStateFlow<SenseBox?>(null)
    val selectedBox: StateFlow<SenseBox?> = _selectedBox.asStateFlow()

    private val _cachedSensors = MutableStateFlow<List<SensorCacheEntity>>(emptyList())
    val cachedSensors: StateFlow<List<SensorCacheEntity>> = _cachedSensors.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _autoConfigureBoxId = MutableStateFlow<String?>(null)
    val autoConfigureBoxId: StateFlow<String?> = _autoConfigureBoxId.asStateFlow()

    fun setErrorMessage(msg: String?) {
        _errorMessage.value = msg
    }

    fun setAutoConfigureBox(boxId: String?) {
        _autoConfigureBoxId.value = boxId
    }

    private val _boxPreview = MutableStateFlow<SenseBox?>(null)
    val boxPreview: StateFlow<SenseBox?> = _boxPreview.asStateFlow()

    private val _isPreviewLoading = MutableStateFlow(false)
    val isPreviewLoading: StateFlow<Boolean> = _isPreviewLoading.asStateFlow()

    private val _previewError = MutableStateFlow<String?>(null)
    val previewError: StateFlow<String?> = _previewError.asStateFlow()

    private val _previewLocation = MutableStateFlow<String?>(null)
    val previewLocation: StateFlow<String?> = _previewLocation.asStateFlow()

    fun loadBoxPreview(boxId: String) {
        viewModelScope.launch {
            _isPreviewLoading.value = true
            _previewError.value = null
            _boxPreview.value = null
            _previewLocation.value = null
            try {
                val box = repository.fetchBoxPreview(boxId)
                _boxPreview.value = box
                val coords = box.currentLocation
                if (coords != null) {
                    getCityStateCountryFromLocation(box.id, coords.latitude, coords.longitude) { label ->
                        _previewLocation.value = label
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _previewError.value = getApplication<Application>().getString(R.string.error_could_not_load_sensebox)
            } finally {
                _isPreviewLoading.value = false
            }
        }
    }

    fun clearBoxPreview() {
        _boxPreview.value = null
        _isPreviewLoading.value = false
        _previewError.value = null
        _previewLocation.value = null
    }

    fun clearError() {
        _errorMessage.value = null
    }

    private fun parseObjectIdTimestamp(id: String): java.util.Date? {
        if (id.length != 24) return null
        return try {
            val hexTime = id.substring(0, 8)
            val epochSeconds = hexTime.toLong(16)
            java.util.Date(epochSeconds * 1000L)
        } catch (_: Exception) {
            null
        }
    }

    fun getSensorLastMeasurementDate(sensor: de.nichu42.boxviewer.data.api.Sensor): java.util.Date? {
        val m = sensor.lastMeasurement ?: return null
        de.nichu42.boxviewer.util.ApiTimestamps.parse(m.createdAt)?.let { return it }
        return m.value?.let { v ->
            parseObjectIdTimestamp(v)
        }
    }

    fun hasOutdatedSensors(box: SenseBox, thresholdMinutes: Int): Boolean {
        if (thresholdMinutes >= 999999) return false
        val sensors = box.sensors ?: return false
        if (sensors.isEmpty()) return false
        
        val now = java.util.Date()
        val maxAgeMs = thresholdMinutes * 60 * 1000L
        
        var hasActive = false
        var hasInactive = false
        
        for (sensor in sensors) {
            val lastDate = getSensorLastMeasurementDate(sensor)
            if (lastDate == null) {
                hasInactive = true
            } else {
                val ageMs = now.time - lastDate.time
                if (ageMs <= maxAgeMs) {
                    hasActive = true
                } else {
                    hasInactive = true
                }
            }
        }
        
        return hasActive && hasInactive
    }

    fun getBoxLastUpdatedDate(box: SenseBox): java.util.Date? {
        // Prefer the embedded sensor measurements (detail responses). Check them before
        // the per-box cache so a detail refresh can replace an earlier compact-result entry.
        val sensorsList = box.sensors
        if (sensorsList != null) {
            val dates = sensorsList.mapNotNull { getSensorLastMeasurementDate(it) }
            val maxDate = dates.maxOrNull()
            if (maxDate != null) {
                boxLastUpdatedCache[box.id] = maxDate.time
                return maxDate
            }
        }

        val cached = boxLastUpdatedCache[box.id]
        if (cached != null) {
            return if (cached == -1L) null else java.util.Date(cached)
        }

        // Compact list results (near/name search) embed no sensors. Only lastMeasurementAt
        // is a measurement timestamp; updatedAt is box metadata (settings/creation/import)
        // and can be years older than the latest reading, so never treat it as freshness.
        val fallback = de.nichu42.boxviewer.util.ApiTimestamps.parse(box.lastMeasurementAt)
        if (fallback != null) {
            boxLastUpdatedCache[box.id] = fallback.time
        } else {
            boxLastUpdatedCache[box.id] = -1L
        }
        return fallback
    }

    fun formatLastUpdated(box: SenseBox): String {
        val ctx = de.nichu42.boxviewer.util.LocaleHelper.getLocalizedContext(getApplication())
        val locale = ctx.resources.configuration.locales[0]
        val date = getBoxLastUpdatedDate(box) ?: return ctx.getString(R.string.last_updated_never)
        val cacheKey = "${locale.toLanguageTag()}|${box.id}|${date.time}"
        val cached = boxLastUpdatedTextCache[cacheKey]
        if (cached != null) return cached

        val result = try {
            val sdf = java.text.SimpleDateFormat(ctx.getString(R.string.date_format_full), locale)
            ctx.getString(R.string.last_updated_format, sdf.format(date))
        } catch (_: Exception) {
            ctx.getString(R.string.last_updated_never)
        }
        boxLastUpdatedTextCache[cacheKey] = result
        return result
    }

    fun formatMeasurementTime(sensors: List<SensorCacheEntity>): String {
        if (sensors.isEmpty()) return ""
        val dates = sensors.mapNotNull { sensor ->
            val ts = sensor.updatedAt ?: return@mapNotNull null
            de.nichu42.boxviewer.util.ApiTimestamps.parse(ts)
                ?: parseObjectIdTimestamp(ts)
        }
        val maxDate = dates.maxOrNull() ?: return ""
        return try {
            val ctx = de.nichu42.boxviewer.util.LocaleHelper.getLocalizedContext(getApplication())
            val sdf = java.text.SimpleDateFormat(ctx.getString(R.string.date_format_short), ctx.resources.configuration.locales[0])
            sdf.format(maxDate)
        } catch (_: Exception) {
            ""
        }
    }

    fun formatAppSyncTime(sensors: List<SensorCacheEntity>): String {
        val ctx = de.nichu42.boxviewer.util.LocaleHelper.getLocalizedContext(getApplication())
        if (sensors.isEmpty()) return ctx.getString(R.string.sync_time_never)
        val maxFetchedAt = sensors.maxOfOrNull { it.localFetchedAt } ?: return ctx.getString(R.string.sync_time_never)
        if (maxFetchedAt == 0L) return ctx.getString(R.string.sync_time_never)

        return try {
            val sdf = java.text.SimpleDateFormat(ctx.getString(R.string.time_format), java.util.Locale.getDefault())
            sdf.format(java.util.Date(maxFetchedAt))
        } catch (_: Exception) {
            ctx.getString(R.string.sync_time_never)
        }
    }

    fun calculateDistanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0 // Earth radius in km
        fun toRad(deg: Double) = deg * kotlin.math.PI / 180.0
        val dLat = toRad(lat2 - lat1)
        val dLon = toRad(lon2 - lon1)
        val a = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
                kotlin.math.cos(toRad(lat1)) * kotlin.math.cos(toRad(lat2)) *
                kotlin.math.sin(dLon / 2) * kotlin.math.sin(dLon / 2)
        val c = 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
        return r * c
    }

    /**
     * Forward-geocode a query using Photon (EU-based OpenStreetMap geocoder by komoot).
     * Returns up to 5 Address objects.
     */
    private suspend fun photonForwardGeocode(query: String): List<android.location.Address> {
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            val list = mutableListOf<android.location.Address>()
            try {
                val encodedQuery = java.net.URLEncoder.encode(query, "UTF-8")
                val url = "https://photon.komoot.io/api/?q=$encodedQuery&limit=5&lang=en"
                val client = de.nichu42.boxviewer.data.api.RetrofitClient.okHttpClient
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "BoxViewer/${de.nichu42.boxviewer.BuildConfig.VERSION_NAME} (contact: nichu42@42bit.email)")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body.string()
                        if (body.isNotBlank()) {
                            val json = org.json.JSONObject(body)
                            val features = json.optJSONArray("features") ?: return@withContext list
                            for (i in 0 until features.length()) {
                                val feature = features.getJSONObject(i)
                                val geometry = feature.optJSONObject("geometry")
                                val coords = geometry?.optJSONArray("coordinates")
                                val lon = coords?.optDouble(0, 0.0) ?: 0.0
                                val lat = coords?.optDouble(1, 0.0) ?: 0.0
                                val props = feature.optJSONObject("properties") ?: continue
                                val name = props.optString("name", "").trim()
                                val street = props.optString("street", "").trim()
                                val housenumber = props.optString("housenumber", "").trim()
                                val postcode = props.optString("postcode", "").trim()
                                val city = props.optString("city", "").trim()
                                val state = props.optString("state", "").trim()
                                val country = props.optString("country", "").trim()
                                val cc = props.optString("countrycode", "").trim().uppercase(java.util.Locale.US)

                                val streetLine = listOf(street, housenumber).filter { it.isNotBlank() }.joinToString(" ")
                                val cityLine = listOf(postcode, city).filter { it.isNotBlank() }.joinToString(" ")
                                val displayName = listOfNotNull(
                                    name.takeIf { it.isNotBlank() },
                                    streetLine.takeIf { it.isNotBlank() },
                                    cityLine.takeIf { it.isNotBlank() },
                                    state.takeIf { it.isNotBlank() },
                                    country.takeIf { it.isNotBlank() }
                                ).filter { it.isNotBlank() }.joinToString(", ")

                                if (displayName.isNotBlank() && lat != 0.0 && lon != 0.0) {
                                    list.add(android.location.Address(java.util.Locale.US).apply {
                                        latitude = lat
                                        longitude = lon
                                        setAddressLine(0, displayName)
                                        locality = city.takeIf { it.isNotBlank() } ?: name
                                        adminArea = state
                                        countryName = country
                                        countryCode = cc
                                    })
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            list
        }
    }

    /**
     * Forward-geocode a query using Nominatim as a fallback.
     * Returns up to 5 Address objects.
     */
    private suspend fun nominatimForwardGeocode(query: String): List<android.location.Address> {
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            val list = mutableListOf<android.location.Address>()
            try {
                val encodedQuery = java.net.URLEncoder.encode(query, "UTF-8")
                val url = "https://nominatim.openstreetmap.org/search?q=$encodedQuery&format=json&limit=5&accept-language=en"
                val client = de.nichu42.boxviewer.data.api.RetrofitClient.okHttpClient
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "BoxViewer/${de.nichu42.boxviewer.BuildConfig.VERSION_NAME} (contact: nichu42@42bit.email)")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body.string()
                        if (body.isNotBlank()) {
                            val jsonArray = org.json.JSONArray(body)
                            for (i in 0 until jsonArray.length()) {
                                val obj = jsonArray.getJSONObject(i)
                                val lat = obj.optDouble("lat", 0.0)
                                val lon = obj.optDouble("lon", 0.0)
                                val displayName = obj.optString("display_name", "")

                                if (displayName.isNotBlank()) {
                                    list.add(android.location.Address(java.util.Locale.US).apply {
                                        latitude = lat
                                        longitude = lon
                                        setAddressLine(0, displayName)
                                        val name = obj.optString("name", "")
                                        if (name.isNotBlank()) {
                                            locality = name
                                        }
                                    })
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            list
        }
    }

    /**
     * Reverse-geocode a coordinate. Tries the Android native Geocoder first, then falls back
     * to Photon (EU-based), then to Nominatim. De-Googled devices often have no cloud-backed
     * Geocoder, so a fallback is required for a usable location label.
     */
    private suspend fun reverseGeocodeWithFallback(
        lat: Double,
        lng: Double,
        fullAddress: Boolean = false
    ): String {
        if (!isGeocodingEnabled) return ""

        // 1. Try native Android Geocoder reverse lookup
        val nativeAddress = withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val geocoder = android.location.Geocoder(getApplication(), java.util.Locale.getDefault())
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

        if (nativeAddress != null) {
            val city = (nativeAddress.locality ?: nativeAddress.subAdminArea ?: nativeAddress.subLocality ?: "").trim()
            val state = (nativeAddress.adminArea ?: "").trim()
            val country = if (fullAddress) {
                (nativeAddress.countryName ?: "").trim()
            } else {
                (nativeAddress.countryCode ?: "").trim().uppercase(java.util.Locale.US)
            }
            val formattedState = if (fullAddress) state else abbreviateState(state)
            val parts = listOf(city, formattedState, country).filter { it.isNotBlank() }
            if (parts.isNotEmpty()) {
                return parts.joinToString(", ")
            }
        }

        // 2. Fallback to Photon (EU-based), then Nominatim.
        // Bound Photon: it currently hangs (Dec 2026) and would delay every
        // reverse-geocode (GPS label, box locations) by the 15s OkHttp timeout.
        val photonLabel = try {
            kotlinx.coroutines.withTimeoutOrNull(4000) { photonReverseGeocode(lat, lng, fullAddress) } ?: ""
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }
        if (photonLabel.isNotBlank()) return photonLabel

        return nominatimReverseGeocode(lat, lng, fullAddress)
    }

    /**
     * Reverse-geocode a coordinate using Photon (EU-based OpenStreetMap geocoder by komoot).
     */
    private suspend fun photonReverseGeocode(lat: Double, lng: Double, fullAddress: Boolean): String {
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val url = "https://photon.komoot.io/reverse?lon=$lng&lat=$lat&lang=en"
                val client = de.nichu42.boxviewer.data.api.RetrofitClient.okHttpClient
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "BoxViewer/${de.nichu42.boxviewer.BuildConfig.VERSION_NAME} (contact: nichu42@42bit.email)")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body.string()
                        if (body.isNotBlank()) {
                            val json = org.json.JSONObject(body)
                            val features = json.optJSONArray("features")
                            if (features != null && features.length() > 0) {
                                val props = features.getJSONObject(0).optJSONObject("properties")
                                if (props != null) {
                                    val city = props.optString("city", "").ifBlank {
                                        props.optString("town", "").ifBlank {
                                            props.optString("village", "").ifBlank {
                                                props.optString("suburb", "").ifBlank {
                                                    props.optString("county", "").ifBlank {
                                                        props.optString("municipality", "")
                                                    }
                                                }
                                            }
                                        }
                                    }.trim()
                                    val state = props.optString("state", "").trim()
                                    val country = if (fullAddress) {
                                        props.optString("country", "").trim()
                                    } else {
                                        props.optString("countrycode", "").trim().uppercase(java.util.Locale.US)
                                    }
                                    val formattedState = if (fullAddress) state else abbreviateState(state)
                                    val parts = listOf(city, formattedState, country).filter { it.isNotBlank() }
                                    if (parts.isNotEmpty()) {
                                        return@withContext parts.joinToString(", ")
                                    }
                                }
                            }
                        }
                    }
                    ""
                }
            } catch (e: Exception) {
                e.printStackTrace()
                ""
            }
        }
    }

    /**
     * Reverse-geocode a coordinate using Nominatim as a fallback.
     */
    private suspend fun nominatimReverseGeocode(lat: Double, lng: Double, fullAddress: Boolean): String {
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val url = "https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lng&format=json&accept-language=en"
                val client = de.nichu42.boxviewer.data.api.RetrofitClient.okHttpClient
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "BoxViewer/${de.nichu42.boxviewer.BuildConfig.VERSION_NAME} (contact: nichu42@42bit.email)")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body.string()
                        if (body.isNotBlank()) {
                            val json = org.json.JSONObject(body)
                            val addressObj = json.optJSONObject("address")
                            if (addressObj != null) {
                                val city = addressObj.optString("city", "").ifBlank {
                                    addressObj.optString("town", "").ifBlank {
                                        addressObj.optString("village", "").ifBlank {
                                            addressObj.optString("suburb", "").ifBlank {
                                                addressObj.optString("county", "").ifBlank {
                                                    addressObj.optString("municipality", "")
                                                }
                                            }
                                        }
                                    }
                                }.trim()
                                val state = addressObj.optString("state", "").trim()
                                val country = if (fullAddress) {
                                    addressObj.optString("country", "").trim()
                                } else {
                                    addressObj.optString("country_code", "").trim().uppercase(java.util.Locale.US)
                                }
                                val formattedState = if (fullAddress) state else abbreviateState(state)
                                val parts = listOf(city, formattedState, country).filter { it.isNotBlank() }
                                if (parts.isNotEmpty()) {
                                    return@withContext parts.joinToString(", ")
                                }
                            }
                        }
                    }
                    ""
                }
            } catch (e: Exception) {
                e.printStackTrace()
                ""
            }
        }
    }

    fun getAddressFromLocation(lat: Double, lng: Double, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            var label = ctx.getString(R.string.location_coordinates_label, "%.4f".format(java.util.Locale.getDefault(), lat), "%.4f".format(java.util.Locale.getDefault(), lng))
            try {
                val fallbackLabel = reverseGeocodeWithFallback(lat, lng)
                if (fallbackLabel.isNotBlank()) {
                    label = fallbackLabel
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            onResult(label)
        }
    }

    fun abbreviateState(state: String?): String {
        if (state.isNullOrBlank()) return ""
        val s = state.trim()
        if (s.length <= 3) return s.uppercase(java.util.Locale.US)
        
        val lower = s.lowercase(java.util.Locale.US)
        val map = mapOf(
            "nordrhein-westfalen" to "NRW",
            "bayern" to "BY",
            "baden-württemberg" to "BW",
            "berlin" to "BE",
            "brandenburg" to "BB",
            "bremen" to "HB",
            "hamburg" to "HH",
            "hessen" to "HE",
            "mecklenburg-vorpommern" to "MV",
            "niedersachsen" to "NI",
            "rheinland-pfalz" to "RP",
            "saarland" to "SL",
            "sachsen" to "SN",
            "sachsen-anhalt" to "ST",
            "schleswig-holstein" to "SH",
            "thüringen" to "TH",
            "alabama" to "AL", "alaska" to "AK", "arizona" to "AZ", "arkansas" to "AR",
            "california" to "CA", "colorado" to "CO", "connecticut" to "CT", "delaware" to "DE",
            "florida" to "FL", "georgia" to "GA", "hawaii" to "HI", "idaho" to "ID",
            "illinois" to "IL", "indiana" to "IN", "iowa" to "IA", "kansas" to "KS",
            "kentucky" to "KY", "louisiana" to "LA", "maine" to "ME", "maryland" to "MD",
            "massachusetts" to "MA", "michigan" to "MI", "minnesota" to "MN", "mississippi" to "MS",
            "missouri" to "MO", "montana" to "MT", "nebraska" to "NE", "nevada" to "NV",
            "new hampshire" to "NH", "new jersey" to "NJ", "new mexico" to "NM", "new york" to "NY",
            "north carolina" to "NC", "north dakota" to "ND", "ohio" to "OH", "oklahoma" to "OK",
            "oregon" to "OR", "pennsylvania" to "PA", "rhode island" to "RI", "south carolina" to "SC",
            "south dakota" to "SD", "tennessee" to "TN", "texas" to "TX", "utah" to "UT",
            "vermont" to "VT", "virginia" to "VA", "washington" to "WA", "west virginia" to "WV",
            "wisconsin" to "WI", "wyoming" to "WY"
        )
        val matched = map[lower]
        if (matched != null) return matched
        
        val words = s.split(Regex("[\\s\\x2d]+"))
        if (words.size > 1) {
            val initials = words.joinToString("") { it.firstOrNull()?.uppercaseChar()?.toString() ?: "" }
            if (initials.length in 2..3) {
                return initials
            }
        }
        
        return s.take(3).uppercase(java.util.Locale.US)
    }

    companion object {
        private const val ADDRESS_CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
        private fun isAddressCacheFresh(fetchedAt: Long): Boolean =
            fetchedAt != 0L && System.currentTimeMillis() - fetchedAt < ADDRESS_CACHE_TTL_MS
        private fun isSameLocation(savedLat: Double, savedLng: Double, lat: Double, lng: Double): Boolean =
            kotlin.math.abs(savedLat - lat) < 0.00005 && kotlin.math.abs(savedLng - lng) < 0.00005
    }

    fun getCityStateCountryFromLocation(boxId: String, lat: Double, lng: Double, onResult: (String) -> Unit) {
        val cached = boxAddressCache[boxId]
        if (cached != null) {
            onResult(cached)
            return
        }

        viewModelScope.launch {
            // 1) Check persisted cache in SavedBoxEntity (survives process death) — short label
            try {
                val saved = repository.getSavedBox(boxId)
                if (saved != null && !saved.addressShort.isNullOrBlank()
                    && isAddressCacheFresh(saved.addressFetchedAt)
                    && isSameLocation(saved.latitude, saved.longitude, lat, lng)
                ) {
                    boxAddressCache[boxId] = saved.addressShort
                    onResult(saved.addressShort)
                    return@launch
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            var label = ""
            try {
                label = reverseGeocodeWithFallback(lat, lng)
            } catch (e: Exception) {
                e.printStackTrace()
            }

            if (label.isBlank()) {
                label = getApplication<Application>().getString(R.string.location_lat_lon_label, "%.3f".format(java.util.Locale.getDefault(), lat), "%.3f".format(java.util.Locale.getDefault(), lng))
            }
            boxAddressCache[boxId] = label
            onResult(label)
            // 2) Persist to DB for bookmarks (so next cold start skips network)
            if (label.isNotBlank() && !label.contains("°")) {
                try {
                    repository.updateBoxShortAddress(boxId, label)
                } catch (_: Exception) { /* not a saved box — ignore */ }
            }
        }
    }

    fun getCityStateCountryFullFromLocation(boxId: String, lat: Double, lng: Double, onResult: (String) -> Unit) {
        val cached = boxFullAddressCache[boxId]
        if (cached != null) {
            onResult(cached)
            return
        }

        viewModelScope.launch {
            // 1) Check persisted cache — full label
            try {
                val saved = repository.getSavedBox(boxId)
                if (saved != null && !saved.addressFull.isNullOrBlank()
                    && isAddressCacheFresh(saved.addressFetchedAt)
                    && isSameLocation(saved.latitude, saved.longitude, lat, lng)
                ) {
                    boxFullAddressCache[boxId] = saved.addressFull
                    onResult(saved.addressFull)
                    return@launch
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            var label = ""
            try {
                label = reverseGeocodeWithFallback(lat, lng, fullAddress = true)
            } catch (e: Exception) {
                e.printStackTrace()
            }

            if (label.isBlank()) {
                label = getApplication<Application>().getString(R.string.location_lat_lon_label, "%.3f".format(java.util.Locale.getDefault(), lat), "%.3f".format(java.util.Locale.getDefault(), lng))
            }
            boxFullAddressCache[boxId] = label
            onResult(label)
            if (label.isNotBlank() && !label.contains("°")) {
                try {
                    repository.updateBoxFullAddress(boxId, label)
                } catch (_: Exception) { }
            }
        }
    }

    private fun filterBoxes(
        rawList: List<SenseBox>,
        exposure: ExposureFilter,
        lastMinutes: Int,
        radiusKm: Int
    ): List<SenseBox> {
        val now = java.util.Date()
        val refCoords = lastSearchedCoords.value

        val filtered = rawList.filter { box ->
            // 1. Exposure filter
            val matchesExposure = when (exposure) {
                ExposureFilter.ALL -> true
                ExposureFilter.OUTDOOR -> box.exposure?.equals("outdoor", ignoreCase = true) == true || box.exposure.isNullOrEmpty()
                ExposureFilter.INDOOR -> box.exposure?.equals("indoor", ignoreCase = true) == true
            }
            if (!matchesExposure) return@filter false

            // 2. Local distance filter
            if (refCoords != null) {
                val boxCoords = box.currentLocation?.coordinates
                if (boxCoords != null && boxCoords.size >= 2) {
                    val boxLon = boxCoords[0]
                    val boxLat = boxCoords[1]
                    val distance = calculateDistanceKm(refCoords.second, refCoords.first, boxLat, boxLon)
                    if (distance > radiusKm) {
                        return@filter false
                    }
                }
            }

            // 3. Last updated filter (999_999 is "All Time")
            if (lastMinutes < 999_999) {
                val maxAgeMs = lastMinutes * 60 * 1000L
                val lastDate = getBoxLastUpdatedDate(box)
                if (lastDate == null) {
                    false
                } else {
                    val ageMs = now.time - lastDate.time
                    ageMs <= maxAgeMs
                }
            } else {
                true
            }
        }.distinctBy { it.id }

        if (refCoords == null) return filtered
        return filtered.sortedBy { box ->
            val boxCoords = box.currentLocation?.coordinates
            if (boxCoords != null && boxCoords.size >= 2) {
                calculateDistanceKm(refCoords.second, refCoords.first, boxCoords[1], boxCoords[0])
            } else {
                Double.MAX_VALUE
            }
        }
    }

    fun resolveLocationsFor(boxes: List<SenseBox>) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val currentMap = _boxLocations.value.toMutableMap()
            var mapChanged = false
            for (box in boxes) {
                if (currentMap.containsKey(box.id)) continue
                val coords = box.currentLocation?.coordinates
                if (coords != null && coords.size >= 2) {
                    val lng = coords[0]
                    val lat = coords[1]
                    try {
                        val label = reverseGeocodeWithFallback(lat, lng)
                        if (label.isNotBlank()) {
                            currentMap[box.id] = label
                            mapChanged = true
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            if (mapChanged) {
                _boxLocations.value = currentMap.toMap()
            }
        }
    }

    fun selectBox(boxId: String, force: Boolean = false) {
        viewModelScope.launch {
            _errorMessage.value = null

            // If we are selecting a new/different box, reset selectedBox and clear detail-screen cache
            if (_selectedBox.value?.id != boxId) {
                _selectedBox.value = null
                _cachedSensors.value = emptyList()
                clearDetailScreenCache()
            }

            // 1. Try to instantly set _selectedBox from raw discovered list if it exists
            val alreadyDiscovered = _rawDiscoveredBoxes.value.find { it.id == boxId }
            if (alreadyDiscovered != null) {
                _selectedBox.value = alreadyDiscovered
                _cachedSensors.value = repository.getCachedSensors(boxId)
            } else {
                // 2. Otherwise try to check if it's saved in DB and load cache immediately
                val saved = repository.getSavedBox(boxId)
                if (saved != null) {
                    val sensors = repository.getCachedSensors(boxId)
                    _cachedSensors.value = sensors
                    _selectedBox.value = SenseBox(
                        id = saved.boxId,
                        name = saved.name,
                        description = saved.description,
                        exposure = saved.exposure,
                        model = "Offline Cache",
                        grouptagRaw = null,
                        currentLocation = de.nichu42.boxviewer.data.api.CurrentLocation(
                            type = "Point",
                            coordinates = listOf(saved.longitude, saved.latitude)
                        ),
                        sensors = sensors.map {
                            de.nichu42.boxviewer.data.api.Sensor(
                                id = it.sensorId,
                                title = it.sensorTitle,
                                unit = it.sensorUnit,
                                sensorType = it.sensorType,
                                lastMeasurement = de.nichu42.boxviewer.data.api.Measurement(
                                    value = it.value,
                                    createdAt = it.updatedAt
                                )
                            )
                        }
                    )
                }
            }

            val hasInitialValue = _selectedBox.value?.id == boxId
            if (!isAutoRefreshEnabled && hasInitialValue) return@launch
            _isLoading.value = true

            try {
                val box = repository.fetchAndSyncBox(boxId, force)
                _selectedBox.value = box
                _cachedSensors.value = repository.getCachedSensors(boxId)
                SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
            } catch (e: Exception) {
                e.printStackTrace()
                if (!hasInitialValue) {
                    _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_load_box_details, e.message ?: "")
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun toggleFavorite(box: SenseBox) {
        viewModelScope.launch {
            try {
                val isSaved = repository.getSavedBox(box.id) != null
                if (isSaved) {
                    repository.unfavoriteBox(box.id)
                    SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
                } else {
                    repository.favoriteBox(box)
                    try {
                        repository.fetchAndSyncBox(box.id, true)
                        SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
                    } catch (fetchEx: Exception) {
                        fetchEx.printStackTrace()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_update_favorite, e.message ?: "")
            }
        }
    }

    fun unfavoriteBox(boxId: String) {
        viewModelScope.launch {
            try {
                repository.unfavoriteBox(boxId)
                SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun searchBoxes(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        lastSearchedCoords.value = null
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            _searchRadiusUsed.value = null
            _hasSearchBeenDone.value = true
            try {
                // Check if the query is a 24-character hexadecimal string representing a senseBox ID
                val isId = trimmed.length == 24 && trimmed.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
                if (isId) {
                    try {
                        val directBox = repository.fetchAndSyncBox(trimmed, true)
                        _rawDiscoveredBoxes.value = listOf(directBox)
                        resolveLocationsFor(listOf(directBox))
                        return@launch
                    } catch (idEx: Exception) {
                        idEx.printStackTrace()
                        // Fallback to searching by name if ID lookup failed
                    }
                }

                val results = repository.searchBoxes(trimmed)
                _rawDiscoveredBoxes.value = results
                resolveLocationsFor(results)
                if (results.isEmpty()) {
                    _errorMessage.value = getApplication<Application>().getString(R.string.error_no_senseboxes_matching, query)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_search_boxes, e.message ?: "")
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun findNearbyBoxesInEscalatingRadius(
        longitude: Double,
        latitude: Double,
        minRadiusMeters: Int,
        autoExpand: Boolean = true
    ): Pair<List<SenseBox>, Int> {
        val steps = if (autoExpand) {
            (NEARBY_RADIUS_STEPS_METERS + minRadiusMeters)
                .distinct()
                .filter { it >= minRadiusMeters }
                .sorted()
        } else {
            listOf(minRadiusMeters)
        }
        val boxesById = LinkedHashMap<String, SenseBox>()
        val enrichedIds = mutableSetOf<String>()
        var radius = steps.firstOrNull() ?: minRadiusMeters

        for (step in steps) {
            radius = step
            val batch = repository.findNearBoxes(longitude, latitude, step)
            for (box in batch) {
                if (!boxesById.containsKey(box.id)) {
                    boxesById[box.id] = box
                }
            }

            // Compact list entries have no sensor measurements; fetch full details so the
            // last-updated filter and labels work. This also makes filtering robust when
            // the user changes exposure/age filters after the search.
            val toEnrich = batch.map { it.id }.filter { it !in enrichedIds }
            if (toEnrich.isNotEmpty()) {
                enrichedIds.addAll(toEnrich)
                val details = repository.fetchBoxDetails(toEnrich)
                for ((id, detail) in details) {
                    if (boxesById.containsKey(id)) {
                        boxesById[id] = detail
                    }
                }
            }

            if (!autoExpand) break
            val visible = filterBoxes(
                boxesById.values.toList(),
                selectedExposure.value,
                _lastUpdatedMinutes.value,
                step / 1000
            )
            if (visible.size >= MIN_NEARBY_RESULTS) break
        }
        return boxesById.values.toList() to radius
    }

    fun findBoxesNear(longitude: Double, latitude: Double, maxDistanceMeters: Int = NEARBY_MIN_RADIUS_METERS) {
        lastSearchedCoords.value = Pair(longitude, latitude)
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            _searchRadiusUsed.value = null
            _hasSearchBeenDone.value = true
            try {
                val (results, radius) = findNearbyBoxesInEscalatingRadius(longitude, latitude, maxDistanceMeters)
                if (results.isNotEmpty()) {
                    _rawDiscoveredBoxes.value = results
                    resolveLocationsFor(results)
                    _searchRadiusUsed.value = radius
                    _searchRadiusKm.value = radius / 1000
                } else {
                    _rawDiscoveredBoxes.value = emptyList()
                    _errorMessage.value = getApplication<Application>().getString(R.string.error_no_nearby_senseboxes)
                    _searchRadiusUsed.value = 500000
                    _searchRadiusKm.value = 500
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_find_nearby_boxes, e.message ?: "")
            } finally {
                _isLoading.value = false
            }
        }
    }

    @Suppress("DEPRECATION")
    fun searchByLocation(locationName: String) {
        if (locationName.trim().isEmpty()) return
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            _searchRadiusUsed.value = null
            _hasSearchBeenDone.value = true
            try {
                val geocoder = android.location.Geocoder(getApplication(), java.util.Locale.getDefault())
                val addresses = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        geocoder.getFromLocationName(locationName, 1)
                    } catch (e: Exception) {
                        e.printStackTrace()
                        null
                    }
                }

                // Native Geocoder is empty on de-Googled ROMs — fall back to OSM
                // (Photon bounded, then Nominatim) so typed search works offline-Google.
                val fallbackAddresses = if (addresses.isNullOrEmpty()) {
                    try {
                        val photon = kotlinx.coroutines.withTimeoutOrNull(4000) {
                            photonForwardGeocode(locationName.trim())
                        } ?: emptyList()
                        photon.ifEmpty { nominatimForwardGeocode(locationName.trim()) }
                    } catch (e: Exception) {
                        e.printStackTrace()
                        emptyList()
                    }
                } else emptyList()
                val resolved = if (!addresses.isNullOrEmpty()) addresses else fallbackAddresses

                if (!resolved.isNullOrEmpty()) {
                    val address = resolved[0]
                    val lat = address.latitude
                    val lng = address.longitude
                    lastSearchedCoords.value = Pair(lng, lat)
                    
                    val (results, radius) = findNearbyBoxesInEscalatingRadius(lng, lat, NEARBY_MIN_RADIUS_METERS)
                    if (results.isNotEmpty()) {
                        _rawDiscoveredBoxes.value = results
                        resolveLocationsFor(results)
                        _searchRadiusUsed.value = radius
                        _searchRadiusKm.value = radius / 1000
                    } else {
                        _rawDiscoveredBoxes.value = emptyList()
                        _errorMessage.value = "No senseBoxes found within 500 km of \"$locationName\"."
                        _searchRadiusUsed.value = 500000
                        _searchRadiusKm.value = 500
                    }
                } else {
                    _rawDiscoveredBoxes.value = emptyList()
                    _errorMessage.value = getApplication<Application>().getString(R.string.error_could_not_find_location, locationName)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_search_location, e.message ?: "")
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun updateRadiusAndQuery(radiusKm: Int, isLocationSearchMode: Boolean) {
        _searchRadiusKm.value = radiusKm
        if (!isLocationSearchMode) return
        val coords = lastSearchedCoords.value ?: return
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            _searchRadiusUsed.value = radiusKm * 1000
            _searchRadiusKm.value = radiusKm
            _hasSearchBeenDone.value = true
            try {
                val (results, _) = findNearbyBoxesInEscalatingRadius(
                    coords.first,
                    coords.second,
                    radiusKm * 1000,
                    autoExpand = false
                )
                _rawDiscoveredBoxes.value = results
                resolveLocationsFor(results)
                if (results.isEmpty()) {
                    _errorMessage.value = getApplication<Application>().getString(R.string.error_no_senseboxes_within_radius, radiusKm.toString())
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_fetch_boxes_radius, radiusKm.toString(), e.message ?: "")
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun refreshAll(force: Boolean = false) {
        if (savedBoxes.value.isEmpty()) return
        viewModelScope.launch {
            _isLoading.value = true
            try {
                repository.refreshAllSavedBoxes(force)
                SenseBoxWidgetProvider.updateAllWidgetsFromCache(getApplication())
            } catch (e: Exception) {
                e.printStackTrace()
                _errorMessage.value = getApplication<Application>().getString(R.string.error_failed_refresh, e.message ?: "")
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun getCachedSensorsFlow(boxId: String): kotlinx.coroutines.flow.Flow<List<SensorCacheEntity>> {
        return repository.getCachedSensorsFlow(boxId).combine(aqiSystem) { list: List<SensorCacheEntity>, system: AqiSystem ->
            AqiCalculator.synthesizeVirtualSensors(list, system, boxId)
                .sortedWith(compareBy({ SensorSortKey.of(it.sensorTitle) }, { it.sensorTitle }))
        }
    }

    fun updateDashboardSensors(boxId: String, sensorIds: List<String>) {
        viewModelScope.launch {
            try {
                repository.updateDashboardSensors(boxId, sensorIds)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun updateSavedBoxesOrder(boxes: List<de.nichu42.boxviewer.data.db.SavedBoxEntity>) {
        viewModelScope.launch {
            try {
                repository.updateSavedBoxesOrder(boxes)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    suspend fun getSensorData(boxId: String, sensorId: String, limit: Int = 20): List<de.nichu42.boxviewer.data.api.Measurement> {
        if (sensorId == "virtual_aqi") {
            val sensors = repository.getCachedSensors(boxId)
            val pm25 = sensors.firstOrNull { 
                val title = it.sensorTitle.lowercase()
                title.contains("pm2.5") || title.contains("pm25") || (it.sensorUnit?.contains("g/m") == true && !title.contains("pm10"))
            }
            val pm10 = sensors.firstOrNull { 
                val title = it.sensorTitle.lowercase()
                title.contains("pm10") || (it.sensorUnit?.contains("g/m") == true && title.contains("pm10"))
            }
            
            val targetSensor = pm25 ?: pm10 ?: return emptyList()
            return repository.getSensorData(boxId, targetSensor.sensorId, limit)
        }
        return repository.getSensorData(boxId, sensorId, limit)
    }

    fun calculateInstantCastForBox(value: Double?): AqiResult {
        // Access the already-loaded in-memory sensor list synchronously — no blocking DB call needed.
        val hasPm25 = _cachedSensors.value.any {
            val title = it.sensorTitle.lowercase()
            title.contains("pm2.5") || title.contains("pm25") || (it.sensorUnit?.contains("g/m") == true && !title.contains("pm10"))
        }
        val pmType = if (hasPm25) "pm2.5" else "pm10"
        return AqiCalculator.calculateInstantCast(value, pmType, aqiSystem.value)
    }

    fun calculateNowCastForBox(values: List<Double>): AqiResult {
        val hasPm25 = _cachedSensors.value.any {
            val title = it.sensorTitle.lowercase()
            title.contains("pm2.5") || title.contains("pm25") || (it.sensorUnit?.contains("g/m") == true && !title.contains("pm10"))
        }
        val pmType = if (hasPm25) "pm2.5" else "pm10"
        return AqiCalculator.calculateNowCast(values, pmType, aqiSystem.value)
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SenseBoxViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return SenseBoxViewModel(application) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
