package de.nichu42.boxviewer.data.repository

import android.content.Context
import android.widget.Toast
import de.nichu42.boxviewer.data.api.RetrofitClient
import de.nichu42.boxviewer.data.api.SenseBox
import de.nichu42.boxviewer.data.db.*
import de.nichu42.boxviewer.util.ApiLogger
import de.nichu42.boxviewer.util.AqiCalculator
import de.nichu42.boxviewer.util.AqiSystem
import de.nichu42.boxviewer.util.SensorSortKey
import de.nichu42.boxviewer.util.MeasurementTime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.TimeZone
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

class SenseBoxRepository(private val context: Context, db: SenseBoxDatabase) {
    private val api = RetrofitClient.api
    private val savedBoxDao = db.savedBoxDao()
    private val widgetConfigDao = db.widgetConfigDao()
    private val sensorCacheDao = db.sensorCacheDao()

    val savedBoxes: Flow<List<SavedBoxEntity>> = savedBoxDao.getAllSavedBoxesFlow()

    fun getCachedSensorsFlow(boxId: String): Flow<List<SensorCacheEntity>> =
        sensorCacheDao.getCachedSensorsFlow(boxId)

    suspend fun getSavedBoxesList(): List<SavedBoxEntity> = withContext(Dispatchers.IO) {
        savedBoxDao.getAllSavedBoxes()
    }

    suspend fun getSavedBox(boxId: String): SavedBoxEntity? = withContext(Dispatchers.IO) {
        savedBoxDao.getSavedBox(boxId)
    }

    suspend fun saveSavedBox(entity: SavedBoxEntity) = withContext(Dispatchers.IO) {
        savedBoxDao.insertSavedBox(entity)
    }

    suspend fun getCachedSensors(boxId: String): List<SensorCacheEntity> = withContext(Dispatchers.IO) {
        sensorCacheDao.getCachedSensors(boxId)
    }

    suspend fun getWidgetConfig(widgetId: Int): WidgetConfigEntity? = withContext(Dispatchers.IO) {
        widgetConfigDao.getWidgetConfig(widgetId)
    }

    suspend fun getAllWidgetConfigs(): List<WidgetConfigEntity> = withContext(Dispatchers.IO) {
        widgetConfigDao.getAllWidgetConfigs()
    }

    suspend fun saveWidgetConfig(config: WidgetConfigEntity) = withContext(Dispatchers.IO) {
        widgetConfigDao.insertWidgetConfig(config)
    }

    suspend fun deleteWidgetConfig(widgetId: Int) = withContext(Dispatchers.IO) {
        widgetConfigDao.deleteWidgetConfig(widgetId)
    }

    /**
     * Fetches a box from openSenseMap. If it is already in SavedBox table,
     * updates the database metadata and sensor caches.
     */
    suspend fun fetchAndSyncBox(boxId: String, force: Boolean = false): SenseBox = withContext(Dispatchers.IO) {
        val cached = sensorCacheDao.getCachedSensors(boxId)
        val now = System.currentTimeMillis()

        var actualForce = force
        if (force) {
            val lastForced = lastForcedFetchTimes[boxId] ?: 0L
            if (now - lastForced < 15000L) {
                if (now - lastToastTime > 3000L) {
                    lastToastTime = now
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Rate limit: Please wait 15s between manual refreshes.", Toast.LENGTH_SHORT).show()
                    }
                }
                actualForce = false
            }
        }

        val isFresh = cached.isNotEmpty() && cached.any { (now - it.localFetchedAt) < 60000 }

