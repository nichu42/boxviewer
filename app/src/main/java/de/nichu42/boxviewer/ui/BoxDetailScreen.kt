package de.nichu42.boxviewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.nichu42.boxviewer.R
import de.nichu42.boxviewer.util.MeasurementTime
import de.nichu42.boxviewer.util.SensorDisplayConverter
import de.nichu42.boxviewer.data.api.Sensor
import de.nichu42.boxviewer.data.api.Measurement
import de.nichu42.boxviewer.util.SensorSortKey
import de.nichu42.boxviewer.ui.theme.SensorTheme
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxDetailScreen(
    boxId: String,
    targetSensorId: String? = null,
    viewModel: SenseBoxViewModel,
    onBack: () -> Unit,
    onNavigateToDashboardWithConfig: (String) -> Unit = {},
    onOpenTrendSensor: (String) -> Unit = {}
) {
    // Select the box on launch and refresh periodically while the screen is at least STARTED
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(boxId, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                viewModel.selectBox(boxId)
                kotlinx.coroutines.delay(60.seconds)
            }
        }
    }

    val selectedBox by viewModel.selectedBox.collectAsStateWithLifecycle()
    val savedBoxes by viewModel.savedBoxes.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val detailListState = rememberLazyListState()

    var resolvedLocation by remember { mutableStateOf("") }
    val latitude = selectedBox?.currentLocation?.latitude
    val longitude = selectedBox?.currentLocation?.longitude
    LaunchedEffect(boxId, latitude, longitude) {
        if (latitude != null && longitude != null) {
            viewModel.getCityStateCountryFullFromLocation(boxId, latitude, longitude) { loc ->
                resolvedLocation = loc
            }
        }
    }

    val savedBox = remember(savedBoxes, selectedBox) {
        val box = selectedBox
        if (box != null) {
            savedBoxes.find { it.boxId == box.id }
        } else {
            null
        }
    }

    val isFavorite = savedBox != null

    var showShareQrDialog by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.box_detail_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    selectedBox?.let { box ->
                        IconButton(
                            onClick = {
                                viewModel.selectBox(box.id, force = true)
                                viewModel.refreshExpandedSensorHistories(box.id)
                            },
                            modifier = Modifier.testTag("sync_box_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.cd_sync_box),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { showShareQrDialog = true },
                            modifier = Modifier.testTag("share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = stringResource(R.string.cd_share),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.toggleFavorite(box)
                                if (!isFavorite) {
                                    onNavigateToDashboardWithConfig(box.id)
                                }
                            },
                            modifier = Modifier.testTag("favorite_button")
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                contentDescription = stringResource(R.string.cd_bookmark_toggle),
                                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = isLoading && selectedBox != null,
            onRefresh = {
                // Refresh latest values and expanded charts in place — no cache
                // clear, so expanded cards and their charts stay where they are.
                viewModel.selectBox(boxId, force = true)
                viewModel.refreshExpandedSensorHistories(boxId)
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                if (isLoading && selectedBox == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    selectedBox?.let { box ->
                        val lastUpdatedStr = remember(box) {
                            viewModel.formatLastUpdated(box)
                        }
                        // Collect the synthesized sensor list (includes virtual AQI if PM sensor present)
                        val synthesizedSensors by viewModel.getCachedSensorsFlow(box.id)
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        val virtualAqiSensor: Sensor? = remember(synthesizedSensors) {
                            synthesizedSensors.firstOrNull { it.sensorId == "virtual_aqi" }?.let { entity ->
                                Sensor(
                                    id = entity.sensorId,
                                    title = entity.sensorTitle,
                                    unit = entity.sensorUnit,
                                    sensorType = entity.sensorType,
                                    lastMeasurement = Measurement(
                                        value = entity.value,
                                        createdAt = entity.updatedAt
                                    )
                                )
                            }
                        }
                        // Canonical sort: Temperature → Humidity → PM10 → PM2.5 → AQI → Pressure → Wind → other.
                        // Hoisted out of the LazyColumn so a widget deep link (#61) can
                        // compute the target sensor's index before the list is built.
                        val sensorList = remember(box, virtualAqiSensor) {
                            ((box.sensors?.filter { !it.id.isNullOrEmpty() } ?: emptyList()) +
                                listOfNotNull(virtualAqiSensor))
                                .sortedWith(compareBy({ SensorSortKey.of(it.title) }, { it.title }))
                        }
                        // Widget sensor tap (#61): expand the tapped sensor (its card then
                        // loads the history/chart) and scroll it into view, once per target.
                        var hasHandledTargetSensor by remember(box.id, targetSensorId) {
                            mutableStateOf(false)
                        }
                        LaunchedEffect(box.id, targetSensorId, sensorList) {
                            val targetId = targetSensorId
                            if (!hasHandledTargetSensor && !targetId.isNullOrEmpty()) {
                                val targetIndex = sensorList.indexOfFirst { it.id == targetId }
                                if (targetIndex >= 0) {
                                    hasHandledTargetSensor = true
                                    viewModel.expandSensor(targetId)
                                    // LazyColumn layout: header item, [favourite CTA item],
                                    // location card, sensors header item, then the sensors.
                                    val sensorsStartIndex = if (isFavorite) 3 else 4
                                    detailListState.animateScrollToItem(sensorsStartIndex + targetIndex)
                                }
                            }
                        }
                        LazyColumn(
                            state = detailListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("detail_scroll_view"),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            
                            // 1. HEADER SECTION
                            item {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = box.name,
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            val locale = LocalLocale.current.platformLocale
                                            Text(
                                                text = when (box.exposure?.lowercase(locale)) {
                                                    "indoor" -> stringResource(R.string.discovery_exposure_indoor)
                                                    "outdoor" -> stringResource(R.string.discovery_exposure_outdoor)
                                                    else -> stringResource(R.string.discovery_exposure_outdoor)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Schedule,
                                                contentDescription = stringResource(R.string.cd_last_updated),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = lastUpdatedStr,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }

                                        val cachedSensors by viewModel.cachedSensors.collectAsStateWithLifecycle()
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.Sync,
                                                contentDescription = stringResource(R.string.cd_app_synced),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            val syncedTime = stringResource(
                                                R.string.box_detail_synced_prefix,
                                                viewModel.formatAppSyncTime(cachedSensors)
                                            )
                                            Text(
                                                text = syncedTime,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                fontSize = 11.sp
                                            )
                                        }
                                    }

                                    box.description?.let { desc ->
                                        if (desc.trim().isNotEmpty()) {
                                            Text(
                                                text = desc,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(top = 8.dp)
                                            )
                                        }
                                    }

                                    if (!box.grouptag.isNullOrEmpty()) {
                                        Row(
                                            modifier = Modifier.padding(top = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SuggestionChip(
                                                onClick = {},
                                                label = { Text(stringResource(R.string.box_detail_group, box.grouptag ?: "")) },
                                                enabled = false
                                            )
                                        }
                                    }
                                }
                            }

                            // FAVORITE CTA FOR ONBOARDING
                            if (!isFavorite) {
                                item {
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("add_to_favorites_cta")
                                            .clickable {
                                                selectedBox?.let { box ->
                                                    viewModel.toggleFavorite(box)
                                                    onNavigateToDashboardWithConfig(box.id)
                                                }
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.BookmarkAdd,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(28.dp)
                                            )
                                            Spacer(modifier = Modifier.width(16.dp))
                                            Column {
                                                Text(
                                                    text = stringResource(R.string.box_detail_add_to_dashboard_title),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                                Text(
                                                    text = stringResource(R.string.box_detail_add_to_dashboard_hint),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 2. LOCATION COORDINATES CARD
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.box_detail_location_section_title),
                                            style = titleLabelStyle()
                                        )
                                        if (resolvedLocation.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = resolvedLocation,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    stringResource(R.string.box_detail_latitude, box.currentLocation?.latitude.toString()),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    stringResource(R.string.box_detail_longitude, box.currentLocation?.longitude.toString()),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                            
                                            Box(
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Place,
                                                    contentDescription = stringResource(R.string.cd_map_location),
                                                    tint = MaterialTheme.colorScheme.secondary
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(14.dp))
                                        
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // Open on OpenSenseMap (Web URL)
                                            Button(
                                                onClick = {
                                                    try {
                                                        val url = "https://opensensemap.org/explore/${box.id}"
                                                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri())
                                                        context.startActivity(intent)
                                                    } catch (e: Exception) {
                                                        e.printStackTrace()
                                                    }
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("open_opensensemap_button"),
                                                contentPadding = PaddingValues(horizontal = 8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                )
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Language,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = stringResource(R.string.box_detail_open_opensensemap),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1
                                                )
                                            }

                                            // Open in generic map app
                                            OutlinedButton(
                                                onClick = {
                                                    try {
                                                        val latitude = box.currentLocation?.latitude
                                                        val longitude = box.currentLocation?.longitude
                                                        if (latitude != null && longitude != null) {
                                                            val uri = "geo:$latitude,$longitude?q=$latitude,$longitude(${android.net.Uri.encode(box.name)})"
                                                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri.toUri())
                                                            context.startActivity(intent)
                                                        }
                                                    } catch (e: Exception) {
                                                        e.printStackTrace()
                                                    }
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("open_maps_button"),
                                                border = androidx.compose.foundation.BorderStroke(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outline
                                                )
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Map,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(R.string.box_detail_view_map), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }

                            // 3. SENSORS SECTION HEADER
                            item {
                                Text(
                                    text = stringResource(
                                        R.string.box_detail_active_sensors_format,
                                        (box.sensors?.size ?: 0) + (if (virtualAqiSensor != null) 1 else 0)
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }

                            // 4. SENSORS DETAIL CARDS (sensorList hoisted above the LazyColumn)
                            if (sensorList.isEmpty()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            stringResource(R.string.box_detail_no_sensor_config),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            } else {
                                items(sensorList, key = { sensor -> sensor.id ?: sensor.title }) { sensor ->
                                    SensorCard(
                                        sensor = sensor,
                                        boxId = box.id,
                                        viewModel = viewModel,
                                        onOpenTrend = { sensorId -> onOpenTrendSensor(sensorId) }
                                    )
                                }
                            }

                            // 5. WIDGET ONBOARDING INFOBOX
                            item {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = stringResource(R.string.box_detail_widget_title),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = stringResource(R.string.box_detail_widget_hint),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                lineHeight = 16.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } ?: run {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = errorMessage ?: stringResource(R.string.box_detail_no_box_selected),
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center
                            )
                }
            }
        }
    }

    if (showShareQrDialog) {
        selectedBox?.let { box ->
            ShareQrDialog(
                box = box,
                onDismiss = { showShareQrDialog = false }
            )
        }
    }
}
    }
}

@Composable
fun SensorCard(
    sensor: Sensor,
    boxId: String,
    viewModel: SenseBoxViewModel,
    onOpenTrend: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val temperatureUnit by viewModel.temperatureUnit.collectAsStateWithLifecycle()
    val pressureUnit by viewModel.pressureUnit.collectAsStateWithLifecycle()
    val windUnit by viewModel.windUnit.collectAsStateWithLifecycle()
    val formatPressure by viewModel.formatPressure.collectAsStateWithLifecycle()
    val hapticChartFeedback by viewModel.hapticChartFeedback.collectAsStateWithLifecycle()
    val aqiSystem by viewModel.aqiSystem.collectAsStateWithLifecycle()
    // Expansion and history state are ViewModel-backed so they survive LazyColumn recycling
    // and back-and-forth navigation within the same box detail session.
    val expandedIds by viewModel.expandedSensorIds.collectAsStateWithLifecycle()
    val isExpanded = sensor.id in expandedIds

    val historyCache by viewModel.sensorHistoryCache.collectAsStateWithLifecycle()
    val historyLoadingIds by viewModel.sensorHistoryLoading.collectAsStateWithLifecycle()
    val histCacheKey = "$boxId/${sensor.id}"
    val historyEntry = historyCache[histCacheKey]
    val historicalMeasurements = historyEntry?.measurements
    val isLoadingHistory = histCacheKey in historyLoadingIds
    // A refresh with an existing entry keeps showing the old chart; the spinner
    // is only for the initial load. If loading fails with no entry at all,
    // historicalMeasurements stays null, prompting the single-measurement fallback below.


    // Trigger history load when the card is expanded and its history is missing
    // or stale — so re-expanding after a while refetches, a fresh chart no-ops.
    // Keyed on the fetch time too, so a cache clear underneath an expanded card
    // reloads instead of sticking on the fallback chart (#60). A failed load
    // leaves the fetch time unchanged, so this cannot retry-loop.
    LaunchedEffect(isExpanded, historyEntry?.fetchedAtMs) {
        if (isExpanded) {
            val sensorId = sensor.id ?: return@LaunchedEffect
            val limit = if (sensorId == "virtual_aqi") 150 else 30
            viewModel.loadSensorHistoryIfNeeded(boxId, sensorId, limit)
        }
    }

    val sensorId = sensor.id ?: return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sensor_detail_card_${sensorId}")
            .clickable { viewModel.toggleSensorExpanded(sensorId) },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Appropriate icon based on Sensor Title
                val visuals = SensorTheme.getVisuals(sensor.title)
                Box(
                    modifier = Modifier
                        .size(45.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(visuals.color.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = visuals.icon,
                        contentDescription = sensor.title,
                        tint = visuals.color
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sensor.title,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (sensor.id == "virtual_aqi") {
                            stringResource(R.string.sensor_locally_computed)
                        } else {
                            stringResource(R.string.sensor_hardware_format, sensor.sensorType ?: stringResource(R.string.sensor_generic))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.sensor_updated_prefix, formatRelativeTime(context, sensor.lastMeasurement?.createdAt)),
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }

                val conversion = SensorDisplayConverter.convert(
                    rawValue = sensor.lastMeasurement?.value,
                    sourceUnit = sensor.unit,
                    temperatureUnit = temperatureUnit,
                    pressureUnit = pressureUnit,
                    windUnit = windUnit,
                    formatPressure = formatPressure
                )
                val displayVal = conversion.value ?: "--"
                val displayUnit = conversion.unit ?: ""
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = displayVal,
                        fontWeight = FontWeight.ExtraBold,
                        style = MaterialTheme.typography.titleLarge,
                        color = SensorTheme.getValueColor(sensor.title, sensor.lastMeasurement?.value, aqiSystem, sensor.unit)
                    )
                    Text(
                        text = displayUnit,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    Spacer(modifier = Modifier.height(12.dp))

                    // Spinner/label only warn while there is no chart to show yet;
                    // a background refresh of an existing chart stays invisible.
                    val showHistorySpinner = isLoadingHistory && historicalMeasurements == null
                    val labelText = if (showHistorySpinner) {
                        stringResource(R.string.sensor_history_fetching)
                    } else if (historicalMeasurements == null) {
                        stringResource(R.string.sensor_history_fallback)
                    } else {
                        stringResource(R.string.sensor_history_title)
                    }
                    Text(
                        labelText,
                        style = titleLabelStyle()
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    if (showHistorySpinner) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(94.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        val rawMeasurements = historicalMeasurements ?: listOf(
                            Measurement(
                                value = sensor.lastMeasurement?.value,
                                createdAt = sensor.lastMeasurement?.createdAt
                            )
                        )
                        val conversion = SensorDisplayConverter.convert(
                            rawValue = null,
                            sourceUnit = sensor.unit,
                            temperatureUnit = temperatureUnit,
                            pressureUnit = pressureUnit,
                            windUnit = windUnit,
                            formatPressure = formatPressure
                        )
                        val displayUnit = conversion.unit
                        val displayMeasurements = remember(rawMeasurements, temperatureUnit, pressureUnit, windUnit, formatPressure, aqiSystem) {
                            if (sensor.id == "virtual_aqi") {
                                rawMeasurements.map { m ->
                                    val rawVal = m.value?.toDoubleOrNull()
                                    val res = viewModel.calculateInstantCastForBox(rawVal)
                                    m.copy(value = aqiChartDisplayValue(res))
                                }
                            } else {
                                rawMeasurements.map { m ->
                                    val historyConversion = SensorDisplayConverter.convert(
                                        rawValue = m.value,
                                        sourceUnit = sensor.unit,
                                        temperatureUnit = temperatureUnit,
                                        pressureUnit = pressureUnit,
                                        windUnit = windUnit,
                                        formatPressure = formatPressure
                                    )
                                    m.copy(value = historyConversion.numericValue?.toString() ?: historyConversion.value)
                                }
                            }
                        }
                        SparklineWithScales(measurements = displayMeasurements, unit = displayUnit, hapticEnabled = hapticChartFeedback)

                        // Deep-dive entry point: detailed/custom time ranges live on
                        // the trend page; this inline chart stays a quick glance.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = { onOpenTrend(sensorId) },
                                modifier = Modifier.testTag("open_trend_button_$sensorId")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.History,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.trend_explore_history_button))
                            }
                        }

                        if (sensor.id == "virtual_aqi") {
                            val nowCastResult = remember(rawMeasurements, aqiSystem) {
                                val rawVals = rawMeasurements.mapNotNull { it.value?.toDoubleOrNull() }
                                viewModel.calculateNowCastForBox(rawVals)
                            }
                            if (nowCastResult.isAvailable) {
                                val aqiLocale = LocalLocale.current.platformLocale
                                val scoreText = if (nowCastResult.value != null) {
                                    String.format(aqiLocale, "%.0f", nowCastResult.value)
                                } else {
                                    ""
                                }
                                val badgeColor = Color(nowCastResult.colorHex.toColorInt())
                                val textContrastColor = SensorTheme.getContrastColor(badgeColor)

                                Spacer(modifier = Modifier.height(8.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(badgeColor, shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                ) {
                                    Column {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.sensor_aqi_nowcast),
                                                fontWeight = FontWeight.SemiBold,
                                                color = textContrastColor.copy(alpha = 0.85f),
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        if (scoreText.isNotEmpty()) {
                                            Text(
                                                text = scoreText,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = textContrastColor,
                                                style = MaterialTheme.typography.headlineMedium
                                            )
                                        }
                                        Text(
                                            text = nowCastResult.label,
                                            fontWeight = FontWeight.Bold,
                                            color = textContrastColor,
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(R.string.sensor_aqi_nowcast_subtitle, aqiSystem.label),
                                            color = textContrastColor.copy(alpha = 0.7f),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.sensor_last_measurement_recorded),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val formattedDate = remember(sensor.lastMeasurement?.createdAt) {
                            formatIsoTimestamp(context, sensor.lastMeasurement?.createdAt)
                        }
                        Text(
                            text = formattedDate,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

internal data class SparklinePoint(
    val value: Double,
    val createdAt: String?,
    /** Epoch millis when known directly (trend page); null falls back to [createdAt]. */
    val epochMs: Long? = null,
    /** Aggregated-bucket metadata (trend page); null for raw points. */
    val bucketStartMs: Long? = null,
    val bucketEndMs: Long? = null,
    val bucketMin: Double? = null,
    val bucketMax: Double? = null,
    val bucketCount: Int? = null
)

/**
 * Maps an AQI instant-cast result to the numeric string the sparkline plots:
 * the index itself, or a 1–6 severity level for qualitative (EU EAQI) labels.
 * Shared by the inline card chart and the trend page — keep in sync there.
 */
internal fun aqiChartDisplayValue(res: de.nichu42.boxviewer.util.AqiResult): String =
    if (res.value != null) {
        String.format(Locale.US, "%.0f", res.value)
    } else {
        when (res.label) {
            "Very Good" -> "1.0"
            "Good", "Satisfactory", "Low Risk (1)", "Low Risk (2)", "Low Risk (3)" -> "2.0"
            "Fair", "Moderate", "Moderate Risk (4)", "Moderate Risk (5)", "Moderate Risk (6)", "Moderately Polluted" -> "3.0"
            "Poor", "Unhealthy for Sensitive Groups", "High Risk (7)", "High Risk (8)", "High Risk (9)", "High Risk (10)" -> "4.0"
            "Very Poor", "Unhealthy", "Very Unhealthy", "Heavily Polluted", "Very High Risk (10+)" -> "5.0"
            "Extremely Poor", "Hazardous", "Severe", "Severely Polluted" -> "6.0"
            else -> "0.0"
        }
    }

internal fun sparklineIndexForTouchX(touchX: Float, width: Float, count: Int): Int {
    if (count <= 1 || width <= 0f) return 0
    val fraction = (touchX / width).coerceIn(0f, 1f)
    return (fraction * (count - 1)).roundToInt().coerceIn(0, count - 1)
}

/** Haptic tick only when scrubbing moves to a new point (not on deselect, not on re-tap of the same point). */
internal fun shouldTickOnChartSelection(previous: Int?, next: Int?): Boolean =
    next != null && previous != next

/** Minimum gap between scrub ticks so a fast drag across hundreds of points does not buzz continuously. */
internal const val CHART_TICK_INTERVAL_MS = 40L

/** Timed-pulse length used when the device has no optimized tick effect (e.g. ERM motors). */
internal const val FALLBACK_TICK_DURATION_MS = 30L

internal fun chartVibrator(context: Context): Vibrator? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

internal fun supportsPredefinedTick(vibrator: Vibrator?): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        vibrator?.areAllEffectsSupported(VibrationEffect.EFFECT_TICK) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES

/**
 * Scrub tick following Android's haptics guidance: the vendor-tuned predefined
 * `EFFECT_TICK` where the device supports it, otherwise a plain timed pulse.
 * Semantic haptic constants are reported unsupported by some Samsung HALs
 * (Galaxy A16) while timed vibrations play reliably, and ERM motors need a
 * perceptible pulse length — 5 ms ticks were not felt at all (#60 follow-up).
 */
internal fun performChartTick(vibrator: Vibrator?, usePredefinedTick: Boolean) {
    val v = vibrator ?: return
    if (usePredefinedTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        v.vibrate(VibrationEffect.createOneShot(FALLBACK_TICK_DURATION_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    } else {
        @Suppress("DEPRECATION")
        v.vibrate(FALLBACK_TICK_DURATION_MS)
    }
}

/**
 * Beautiful, fully formatted visual chart with scales, grid dashed markings,
 * and interactive touch/scrub inspection.
 */
@Composable
fun SparklineWithScales(
    measurements: List<Measurement>,
    unit: String?,
    hapticEnabled: Boolean = true
) {
    if (measurements.isEmpty()) return

    val pointsData = remember(measurements) {
        measurements.mapNotNull { m ->
            val numeric = m.value?.toDoubleOrNull() ?: return@mapNotNull null
            SparklinePoint(value = numeric, createdAt = m.createdAt)
        }
    }

    if (pointsData.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.sensor_no_data_points),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    SparklinePointsView(
        pointsData = pointsData,
        unit = unit,
        hapticEnabled = hapticEnabled,
        chartHeight = 95.dp,
        dateAwareLabels = false
    )
}

/**
 * Shared chart core used by the inline sensor card (fixed 95.dp, time-only
 * labels) and the trend page (taller, date-aware labels, bucket tooltips).
 * Behavior with default arguments is identical to the original inline chart.
 */
@Composable
internal fun SparklinePointsView(
    pointsData: List<SparklinePoint>,
    unit: String?,
    hapticEnabled: Boolean,
    chartHeight: androidx.compose.ui.unit.Dp,
    dateAwareLabels: Boolean
) {
    if (pointsData.isEmpty()) return

    val context = LocalContext.current
    val currentHapticEnabled by rememberUpdatedState(hapticEnabled)
    var selectedIndex by remember(pointsData) { mutableStateOf<Int?>(null) }
    val vibrator = remember(context) { chartVibrator(context) }
    val usePredefinedTick = remember(vibrator) { supportsPredefinedTick(vibrator) }
    var lastTickMs by remember { mutableStateOf(0L) }

    val maxVal = pointsData.maxOf { it.value }
    val minVal = pointsData.minOf { it.value }
    val delta = if (maxVal == minVal) 1.0 else maxVal - minVal

    // Construct Axis Scales
    val unitStr = if (unit != null) " $unit" else ""
    val locale = LocalConfiguration.current.locales[0]
    val maxLabel = String.format(locale, "%.1f", maxVal) + unitStr
    val minLabel = String.format(locale, "%.1f", minVal) + unitStr

    val firstEpochMs = pointsData.firstOrNull()?.let { it.epochMs ?: MeasurementTime.parseToEpochMs(it.createdAt) }
    val lastEpochMs = pointsData.lastOrNull()?.let { it.epochMs ?: MeasurementTime.parseToEpochMs(it.createdAt) }
    val spanDays = if (firstEpochMs != null && lastEpochMs != null) {
        (lastEpochMs - firstEpochMs).toDouble() / 86_400_000.0
    } else {
        0.0
    }
    val startTime = remember(pointsData, dateAwareLabels) {
        if (dateAwareLabels && firstEpochMs != null) {
            sparklineAxisDateLabel(firstEpochMs, spanDays, locale)
        } else {
            formatShortTime(pointsData.firstOrNull()?.createdAt)
        }
    }
    val endTime = remember(pointsData, dateAwareLabels) {
        if (dateAwareLabels && lastEpochMs != null) {
            sparklineAxisDateLabel(lastEpochMs, spanDays, locale)
        } else {
            formatShortTime(pointsData.lastOrNull()?.createdAt)
        }
    }

    val strokeColor = MaterialTheme.colorScheme.primary
    val areaColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceColor = MaterialTheme.colorScheme.surface
    val selectedPoint = selectedIndex?.let { pointsData.getOrNull(it) }

    // Width the Y-axis labels actually occupy. The label column below is
    // unweighted, so it sizes to its widest label instead of taking a fixed
    // share of the row — the canvas gets every dp the labels don't need, on
    // phones and tablets alike. The X-axis row reuses the measured width
    // (plus this gap) so its end label aligns with the canvas's right edge.
    val chartLabelGap = 8.dp
    var yAxisWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        if (selectedPoint != null) {
            val selectedValueText = String.format(locale, "%.1f", selectedPoint.value) + unitStr
            val chipModifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                .clickable { selectedIndex = null }
                .padding(horizontal = 10.dp, vertical = 5.dp)
            if (selectedPoint.bucketStartMs != null) {
                // Aggregated bucket (trend page): average up front, bucket range,
                // and the min–max spread with the number of raw values folded in.
                val rangeText = remember(selectedPoint.bucketStartMs, selectedPoint.bucketEndMs) {
                    sparklineBucketRangeText(selectedPoint, locale)
                }
                val minText = selectedPoint.bucketMin?.let { String.format(locale, "%.1f", it) + unitStr }
                val maxText = selectedPoint.bucketMax?.let { String.format(locale, "%.1f", it) + unitStr }
                Column(modifier = chipModifier) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedValueText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1
                        )
                        Text(
                            text = rangeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    }
                    if (minText != null && maxText != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$minText – $maxText",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                maxLines = 1
                            )
                            selectedPoint.bucketCount?.let { count ->
                                Text(
                                    text = stringResource(R.string.chart_bucket_count, count),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            } else {
                val selectedTimeText = remember(selectedPoint.createdAt, selectedPoint.epochMs) {
                    val epochMs = selectedPoint.epochMs
                        ?: MeasurementTime.parseToEpochMs(selectedPoint.createdAt)
                    if (epochMs != null) {
                        SimpleDateFormat("MMM d, yyyy - HH:mm", locale)
                            .apply { timeZone = TimeZone.getDefault() }
                            .format(Date(epochMs))
                    } else {
                        formatIsoTimestamp(context, selectedPoint.createdAt)
                    }
                }
                Row(
                    modifier = chipModifier,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectedValueText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1
                    )
                    Text(
                        text = selectedTimeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        maxLines = 1
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Chart takes all the width the Y-axis labels don't need
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag("sparkline_canvas")
                    .pointerInput(pointsData) {
                        detectTapGestures { offset ->
                            val idx = sparklineIndexForTouchX(offset.x, size.width.toFloat(), pointsData.size)
                            val newIndex = if (selectedIndex == idx) null else idx
                            val nowMs = SystemClock.elapsedRealtime()
                            if (currentHapticEnabled && shouldTickOnChartSelection(selectedIndex, newIndex) && nowMs - lastTickMs >= CHART_TICK_INTERVAL_MS) {
                                lastTickMs = nowMs
                                performChartTick(vibrator, usePredefinedTick)
                            }
                            selectedIndex = newIndex
                        }
                    }
                    .pointerInput(pointsData) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val idx = sparklineIndexForTouchX(offset.x, size.width.toFloat(), pointsData.size)
                                val nowMs = SystemClock.elapsedRealtime()
                                if (currentHapticEnabled && shouldTickOnChartSelection(selectedIndex, idx) && nowMs - lastTickMs >= CHART_TICK_INTERVAL_MS) {
                                    lastTickMs = nowMs
                                    performChartTick(vibrator, usePredefinedTick)
                                }
                                selectedIndex = idx
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val idx = sparklineIndexForTouchX(change.position.x, size.width.toFloat(), pointsData.size)
                                val nowMs = SystemClock.elapsedRealtime()
                                if (currentHapticEnabled && shouldTickOnChartSelection(selectedIndex, idx) && nowMs - lastTickMs >= CHART_TICK_INTERVAL_MS) {
                                    lastTickMs = nowMs
                                    performChartTick(vibrator, usePredefinedTick)
                                }
                                selectedIndex = idx
                            }
                        )
                    }
            ) {
                val lineStyle = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
                )

                // Top dashed grid line
                drawLine(
                    color = gridColor,
                    start = Offset(0f, 4f),
                    end = Offset(size.width, 4f),
                    pathEffect = lineStyle.pathEffect
                )

                // Mid dashed grid line
                drawLine(
                    color = gridColor,
                    start = Offset(0f, size.height / 2),
                    end = Offset(size.width, size.height / 2),
                    pathEffect = lineStyle.pathEffect
                )

                // Bottom dashed grid line
                drawLine(
                    color = gridColor,
                    start = Offset(0f, size.height - 4f),
                    end = Offset(size.width, size.height - 4f),
                    pathEffect = lineStyle.pathEffect
                )

                val points: List<Offset> = if (pointsData.size > 1) {
                    val computed = pointsData.mapIndexed { idx, pt ->
                        val x = (idx.toFloat() / (pointsData.size - 1)) * size.width
                        // Keep a 4px cushion at the top and bottom of the canvas so line does not touch borders
                        val y = 4f + ((size.height - 8f) - (((pt.value - minVal) / delta) * (size.height - 8f)).toFloat())
                        Offset(x, y)
                    }

                    // Linear area gradient fill below path
                    val areaPath = Path().apply {
                        moveTo(0f, size.height)
                        computed.forEach { pt ->
                            lineTo(pt.x, pt.y)
                        }
                        lineTo(size.width, size.height)
                        close()
                    }
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(areaColor, Color.Transparent)
                        )
                    )

                    // Line stroke
                    val linePath = Path().apply {
                        computed.getOrNull(0)?.let { moveTo(it.x, it.y) }
                        computed.forEach { pt ->
                            lineTo(pt.x, pt.y)
                        }
                    }
                    drawPath(
                        path = linePath,
                        color = strokeColor,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    computed
                } else {
                    // Constant line
                    val halfHeight = size.height / 2
                    drawLine(
                        color = strokeColor,
                        start = Offset(0f, halfHeight),
                        end = Offset(size.width, halfHeight),
                        strokeWidth = 2.dp.toPx()
                    )
                    listOf(Offset(size.width / 2f, halfHeight))
                }

                selectedIndex?.let { idx ->
                    val pt = points.getOrNull(idx) ?: return@let
                    drawLine(
                        color = strokeColor.copy(alpha = 0.55f),
                        start = Offset(pt.x, 0f),
                        end = Offset(pt.x, size.height),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawCircle(
                        color = strokeColor.copy(alpha = 0.22f),
                        radius = 7.dp.toPx(),
                        center = pt
                    )
                    drawCircle(
                        color = surfaceColor,
                        radius = 4.5.dp.toPx(),
                        center = pt
                    )
                    drawCircle(
                        color = strokeColor,
                        radius = 3.dp.toPx(),
                        center = pt
                    )
                }
            }

            Spacer(modifier = Modifier.width(chartLabelGap))

            // Y-Axis Labels — unweighted, so the column is only as wide as
            // its widest label; its measured width feeds the X-axis row below.
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .onSizeChanged { size ->
                        yAxisWidth = with(density) { size.width.toDp() }
                    }
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = maxLabel,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    maxLines = 1
                )
                val midVal = minVal + delta / 2
                val midLabel = String.format(locale, "%.1f", midVal) + unitStr
                Text(
                    text = midLabel,
                    fontSize = 8.sp,
                    color = textColor.copy(alpha = 0.55f),
                    maxLines = 1
                )
                Text(
                    text = minLabel,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // X-Axis bounds (Earliest left aligned, latest right aligned, point count center aligned)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = yAxisWidth + chartLabelGap), // end at the canvas's right edge, not the labels'
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = startTime.ifEmpty { stringResource(R.string.chart_oldest) },
                fontSize = 9.sp,
                color = textColor,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(R.string.chart_measurements_count, pointsData.size),
                fontSize = 8.sp,
                color = textColor.copy(alpha = 0.5f),
                fontWeight = FontWeight.Normal
            )
            Text(
                text = endTime.ifEmpty { stringResource(R.string.chart_latest) },
                fontSize = 9.sp,
                color = textColor,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

/** Date-aware x-axis endpoint label for long trend spans (device timezone). */
private fun sparklineAxisDateLabel(epochMs: Long, spanDays: Double, locale: Locale): String {
    val pattern = if (spanDays > 31.0) "d MMM yyyy" else "d MMM HH:mm"
    return SimpleDateFormat(pattern, locale)
        .apply { timeZone = TimeZone.getDefault() }
        .format(Date(epochMs))
}

/** Scrub-chip range label for an aggregated bucket point. */
private fun sparklineBucketRangeText(point: SparklinePoint, locale: Locale): String {
    val startMs = point.bucketStartMs ?: point.epochMs ?: return ""
    val endMs = point.bucketEndMs ?: startMs
    val tz = TimeZone.getDefault()
    fun fmt(ms: Long, pattern: String): String =
        SimpleDateFormat(pattern, locale).apply { timeZone = tz }.format(Date(ms))
    return if (endMs - startMs >= 86_400_000L) {
        fmt(startMs, "d MMM")
    } else {
        "${fmt(startMs, "d MMM HH:mm")} – ${fmt((endMs - 1L).coerceAtLeast(startMs), "HH:mm")}"
    }
}

fun formatShortTime(isoString: String?): String {
    if (isoString.isNullOrEmpty()) return ""
    return try {
        val cleanString = if (isoString.length >= 19) isoString.substring(0, 19) else isoString
        val inputFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = true
        }
        val date = inputFormat.parse(cleanString)
        val outputFormat = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
        if (date != null) outputFormat.format(date) else ""
    } catch (_: Exception) {
        ""
    }
}



fun formatIsoTimestamp(context: Context, isoString: String?): String {
    if (isoString.isNullOrEmpty()) return context.getString(R.string.time_unknown)
    return try {
        // Safe substring extraction
        val cleanString = if (isoString.length >= 19) isoString.substring(0, 19) else isoString
        val inputFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = true
        }
        val date = inputFormat.parse(cleanString)
        val outputFormat = SimpleDateFormat("MMM d, yyyy - HH:mm", Locale.getDefault())
        if (date != null) outputFormat.format(date) else isoString
    } catch (_: Exception) {
        isoString
    }
}

fun formatRelativeTime(context: Context, isoString: String?): String {
    if (isoString.isNullOrEmpty()) return context.getString(R.string.time_never_updated)
    return try {
        val cleanString = if (isoString.length >= 19) isoString.substring(0, 19) else isoString
        val inputFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = true
        }
        val date = inputFormat.parse(cleanString) ?: return context.getString(R.string.time_never_updated)
        val diffMs = System.currentTimeMillis() - date.time
        if (diffMs < 0) return context.getString(R.string.time_just_now)

        val diffSec = diffMs / 1000L
        if (diffSec < 60) return context.getString(R.string.time_just_now)

        val diffMin = diffSec / 60L
        if (diffMin < 60) return context.getString(R.string.time_minutes_ago, diffMin)

        val diffHours = diffMin / 60L
        if (diffHours < 24) return context.getString(R.string.time_hours_ago, diffHours)

        val diffDays = diffHours / 24L
        if (diffDays < 7) return context.getString(R.string.time_days_ago, diffDays)

        val outputFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        outputFormat.format(date)
    } catch (_: Exception) {
        context.getString(R.string.time_unknown)
    }
}

@Composable
private fun titleLabelStyle() = androidx.compose.ui.text.TextStyle(
    fontWeight = FontWeight.Bold,
    fontSize = 10.sp,
    color = MaterialTheme.colorScheme.primary
)

