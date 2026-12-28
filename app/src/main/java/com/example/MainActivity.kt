package com.example

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.Locale
import com.example.ui.components.AppHeader
import com.example.ui.components.AppTab
import com.example.ui.components.FloatingTabBar
import com.example.ui.screens.*
import com.example.ui.theme.AppColors
import com.example.ui.theme.MyApplicationTheme
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

class MainActivity : ComponentActivity() {

    private var appUpdateManager: AppUpdateManager? = null
    private var installListener: InstallStateUpdatedListener? = null
    private val isUpdateDownloaded = mutableStateOf(false)

    private val updateLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            try {
                Toast.makeText(
                    this,
                    "আপডেট সম্পন্ন করা সম্ভব হয়নি",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (_: Exception) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        try {
            val manager = AppUpdateManagerFactory.create(this)
            appUpdateManager = manager
            installListener = InstallStateUpdatedListener { state ->
                if (state.installStatus() == InstallStatus.DOWNLOADED) {
                    isUpdateDownloaded.value = true
                }
            }
            installListener?.let { manager.registerListener(it) }
            checkForAppUpdate()
        } catch (_: Exception) {}

        setContent {
            MyApplicationTheme {
                val viewModel: MainViewModel = viewModel()

                val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
                val language by viewModel.language.collectAsStateWithLifecycle()
                val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()

                val wifiInfo by viewModel.wifiInfo.collectAsStateWithLifecycle()
                val isWifiConnected by viewModel.isWifiConnected.collectAsStateWithLifecycle()
                val pingMetrics by viewModel.pingMetrics.collectAsStateWithLifecycle()
                val dnsResolvers by viewModel.dnsResolvers.collectAsStateWithLifecycle()
                val nearbyNetworks by viewModel.nearbyNetworks.collectAsStateWithLifecycle()
                val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
                val roomMeasurements by viewModel.roomMeasurements.collectAsStateWithLifecycle()
                val isMeasuringRoom by viewModel.isMeasuringRoom.collectAsStateWithLifecycle()
                val roomMeasureProgress by viewModel.roomMeasureProgress.collectAsStateWithLifecycle()
                val roomMeasureError by viewModel.roomMeasureError.collectAsStateWithLifecycle()
                val speedTestState by viewModel.speedTestState.collectAsStateWithLifecycle()
                val diagnosticResult by viewModel.diagnosticResult.collectAsStateWithLifecycle()
                val isDiagnosticLoading by viewModel.isDiagnosticLoading.collectAsStateWithLifecycle()
                val diagnosticProgress by viewModel.diagnosticProgress.collectAsStateWithLifecycle()
                val nodesList by viewModel.nodesList.collectAsStateWithLifecycle()
                val wifiNotConnected by viewModel.wifiNotConnectedEvent.collectAsStateWithLifecycle()
                val gameLagPhase by viewModel.gameLagPhase.collectAsStateWithLifecycle()
                val gameLagLiveStats by viewModel.gameLagLiveStats.collectAsStateWithLifecycle()
                val gameLagAnalysisStatus by viewModel.gameLagAnalysisStatus.collectAsStateWithLifecycle()
                val gameLagReport by viewModel.gameLagReport.collectAsStateWithLifecycle()
                val gameLagLastSavedReport by viewModel.gameLagLastSavedReport.collectAsStateWithLifecycle()
                val gameLagDetectedServerIps by viewModel.gameLagDetectedServerIps.collectAsStateWithLifecycle()
                val gameLagCaptureUnavailableNote by viewModel.gameLagCaptureUnavailableNote.collectAsStateWithLifecycle()
                val gameLagVpnDiagnostics by viewModel.gameLagVpnDiagnostics.collectAsStateWithLifecycle()
                val discoveredTopServersByPreset by viewModel.discoveredTopServersByPreset.collectAsStateWithLifecycle()
                val updateDownloadedState by isUpdateDownloaded

                // Automatic Location Permission Popup on App Start
                val context = LocalContext.current
                val locationPermissions = remember {
                    buildList {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.NEARBY_WIFI_DEVICES)
                        }
                    }.toTypedArray()
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    // Once user responds to permission popup, reload network information
                    viewModel.refreshAll()
                }

                LaunchedEffect(Unit) {
                    val hasLocationPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED

                    if (!hasLocationPermission) {
                        permissionLauncher.launch(locationPermissions)
                    }
                }

                val localizedConfiguration = remember(language) {
                    Configuration(context.resources.configuration).apply {
                        setLocale(Locale(language.code))
                    }
                }
                val localizedResources = remember(language) {
                    context.createConfigurationContext(localizedConfiguration).resources
                }
                val localizedContext = remember(language) {
                    object : ContextWrapper(context), ActivityResultRegistryOwner {
                        override fun getResources(): Resources = localizedResources
                        override val activityResultRegistry: ActivityResultRegistry
                            get() = (baseContext as ActivityResultRegistryOwner).activityResultRegistry
                    }
                }

                CompositionLocalProvider(
                    LocalConfiguration provides localizedConfiguration,
                    LocalContext provides localizedContext,
                    LocalActivityResultRegistryOwner provides this@MainActivity
                ) {
                    Scaffold(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppColors.bg),
                        containerColor = AppColors.bg,
                        topBar = {
                            AppHeader(
                                language = language,
                                onToggleLanguage = { viewModel.toggleLanguage() },
                                onReload = { viewModel.refreshAll() },
                                isRefreshing = isRefreshing
                            )
                        },
                        bottomBar = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (updateDownloadedState) {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFF1E293B),
                                        shadowElevation = 8.dp,
                                        border = BorderStroke(1.dp, Color(0xFF334155))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "নতুন ভার্সন রিলিজ হয়েছে — Update করুন",
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Button(
                                                onClick = {
                                                    try {
                                                        appUpdateManager?.completeUpdate()
                                                    } catch (_: Exception) {}
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = AppColors.primary,
                                                    contentColor = Color.White
                                                ),
                                                shape = RoundedCornerShape(999.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Text(
                                                    text = "Update Now",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                }
                                FloatingTabBar(
                                    currentTab = currentTab,
                                    onTabSelected = { viewModel.selectTab(it) },
                                    language = language
                                )
                            }
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            Crossfade(
                                targetState = currentTab,
                                label = "tabCrossfade"
                            ) { tab ->
                                when (tab) {
                                    AppTab.DASHBOARD -> {
                                        DashboardScreen(
                                            wifiInfo = wifiInfo,
                                            pingMetrics = pingMetrics,
                                            thresholds = viewModel.configRepo.thresholds,
                                            language = language,
                                            onRefresh = { viewModel.refreshAll() },
                                            onNavigateToDiagnostic = { viewModel.selectTab(AppTab.DIAGNOSTIC) },
                                            wifiNotConnected = wifiNotConnected,
                                            onResetWifiNotConnected = { viewModel.resetWifiNotConnectedEvent() },
                                            isWifiConnected = isWifiConnected
                                        )
                                    }
                                    AppTab.DNS -> {
                                        DnsCheckScreen(
                                            resolvers = dnsResolvers,
                                            thresholds = viewModel.configRepo.thresholds,
                                            language = language
                                        )
                                    }
                                    AppTab.HEATMAP -> {
                                        NearbyNetworksScreen(
                                            networks = nearbyNetworks,
                                            isScanning = isScanning,
                                            language = language,
                                            onScan = { viewModel.scanNearbyNetworks() },
                                            roomMeasurements = roomMeasurements,
                                            isMeasuringRoom = isMeasuringRoom,
                                            roomMeasureProgress = roomMeasureProgress,
                                            roomMeasureErrorKey = roomMeasureError,
                                            onMeasureRoom = { roomName -> viewModel.startRoomMeasurement(roomName) },
                                            onDeleteRoom = { id -> viewModel.deleteRoomMeasurement(id) },
                                            onClearRooms = { viewModel.clearRoomMeasurements() },
                                            onDismissRoomError = { viewModel.clearRoomMeasureError() },
                                            wifiInfo = wifiInfo
                                        )
                                    }
                                    AppTab.DIAGNOSTIC -> {
                                        DiagnosticScreen(
                                            result = diagnosticResult,
                                            isLoading = isDiagnosticLoading,
                                            progressPercent = diagnosticProgress,
                                            deviceIp = wifiInfo.ipAddress,
                                            language = language,
                                            nodesList = nodesList,
                                            onRunDiagnostic = { mode -> viewModel.runDiagnostic(mode) },
                                            wifiNotConnected = wifiNotConnected,
                                            onResetWifiNotConnected = { viewModel.resetWifiNotConnectedEvent() }
                                        )
                                    }
                                    AppTab.GAME_MODE -> {
                                        GameLagScreen(
                                            phase = gameLagPhase,
                                            liveStats = gameLagLiveStats,
                                            analysisStatus = gameLagAnalysisStatus,
                                            report = gameLagReport,
                                            lastSavedReport = gameLagLastSavedReport,
                                            detectedServerIps = gameLagDetectedServerIps,
                                            captureUnavailableNote = gameLagCaptureUnavailableNote,
                                            vpnDiagnostics = gameLagVpnDiagnostics,
                                            discoveredTopServersByPreset = discoveredTopServersByPreset,
                                            language = language,
                                            onPrepareVpnPermission = { ctx ->
                                                viewModel.prepareVpnPermissionIntent(ctx)
                                            },
                                            onStartMonitoring = { name, host, presetId, isCustomHost, capturePkg, unavailableNote ->
                                                viewModel.startGameLagMonitoring(
                                                    targetName = name,
                                                    targetHost = host,
                                                    presetId = presetId,
                                                    isCustomHost = isCustomHost,
                                                    capturePackageName = capturePkg,
                                                    unavailableNote = unavailableNote
                                                )
                                            },
                                            onClearDiscoveredServer = { presetId ->
                                                viewModel.clearDiscoveredServerForPreset(presetId)
                                            },
                                            onStopMonitoring = { viewModel.stopGameLagMonitoring() },
                                            onResetToIdle = { viewModel.resetGameLagToIdle() },
                                            onViewSavedReport = { viewModel.viewLastSavedGameLagReport() }
                                        )
                                    }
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
        checkForDownloadedUpdate()
    }

    private fun checkForDownloadedUpdate() {
        try {
            appUpdateManager?.appUpdateInfo?.addOnSuccessListener { info ->
                if (info.installStatus() == InstallStatus.DOWNLOADED) {
                    isUpdateDownloaded.value = true
                }
            }
        } catch (_: Exception) {}
    }

    private fun checkForAppUpdate() {
        try {
            val manager = appUpdateManager ?: return
            manager.appUpdateInfo.addOnSuccessListener { info ->
                try {
                    if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                        && info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)
                    ) {
                        manager.startUpdateFlowForResult(
                            info,
                            updateLauncher,
                            AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()
                        )
                    } else if (info.installStatus() == InstallStatus.DOWNLOADED) {
                        isUpdateDownloaded.value = true
                    }
                } catch (_: Exception) {}
            }.addOnFailureListener {
                // Safe no-op in debug/sideloaded builds
            }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            installListener?.let { appUpdateManager?.unregisterListener(it) }
        } catch (_: Exception) {}
    }
}