        if (!actualForce && isFresh) {
            val saved = savedBoxDao.getSavedBox(boxId)
            return@withContext SenseBox(
                id = boxId,
                name = saved?.name ?: "senseBox",
                description = saved?.description,
                exposure = saved?.exposure,
                model = "Cached",
                grouptagRaw = null,
                currentLocation = de.nichu42.boxviewer.data.api.CurrentLocation(
                    type = "Point",
                    coordinates = listOf(saved?.longitude ?: 0.0, saved?.latitude ?: 0.0)
                ),
                sensors = cached.map {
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

        val url = "https://api.opensensemap.org/boxes/$boxId"
        val box = logApiCall(url) {
            api.getBox(boxId)
        }
        
        if (actualForce) {
            lastForcedFetchTimes[boxId] = System.currentTimeMillis()
        }
        
        // Cache sensors
        val caches = box.sensors?.filter { !it.id.isNullOrEmpty() }?.map { sensor ->
            SensorCacheEntity(
                sensorId = sensor.id!!,
                boxId = box.id,
                sensorTitle = sensor.title,
                sensorUnit = sensor.unit,
                sensorType = sensor.sensorType,
                value = sensor.lastMeasurement?.value,
                updatedAt = sensor.lastMeasurement?.createdAt,
                localFetchedAt = System.currentTimeMillis()
            )
        } ?: emptyList()
        
        if (caches.isNotEmpty()) {
            sensorCacheDao.insertSensors(caches)
        }

        // If saved, update SavedBoxEntity details (preserve persisted address cache unless coordinates changed)
        val saved = savedBoxDao.getSavedBox(boxId)
        if (saved != null) {
            val newLat = box.currentLocation?.latitude ?: saved.latitude
            val newLng = box.currentLocation?.longitude ?: saved.longitude
            val coordsChanged = newLat != saved.latitude || newLng != saved.longitude
            savedBoxDao.insertSavedBox(
                SavedBoxEntity(
                    boxId = box.id,
                    name = box.name,
                    description = box.description,
                    exposure = box.exposure,
                    latitude = newLat,
                    longitude = newLng,
                    savedAt = saved.savedAt, // keep original order of selection
                    dashboardSensorIds = saved.dashboardSensorIds,
                    addressShort = if (coordsChanged) null else saved.addressShort,
                    addressFull = if (coordsChanged) null else saved.addressFull,
                    addressFetchedAt = if (coordsChanged) 0 else saved.addressFetchedAt
                )
            )
        }

        box
    }

    /**
     * Fetches a box from openSenseMap for the deep-link "confirm and add" flow.
     * Caches sensor values locally so the subsequent Add action is instant,
     * but does NOT touch the SavedBox table (user has not confirmed yet).
     */
    suspend fun fetchBoxPreview(boxId: String): SenseBox = withContext(Dispatchers.IO) {
        val url = "https://api.opensensemap.org/boxes/$boxId"
        val box = logApiCall(url) {
            api.getBox(boxId)
        }

        val caches = box.sensors?.filter { !it.id.isNullOrEmpty() }?.map { sensor ->
            SensorCacheEntity(
                sensorId = sensor.id!!,
                boxId = box.id,
                sensorTitle = sensor.title,
                sensorUnit = sensor.unit,
                sensorType = sensor.sensorType,
                value = sensor.lastMeasurement?.value,
                updatedAt = sensor.lastMeasurement?.createdAt,
                localFetchedAt = System.currentTimeMillis()
            )
        } ?: emptyList()

        if (caches.isNotEmpty()) {
            sensorCacheDao.insertSensors(caches)
        }

        box
    }

    suspend fun favoriteBox(box: SenseBox) = withContext(Dispatchers.IO) {
        val caches = box.sensors?.filter { !it.id.isNullOrEmpty() }?.map { sensor ->
            SensorCacheEntity(
                sensorId = sensor.id!!,
                boxId = box.id,
                sensorTitle = sensor.title,
                sensorUnit = sensor.unit,
                sensorType = sensor.sensorType,
                value = sensor.lastMeasurement?.value,
                updatedAt = sensor.lastMeasurement?.createdAt,
                localFetchedAt = System.currentTimeMillis()
            )
        } ?: emptyList()

        if (caches.isNotEmpty()) {
            sensorCacheDao.insertSensors(caches)
        }

        // Synthesize the virtual AQI sensor (if PM data is present) and sort into canonical order
        // so newly-added boxes show Temperature → Humidity → PM10 → PM2.5 → AQI → Pressure → Wind → other.
        val synthesized = AqiCalculator.synthesizeVirtualSensors(caches, AqiSystem.US_EPA, box.id)
            .sortedWith(compareBy({ SensorSortKey.of(it.sensorTitle) }, { it.sensorTitle }))
        val allSensorIds = synthesized.joinToString(",") { it.sensorId }

        val entity = SavedBoxEntity(
            boxId = box.id,
            name = box.name,
            description = box.description,
            exposure = box.exposure,
            latitude = box.currentLocation?.latitude ?: 0.0,
            longitude = box.currentLocation?.longitude ?: 0.0,
            dashboardSensorIds = allSensorIds.ifEmpty { null }
        )
        savedBoxDao.insertSavedBox(entity)
    }

    suspend fun unfavoriteBox(boxId: String) = withContext(Dispatchers.IO) {
        savedBoxDao.deleteSavedBox(boxId)
        sensorCacheDao.deleteCachedSensors(boxId)
    }

    suspend fun searchBoxes(query: String): List<SenseBox> = withContext(Dispatchers.IO) {
        if (query.trim().isEmpty()) return@withContext emptyList()
        val url = "https://api.opensensemap.org/boxes".toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("name", query)
            .addQueryParameter("limit", MAX_QUERY_LIMIT.toString())
            .build()
            .toString()
        logApiCall(url) {
            api.searchBoxes(query, MAX_QUERY_LIMIT)
        }
    }

    suspend fun findNearBoxes(longitude: Double, latitude: Double, maxDistanceMeters: Int): List<SenseBox> = withContext(Dispatchers.IO) {
        // NOTE: openSenseMap expects near=lat,lon (verified live 2026-12-09:
        // near=50.14,8.75 finds Hanau boxes, near=8.75,50.14 finds nothing).
        // Params stay (longitude, latitude) to avoid touching all callers;
        // only the wire order is lat,lon here.
        val nearParam = "$latitude,$longitude"
        val url = "https://api.opensensemap.org/boxes".toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("near", nearParam)
            .addQueryParameter("maxDistance", maxDistanceMeters.toString())
            .addQueryParameter("limit", MAX_QUERY_LIMIT.toString())
            .build()
            .toString()
        logApiCall(url) {
            api.getBoxesNear(nearParam, maxDistanceMeters, MAX_QUERY_LIMIT)
        }
    }

    /**
     * Fetches full box details (including embedded sensors' lastMeasurement timestamps)
     * for compact nearby-search results. The new API's `/boxes?near` list omits sensors
     * and only has metadata `updatedAt`, so detail calls are needed to know real freshness.
     * Results are cached briefly and fetched with bounded concurrency to stay API-friendly.
     */
    suspend fun fetchBoxDetails(boxIds: List<String>): Map<String, SenseBox> = withContext(Dispatchers.IO) {
        val distinctIds = boxIds.distinct()
        if (distinctIds.isEmpty()) return@withContext emptyMap()

        val now = System.currentTimeMillis()
        val result = mutableMapOf<String, SenseBox>()
        val missing = mutableListOf<String>()
        for (id in distinctIds) {
            val cached = detailCache[id]
            if (cached != null && now - cached.first < DETAIL_CACHE_TTL_MS) {
                result[id] = cached.second
            } else {
                missing.add(id)
            }
        }

        for (chunk in missing.chunked(4)) {
            val fetched = coroutineScope {
                chunk.map { id ->
                    async {
                        try {
                            val url = "https://api.opensensemap.org/boxes/$id"
                            val box = logApiCall(url) { api.getBox(id) }
                            detailCache[id] = System.currentTimeMillis() to box
                            id to box
                        } catch (e: Exception) {
                            e.printStackTrace()
                            id to null
                        }
                    }
                }.awaitAll()
            }
            for ((id, box) in fetched) {
                if (box != null) result[id] = box
            }
        }
        result
    }

    suspend fun refreshAllSavedBoxes(force: Boolean = false) = withContext(Dispatchers.IO) {
        val saved = savedBoxDao.getAllSavedBoxes()
        for (box in saved) {
            try {
                fetchAndSyncBox(box.boxId, force)
            } catch (e: Exception) {
                // Ignore single box failure during batch sync
                e.printStackTrace()
            }
        }
    }

    suspend fun updateDashboardSensors(boxId: String, sensorIds: List<String>) = withContext(Dispatchers.IO) {
        val saved = savedBoxDao.getSavedBox(boxId)
        if (saved != null) {
            val updated = saved.copy(dashboardSensorIds = sensorIds.joinToString(","))
            savedBoxDao.insertSavedBox(updated)
        }
    }

    suspend fun updateSavedBoxesOrder(boxes: List<SavedBoxEntity>) = withContext(Dispatchers.IO) {
        val baseTime = System.currentTimeMillis()
        val updatedBoxes = boxes.mapIndexed { index, box ->
            box.copy(savedAt = baseTime - index * 1000)
        }
        savedBoxDao.insertSavedBoxes(updatedBoxes)
    }

    suspend fun updateBoxShortAddress(boxId: String, shortLabel: String) = withContext(Dispatchers.IO) {
        savedBoxDao.updateShortAddress(boxId, shortLabel, System.currentTimeMillis())
    }

    suspend fun updateBoxFullAddress(boxId: String, fullLabel: String) = withContext(Dispatchers.IO) {
        savedBoxDao.updateFullAddress(boxId, fullLabel, System.currentTimeMillis())
    }

    suspend fun updateBoxAddresses(boxId: String, shortLabel: String?, fullLabel: String?) = withContext(Dispatchers.IO) {
        savedBoxDao.updateAddresses(boxId, shortLabel, fullLabel, System.currentTimeMillis())
    }

    suspend fun getSensorData(boxId: String, sensorId: String, limit: Int = 20): List<de.nichu42.boxviewer.data.api.Measurement> = withContext(Dispatchers.IO) {
        val url = ("https://api.opensensemap.org/boxes/$boxId/data/$sensorId").toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("format", "json")
            .build()
            .toString()
        logApiCall(url) {
            api.getSensorData(boxId, sensorId, limit)
        }
    }

    /**
     * Streams one sensor's history window from the bulk endpoint and aggregates
     * it on the fly (see [HistoryAggregator]). Aborts with
     * [HistoryBudgetExceededException] once more than [maxBytes] arrived, so a
     * dense sensor can never pull an unbounded payload onto the device.
     * [onBytesReceived] reports progress for metered/budget UI.
     */
    suspend fun fetchTrendHistory(
        boxId: String,
        phenomenon: String,
        targetSensorId: String,
        fromIso: String,
        toIso: String,
        granularity: HistoryGranularity,
        zone: TimeZone = TimeZone.getDefault(),
        maxBytes: Long,
        onBytesReceived: (Long) -> Unit = {}
    ): HistoryAggregateResult = withContext(Dispatchers.IO) {
        val url = ("https://api.opensensemap.org/boxes/data")
            .toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("boxid", boxId)
            .addQueryParameter("phenomenon", phenomenon)
            .addQueryParameter("fromDate", fromIso)
            .addQueryParameter("toDate", toIso)
            .addQueryParameter("format", "csv")
            .build()
            .toString()
        // Deliberately not wrapped in logApiCall: that helper toasts on every
        // exception, which would fire on budget aborts and cancellations.
        // The ApiLoggingInterceptor still records the request locally.
        run {
            val startMs = System.currentTimeMillis()
            val response = api.getBoxData(boxId, phenomenon, fromIso, toIso, "csv")
            if (!response.isSuccessful) throw retrofit2.HttpException(response)
            val body = response.body() ?: throw IOException("Empty trend response body")
            val aggregator = HistoryAggregator(granularity, zone)
            var bytesReceived = 0L
            var linesSinceProgress = 0
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val current = line!!
                    // ASCII CSV: chars == bytes; +1 for the line terminator.
                    bytesReceived += current.length + 1
                    if (bytesReceived > maxBytes) throw HistoryBudgetExceededException()
                    parseTrendCsvLine(current, targetSensorId)?.let { (epochMs, value) ->
                        aggregator.add(epochMs, value)
                    }
                    if (++linesSinceProgress >= 200) {
                        linesSinceProgress = 0
                        currentCoroutineContext().ensureActive()
                        onBytesReceived(bytesReceived)
                    }
                }
            }
            onBytesReceived(bytesReceived)
            val result = aggregator.result()
            ApiLogger.logRequest(
                method = "GET",
                url = url,
                status = 200,
                durationMs = System.currentTimeMillis() - startMs,
                responseJson = null,
                parsingResult = "Trend history: ${result.stats.count} values -> " +
                    "${result.rawPoints.size + result.buckets.size} chart points (${result.granularity})",
                error = null
            )
            result
        }
    }

