package de.nichu42.boxviewer.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.nichu42.boxviewer.R
import de.nichu42.boxviewer.util.MeasurementTime
import de.nichu42.boxviewer.util.NetworkMetering
import de.nichu42.boxviewer.util.SensorDisplayConverter
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Dedicated history-exploration page for one sensor (#62): preset + custom
 * time ranges over the bulk endpoint, budget-restricted selection, streamed
 * aggregation, and a metered-connection warning for large downloads.
 * The inline card chart on the detail screen is unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SensorTrendScreen(
    boxId: String,
    sensorId: String,
    viewModel: SenseBoxViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val zone = remember { TimeZone.getDefault() }

    val trendState by viewModel.trendState.collectAsStateWithLifecycle()
    val cachedSensors by viewModel.getCachedSensorsFlow(boxId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val selectedBox by viewModel.selectedBox.collectAsStateWithLifecycle()
    val warnEnabled by viewModel.warnLargeDownloadsOnMobileData.collectAsStateWithLifecycle()
    val hapticEnabled by viewModel.hapticChartFeedback.collectAsStateWithLifecycle()
    val temperatureUnit by viewModel.temperatureUnit.collectAsStateWithLifecycle()
    val pressureUnit by viewModel.pressureUnit.collectAsStateWithLifecycle()
    val windUnit by viewModel.windUnit.collectAsStateWithLifecycle()
    val formatPressure by viewModel.formatPressure.collectAsStateWithLifecycle()
    val historyCache by viewModel.sensorHistoryCache.collectAsStateWithLifecycle()

    LaunchedEffect(boxId, sensorId) {
        viewModel.selectBox(boxId)
        viewModel.prepareTrend(boxId, sensorId)
    }
    // Cadence becomes known once the inline 48h history lands; re-derive then.
    LaunchedEffect(historyCache["$boxId/$sensorId"]?.fetchedAtMs) {
        viewModel.prepareTrend(boxId, sensorId)
    }

    val entity = cachedSensors.firstOrNull { it.sensorId == sensorId }
    val boxSensor = selectedBox?.sensors?.firstOrNull { it.id == sensorId }
    val sensorTitle = entity?.sensorTitle ?: boxSensor?.title ?: sensorId
    val boxName = selectedBox?.name
    val currentConversion = remember(entity?.value, entity?.sensorUnit, temperatureUnit, pressureUnit, windUnit, formatPressure) {
        SensorDisplayConverter.convert(
            rawValue = entity?.value,
            sourceUnit = entity?.sensorUnit,
            temperatureUnit = temperatureUnit,
            pressureUnit = pressureUnit,
            windUnit = windUnit,
            formatPressure = formatPressure
        )
    }

    fun presetEnabled(preset: TrendPreset): Boolean {
        val cadence = trendState.cadenceSeconds ?: return preset.days <= 30
        val now = System.currentTimeMillis()
        val (fromMs, toMs) = trendWindowMs(TrendRange.PresetRange(preset), now, zone)
        return trendWithinBudget(estimateTrendBytes((toMs - fromMs).coerceAtLeast(0), cadence))
    }

    var showPicker by remember { mutableStateOf(false) }
    var showMobileDialog by remember { mutableStateOf(false) }
    var dontAskAgain by remember { mutableStateOf(false) }

    // Gate every pending range through the mobile-data warning when needed.
    LaunchedEffect(trendState.pendingRange) {
        val pending = trendState.pendingRange ?: return@LaunchedEffect
        @Suppress("UNUSED_EXPRESSION")
        pending
        if (shouldWarnMobileData(NetworkMetering.isMetered(context), warnEnabled, trendState.pendingEstimatedBytes)) {
            dontAskAgain = false
            showMobileDialog = true
        } else {
            viewModel.confirmTrendDownload(dontAskAgain = false)
        }
    }

    val chartPoints = remember(trendState.displayPoints) {
        trendState.displayPoints.map { point ->
            SparklinePoint(
                value = point.value,
                createdAt = null,
                epochMs = point.epochMs,
                bucketStartMs = point.bucketStartMs,
                bucketEndMs = point.bucketEndMs,
                bucketMin = point.bucketMin,
                bucketMax = point.bucketMax,
                bucketCount = point.bucketCount
            )
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(sensorTitle, fontWeight = FontWeight.Bold, maxLines = 1)
                        if (!boxName.isNullOrEmpty()) {
                            Text(
                                boxName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // Current value (same conversion as the sensor card)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = currentConversion.value ?: "--",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                currentConversion.unit?.let { unit ->
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Range selection: presets restricted by the download budget.
            val anyPresetDisabled = TrendPreset.entries.any { !presetEnabled(it) }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrendPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = trendState.activeRange == TrendRange.PresetRange(preset) ||
                            trendState.pendingRange == TrendRange.PresetRange(preset),
                        onClick = { viewModel.requestTrendRange(TrendRange.PresetRange(preset)) },
                        label = { Text(trendPresetLabel(preset)) },
                        enabled = presetEnabled(preset)
                    )
                }
                FilterChip(
                    selected = trendState.activeRange is TrendRange.CustomRange ||
                        trendState.pendingRange is TrendRange.CustomRange,
                    onClick = { showPicker = true },
                    label = { Text(stringResource(R.string.trend_custom_range)) }
                )
            }
            if (anyPresetDisabled) {
                Text(
                    text = stringResource(R.string.trend_preset_over_budget_hint, trendSizeText(TREND_MAX_DOWNLOAD_BYTES)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            // Resolved-range readout: presets are ambiguous bare ("30d" —
            // including today?), so always show the concrete dates.
            trendState.activeRange?.let { activeRange ->
                val (fromMs, toMs) = trendWindowMs(activeRange, System.currentTimeMillis(), zone)
                val dateFmt = java.text.SimpleDateFormat("d MMM yyyy", locale)
                val rangeLabel = when (activeRange) {
                    is TrendRange.PresetRange -> trendPresetLabel(activeRange.preset)
                    is TrendRange.CustomRange -> stringResource(R.string.trend_custom_range)
                }
                Text(
                    text = stringResource(
                        R.string.trend_active_range_preset,
                        rangeLabel,
                        dateFmt.format(java.util.Date(fromMs)),
                        dateFmt.format(java.util.Date(toMs))
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            when {
                trendState.isLoading -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(stringResource(R.string.trend_downloading))
                        Spacer(modifier = Modifier.height(8.dp))
                        val expectedBytes = trendState.pendingExpectedBytes
                        if (expectedBytes != null && expectedBytes > 0) {
                            val fraction = (trendState.downloadedBytes.toFloat() / expectedBytes.toFloat())
                                .coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    R.string.trend_progress_percent,
                                    (fraction * 100).toInt()
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Text(
                            text = trendSizeText(trendState.downloadedBytes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { viewModel.cancelTrendDownload() }) {
                            Text(stringResource(android.R.string.cancel))
                        }
                    }
                }
                trendState.error == TrendError.BUDGET_EXCEEDED -> {
                    TrendErrorBlock(
                        message = stringResource(R.string.trend_error_budget, trendSizeText(TREND_MAX_DOWNLOAD_BYTES)),
                        actionLabel = stringResource(R.string.trend_use_longest_range),
                        onAction = { viewModel.useLongestAllowedTrendRange() }
                    )
                }
                trendState.error == TrendError.NETWORK -> {
                    TrendErrorBlock(
                        message = stringResource(R.string.trend_error_network),
                        actionLabel = stringResource(R.string.trend_retry),
                        onAction = {
                            val range = trendState.lastRequestedRange ?: trendState.activeRange
                            if (range != null) viewModel.requestTrendRange(range)
                        }
                    )
                }
                trendState.error == TrendError.UNAVAILABLE_SENSOR -> {
                    Text(
                        text = stringResource(R.string.trend_error_unavailable),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                trendState.isEmptyResult && trendState.activeRange != null -> {
                    Text(
                        text = stringResource(R.string.trend_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                chartPoints.isNotEmpty() -> {
                    SparklinePointsView(
                        pointsData = chartPoints,
                        unit = trendState.displayUnit,
                        hapticEnabled = hapticEnabled,
                        chartHeight = 220.dp,
                        dateAwareLabels = true
                    )

                    trendState.stats?.let { stats ->
                        Spacer(modifier = Modifier.height(12.dp))
                        val unitSuffix = trendState.displayUnit?.let { " $it" } ?: ""
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TrendStatCard(
                                label = stringResource(R.string.trend_stat_min),
                                value = String.format(locale, "%.1f", stats.min) + unitSuffix,
                                modifier = Modifier.weight(1f)
                            )
                            TrendStatCard(
                                label = stringResource(R.string.trend_stat_max),
                                value = String.format(locale, "%.1f", stats.max) + unitSuffix,
                                modifier = Modifier.weight(1f)
                            )
                            stats.avg?.let { avg ->
                                TrendStatCard(
                                    label = stringResource(R.string.trend_stat_avg),
                                    value = String.format(locale, "%.1f", avg) + unitSuffix,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.trend_values_summary, stats.rawCount, stats.chartPointCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    Text(
                        text = stringResource(R.string.trend_choose_range),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showMobileDialog) {
        AlertDialog(
            onDismissRequest = {
                showMobileDialog = false
                viewModel.cancelTrendPending()
            },
            title = { Text(stringResource(R.string.trend_mobile_warning_title)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.trend_mobile_warning_message,
                            trendSizeText(trendState.pendingEstimatedBytes ?: TREND_MOBILE_WARN_BYTES)
                        )
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = dontAskAgain, onCheckedChange = { dontAskAgain = it })
                        Text(
                            text = stringResource(R.string.trend_mobile_warning_dont_ask),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showMobileDialog = false
                    viewModel.confirmTrendDownload(dontAskAgain)
                }) { Text(stringResource(R.string.trend_download)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showMobileDialog = false
                    viewModel.cancelTrendPending()
                }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }

    if (showPicker) {
        TrendCustomRangeSheet(
            maxSpanMs = trendState.maxSpanMs,
            earliestDataMs = trendState.earliestDataMs,
            activeRange = trendState.activeRange,
            zone = zone,
            onDismiss = { showPicker = false },
            onConfirm = { fromMs, toMs ->
                showPicker = false
                viewModel.requestTrendRange(TrendRange.CustomRange(fromMs, toMs))
            }
        )
    }
}

@Composable
private fun trendSizeText(bytes: Long): String =
    stringResource(R.string.trend_size_mb, bytes / 1_000_000f)

@Composable
private fun trendPresetLabel(preset: TrendPreset): String = stringResource(
    when (preset) {
        TrendPreset.H24 -> R.string.trend_preset_24h
        TrendPreset.D7 -> R.string.trend_preset_7d
        TrendPreset.D30 -> R.string.trend_preset_30d
        TrendPreset.Y1 -> R.string.trend_preset_1y
    }
)

@Composable
private fun TrendStatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TrendErrorBlock(message: String, actionLabel: String, onAction: () -> Unit) {
    Column {
        Text(message, color = MaterialTheme.colorScheme.error)
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = onAction) { Text(actionLabel) }
    }
}

/** Picker dates are UTC-midnight millis; our ranges use local calendar days. */
private fun localDayStartToUtcMs(localDayStartMs: Long, zone: TimeZone): Long {
    val local = Calendar.getInstance(zone, Locale.US).apply { timeInMillis = localDayStartMs }
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US)
    utc.clear()
    utc.set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    return utc.timeInMillis
}

private fun utcMsToLocalDayStartMs(utcMs: Long, zone: TimeZone): Long {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply { timeInMillis = utcMs }
    val local = Calendar.getInstance(zone, Locale.US)
    local.clear()
    local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
    return local.timeInMillis
}

/**
 * Field-first custom range sheet: typed From/To fields are the primary entry
 * (exact distant dates are fastest to type), and each field's calendar button
 * opens the stock single-date [DatePickerDialog]. Validation is inline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrendCustomRangeSheet(
    maxSpanMs: Long?,
    earliestDataMs: Long?,
    activeRange: TrendRange?,
    zone: TimeZone,
    onDismiss: () -> Unit,
    onConfirm: (fromMs: Long, toMs: Long) -> Unit
) {
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    val todayStart = remember { MeasurementTime.startOfDayMs(System.currentTimeMillis(), zone) }
    val todayUtcMs = localDayStartToUtcMs(todayStart, zone)
    val earliestDayStart = earliestDataMs?.let { MeasurementTime.startOfDayMs(it, zone) }
    val earliestUtcMs = earliestDayStart?.let { localDayStartToUtcMs(it, zone) } ?: Long.MIN_VALUE
    val spanLimitMs = maxSpanMs ?: (30L * 86_400_000L)
    val maxDays = (spanLimitMs / 86_400_000L).toInt().coerceAtLeast(1)

    val custom = activeRange as? TrendRange.CustomRange
    val initialStart = maxOf(
        custom?.fromMs ?: MeasurementTime.minusDays(todayStart, 6, zone),
        earliestDayStart ?: Long.MIN_VALUE
    )
    val initialEnd = custom?.let { MeasurementTime.startOfDayMs(it.toMs, zone) } ?: todayStart

    var startText by remember { mutableStateOf(formatLocalizedDate(initialStart, locale, zone)) }
    var endText by remember { mutableStateOf(formatLocalizedDate(initialEnd, locale, zone)) }
    var showStartPicker by remember { mutableStateOf(false) }
    var showEndPicker by remember { mutableStateOf(false) }

    val startDay = parseLocalizedDate(startText, locale, zone)
    val endDay = parseLocalizedDate(endText, locale, zone)
    val startInvalid = startText.isNotBlank() && startDay == null
    val endInvalid = endText.isNotBlank() && endDay == null

    val rangeErrorRes: Int? = when {
        startDay != null && earliestDayStart != null && startDay < earliestDayStart ->
            R.string.trend_custom_error_before_sensor
        endDay != null && endDay > todayStart -> R.string.trend_custom_error_future
        startDay != null && endDay != null && startDay > endDay ->
            R.string.trend_custom_error_order
        startDay != null && endDay != null &&
            MeasurementTime.endOfDayMs(endDay, zone) - startDay + 1 > spanLimitMs ->
            R.string.trend_custom_error_too_long
        else -> null
    }
    val rangeErrorText: String? = when (rangeErrorRes) {
        R.string.trend_custom_error_too_long ->
            stringResource(R.string.trend_custom_error_too_long, maxDays)
        null -> null
        else -> stringResource(rangeErrorRes)
    }
    val isValid = startDay != null && endDay != null && rangeErrorRes == null

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(
                    text = stringResource(R.string.trend_custom_range),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = startText,
                    onValueChange = { startText = it },
                    label = { Text(stringResource(R.string.trend_custom_from)) },
                    singleLine = true,
                    isError = startInvalid,
                    supportingText = {
                        if (startInvalid) {
                            Text(stringResource(R.string.trend_custom_error_invalid))
                        }
                    },
                    trailingIcon = {
                        IconButton(onClick = { showStartPicker = true }) {
                            Icon(
                                imageVector = Icons.Filled.CalendarMonth,
                                contentDescription = stringResource(R.string.cd_pick_date)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = endText,
                    onValueChange = { endText = it },
                    label = { Text(stringResource(R.string.trend_custom_to)) },
                    singleLine = true,
                    isError = endInvalid || rangeErrorText != null,
                    supportingText = {
                        when {
                            endInvalid -> Text(stringResource(R.string.trend_custom_error_invalid))
                            rangeErrorText != null -> Text(rangeErrorText)
                            else -> Text(
                                stringResource(
                                    R.string.trend_custom_format_hint,
                                    formatLocalizedDate(todayStart, locale, zone)
                                )
                            )
                        }
                    },
                    trailingIcon = {
                        IconButton(onClick = { showEndPicker = true }) {
                            Icon(
                                imageVector = Icons.Filled.CalendarMonth,
                                contentDescription = stringResource(R.string.cd_pick_date)
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    TextButton(
                        enabled = isValid,
                        onClick = {
                            if (startDay != null && endDay != null) {
                                onConfirm(startDay, MeasurementTime.endOfDayMs(endDay, zone))
                            }
                        }
                    ) { Text(stringResource(R.string.trend_download)) }
                }
            }
        }
    }

    if (showStartPicker) {
        val selectable = remember(startDay, endDay, earliestUtcMs, todayUtcMs) {
            SingleDateSelectableDates(
                minUtcMs = earliestUtcMs,
                maxUtcProvider = {
                    minOf(endDay?.let { localDayStartToUtcMs(it, zone) } ?: todayUtcMs, todayUtcMs)
                },
                todayUtcMs = todayUtcMs
            )
        }
        TrendSingleDatePickerDialog(
            initialUtcMs = localDayStartToUtcMs(startDay ?: todayStart, zone),
            selectableDates = selectable,
            onDismiss = { showStartPicker = false },
            onPick = { utcMs ->
                startText = formatLocalizedDate(utcMsToLocalDayStartMs(utcMs, zone), locale, zone)
                showStartPicker = false
            }
        )
    }

    if (showEndPicker) {
        val selectable = remember(startDay, endDay, earliestUtcMs, todayUtcMs) {
            SingleDateSelectableDates(
                minUtcMs = maxOf(
                    earliestUtcMs,
                    startDay?.let { localDayStartToUtcMs(it, zone) } ?: Long.MIN_VALUE
                ),
                maxUtcProvider = {
                    minOf(
                        (startDay?.let { localDayStartToUtcMs(it, zone) } ?: todayUtcMs) +
                            (maxDays - 1) * 86_400_000L,
                        todayUtcMs
                    )
                },
                todayUtcMs = todayUtcMs
            )
        }
        TrendSingleDatePickerDialog(
            initialUtcMs = localDayStartToUtcMs(endDay ?: todayStart, zone),
            selectableDates = selectable,
            onDismiss = { showEndPicker = false },
            onPick = { utcMs ->
                endText = formatLocalizedDate(utcMsToLocalDayStartMs(utcMs, zone), locale, zone)
                showEndPicker = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrendSingleDatePickerDialog(
    initialUtcMs: Long,
    selectableDates: SelectableDates,
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initialUtcMs,
        selectableDates = selectableDates
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let(onPick) }
            ) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    ) {
        DatePicker(state = state)
    }
}
