package de.nichu42.boxviewer.widget

import android.content.ComponentName
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import de.nichu42.boxviewer.R
import de.nichu42.boxviewer.data.db.SenseBoxDatabase
import de.nichu42.boxviewer.data.repository.SenseBoxRepository
import de.nichu42.boxviewer.MainActivity
import de.nichu42.boxviewer.ui.WidgetConfigActivity
import de.nichu42.boxviewer.util.SensorDisplayConverter
import de.nichu42.boxviewer.util.SensorValueColorResolver
import de.nichu42.boxviewer.util.AqiSystem
import de.nichu42.boxviewer.util.AqiCalculator
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

/**
 * Display representation used only inside the widget. Keeps the AQI label separate from
 * the physical sensor unit so that [sensorUnit] is always a real unit (or null for AQI).
 */
private data class WidgetSensorDisplay(
    val sensorId: String,
    val sensorTitle: String,
    val sensorUnit: String?,
    val sensorType: String?,
    val value: String?,
    val aqiLabel: String? = null
)

open class SenseBoxWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // Keep the broadcast alive (goAsync) until every widget's RemoteViews have actually
        // been delivered. Without this, Android may reap the process as soon as onReceive
        // returns and the async update never reaches the launcher, which surfaces as
        // "Can't load widget" — especially on Android 12+ and heavier builds.
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                for (appWidgetId in appWidgetIds) {
                    updateFromCacheSuspend(context, appWidgetManager, appWidgetId)
                }
            } catch (e: Exception) {
                Log.e(WIDGET_TAG, "onUpdate failed", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateWidgetAsync(context, appWidgetManager, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val db = SenseBoxDatabase.getDatabase(context)
        val repository = SenseBoxRepository(context, db)
        CoroutineScope(Dispatchers.IO).launch {
            for (appWidgetId in appWidgetIds) {
                repository.deleteWidgetConfig(appWidgetId)
                cancelAlarm(context, appWidgetId, this@SenseBoxWidgetProvider.javaClass)
            }
        }
    }

    override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        super.onRestored(context, oldWidgetIds, newWidgetIds)
        val db = SenseBoxDatabase.getDatabase(context)
        val repository = SenseBoxRepository(context, db)
        val appWidgetManager = AppWidgetManager.getInstance(context)

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                for (i in oldWidgetIds.indices) {
                    val oldId = oldWidgetIds[i]
                    val newId = newWidgetIds[i]
                    if (oldId != AppWidgetManager.INVALID_APPWIDGET_ID && newId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        val oldConfig = repository.getWidgetConfig(oldId)
                        if (oldConfig != null) {
                            repository.deleteWidgetConfig(oldId)
                            repository.saveWidgetConfig(oldConfig.copy(widgetId = newId))
                            cancelAlarm(context, oldId, this@SenseBoxWidgetProvider.javaClass)
                            scheduleAlarm(context, newId, oldConfig.refreshIntervalMinutes)
                            updateWidgetAsync(context, appWidgetManager, newId)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH_WIDGET -> {
                val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val force = intent.getBooleanExtra("force", false)
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val appWidgetManager = AppWidgetManager.getInstance(context)
                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            fetchAndUpdateSuspend(context, appWidgetManager, appWidgetId, force)
                        } catch (e: Exception) {
                            Log.e(WIDGET_TAG, "ACTION_REFRESH_WIDGET failed", e)
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }
            // ACTION_SCREEN_ON cannot be delivered to manifest-declared receivers; only
            // ACTION_USER_PRESENT (device unlocked) reliably triggers here.
            Intent.ACTION_USER_PRESENT -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        updateAllWidgetsSuspend(context, force = true)
                    } catch (e: Exception) {
                        Log.e(WIDGET_TAG, "ACTION_USER_PRESENT failed", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // AlarmManager alarms don't survive reboots or APK updates.
                // Re-schedule every widget's repeating alarm from its saved config,
                // then update the UI immediately from cache (no network hit on boot).
                rescheduleAllAlarms(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "de.nichu42.boxviewer.widget.ACTION_REFRESH_WIDGET"
        private const val WIDGET_TAG = "BoxViewerWidget"

        private fun isLightColor(color: Int): Boolean {
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            val luminance = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            return luminance > 0.5
        }

        private fun getProviderClassForWidget(context: Context, appWidgetId: Int): Class<*> {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val info = appWidgetManager.getAppWidgetInfo(appWidgetId)
            return if (info != null) {
                try {
                    Class.forName(info.provider.className)
                } catch (e: Exception) {
                    SenseBoxWidgetProvider::class.java
                }
            } else {
                SenseBoxWidgetProvider::class.java
            }
        }

        fun scheduleAlarm(context: Context, appWidgetId: Int, intervalMinutes: Int) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val providerClass = getProviderClassForWidget(context, appWidgetId)
            val intent = Intent(context, providerClass).apply {
                action = ACTION_REFRESH_WIDGET
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val intervalMs = intervalMinutes * 60 * 1000L
            val triggerTime = SystemClock.elapsedRealtime() + intervalMs
            alarmManager.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME,
                triggerTime,
                intervalMs,
                pendingIntent
            )
        }

        fun cancelAlarm(context: Context, appWidgetId: Int, providerClass: Class<*>? = null) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val targetClass = providerClass ?: getProviderClassForWidget(context, appWidgetId)
            // Intent must exactly match the one created in scheduleAlarm (same action + extras)
            // so that FLAG_NO_CREATE can locate the existing PendingIntent.
            val intent = Intent(context, targetClass).apply {
                action = ACTION_REFRESH_WIDGET
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pendingIntent != null) {
                alarmManager.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        }

        fun updateWidgetAsync(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            CoroutineScope(Dispatchers.IO).launch {
                updateFromCacheSuspend(context, appWidgetManager, appWidgetId)
            }
        }

        /**
         * Reads the widget config + cached sensors and pushes a valid RemoteViews to the launcher.
         * Any failure (missing config, DB error, build/apply exception) is caught and replaced with a
         * visible "tap to reconfigure" fallback so the host never shows an opaque "Can't load widget".
         */
        private suspend fun updateFromCacheSuspend(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val db = SenseBoxDatabase.getDatabase(context)
            val repository = SenseBoxRepository(context, db)
            val config = runCatching { repository.getWidgetConfig(appWidgetId) }.getOrNull()
            if (config == null) {
                applyFallbackRemoteViews(context, appWidgetManager, appWidgetId)
                return
            }
            val cachedSensors = runCatching { repository.getCachedSensors(config.boxId) }.getOrElse { emptyList() }
            val views = runCatching { buildRemoteViews(context, config, cachedSensors) }
                .getOrElse {
                    Log.e(WIDGET_TAG, "buildRemoteViews failed for widget $appWidgetId", it)
                    return applyFallbackRemoteViews(context, appWidgetManager, appWidgetId)
                }
            runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }
                .onFailure { Log.e(WIDGET_TAG, "updateAppWidget failed for widget $appWidgetId", it) }
            runCatching { scheduleAlarm(context, appWidgetId, config.refreshIntervalMinutes) }
        }

        fun rescheduleAllAlarms(context: Context) {
            val db = SenseBoxDatabase.getDatabase(context)
            val repository = SenseBoxRepository(context, db)
            val appWidgetManager = AppWidgetManager.getInstance(context)
            
            val providers = listOf(
                SenseBoxWidgetProvider::class.java,
                SenseBoxWidgetProviderSmall::class.java,
                SenseBoxWidgetProviderLarge::class.java
            )
            val activeWidgetIds = providers.flatMap { provider ->
                appWidgetManager.getAppWidgetIds(ComponentName(context, provider))?.toList() ?: emptyList()
            }.toSet()

            CoroutineScope(Dispatchers.IO).launch {
                val allConfigs = repository.getAllWidgetConfigs()
                for (config in allConfigs) {
                    if (config.widgetId in activeWidgetIds) {
                        // Widget is still on the home screen — reschedule its alarm and redraw from cache.
                        scheduleAlarm(context, config.widgetId, config.refreshIntervalMinutes)
                        updateWidgetAsync(context, appWidgetManager, config.widgetId)
                    } else {
                        // Config exists in DB but widget is no longer active — clean up the orphan.
                        repository.deleteWidgetConfig(config.widgetId)
                    }
                }
            }
        }

        fun updateAllWidgets(context: Context, force: Boolean = false) {
            CoroutineScope(Dispatchers.IO).launch {
                updateAllWidgetsSuspend(context, force)
            }
        }

        private suspend fun updateAllWidgetsSuspend(context: Context, force: Boolean = false) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val providers = listOf(
                SenseBoxWidgetProvider::class.java,
                SenseBoxWidgetProviderSmall::class.java,
                SenseBoxWidgetProviderLarge::class.java
            )
            for (provider in providers) {
                val appWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, provider))
                if (appWidgetIds != null && appWidgetIds.isNotEmpty()) {
                    for (appWidgetId in appWidgetIds) {
                        fetchAndUpdateSuspend(context, appWidgetManager, appWidgetId, force = force)
                    }
                }
            }
        }

        fun updateAllWidgetsFromCache(context: Context, excludeWidgetId: Int? = null) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val providers = listOf(
                SenseBoxWidgetProvider::class.java,
                SenseBoxWidgetProviderSmall::class.java,
                SenseBoxWidgetProviderLarge::class.java
            )
            for (provider in providers) {
                val appWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, provider))
                if (appWidgetIds != null && appWidgetIds.isNotEmpty()) {
                    for (appWidgetId in appWidgetIds) {
                        if (appWidgetId != excludeWidgetId) {
                            updateWidgetAsync(context, appWidgetManager, appWidgetId)
                        }
                    }
                }
            }
        }

        fun updateWidgetByFetchingAsync(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, force: Boolean = false) {
            CoroutineScope(Dispatchers.IO).launch {
                fetchAndUpdateSuspend(context, appWidgetManager, appWidgetId, force)
            }
        }

        private suspend fun fetchAndUpdateSuspend(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            force: Boolean = false
        ) {
            val db = SenseBoxDatabase.getDatabase(context)
            val repository = SenseBoxRepository(context, db)
            val config = runCatching { repository.getWidgetConfig(appWidgetId) }.getOrNull()
            if (config == null) {
                // No config means this widget was deleted while a stale alarm was left behind.
                // Cancel the ghost alarm and show the reconfigure fallback.
                runCatching { cancelAlarm(context, appWidgetId) }
                applyFallbackRemoteViews(context, appWidgetManager, appWidgetId)
                return
            }

            // Keep things battery friendly: skip network fetches when the screen is off (non-interactive).
            // Wake-time forced refreshes (force = true) bypass this check so they don't silently skip
            // on devices where isInteractive lags behind ACTION_SCREEN_ON / ACTION_USER_PRESENT.
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (powerManager != null && !powerManager.isInteractive && !force) {
                return
            }

            val lastFetched = config.lastFetchedTime
            val now = System.currentTimeMillis()
            // Throttle automatic refreshes to at least 5 minutes to protect API and conserve battery.
            // Manual updates (force = true) bypass this check.
            val shouldFetch = force || (now - lastFetched >= 5 * 60 * 1000L)

            if (!shouldFetch) {
                // Update the widget UI immediately using cached values, avoiding any network calls or background tasks
                val cachedSensors = runCatching { repository.getCachedSensors(config.boxId) }.getOrElse { emptyList() }
                val views = runCatching { buildRemoteViews(context, config, cachedSensors) }
                    .getOrElse { return applyFallbackRemoteViews(context, appWidgetManager, appWidgetId) }
                runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }
                return
            }

            // Show spinner/loader immediately
            val startCachedSensors = runCatching { repository.getCachedSensors(config.boxId) }.getOrElse { emptyList() }
            val loadingViews = runCatching { buildRemoteViews(context, config, startCachedSensors, isLoading = true) }
                .getOrElse { return applyFallbackRemoteViews(context, appWidgetManager, appWidgetId) }
            runCatching { appWidgetManager.updateAppWidget(appWidgetId, loadingViews) }

            try {
                // Fetch latest sensor values
                repository.fetchAndSyncBox(config.boxId, force)

                // Update configuration timestamp in local store
                val updatedConfig = config.copy(lastFetchedTime = System.currentTimeMillis())
                runCatching { repository.saveWidgetConfig(updatedConfig) }

                val cachedSensors = runCatching { repository.getCachedSensors(config.boxId) }.getOrElse { emptyList() }

                val views = runCatching { buildRemoteViews(context, updatedConfig, cachedSensors, isLoading = false) }
                    .getOrElse { return applyFallbackRemoteViews(context, appWidgetManager, appWidgetId) }
                runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }

                // Instantly sync the new values to all other active widgets
                updateAllWidgetsFromCache(context, excludeWidgetId = appWidgetId)
            } catch (e: Exception) {
                Log.e(WIDGET_TAG, "fetchAndUpdateSuspend failed for widget $appWidgetId", e)
                // Re-draw in case network fails with what is cached
                val cachedSensors = runCatching { repository.getCachedSensors(config.boxId) }.getOrElse { emptyList() }
                val views = runCatching { buildRemoteViews(context, config, cachedSensors, isLoading = false) }
                    .getOrElse { return applyFallbackRemoteViews(context, appWidgetManager, appWidgetId) }
                runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }
            }
        }

        private fun buildRemoteViews(
            context: Context,
            config: de.nichu42.boxviewer.data.db.WidgetConfigEntity,
            sensors: List<de.nichu42.boxviewer.data.db.SensorCacheEntity>,
            isLoading: Boolean = false
        ): RemoteViews {
            val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            val oldFahrenheit = prefs.getBoolean("use_fahrenheit", false)
            val defaultTemp = if (oldFahrenheit) "°F" else "°C"
            val temperatureUnit = prefs.getString("temperature_unit", defaultTemp) ?: defaultTemp
            val pressureUnit = prefs.getString("pressure_unit", "hPa") ?: "hPa"
            val windUnit = prefs.getString("wind_unit", "m/s") ?: "m/s"
            val formatPressure = prefs.getBoolean("format_pressure", true)
            val aqiStr = prefs.getString("aqi_system", AqiSystem.US_EPA.name) ?: AqiSystem.US_EPA.name
            val aqiSystem = try { AqiSystem.valueOf(aqiStr) } catch (e: Exception) { AqiSystem.US_EPA }

            // Synthesize the virtual AQI sensor and map to a widget display wrapper.
            // The wrapper keeps the AQI label out of sensorUnit.
            val displaySensors = AqiCalculator.synthesizeVirtualSensors(sensors, aqiSystem, config.boxId).map {
                if (it.sensorId == "virtual_aqi") {
                    WidgetSensorDisplay(
                        sensorId = it.sensorId,
                        sensorTitle = it.sensorTitle,
                        sensorUnit = null,
                        sensorType = it.sensorType,
                        value = it.value,
                        aqiLabel = it.sensorUnit // AqiCalculator stores the label here for the virtual sensor
                    )
                } else {
                    WidgetSensorDisplay(
                        sensorId = it.sensorId,
                        sensorTitle = it.sensorTitle,
                        sensorUnit = it.sensorUnit,
                        sensorType = it.sensorType,
                        value = it.value,
                        aqiLabel = null
                    )
                }
            }

            // Retrieve options for responsive size adaptations. Some launchers omit individual
            // options or report 0, so fall back to the provider metadata before deciding sizes.
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val options = runCatching { appWidgetManager.getAppWidgetOptions(config.widgetId) }.getOrNull()
            val widgetInfo = runCatching { appWidgetManager.getAppWidgetInfo(config.widgetId) }.getOrNull()
            fun sizeOption(key: String, fallback: Int): Int {
                val value = options?.getInt(key) ?: 0
                return if (value > 0) value else fallback
            }
            val minWidth = sizeOption(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val minHeight = sizeOption(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, widgetInfo?.minHeight ?: 0)
            // Use the largest of the reported height bounds so a widget that was resized
            // taller than its minimum still gets enough rows to fill the available space
            // instead of leaving blank space at the top and bottom of the widget.
            val maxHeight = sizeOption(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            val effectiveHeight = maxOf(minHeight, maxHeight)

            val layoutMode = WidgetLayoutPolicy.selectLayoutMode(effectiveHeight, config.visualizationType)
            val isCompactMetric = layoutMode == WidgetLayoutMode.COMPACT_METRIC
            val actualIsMetricMode = layoutMode != WidgetLayoutMode.LIST
            val layoutId = when (layoutMode) {
                WidgetLayoutMode.COMPACT_METRIC -> R.layout.widget_layout_metric_compact
                WidgetLayoutMode.FULL_METRIC -> R.layout.widget_layout_metric
                WidgetLayoutMode.LIST -> R.layout.widget_layout_list
            }
            val views = RemoteViews(context.packageName, layoutId)

            // Setup box details with size-dependent visibility constraints
            val headerVisibility = WidgetLayoutPolicy.resolveHeaderVisibility(
                widthDp = minWidth,
                compact = isCompactMetric,
                showBoxName = config.showBoxName,
                showUpdateTime = config.showUpdateTime,
                showRefreshButton = config.showRefreshButton,
                showConfigButton = config.showConfigButton
            )
            val showBoxName = headerVisibility.showBoxName
            val showUpdateTime = headerVisibility.showUpdateTime
            val showRefreshButton = headerVisibility.showRefreshButton
            val showConfigButton = headerVisibility.showConfigButton

            val hasVisibleHeaderElements = headerVisibility.hasVisibleHeaderElements
            views.setViewVisibility(R.id.widget_header, if (hasVisibleHeaderElements) View.VISIBLE else View.GONE)

            val textScale = WidgetLayoutPolicy.effectiveTextScale(isCompactMetric, config.textScale)

            if (hasVisibleHeaderElements) {
                views.setTextViewText(R.id.widget_box_name, config.boxName)
                views.setViewVisibility(R.id.widget_box_name, if (showBoxName) View.VISIBLE else View.GONE)

                // Format date string. Compact widgets always use the short time-only format.
                val showFullTime = WidgetLayoutPolicy.shouldShowFullTime(minWidth, isCompactMetric)
                val updatedString = if (config.lastFetchedTime > 0) {
                    val df = SimpleDateFormat(context.getString(R.string.time_format), Locale.getDefault())
                    val timeStr = df.format(Date(config.lastFetchedTime))
                    if (showFullTime) context.getString(R.string.widget_updated_at, timeStr) else timeStr
                } else {
                    if (showFullTime) context.getString(R.string.widget_updated_none) else "--:--"
                }
                views.setTextViewText(R.id.widget_update_time, updatedString)
                views.setViewVisibility(R.id.widget_update_time, if (showUpdateTime) View.VISIBLE else View.GONE)

                val boxNameSize = if (isCompactMetric) 11f else 13f
                views.setTextViewTextSize(R.id.widget_box_name, android.util.TypedValue.COMPLEX_UNIT_SP, boxNameSize * textScale)
                views.setTextViewTextSize(R.id.widget_update_time, android.util.TypedValue.COMPLEX_UNIT_SP, 9f * textScale)

                if (isLoading) {
                    views.setViewVisibility(R.id.widget_refresh_button, View.GONE)
                    val showSpinner = minWidth <= 0 || minWidth >= WidgetLayoutPolicy.BUTTONS_MIN_WIDTH_DP
                    views.setViewVisibility(R.id.widget_loading_spinner, if (showSpinner) View.VISIBLE else View.GONE)
                } else {
                    views.setViewVisibility(R.id.widget_refresh_button, if (showRefreshButton) View.VISIBLE else View.GONE)
                    views.setViewVisibility(R.id.widget_loading_spinner, View.GONE)
                }
                views.setViewVisibility(R.id.widget_settings_button, if (showConfigButton) View.VISIBLE else View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_box_name, View.GONE)
                views.setViewVisibility(R.id.widget_update_time, View.GONE)
                views.setViewVisibility(R.id.widget_refresh_button, View.GONE)
                views.setViewVisibility(R.id.widget_loading_spinner, View.GONE)
                views.setViewVisibility(R.id.widget_settings_button, View.GONE)
            }

            // Theme indices background colors (modern, material palettes).
            // Handles backward-compatibility for values < 10, or treats them as ARGB colors directly.
            val themeColor = if (config.themeColorIndex in 0..9) {
                val presets = listOf(
                    0xFF0F172A.toInt(), // Slate Dark
                    0xFF020617.toInt(), // Deep Navy
                    0xFF064E3B.toInt(), // Forest Green
                    0xFF0F3D5C.toInt(), // Celestial Blue
                    0xFF581C87.toInt(), // Royal Purple
                    0xFFF8FAFC.toInt(), // Slate Light
                    0xFFECFDF5.toInt(), // Mint Green Light
                    0xFFF0F9FF.toInt(), // Sky Blue Light
                    0xFFFFFBEB.toInt(), // Warm Cream Light
                    0xFF18181B.toInt()  // Dark Charcoal
                )
                presets.getOrElse(config.themeColorIndex) { 0xFF0F172A.toInt() }
            } else {
                config.themeColorIndex
            }
            views.setInt(R.id.widget_root, "setBackgroundColor", themeColor)

            // Dynamic text/icon contrast styling based on background luminance
            val isLight = isLightColor(themeColor)
            val textColor = if (isLight) 0xFF0F172A.toInt() else 0xFFF8FAFC.toInt()
            val subTextColor = if (isLight) 0xFF475569.toInt() else 0xFF94A3B8.toInt()
            val iconColor = if (isLight) 0xFF0F172A.toInt() else 0xFFF8FAFC.toInt()

            // Check if outer background is fully transparent (alpha == 0)
            val alpha = (themeColor shr 24) and 0xFF
            val innerBgOverlay = if (alpha == 0) {
                0x00000000
            } else if (isLight) {
                0x0A000000
            } else {
                0x1AFFFFFF
            }

            // Apply global colors to header
            views.setTextColor(R.id.widget_box_name, textColor)
            views.setTextColor(R.id.widget_update_time, subTextColor)
            views.setInt(R.id.widget_refresh_button, "setColorFilter", iconColor)
            views.setInt(R.id.widget_settings_button, "setColorFilter", iconColor)
            views.setInt(R.id.widget_values_container, "setBackgroundColor", innerBgOverlay)

            // Split dynamic config sensor elements
            val selectedIdsList = config.sensorIdsString.split(",").filter { it.isNotEmpty() }

            // Sensors currently rendered, in display order — used for per-value
            // chart deep-link click intents below (#61).
            var visibleSensors: List<WidgetSensorDisplay> = emptyList()

            if (actualIsMetricMode) {
                val targetSensor = if (selectedIdsList.isNotEmpty()) {
                    displaySensors.find { it.sensorId == selectedIdsList.first() } ?: displaySensors.firstOrNull()
                } else {
                    displaySensors.firstOrNull()
                }
                visibleSensors = listOfNotNull(targetSensor)

                val metricValueSize = if (isCompactMetric) 20f else 26f
                val metricTitleSize = if (isCompactMetric) 9f else 11f
                val metricIconSize = if (isCompactMetric) 28f else 40f
                views.setTextViewTextSize(R.id.big_sensor_value, android.util.TypedValue.COMPLEX_UNIT_SP, metricValueSize * textScale)
                views.setTextViewTextSize(R.id.big_sensor_title, android.util.TypedValue.COMPLEX_UNIT_SP, metricTitleSize * textScale)

                if (targetSensor != null) {
                    val showLabel = config.metricDisplayMode == "LABEL_VALUE_UNIT"
                    val showUnit = config.metricDisplayMode == "LABEL_VALUE_UNIT" || config.metricDisplayMode == "VALUE_UNIT"
                    
                    val conversion = SensorDisplayConverter.convert(
                        rawValue = targetSensor.value,
                        sourceUnit = targetSensor.sensorUnit,
                        temperatureUnit = temperatureUnit,
                        pressureUnit = pressureUnit,
                        windUnit = windUnit,
                        formatPressure = formatPressure
                    )
                    val displayVal = conversion.value
                    val displayUnit = conversion.unit
                    val valueText = if (targetSensor.sensorId == "virtual_aqi") {
                        // AQI: format according to aqiDisplayMode; aqiLabel holds the AQI label text.
                        // Compact mode keeps it on one line so it fits the single-row height.
                        val aqiNumber = targetSensor.value ?: "--"
                        val aqiLabel = targetSensor.aqiLabel ?: ""
                        when (config.aqiDisplayMode) {
                            "NUMBER_ONLY" -> aqiNumber
                            "LABEL_ONLY"  -> aqiLabel.ifEmpty { aqiNumber }
                            else          -> if (aqiLabel.isNotEmpty()) {
                                if (isCompactMetric) "$aqiNumber $aqiLabel" else "$aqiNumber\n$aqiLabel"
                            } else aqiNumber
                        }
                    } else if (showUnit) {
                        "$displayVal $displayUnit"
                    } else {
                        displayVal
                    }
                    views.setTextViewText(R.id.big_sensor_value, valueText)
                    
                    if (showLabel) {
                        views.setViewVisibility(R.id.big_sensor_title, View.VISIBLE)
                        views.setTextViewText(R.id.big_sensor_title, targetSensor.sensorTitle)
                        views.setTextColor(R.id.big_sensor_title, subTextColor)
                    } else {
                        views.setViewVisibility(R.id.big_sensor_title, View.GONE)
                    }
                    
                    val visuals = getSensorVisuals(targetSensor.sensorTitle)
                    views.setImageViewResource(R.id.big_sensor_icon, visuals.first)
                    views.setInt(R.id.big_sensor_icon, "setColorFilter", visuals.second)
                    
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        views.setViewLayoutWidth(R.id.big_sensor_icon, metricIconSize * textScale, android.util.TypedValue.COMPLEX_UNIT_DIP)
                        views.setViewLayoutHeight(R.id.big_sensor_icon, metricIconSize * textScale, android.util.TypedValue.COMPLEX_UNIT_DIP)
                    }
                    
                    val valueColor = if (config.useConditionalFormatting) {
                        // Use the converted display value so thresholds are applied to canonical units.
                        val colorInput = if (targetSensor.sensorId == "virtual_aqi") targetSensor.value else displayVal
                        getSensorValueColor(targetSensor.sensorTitle, colorInput, visuals.second, aqiSystem)
                    } else {
                        visuals.second
                    }
                    views.setTextColor(R.id.big_sensor_value, valueColor)
                } else {
                    views.setTextViewText(R.id.big_sensor_value, "--")
                    views.setTextViewText(R.id.big_sensor_title, context.getString(R.string.widget_no_active_sensor))
                    views.setImageViewResource(R.id.big_sensor_icon, R.drawable.ic_sensor_generic)
                    views.setInt(R.id.big_sensor_icon, "setColorFilter", 0xFF94A3B8.toInt())
                    
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        views.setViewLayoutWidth(R.id.big_sensor_icon, metricIconSize * textScale, android.util.TypedValue.COMPLEX_UNIT_DIP)
                        views.setViewLayoutHeight(R.id.big_sensor_icon, metricIconSize * textScale, android.util.TypedValue.COMPLEX_UNIT_DIP)
                    }
                    
                    views.setTextColor(R.id.big_sensor_value, 0xFF38BDF8.toInt())
                }
            } else {
                val maxRows = if (effectiveHeight > 0) {
                    when {
                        effectiveHeight < 140 -> 3
                        effectiveHeight < 170 -> 4
                        effectiveHeight < 200 -> 5
                        else -> 6
                    }
                } else {
                    6
                }

                val listToDisplay = if (selectedIdsList.isNotEmpty()) {
                    val matched = mutableListOf<WidgetSensorDisplay>()
                    for (selectedId in selectedIdsList) {
                        displaySensors.find { it.sensorId == selectedId }?.let { matched.add(it) }
                    }
                    matched.take(maxRows)
                } else {
                    displaySensors.take(maxRows)
                }
                visibleSensors = listToDisplay

                val titles = listOf(
                    R.id.sensor_title_1, R.id.sensor_title_2, R.id.sensor_title_3,
                    R.id.sensor_title_4, R.id.sensor_title_5, R.id.sensor_title_6
                )
                val vals = listOf(
                    R.id.sensor_value_1, R.id.sensor_value_2, R.id.sensor_value_3,
                    R.id.sensor_value_4, R.id.sensor_value_5, R.id.sensor_value_6
                )
                val icons = listOf(
                    R.id.sensor_icon_1, R.id.sensor_icon_2, R.id.sensor_icon_3,
                    R.id.sensor_icon_4, R.id.sensor_icon_5, R.id.sensor_icon_6
                )
                val rows = listOf(
                    R.id.row_1, R.id.row_2, R.id.row_3,
                    R.id.row_4, R.id.row_5, R.id.row_6
                )

                for (i in 0 until 6) {
                    val sensor = listToDisplay.getOrNull(i)
                    if (sensor != null && i < maxRows) {
                        views.setViewVisibility(rows[i], View.VISIBLE)
                        
                        val showLabel = config.metricDisplayMode == "LABEL_VALUE_UNIT"
                        val showUnit = config.metricDisplayMode == "LABEL_VALUE_UNIT" || config.metricDisplayMode == "VALUE_UNIT"
                        
                        if (showLabel) {
                            views.setViewVisibility(titles[i], View.VISIBLE)
                            views.setTextViewText(titles[i], sensor.sensorTitle)
                            views.setTextColor(titles[i], subTextColor)
                        } else {
                            views.setViewVisibility(titles[i], View.GONE)
                        }
                        
                        val conversion = SensorDisplayConverter.convert(
                            rawValue = sensor.value,
                            sourceUnit = sensor.sensorUnit,
                            temperatureUnit = temperatureUnit,
                            pressureUnit = pressureUnit,
                            windUnit = windUnit,
                            formatPressure = formatPressure
                        )
                        val displayVal = conversion.value
                        val displayUnit = conversion.unit
                        val valStr = if (sensor.sensorId == "virtual_aqi") {
                            val aqiNumber = sensor.value ?: "--"
                            val aqiLabel = sensor.aqiLabel ?: ""
                            when (config.aqiDisplayMode) {
                                "NUMBER_ONLY" -> aqiNumber
                                "LABEL_ONLY"  -> aqiLabel.ifEmpty { aqiNumber }
                                else          -> if (aqiLabel.isNotEmpty()) "$aqiNumber $aqiLabel" else aqiNumber
                            }
                        } else if (showUnit) {
                            "$displayVal $displayUnit"
                        } else {
                            displayVal
                        }
                        views.setTextViewText(vals[i], valStr)

                        views.setTextViewTextSize(titles[i], android.util.TypedValue.COMPLEX_UNIT_SP, 11f * textScale)
                        views.setTextViewTextSize(vals[i], android.util.TypedValue.COMPLEX_UNIT_SP, 11f * textScale)

                        val visuals = getSensorVisuals(sensor.sensorTitle)
                        views.setImageViewResource(icons[i], visuals.first)
                        views.setInt(icons[i], "setColorFilter", visuals.second)
                        
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            views.setViewLayoutWidth(icons[i], 14f * textScale, android.util.TypedValue.COMPLEX_UNIT_DIP)
                            views.setViewLayoutHeight(icons[i], 14f * textScale, android.util.TypedValue.COMPLEX_UNIT_DIP)
                        }
                        
                        val valueColor = if (config.useConditionalFormatting) {
                            // Use the converted display value so thresholds are applied to canonical units.
                            val colorInput = if (sensor.sensorId == "virtual_aqi") sensor.value else displayVal
                            getSensorValueColor(sensor.sensorTitle, colorInput, visuals.second, aqiSystem)
                        } else {
                            visuals.second
                        }
                        views.setTextColor(vals[i], valueColor)
                    } else {
                        views.setViewVisibility(rows[i], View.GONE)
                    }
                }
            }

            val appIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra("box_id", config.boxId)
            }
            val pendingAppIntent = PendingIntent.getActivity(
                context,
                config.widgetId,
                appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // Tap on the name or the update time to open details
            views.setOnClickPendingIntent(R.id.widget_box_name, pendingAppIntent)
            views.setOnClickPendingIntent(R.id.widget_update_time, pendingAppIntent)

            // Dynamic gear icon settings configuration intent
            val configIntent = Intent(context, WidgetConfigActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, config.widgetId)
            }
            val pendingConfigIntent = PendingIntent.getActivity(
                context,
                config.widgetId + 10000, // separate request code namespace
                configIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_settings_button, pendingConfigIntent)

            // Manual sync/refresh button intent
            val refreshIntent = Intent(context, SenseBoxWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, config.widgetId)
                putExtra("force", true)
            }
            val pendingRefreshIntent = PendingIntent.getBroadcast(
                context,
                config.widgetId + 20000, // separate request code namespace
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_button, pendingRefreshIntent)

            // #61: when chart-on-tap is enabled in the widget settings AND the refresh
            // icon is visible on the rendered widget, tapping a sensor value opens
            // that sensor's chart (the icon remains the manual refresh). Otherwise
            // (toggle off, icon hidden in config, or widget too narrow to show it),
            // tapping the values area refreshes so a manual refresh is always reachable.
            // showRefreshButton is the *resolved* visibility (config + widget width),
            // computed before the loading-spinner swap, so tap behaviour does not
            // flip while a refresh is running.
            val tapOpensSensorChart = showRefreshButton && config.openChartOnTap
            if (tapOpensSensorChart) {
                // Distinct request code per row: PendingIntent identity ignores extras,
                // so reusing one code would collapse every row onto the last sensor.
                fun sensorChartPendingIntent(sensorId: String, requestCodeOffset: Int): PendingIntent {
                    val chartIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        putExtra("box_id", config.boxId)
                        putExtra("sensor_id", sensorId)
                    }
                    return PendingIntent.getActivity(
                        context,
                        30000 + config.widgetId * 10 + requestCodeOffset,
                        chartIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                }
                if (actualIsMetricMode) {
                    val target = visibleSensors.firstOrNull()
                    val metricIntent = if (target != null && target.sensorId.isNotEmpty()) {
                        sensorChartPendingIntent(target.sensorId, 0)
                    } else {
                        pendingAppIntent
                    }
                    views.setOnClickPendingIntent(R.id.widget_values_container, metricIntent)
                    views.setOnClickPendingIntent(R.id.big_sensor_value, metricIntent)
                    views.setOnClickPendingIntent(R.id.big_sensor_title, metricIntent)
                    views.setOnClickPendingIntent(R.id.big_sensor_icon, metricIntent)
                } else {
                    val rowsForClicks = listOf(
                        R.id.row_1, R.id.row_2, R.id.row_3,
                        R.id.row_4, R.id.row_5, R.id.row_6
                    )
                    val valuesForClicks = listOf(
                        R.id.sensor_value_1, R.id.sensor_value_2, R.id.sensor_value_3,
                        R.id.sensor_value_4, R.id.sensor_value_5, R.id.sensor_value_6
                    )
                    val titlesForClicks = listOf(
                        R.id.sensor_title_1, R.id.sensor_title_2, R.id.sensor_title_3,
                        R.id.sensor_title_4, R.id.sensor_title_5, R.id.sensor_title_6
                    )
                    val iconsForClicks = listOf(
                        R.id.sensor_icon_1, R.id.sensor_icon_2, R.id.sensor_icon_3,
                        R.id.sensor_icon_4, R.id.sensor_icon_5, R.id.sensor_icon_6
                    )
                    visibleSensors.forEachIndexed { index, sensor ->
                        if (sensor.sensorId.isNotEmpty() && index < rowsForClicks.size) {
                            val chartIntent = sensorChartPendingIntent(sensor.sensorId, index)
                            // Same PendingIntent on the row and its children: some
                            // launchers do not bubble child taps to the row listener.
                            views.setOnClickPendingIntent(rowsForClicks[index], chartIntent)
                            views.setOnClickPendingIntent(valuesForClicks[index], chartIntent)
                            views.setOnClickPendingIntent(titlesForClicks[index], chartIntent)
                            views.setOnClickPendingIntent(iconsForClicks[index], chartIntent)
                        }
                    }
                    // No container intent in chart mode: the small gaps/padding around
                    // the rows deliberately do nothing; the ↻ icon is the refresh path.
                }
            } else {
                // Chart taps disabled (toggle off, or no visible refresh icon) —
                // tapping the values block refreshes.
                views.setOnClickPendingIntent(R.id.widget_values_container, pendingRefreshIntent)
            }

            return views
        }

        /**
         * Delivers a safe, always-inflatable fallback view ("tap to reconfigure") instead of leaving
         * the launcher showing an opaque "Can't load widget". Guarantees the host always receives
         * valid RemoteViews so a delivery failure becomes visible and recoverable rather than silent.
         */
        private fun applyFallbackRemoteViews(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            runCatching {
                val views = buildFallbackRemoteViews(context, appWidgetId)
                appWidgetManager.updateAppWidget(appWidgetId, views)
            }.onFailure { Log.e(WIDGET_TAG, "applyFallbackRemoteViews failed for widget $appWidgetId", it) }
        }

        private fun buildFallbackRemoteViews(context: Context, appWidgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_layout_list)
            views.setViewVisibility(R.id.widget_header, View.VISIBLE)
            views.setTextViewText(R.id.widget_box_name, context.getString(R.string.app_name))
            views.setViewVisibility(R.id.widget_box_name, View.VISIBLE)
            views.setViewVisibility(R.id.widget_update_time, View.GONE)
            views.setViewVisibility(R.id.widget_refresh_button, View.GONE)
            views.setViewVisibility(R.id.widget_loading_spinner, View.GONE)
            views.setViewVisibility(R.id.widget_settings_button, View.VISIBLE)
            views.setInt(R.id.widget_root, "setBackgroundColor", 0xFF0F172A.toInt())
            views.setViewVisibility(R.id.row_1, View.VISIBLE)
            views.setViewVisibility(R.id.sensor_title_1, View.GONE)
            views.setTextViewText(R.id.sensor_value_1, context.getString(R.string.widget_error_tap_reconfigure))
            views.setTextColor(R.id.sensor_value_1, 0xFFF8FAFC.toInt())
            views.setViewVisibility(R.id.row_2, View.GONE)
            views.setViewVisibility(R.id.row_3, View.GONE)
            views.setViewVisibility(R.id.row_4, View.GONE)
            views.setViewVisibility(R.id.row_5, View.GONE)
            views.setViewVisibility(R.id.row_6, View.GONE)
            val configIntent = Intent(context, WidgetConfigActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val pendingConfigIntent = PendingIntent.getActivity(
                context,
                appWidgetId + 10000,
                configIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_values_container, pendingConfigIntent)
            return views
        }

        private fun getSensorVisuals(title: String): Pair<Int, Int> {
            val lower = title.lowercase()
            return when {
                lower.contains("temp") -> Pair(R.drawable.ic_sensor_temp, 0xFFF97316.toInt()) // Orange/Amber
                lower.contains("feucht") || lower.contains("humid") -> Pair(R.drawable.ic_sensor_humidity, 0xFF0EA5E9.toInt()) // Sky Blue/Teal
                lower.contains("druck") || lower.contains("press") -> Pair(R.drawable.ic_sensor_pressure, 0xFF8B5CF6.toInt()) // Purple
                lower.contains("aqi") || lower.contains("air quality index") -> Pair(R.drawable.ic_sensor_air, 0xFF0D9488.toInt()) // Teal – AQI virtual sensor
                lower.contains("pm10") || lower.contains("pm2") || lower.contains("air") || lower.contains("dust") || lower.contains("feinstaub") -> Pair(R.drawable.ic_sensor_air, 0xFFEC4899.toInt()) // Pink
                lower.contains("bell") || lower.contains("light") || lower.contains("lux") || lower.contains("sonne") || lower.contains("uv") -> Pair(R.drawable.ic_sensor_light, 0xFFF59E0B.toInt()) // Amber/Yellow
                else -> Pair(R.drawable.ic_sensor_generic, 0xFF10B981.toInt()) // Emerald Green
            }
        }

        private fun getSensorValueColor(
            title: String,
            valueString: String?,
            defaultColor: Int,
            aqiSystem: AqiSystem
        ): Int = SensorValueColorResolver.resolveColor(
            title = title,
            valueString = valueString,
            unit = null, // widget callers already convert to canonical units before passing
            aqiSystem = aqiSystem,
            defaultColor = defaultColor
        )
    }
}
