package de.nichu42.boxviewer

import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.nichu42.boxviewer.ui.AboutScreen
import de.nichu42.boxviewer.ui.SettingsScreen
import de.nichu42.boxviewer.ui.ApiLogViewerScreen
import de.nichu42.boxviewer.ui.AqiInfoScreen
import de.nichu42.boxviewer.ui.AddBoxConfirmScreen
import de.nichu42.boxviewer.ui.LicenseScreen
import de.nichu42.boxviewer.ui.ThirdPartyLicensesScreen
import de.nichu42.boxviewer.ui.BoxDetailScreen
import de.nichu42.boxviewer.ui.SensorTrendScreen
import de.nichu42.boxviewer.ui.DashboardScreen
import de.nichu42.boxviewer.ui.DiscoveryScreen
import de.nichu42.boxviewer.data.db.DB_VERSION
import de.nichu42.boxviewer.ui.SenseBoxViewModel
import de.nichu42.boxviewer.ui.theme.MyApplicationTheme
import de.nichu42.boxviewer.util.ApiLogger
import de.nichu42.boxviewer.util.FontScaleHelper
import de.nichu42.boxviewer.util.LocaleHelper
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : AppCompatActivity() {
    
    private val pendingBoxIdFromWidget = MutableStateFlow<String?>(null)
    private val pendingSensorIdFromWidget = MutableStateFlow<String?>(null)
    private val pendingAddBoxId = MutableStateFlow<String?>(null)

    private val viewModel: SenseBoxViewModel by viewModels {
        SenseBoxViewModel.Factory(application)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        LocaleHelper.applySavedLocale(this)
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Fully transparent navigation bar on 3-button mode (Android 15 default is translucent scrim).
        // Matches developer.android.com “About system bar protection” guidance.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        ApiLogger.init(applicationContext)

        pendingBoxIdFromWidget.value = intent?.getStringExtra("box_id")
        pendingSensorIdFromWidget.value = intent?.getStringExtra("sensor_id")?.takeIf { it.isNotEmpty() }

        parseDeepLinkUri(intent)?.let { boxId ->
            pendingAddBoxId.value = boxId
        }

        val dbVersion = getDatabaseVersion()
        val currentExpectedVersion = DB_VERSION
        val isDowngraded = dbVersion > currentExpectedVersion

        val appTextScale = FontScaleHelper.getSavedTextScale(this)

        setContent {
            val appTheme by viewModel.appTheme.collectAsStateWithLifecycle()
            val isDarkTheme = when (appTheme) {
                SenseBoxViewModel.AppTheme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
                SenseBoxViewModel.AppTheme.LIGHT -> false
                SenseBoxViewModel.AppTheme.DARK -> true
            }
            // Apply the custom Sleek Interface theme matching Material 3 specifications
            MyApplicationTheme(darkTheme = isDarkTheme, dynamicColor = false) {
                FontScaleHelper.ApplyTextScale(scale = appTextScale) {
                    var isDowngradedState by remember { mutableStateOf(isDowngraded) }

                    if (isDowngradedState) {
                        AlertDialog(
                            onDismissRequest = { /* Prevent dismiss on click outside */ },
                            properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
                            title = { Text(stringResource(R.string.db_version_mismatch_title), fontWeight = FontWeight.Bold) },
                            text = {
                                Text(stringResource(R.string.db_version_mismatch_message))
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        applicationContext.deleteDatabase("sensebox_database")
                                        isDowngradedState = false
                                    }
                                ) {
                                    Text(stringResource(R.string.db_version_mismatch_start_over))
                                }
                            },
                            dismissButton = {
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Intent.ACTION_VIEW, "https://github.com/nichu42/boxviewer".toUri())
                                        startActivity(intent)
                                        finish()
                                    }
                                ) {
                                    Text(stringResource(R.string.db_version_mismatch_install_update))
                                }
                            }
                        )
                    } else {
                        var showResetAlert by remember { mutableStateOf(false) }

                        LaunchedEffect(Unit) {
                            val prefs = getSharedPreferences("app_prefs", MODE_PRIVATE)
                            if (prefs.getBoolean("db_reset_occurred", false)) {
                                showResetAlert = true
                                prefs.edit { putBoolean("db_reset_occurred", false) }
                            }
                        }

                        if (showResetAlert) {
                            AlertDialog(
                                onDismissRequest = { showResetAlert = false },
                                title = { Text(stringResource(R.string.db_updated_title), fontWeight = FontWeight.Bold) },
                                text = {
                                    Text(stringResource(R.string.db_updated_message))
                                },
                                confirmButton = {
                                    Button(onClick = { showResetAlert = false }) {
                                        Text(stringResource(R.string.action_ok))
                                    }
                                }
                            )
                        }

                        val navController = rememberNavController()
                        val boxIdFromWidget by pendingBoxIdFromWidget.collectAsStateWithLifecycle()
                        val sensorIdFromWidget by pendingSensorIdFromWidget.collectAsStateWithLifecycle()

                        LaunchedEffect(boxIdFromWidget, sensorIdFromWidget) {
                            if (!boxIdFromWidget.isNullOrEmpty()) {
                                // Sensor taps from the widget (#61) carry sensor_id so the
                                // detail screen can expand + scroll to that sensor's chart.
                                val route = if (!sensorIdFromWidget.isNullOrEmpty()) {
                                    "detail/$boxIdFromWidget?sensorId=$sensorIdFromWidget"
                                } else {
                                    "detail/$boxIdFromWidget"
                                }
                                navController.navigate(route)
                                // Reset the state to prevent infinite loop or re-navigation on recomposition
                                pendingBoxIdFromWidget.value = null
                                pendingSensorIdFromWidget.value = null
                                intent?.removeExtra("box_id")
                                intent?.removeExtra("sensor_id")
                            }
                        }

                        val addBoxId by pendingAddBoxId.collectAsStateWithLifecycle()

                        LaunchedEffect(addBoxId) {
                            if (!addBoxId.isNullOrEmpty()) {
                                navController.navigate("add/$addBoxId")
                                pendingAddBoxId.value = null
                                intent?.data = null
                            }
                        }

                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        contentWindowInsets = WindowInsets.safeDrawing,
                        bottomBar = {
                            val navBackStackEntry by navController.currentBackStackEntryAsState()
                            val currentRoute = navBackStackEntry?.destination?.route

                            // Map every route (including sub-screens) to its parent tab
                            val activeTab = when (currentRoute) {
                                "dashboard", "detail/{boxId}", "detail/{boxId}?sensorId={sensorId}", "trend/{boxId}/{sensorId}", "add/{boxId}" -> "dashboard"
                                "discovery" -> "discovery"
                                "settings", "aqi_info", "api_log_viewer" -> "settings"
                                "about", "license", "third_party_licenses" -> "about"
                                else -> null
                            }

                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ) {
                                NavigationBarItem(
                                    icon = { Icon(Icons.Default.Home, contentDescription = stringResource(R.string.nav_dashboard)) },
                                    label = { Text(stringResource(R.string.nav_home), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    selected = activeTab == "dashboard",
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        indicatorColor = MaterialTheme.colorScheme.secondaryContainer
                                    ),
                                    onClick = {
                                        if (currentRoute != "dashboard") {
                                            navController.navigate("dashboard") {
                                                popUpTo("dashboard") { inclusive = true }
                                            }
                                        }
                                    }
                                )
                                NavigationBarItem(
                                    icon = { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.nav_discover)) },
                                    label = { Text(stringResource(R.string.nav_discover), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    selected = activeTab == "discovery",
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        indicatorColor = MaterialTheme.colorScheme.secondaryContainer
                                    ),
                                    onClick = {
                                        if (currentRoute != "discovery") {
                                            navController.navigate("discovery") {
                                                popUpTo("dashboard")
                                            }
                                        }
                                    }
                                )
                                NavigationBarItem(
                                    icon = { Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings)) },
                                    label = { Text(stringResource(R.string.nav_settings), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    selected = activeTab == "settings",
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        indicatorColor = MaterialTheme.colorScheme.secondaryContainer
                                    ),
                                    onClick = {
                                        if (currentRoute != "settings") {
                                            navController.navigate("settings") {
                                                popUpTo("dashboard")
                                            }
                                        }
                                    }
                                )
                                NavigationBarItem(
                                    icon = { Icon(Icons.Default.Info, contentDescription = stringResource(R.string.nav_about)) },
                                    label = { Text(stringResource(R.string.nav_about), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    selected = activeTab == "about",
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        indicatorColor = MaterialTheme.colorScheme.secondaryContainer
                                    ),
                                    onClick = {
                                        if (currentRoute != "about") {
                                            navController.navigate("about") {
                                                popUpTo("dashboard")
                                            }
                                        }
                                    }
                                )
                            }
                        }

                    ) { innerPadding ->
                        val navHostPadding = PaddingValues(
                            bottom = innerPadding.calculateBottomPadding()
                        )
                        NavHost(
                            navController = navController,
                            startDestination = "dashboard",
                            modifier = Modifier
                                .padding(navHostPadding)
                                .consumeWindowInsets(navHostPadding)
                        ) {
                            composable("dashboard") {
                                DashboardScreen(
                                    viewModel = viewModel,
                                    onBoxSelected = { boxId ->
                                        navController.navigate("detail/$boxId")
                                    },
                                    onGoToDiscovery = {
                                        navController.navigate("discovery")
                                    }
                                )
                            }
                            composable("discovery") {
                                DiscoveryScreen(
                                    viewModel = viewModel,
                                    onBoxSelected = { boxId ->
                                        navController.navigate("detail/$boxId")
                                    },
                                    onNavigateToDashboardWithConfig = { boxId ->
                                        viewModel.setAutoConfigureBox(boxId)
                                        if (navController.currentDestination?.route != "dashboard") {
                                            navController.navigate("dashboard") {
                                                popUpTo("dashboard") { inclusive = false }
                                                launchSingleTop = true
                                            }
                                        }
                                    }
                                )
                            }
                            composable("settings") {
                                SettingsScreen(
                                    viewModel = viewModel,
                                    onNavigateToAqiInfo = {
                                        navController.navigate("aqi_info")
                                    },
                                    onNavigateToApiLogViewer = {
                                        navController.navigate("api_log_viewer")
                                    }
                                )
                            }
                            composable("aqi_info") {
                                AqiInfoScreen(
                                    onBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable("api_log_viewer") {
                                ApiLogViewerScreen(
                                    onBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable("about") {
                                AboutScreen(
                                    viewModel = viewModel,
                                    onViewLicense = {
                                        navController.navigate("license")
                                    },
                                    onViewThirdPartyLicenses = {
                                        navController.navigate("third_party_licenses")
                                    }
                                )
                            }
                            composable("license") {
                                LicenseScreen(
                                    onBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable("third_party_licenses") {
                                ThirdPartyLicensesScreen(
                                    onBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable(
                                route = "detail/{boxId}?sensorId={sensorId}",
                                arguments = listOf(
                                    navArgument("boxId") { type = NavType.StringType },
                                    navArgument("sensorId") {
                                        type = NavType.StringType
                                        nullable = true
                                        defaultValue = null
                                    }
                                )
                            ) { backStackEntry ->
                                val boxId = backStackEntry.arguments?.getString("boxId") ?: ""
                                val sensorId = backStackEntry.arguments?.getString("sensorId")
                                    ?.takeIf { it.isNotEmpty() }
                                BoxDetailScreen(
                                    boxId = boxId,
                                    targetSensorId = sensorId,
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() },
                                    onNavigateToDashboardWithConfig = { boxIdVal ->
                                        viewModel.setAutoConfigureBox(boxIdVal)
                                        if (navController.currentDestination?.route != "dashboard") {
                                            navController.navigate("dashboard") {
                                                popUpTo("dashboard") { inclusive = false }
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                    onOpenTrendSensor = { trendSensorId ->
                                        navController.navigate("trend/$boxId/$trendSensorId")
                                    }
                                )
                            }
                            composable("trend/{boxId}/{sensorId}") { backStackEntry ->
                                val trendBoxId = backStackEntry.arguments?.getString("boxId") ?: ""
                                val trendSensorId = backStackEntry.arguments?.getString("sensorId") ?: ""
                                SensorTrendScreen(
                                    boxId = trendBoxId,
                                    sensorId = trendSensorId,
                                    viewModel = viewModel,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                            composable("add/{boxId}") { backStackEntry ->
                                val boxId = backStackEntry.arguments?.getString("boxId") ?: ""
                                val savedBoxesState by viewModel.savedBoxes.collectAsStateWithLifecycle()
                                var userActionTaken by remember { mutableStateOf(false) }

                                LaunchedEffect(savedBoxesState, boxId) {
                                    if (!userActionTaken && savedBoxesState.any { it.boxId == boxId }) {
                                        userActionTaken = true
                                        navController.navigate("detail/$boxId") {
                                            popUpTo("add/$boxId") { inclusive = true }
                                        }
                                    }
                                }

                                AddBoxConfirmScreen(
                                    boxId = boxId,
                                    viewModel = viewModel,
                                    onAddToDashboard = { id ->
                                        userActionTaken = true
                                        viewModel.setAutoConfigureBox(id)
                                        navController.navigate("dashboard") {
                                            popUpTo("dashboard") { inclusive = false }
                                            launchSingleTop = true
                                        }
                                    },
                                    onViewDetails = { id ->
                                        userActionTaken = true
                                        navController.navigate("detail/$id") {
                                            popUpTo("add/$boxId") { inclusive = true }
                                        }
                                    },
                                    onCancel = {
                                        userActionTaken = true
                                        navController.popBackStack("dashboard", inclusive = false)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

    override fun onResume() {
        super.onResume()
        ApiLogger.isAppForeground = true
    }

    override fun onPause() {
        super.onPause()
        ApiLogger.isAppForeground = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingBoxIdFromWidget.value = intent.getStringExtra("box_id")
        pendingSensorIdFromWidget.value = intent.getStringExtra("sensor_id")?.takeIf { it.isNotEmpty() }
        parseDeepLinkUri(intent)?.let { boxId ->
            pendingAddBoxId.value = boxId
        }
    }

    private fun parseDeepLinkUri(intent: Intent): String? {
        if (intent.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null

        val id = when (uri.scheme) {
            "https" -> if (uri.host == "share.boxviewer.app") uri.getQueryParameter("id") else null
            "boxviewer" -> if (uri.host == "box") uri.pathSegments.firstOrNull() else null
            else -> null
        }

        if (id == null || !id.matches(Regex("^[0-9a-fA-F]{24}$"))) {
            if (id != null) {
                Toast.makeText(this, getString(R.string.error_invalid_sensebox_link), Toast.LENGTH_SHORT).show()
            }
            return null
        }
        return id
    }

    private fun getDatabaseVersion(): Int {
        val dbFile = getDatabasePath("sensebox_database")
        if (!dbFile.exists()) return 0
        return try {
            SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.version
            }
        } catch (_: Exception) {
            0
        }
    }
}