    suspend fun getStats(human: Boolean = true): List<String> = withContext(Dispatchers.IO) {
        val url = "https://api.opensensemap.org/stats?human=$human"
        logApiCall(url) {
            api.getStats(human)
        }
    }

    private suspend fun showApiErrorToast(e: Exception) {
        val message = when (e) {
            is retrofit2.HttpException -> {
                "API call failed: HTTP ${e.code()}"
            }
            is java.io.IOException -> {
                "API call failed: Network error"
            }
            else -> {
                "API call failed: ${e.localizedMessage ?: "Unknown error"}"
            }
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun <T> logApiCall(
        url: String,
        call: suspend () -> T
    ): T {
        if (!ApiLogger.isLoggingEnabled()) {
            try {
                return call()
            } catch (e: Exception) {
                showApiErrorToast(e)
                throw e
            }
        }

        val startTime = System.currentTimeMillis()
        var status = 0
        var parsingResult: String? = null
        var errorMsg: String? = null

        try {
            val result = call()
            status = 200
            
            parsingResult = when (result) {
                is SenseBox -> {
                    "Success: Parsed Box '${result.name}' (id=${result.id}) with ${result.sensors?.size ?: 0} sensors: " +
                            (result.sensors?.joinToString { "${it.title}=${it.lastMeasurement?.value ?: "null"}" } ?: "none")
                }
                is List<*> -> {
                    if (result.isEmpty()) {
                        "Success: Parsed empty list"
                    } else {
                        when (val first = result.firstOrNull()) {
                            is SenseBox -> {
                                val skipped = de.nichu42.boxviewer.data.api.BoxListAdapter.lastSkipped
                                val skippedNote = if (skipped > 0) " (skipped $skipped malformed items)" else ""
                                "Success: Parsed List of ${result.size} Boxes$skippedNote. Names: " +
                                        result.joinToString(limit = 5) { (it as SenseBox).name }
                            }
                            is de.nichu42.boxviewer.data.api.Measurement -> {
                                "Success: Parsed List of ${result.size} Measurements. First: value=${first.value}, createdAt=${first.createdAt}"
                            }
                            else -> "Success: Parsed List of ${result.size} items of type ${first?.javaClass?.simpleName}"
                        }
                    }
                }
                else -> "Success: Parsed object of type ${result?.javaClass?.simpleName}"
            }
            return result
        } catch (e: Exception) {
            errorMsg = e.javaClass.name + ": " + e.message
            
            when (e) {
                is retrofit2.HttpException -> {
                    status = e.code()
                    parsingResult = "HTTP Error: ${e.message()}"
                }
                is com.squareup.moshi.JsonDataException, is com.squareup.moshi.JsonEncodingException -> {
                    status = 200
                    parsingResult = "Parsing Failed: " + e.javaClass.simpleName + " - " + e.message
                }
                else -> {
                    status = 0
                    parsingResult = "Request Failed"
                }
            }
            showApiErrorToast(e)
            throw e
        } finally {
            val duration = System.currentTimeMillis() - startTime
            val responseJson = ApiLogger.responseCache.remove(url)
            
            ApiLogger.logRequest(
                method = "GET",
                url = url,
                status = status,
                durationMs = duration,
                responseJson = responseJson,
                parsingResult = parsingResult,
                error = errorMsg
            )
        }
    }

    companion object {
        // New openSenseMap API defaults /boxes to limit=5 and rejects limit>20 with HTTP 422.
        private const val MAX_QUERY_LIMIT = 20
        private const val DETAIL_CACHE_TTL_MS = 60_000L
        private val detailCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, SenseBox>>()
        private val lastForcedFetchTimes = java.util.concurrent.ConcurrentHashMap<String, Long>()
        @Volatile
        private var lastToastTime = 0L

        fun clearMemoryCaches() {
            // Aggressive clear on trim — throttle map is small and repopulates on next force refresh.
            lastForcedFetchTimes.clear()
            detailCache.clear()
        }
    }
}

/**
 * Parses one bulk-CSV line (`sensorId,createdAt,value,lat,lon`) for the trend
 * download. Returns (epochMs, value) only for [targetSensorId] rows — the
 * phenomenon parameter may match several sensors with the same title.
 */
internal fun parseTrendCsvLine(line: String, targetSensorId: String): Pair<Long, Double>? {
    if (line.isBlank() || line.startsWith("sensorId,")) return null
    val parts = line.split(',')
    if (parts.size < 3 || parts[0].trim() != targetSensorId) return null
    val epochMs = MeasurementTime.parseToEpochMs(parts[1].trim()) ?: return null
    val value = parts[2].trim().toDoubleOrNull() ?: return null
    return epochMs to value
}
