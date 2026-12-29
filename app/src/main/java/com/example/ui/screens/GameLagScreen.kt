package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.gamelag.DetectedServerIp
import com.example.gamelag.GameCaptureDebugLog
import com.example.gamelag.formatCpuClockMhz
import com.example.gamelag.GameLagDiagnosisEngine
import com.example.gamelag.GameLagLiveStats
import com.example.gamelag.GameLagPhase
import com.example.gamelag.GameLagReport
import com.example.gamelag.GameLagReportImageGenerator
import com.example.gamelag.GameLagVerdict
import com.example.gamelag.PrimitiveTelemetryRingBuffer
import com.example.gamelag.ServerFlowRole
import com.example.gamelag.VpnRelayDiagnostics
import com.example.gamelag.classifyServerFlow
import com.example.gamelag.defaultGameServerPresets
import com.example.gamelag.matchServerScore
import com.example.gamelag.resolveInstalledPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.localization.AppLanguage
import com.example.localization.Translations
import com.example.ui.components.CardContainer
import com.example.ui.components.LiveLineChart
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.AppSpacing

@Composable
fun GameLagScreen(
    phase: GameLagPhase,
    liveStats: GameLagLiveStats,
    analysisStatus: String,
    report: GameLagReport?,
    lastSavedReport: GameLagReport?,
    detectedServerIps: List<DetectedServerIp>,
    captureUnavailableNote: String?,
    vpnDiagnostics: VpnRelayDiagnostics? = null,
    discoveredTopServersByPreset: Map<String, DetectedServerIp>,
    language: AppLanguage,
    onPrepareVpnPermission: (android.content.Context) -> Intent?,
    onStartMonitoring: (
        targetName: String,
        targetHost: String,
        presetId: String,
        isCustomHost: Boolean,
        capturePackageName: String?,
        unavailableNote: String?
    ) -> Unit,
    onClearDiscoveredServer: (presetId: String) -> Unit,
    onStopMonitoring: () -> Unit,
    onResetToIdle: () -> Unit,
    onViewSavedReport: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val presets = remember { defaultGameServerPresets() }
    var selectedPresetId by remember { mutableStateOf(presets.first().id) }
    var customHost by remember { mutableStateOf("") }
    var showDebugLogsDialog by remember { mutableStateOf(false) }

    var isIgnoringBatteryOpt by remember {
        mutableStateOf(checkIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isIgnoringBatteryOpt = checkIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activePreset = presets.firstOrNull { it.id == selectedPresetId } ?: presets.first()
    val isCustomHost = customHost.trim().isNotEmpty()
    val effectiveHost = customHost.trim().ifEmpty { activePreset.host }
    val effectiveName = if (isCustomHost) {
        customHost.trim().substringBefore("/").take(22)
    } else {
        activePreset.name
    }

    // Pending capture args while VPN consent dialog is open
    var pendingCapturePkg by remember { mutableStateOf<String?>(null) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pkgToCapture = pendingCapturePkg
        pendingCapturePkg = null
        if (result.resultCode == Activity.RESULT_OK && !pkgToCapture.isNullOrBlank()) {
            onStartMonitoring(
                effectiveName,
                effectiveHost,
                activePreset.id,
                isCustomHost,
                pkgToCapture,
                null
            )
        } else {
            // Permission denied: gracefully fall back to candidateHosts/hostname monitoring
            onStartMonitoring(
                effectiveName,
                effectiveHost,
                activePreset.id,
                isCustomHost,
                null,
                "permission_denied"
            )
        }
    }

    val continueWithVpnAndStart = {
        if (isCustomHost) {
            onStartMonitoring(
                effectiveName,
                effectiveHost,
                "",
                true,
                null,
                "custom_host"
            )
        } else if (activePreset.packageName == null) {
            onStartMonitoring(
                effectiveName,
                effectiveHost,
                activePreset.id,
                false,
                null,
                "title_unavailable"
            )
        } else {
            val installedPkg = activePreset.resolveInstalledPackage(context)
            if (installedPkg == null) {
                onStartMonitoring(
                    effectiveName,
                    effectiveHost,
                    activePreset.id,
                    false,
                    null,
                    "app_not_installed"
                )
            } else {
                val prepareIntent = onPrepareVpnPermission(context)
                if (prepareIntent == null) {
                    onStartMonitoring(
                        effectiveName,
                        effectiveHost,
                        activePreset.id,
                        false,
                        installedPkg,
                        null
                    )
                } else {
                    pendingCapturePkg = installedPkg
                    try {
                        vpnPermissionLauncher.launch(prepareIntent)
                    } catch (_: Exception) {
                        pendingCapturePkg = null
                        onStartMonitoring(
                            effectiveName,
                            effectiveHost,
                            activePreset.id,
                            false,
                            null,
                            "permission_denied"
                        )
                    }
                }
            }
        }
    }

    // Request POST_NOTIFICATIONS on Android 13+, never blocking start if denied
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        continueWithVpnAndStart()
    }

    val launchStartFlow = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                continueWithVpnAndStart()
            } else {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            continueWithVpnAndStart()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppSpacing.lg, vertical = AppSpacing.md),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.md)
    ) {
        when (phase) {
            GameLagPhase.IDLE -> IdleContent(
                presets = presets,
                selectedPresetId = selectedPresetId,
                activePreset = activePreset,
                discoveredTopServersByPreset = discoveredTopServersByPreset,
                onClearDiscoveredServer = onClearDiscoveredServer,
                onSelectPreset = {
                    selectedPresetId = it
                    customHost = ""
                },
                customHost = customHost,
                onCustomHostChange = { customHost = it },
                isIgnoringBatteryOpt = isIgnoringBatteryOpt,
                lastSavedReport = lastSavedReport,
                language = language,
                onOpenBatterySettings = {
                    try {
                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {}
                },
                onStartClick = launchStartFlow,
                onViewSavedReport = onViewSavedReport,
                onOpenDebugLogs = { showDebugLogsDialog = true }
            )

            GameLagPhase.MONITORING -> MonitoringContent(
                liveStats = liveStats,
                detectedServerIps = detectedServerIps,
                captureUnavailableNote = captureUnavailableNote,
                vpnDiagnostics = vpnDiagnostics,
                language = language,
                onStopClick = onStopMonitoring,
                onOpenDebugLogs = { showDebugLogsDialog = true }
            )

            GameLagPhase.ANALYZING -> AnalyzingContent(
                analysisStatus = analysisStatus,
                language = language
            )

            GameLagPhase.REPORT_READY -> {
                if (report != null) {
                    ReportReadyContent(
                        report = report,
                        language = language,
                        onStartNewCheck = onResetToIdle
                    )
                } else {
                    LaunchedEffect(Unit) { onResetToIdle() }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showDebugLogsDialog && (phase == GameLagPhase.IDLE || phase == GameLagPhase.MONITORING)) {
        GameCaptureDebugLogDialog(
            onDismiss = { showDebugLogsDialog = false }
        )
    }
}

@Composable
private fun IdleContent(
    presets: List<com.example.gamelag.GameServerPreset>,
    selectedPresetId: String,
    activePreset: com.example.gamelag.GameServerPreset,
    discoveredTopServersByPreset: Map<String, DetectedServerIp>,
    onClearDiscoveredServer: (String) -> Unit,
    onSelectPreset: (String) -> Unit,
    customHost: String,
    onCustomHostChange: (String) -> Unit,
    isIgnoringBatteryOpt: Boolean,
    lastSavedReport: GameLagReport?,
    language: AppLanguage,
    onOpenBatterySettings: () -> Unit,
    onStartClick: () -> Unit,
    onViewSavedReport: () -> Unit,
    onOpenDebugLogs: () -> Unit
) {
    // Header card
    CardContainer(backgroundColor = AppColors.surface) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppColors.primarySoft)
                    .border(1.dp, AppColors.primarySoftBorder, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.SportsEsports,
                    contentDescription = Translations.tr("gameModeTitle", language),
                    tint = AppColors.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Translations.tr("gameModeTitle", language),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = Translations.tr("gameModeSubtitle", language),
                    fontSize = 12.sp,
                    color = AppColors.inkSoft,
                    lineHeight = 16.sp
                )
            }
            IconButton(
                onClick = onOpenDebugLogs,
                modifier = Modifier.testTag("game_lag_debug_logs_button")
            ) {
                Icon(
                    imageVector = Icons.Default.BugReport,
                    contentDescription = "Debug Logs",
                    tint = AppColors.inkMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    // OEM Battery Optimization banner (no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission)
    if (!isIgnoringBatteryOpt) {
        val oemTip = remember(language) { manufacturerBatteryTip(language) }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(AppRadius.md),
            color = AppColors.yellowSoft,
            border = BorderStroke(1.dp, AppColors.yellowSoftBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.BatteryAlert,
                    contentDescription = Translations.tr("batteryBannerTitle", language),
                    tint = Color(0xFFB45309),
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = Translations.tr("batteryBannerTitle", language),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF92400E)
                    )
                    Text(
                        text = oemTip,
                        fontSize = 11.sp,
                        color = Color(0xFF92400E).copy(alpha = 0.9f),
                        lineHeight = 14.sp
                    )
                }
                TextButton(
                    onClick = onOpenBatterySettings,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("game_lag_battery_settings_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = Translations.tr("batteryBannerAction", language),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFB45309)
                    )
                }
            }
        }
    }

    // Target selector card
    CardContainer {
        Text(
            text = Translations.tr("selectGameTarget", language),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.ink
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { preset ->
                val isSelected = customHost.isBlank() && selectedPresetId == preset.id
                Surface(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectPreset(preset.id) }
                        .testTag("game_preset_${preset.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) AppColors.primarySoft else AppColors.surfaceAlt,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) AppColors.primary else AppColors.border
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GameLogoBadge(
                            preset = preset,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = preset.name,
                            fontSize = 12.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            color = if (isSelected) AppColors.primary else AppColors.inkSoft,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        val savedTopServer = discoveredTopServersByPreset[activePreset.id]
        if (customHost.isBlank() && activePreset.packageName == null) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppColors.surfaceAlt)
                    .border(1.dp, AppColors.border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = Translations.tr("valorantNoAndroidPkgNote", language),
                    tint = AppColors.inkMuted,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = Translations.tr("valorantNoAndroidPkgNote", language),
                    fontSize = 11.sp,
                    color = AppColors.inkSoft,
                    lineHeight = 14.sp
                )
            }
        } else if (customHost.isBlank() && savedTopServer != null) {
            val role = classifyServerFlow(savedTopServer)
            val isRealMatch = role == ServerFlowRole.MATCH_UDP
            val isGameTcp = role == ServerFlowRole.GAME_TCP
            val bg = when {
                isRealMatch -> AppColors.greenSoft
                isGameTcp -> AppColors.blueSoft
                else -> AppColors.yellowSoft
            }
            val border = when {
                isRealMatch -> AppColors.greenSoftBorder
                isGameTcp -> AppColors.blueSoftBorder
                else -> AppColors.yellowSoftBorder
            }
            val accent = when {
                isRealMatch -> AppColors.greenDark
                isGameTcp -> AppColors.blue
                else -> Color(0xFFB45309)
            }
            val roleLabel = when {
                isRealMatch -> if (language == AppLanguage.BN) "ম্যাচ সার্ভার (UDP)" else "Match Server (UDP)"
                isGameTcp -> if (language == AppLanguage.BN) "গেম সার্ভার (TCP)" else "Game Server (TCP)"
                else -> if (language == AppLanguage.BN) "শুধু CDN পাওয়া গেছে — ম্যাচ খেলুন" else "CDN only so far — play a match"
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(10.dp))
                    .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Icon(
                    imageVector = if (isRealMatch) Icons.Default.CheckCircle else Icons.Default.Dns,
                    contentDescription = roleLabel,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = roleLabel,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1
                    )
                    val pktTotal = savedTopServer.packetsSent + savedTopServer.packetsReceived
                    val pktText = if (pktTotal > 0L) " • $pktTotal pkts" else ""
                    Text(
                        text = "${savedTopServer.ip}:${savedTopServer.port}$pktText",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = AppColors.ink
                    )
                }
                IconButton(
                    onClick = { onClearDiscoveredServer(activePreset.id) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("game_lag_clear_saved_ip_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (language == AppLanguage.BN) "সেভ করা IP মুছুন" else "Clear saved IP",
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Start button (slimmer 48dp height with 12dp rounded corners instead of pill)
        val gradient = Brush.linearGradient(listOf(AppColors.gradientStart, AppColors.gradientEnd))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(gradient)
                .clickable(onClick = onStartClick)
                .testTag("game_lag_start_button"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = Translations.tr("startMonitoring", language),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = Translations.tr("startMonitoring", language),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = customHost,
            onValueChange = onCustomHostChange,
            label = { Text(Translations.tr("customHostLabel", language), fontSize = 12.sp) },
            placeholder = { Text(Translations.tr("customHostHint", language), fontSize = 12.sp, color = AppColors.inkMuted) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("game_lag_host_input"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AppColors.primary,
                unfocusedBorderColor = AppColors.border,
                focusedContainerColor = AppColors.surfaceAlt,
                unfocusedContainerColor = AppColors.surfaceAlt,
                focusedLabelColor = AppColors.primary
            )
        )
    }

    // Last saved report preview card
    if (lastSavedReport != null) {
        val (vColor, vSoft, vBorder) = verdictPalette(lastSavedReport.verdict)
        val matchedPreset = presets.firstOrNull {
            it.host.equals(lastSavedReport.targetHost, ignoreCase = true) ||
                it.name.equals(lastSavedReport.targetName, ignoreCase = true)
        }
        CardContainer {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (matchedPreset != null) {
                        GameLogoBadge(
                            preset = matchedPreset,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = Translations.tr("lastSavedReport", language),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.inkMuted
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = lastSavedReport.targetName,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(AppRadius.pill))
                                    .background(vSoft)
                                    .border(1.dp, vBorder, RoundedCornerShape(AppRadius.pill))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = verdictTitle(lastSavedReport.verdict, language),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = vColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = GameLagDiagnosisEngine.formatDuration(lastSavedReport.durationSeconds),
                                fontSize = 11.sp,
                                color = AppColors.inkMuted,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onViewSavedReport,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("game_lag_view_saved_button"),
                    shape = RoundedCornerShape(AppRadius.pill),
                    border = BorderStroke(1.dp, AppColors.primarySoftBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AppColors.primarySoft,
                        contentColor = AppColors.primary
                    )
                ) {
                    Text(
                        text = Translations.tr("viewReport", language),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun MonitoringContent(
    liveStats: GameLagLiveStats,
    detectedServerIps: List<DetectedServerIp>,
    captureUnavailableNote: String?,
    vpnDiagnostics: VpnRelayDiagnostics?,
    language: AppLanguage,
    onStopClick: () -> Unit,
    onOpenDebugLogs: () -> Unit
) {
    // Active timer header card
    CardContainer(backgroundColor = AppColors.primarySoft) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(AppColors.red)
                )
                Column {
                    Text(
                        text = liveStats.targetName.ifBlank { "Game Monitor" },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = liveStats.targetHost,
                        fontSize = 11.sp,
                        color = AppColors.inkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = onStopClick,
                    modifier = Modifier.testTag("game_lag_header_stop_button")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(AppColors.red)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = Translations.tr("stopAndReport", language),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onOpenDebugLogs,
                    modifier = Modifier.testTag("game_lag_debug_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.BugReport,
                        contentDescription = "Debug Logs",
                        tint = AppColors.inkSoft,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(AppRadius.pill),
                    color = AppColors.surface,
                    border = BorderStroke(1.dp, AppColors.primarySoftBorder)
                ) {
                    Text(
                        text = GameLagDiagnosisEngine.formatDuration(liveStats.elapsedSeconds),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = AppColors.primary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = Translations.tr("minimizeAndPlayHint", language),
            fontSize = 12.sp,
            color = AppColors.inkSoft,
            lineHeight = 16.sp
        )

        if (liveStats.lockedMatchServer != null || liveStats.isTargetIcmpBlocked || liveStats.isTcpFallback || liveStats.latestWifiRssiDbm != PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                liveStats.lockedMatchServer?.let { locked ->
                    SmallInfoBadge(
                        icon = Icons.Default.CheckCircle,
                        text = "MATCH ${locked.ip}:${locked.port}",
                        tint = AppColors.greenDark,
                        bg = AppColors.greenSoft
                    )
                }
                if (liveStats.isTargetIcmpBlocked) {
                    SmallInfoBadge(
                        icon = Icons.Default.Info,
                        text = if (language == AppLanguage.BN) "সার্ভার পিং ব্লকড" else "ICMP filtered",
                        tint = Color(0xFFB45309),
                        bg = AppColors.yellowSoft
                    )
                }
                if (liveStats.latestWifiRssiDbm != PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE) {
                    SmallInfoBadge(
                        icon = Icons.Default.Wifi,
                        text = "${liveStats.latestWifiRssiDbm} dBm",
                        tint = AppColors.greenDark,
                        bg = AppColors.greenSoft
                    )
                }
                if (liveStats.isTcpFallback) {
                    SmallInfoBadge(
                        icon = Icons.Default.Warning,
                        text = Translations.tr("tcpFallbackBadge", language),
                        tint = Color(0xFFB45309),
                        bg = AppColors.yellowSoft
                    )
                }
            }
        }
    }

    // 4 Live Metric Tiles (2x2 grid)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
    ) {
        val routerText = if (liveStats.latestGatewayMs >= 0f) "${liveStats.latestGatewayMs.toInt()} ms" else "LOSS"
        val routerColor = when {
            liveStats.latestGatewayMs < 0f -> AppColors.red
            liveStats.latestGatewayMs <= 15f -> AppColors.greenDark
            liveStats.latestGatewayMs <= 30f -> Color(0xFFD97706)
            else -> AppColors.red
        }
        LiveMetricTile(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Router,
            label = Translations.tr("routerMetricLabel", language),
            value = routerText,
            accent = routerColor
        )

        val gameText = if (liveStats.latestGameMs >= 0f) "${liveStats.latestGameMs.toInt()} ms" else "LOSS"
        val gameColor = when {
            liveStats.latestGameMs < 0f -> AppColors.red
            liveStats.latestGameMs <= 65f -> AppColors.greenDark
            liveStats.latestGameMs <= 110f -> Color(0xFFD97706)
            else -> AppColors.red
        }
        LiveMetricTile(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.SportsEsports,
            label = Translations.tr("gameMetricLabel", language),
            value = gameText,
            accent = gameColor
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
    ) {
        val ramColor = if (liveStats.latestRamPct >= 90f) AppColors.red else AppColors.blue
        LiveMetricTile(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Memory,
            label = Translations.tr("ramMetricLabel", language),
            value = "${liveStats.latestRamPct.toInt()}%",
            accent = ramColor
        )

        val tempColor = when {
            liveStats.latestTempC >= 42f || liveStats.maxThermalStatus >= 2 -> AppColors.red
            liveStats.latestTempC >= 38f -> Color(0xFFD97706)
            else -> AppColors.greenDark
        }
        val tempText = if (liveStats.latestTempC > 0f) "${"%.1f".format(liveStats.latestTempC)}°C" else "--"
        LiveMetricTile(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Thermostat,
            label = Translations.tr("tempMetricLabel", language),
            value = tempText,
            accent = tempColor
        )
    }

    // Compact real CPU clock (GHz/MHz) + official Thermal Headroom card
    LiveCpuMetricCard(
        cpuAvgMhz = liveStats.latestCpuAvgMhz,
        cpuMaxMhz = liveStats.latestCpuMaxMhz,
        thermalHeadroomPct = liveStats.latestThermalHeadroomPct,
        maxThermalStatus = liveStats.maxThermalStatus,
        language = language
    )

    // Collapsible Detected Game Servers card below the live metric tiles
    DetectedServersLiveCard(
        detectedServerIps = detectedServerIps,
        captureUnavailableNote = captureUnavailableNote,
        vpnDiagnostics = vpnDiagnostics,
        language = language
    )

    // Dual-line live chart
    LiveLineChart(
        title = "${Translations.tr("gameMetricLabel", language)} vs ${Translations.tr("routerMetricLabel", language)}",
        data = liveStats.recentGame,
        secondaryData = liveStats.recentGateway,
        unit = "ms",
        lineColor = AppColors.primary,
        secondaryLineColor = AppColors.blue,
        primaryLabel = Translations.tr("gameMetricLabel", language),
        secondaryLabel = Translations.tr("routerMetricLabel", language)
    )

    // Red Stop & Generate Report button
    Button(
        onClick = onStopClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("game_lag_stop_button"),
        shape = RoundedCornerShape(AppRadius.pill),
        colors = ButtonDefaults.buttonColors(
            containerColor = AppColors.red,
            contentColor = Color.White
        )
    ) {
        Icon(
            imageVector = Icons.Default.Stop,
            contentDescription = Translations.tr("stopAndReport", language),
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = Translations.tr("stopAndReport", language),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun AnalyzingContent(
    analysisStatus: String,
    language: AppLanguage
) {
    CardContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                color = AppColors.primary,
                strokeWidth = 3.5.dp,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = Translations.tr("analyzingTitle", language),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.ink
            )
            Text(
                text = analysisStatus.ifBlank { Translations.tr("analyzingDesc", language) },
                fontSize = 12.5.sp,
                color = AppColors.inkSoft
            )
        }
    }
}

@Composable
private fun ReportReadyContent(
    report: GameLagReport,
    language: AppLanguage,
    onStartNewCheck: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val reportBitmap by produceState<Bitmap?>(initialValue = null, key1 = report.id, key2 = language) {
        value = withContext(Dispatchers.Default) {
            GameLagReportImageGenerator.generateReportBitmap(report, language)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val bmp = reportBitmap ?: GameLagReportImageGenerator.generateReportBitmap(report, language)
                    val success = context.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: false
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            if (success) {
                                if (language == AppLanguage.BN) "রিপোর্ট সফলভাবে সংরক্ষণ করা হয়েছে" else "Report saved successfully"
                            } else {
                                if (language == AppLanguage.BN) "রিপোর্ট সংরক্ষণে ত্রুটি হয়েছে" else "Failed to save report"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            if (language == AppLanguage.BN) "রিপোর্ট সংরক্ষণে ত্রুটি হয়েছে" else "Failed to save report",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    // Visual Image Report Card Preview
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(3.dp, RoundedCornerShape(AppRadius.lg), spotColor = AppColors.ink)
            .border(1.dp, AppColors.border, RoundedCornerShape(AppRadius.lg)),
        shape = RoundedCornerShape(AppRadius.lg),
        color = AppColors.surface
    ) {
        val bmp = reportBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = if (language == AppLanguage.BN) "গেম মোড রিপোর্ট ইমেজ" else "Game Mode Report Image",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(AppRadius.lg))
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = AppColors.primary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
    }

    // Detected Server IPs summary card near the report/bottleneck callout
    DetectedServersReportCard(
        detectedServerIps = report.detectedServerIps,
        language = language
    )

    // 3-Button Row matching Diagnostic Report: Save, Open, Share
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // a) "সেভ করুন" (Save PNG)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .shadow(2.dp, RoundedCornerShape(AppRadius.md), spotColor = AppColors.primary)
                .clip(RoundedCornerShape(AppRadius.md))
                .background(Brush.horizontalGradient(listOf(AppColors.gradientStart, AppColors.gradientEnd)))
                .clickable {
                    val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val safeName = report.targetName.replace(Regex("[^a-zA-Z0-9]+"), "_").trim('_').ifEmpty { "Game" }
                    createDocumentLauncher.launch("YT_Game_Report_${safeName}_${timeStamp}.png")
                }
                .testTag("game_lag_save_button")
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = if (language == AppLanguage.BN) "সেভ করুন" else "Save",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (language == AppLanguage.BN) "সেভ করুন" else "Save",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1
                )
            }
        }

        // b) "ওপেন করুন" (Open PNG)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .shadow(2.dp, RoundedCornerShape(AppRadius.md), spotColor = AppColors.primary)
                .clip(RoundedCornerShape(AppRadius.md))
                .background(AppColors.primarySoft)
                .border(1.dp, AppColors.primary.copy(alpha = 0.35f), RoundedCornerShape(AppRadius.md))
                .clickable {
                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            val bmp = reportBitmap ?: GameLagReportImageGenerator.generateReportBitmap(report, language)
                            val uri = GameLagReportImageGenerator.saveBitmapToCache(context, bmp)
                            withContext(Dispatchers.Main) {
                                val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "image/png")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                try {
                                    context.startActivity(openIntent)
                                } catch (_: Exception) {
                                    Toast.makeText(
                                        context,
                                        if (language == AppLanguage.BN) "ছবি ওপেন করার মতো কোনো অ্যাপ পাওয়া যায়নি" else "No app found to open image",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    context,
                                    if (language == AppLanguage.BN) "রিপোর্ট তৈরিতে সমস্যা হয়েছে" else "Error generating report",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                .testTag("game_lag_open_button")
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.FileOpen,
                    contentDescription = if (language == AppLanguage.BN) "ওপেন করুন" else "Open",
                    tint = AppColors.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (language == AppLanguage.BN) "ওপেন করুন" else "Open",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.primary,
                    maxLines = 1
                )
            }
        }

        // c) "শেয়ার করুন" (Share PNG)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .shadow(2.dp, RoundedCornerShape(AppRadius.md), spotColor = AppColors.green)
                .clip(RoundedCornerShape(AppRadius.md))
                .background(AppColors.greenSoft)
                .border(1.dp, AppColors.green.copy(alpha = 0.4f), RoundedCornerShape(AppRadius.md))
                .clickable {
                    coroutineScope.launch(Dispatchers.IO) {
                        try {
                            val bmp = reportBitmap ?: GameLagReportImageGenerator.generateReportBitmap(report, language)
                            val uri = GameLagReportImageGenerator.saveBitmapToCache(context, bmp)
                            withContext(Dispatchers.Main) {
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/png"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, "YT Wifi Analyzer — Game Mode Report")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                val chooser = Intent.createChooser(
                                    shareIntent,
                                    if (language == AppLanguage.BN) "শেয়ার করুন" else "Share Report"
                                )
                                try {
                                    context.startActivity(chooser)
                                } catch (_: Exception) {
                                    Toast.makeText(
                                        context,
                                        if (language == AppLanguage.BN) "শেয়ার করার মতো অ্যাপ পাওয়া যায়নি" else "No app found to share",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    context,
                                    if (language == AppLanguage.BN) "রিপোর্ট তৈরিতে সমস্যা হয়েছে" else "Error generating report",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
                .testTag("game_lag_share_button")
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = if (language == AppLanguage.BN) "শেয়ার করুন" else "Share",
                    tint = AppColors.greenDark,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (language == AppLanguage.BN) "শেয়ার করুন" else "Share",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.greenDark,
                    maxLines = 1
                )
            }
        }
    }

    OutlinedButton(
        onClick = onStartNewCheck,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("game_lag_new_check_button"),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AppColors.border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = AppColors.surface,
            contentColor = AppColors.ink
        )
    ) {
        Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = Translations.tr("startNewCheck", language),
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = Translations.tr("startNewCheck", language),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun DetectedServersLiveCard(
    detectedServerIps: List<DetectedServerIp>,
    captureUnavailableNote: String?,
    vpnDiagnostics: VpnRelayDiagnostics?,
    language: AppLanguage
) {
    val isUnavailable = captureUnavailableNote != null
    var expanded by remember(isUnavailable) { mutableStateOf(!isUnavailable) }

    val noteText = when (captureUnavailableNote) {
        "title_unavailable" -> Translations.tr("liveDetectionUnavailableNote", language)
        "permission_denied" -> Translations.tr("liveDetectionUnavailableNote", language)
        "app_not_installed" -> Translations.tr("gameAppNotInstalledNote", language)
        "custom_host" -> Translations.tr("liveDetectionUnavailableNote", language)
        else -> captureUnavailableNote ?: Translations.tr("liveDetectionUnavailableNote", language)
    }

    CardContainer(backgroundColor = AppColors.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .testTag("game_lag_detected_servers_toggle")
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.Dns,
                    contentDescription = Translations.tr("detectedGameServersTitle", language),
                    tint = if (isUnavailable) AppColors.inkMuted else AppColors.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = Translations.tr("detectedGameServersTitle", language),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isUnavailable && detectedServerIps.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(AppRadius.pill))
                            .background(AppColors.primarySoft)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${detectedServerIps.size}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.primary
                        )
                    }
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = AppColors.inkMuted,
                modifier = Modifier.size(20.dp)
            )
        }

        if (isUnavailable && !expanded) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = noteText,
                fontSize = 11.5.sp,
                color = AppColors.inkMuted,
                lineHeight = 15.sp
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isUnavailable) {
                    Text(
                        text = noteText,
                        fontSize = 12.sp,
                        color = AppColors.inkMuted,
                        lineHeight = 16.sp
                    )
                } else if (detectedServerIps.isEmpty()) {
                    Text(
                        text = Translations.tr("waitingForGameTraffic", language),
                        fontSize = 12.sp,
                        color = AppColors.inkSoft,
                        lineHeight = 16.sp
                    )
                } else {
                    GroupedDetectedServerList(
                        servers = detectedServerIps,
                        language = language,
                        maxGameRows = 6,
                        maxCdnRows = 4
                    )
                }

                if (!isUnavailable && vpnDiagnostics != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    VpnDiagnosticsStrip(diag = vpnDiagnostics)
                }
            }
        }
    }
}

@Composable
private fun VpnDiagnosticsStrip(diag: VpnRelayDiagnostics) {
    val hasError = diag.lastError.isNotBlank() || diag.tcpFail > 0L || diag.protectFailures > 0L || diag.tunDrops > 0L
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("game_lag_vpn_diag_strip"),
        shape = RoundedCornerShape(10.dp),
        color = if (hasError) AppColors.yellowSoft else AppColors.surfaceAlt,
        border = BorderStroke(
            1.dp,
            if (hasError) AppColors.yellowSoftBorder else AppColors.border
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "VPN ${diag.activePackage.ifBlank { "-" }} • DNS: ${diag.dnsServers.ifBlank { "-" }}",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.inkSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "TUN rx:${diag.tunRxPackets} tx:${diag.tunTxPackets} • TCP ${diag.tcpOk}ok/${diag.tcpFail}err • UDP ↑${diag.udpTx}/↓${diag.udpRx} • DNS ↑${diag.dnsTx}/↓${diag.dnsRx} • drop:${diag.tunDrops}",
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                color = AppColors.inkMuted,
                lineHeight = 13.sp
            )
            if (diag.protectFailures > 0L || diag.ipv4FragmentsDropped > 0L) {
                Text(
                    text = "protectFail:${diag.protectFailures} • fragDrop:${diag.ipv4FragmentsDropped}",
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFB45309)
                )
            }
            if (diag.lastError.isNotBlank()) {
                Text(
                    text = "ERR: ${diag.lastError}",
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.red,
                    lineHeight = 13.sp
                )
            }
        }
    }
}

@Composable
private fun DetectedServersReportCard(
    detectedServerIps: List<DetectedServerIp>,
    language: AppLanguage
) {
    CardContainer(backgroundColor = AppColors.surface) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Dns,
                contentDescription = Translations.tr("detectedServerIpsReportTitle", language),
                tint = AppColors.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = Translations.tr("detectedServerIpsReportTitle", language),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.ink
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (detectedServerIps.isEmpty()) {
            Text(
                text = Translations.tr("noServerIpsCaptured", language),
                fontSize = 12.sp,
                color = AppColors.inkMuted,
                lineHeight = 16.sp
            )
        } else {
            GroupedDetectedServerList(
                servers = detectedServerIps,
                language = language,
                maxGameRows = 8,
                maxCdnRows = 4
            )
        }
    }
}

@Composable
private fun GroupedDetectedServerList(
    servers: List<DetectedServerIp>,
    language: AppLanguage,
    maxGameRows: Int,
    maxCdnRows: Int
) {
    val sorted = remember(servers) { servers.sortedByDescending { it.matchServerScore() } }
    val matchServers = sorted.filter {
        val role = classifyServerFlow(it)
        role == ServerFlowRole.MATCH_UDP || role == ServerFlowRole.GAME_TCP
    }
    val cdnServers = sorted.filter { classifyServerFlow(it) == ServerFlowRole.WEB_CDN }
    var showCdn by remember { mutableStateOf(matchServers.isEmpty()) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (matchServers.isNotEmpty()) {
            Text(
                text = if (language == AppLanguage.BN) "আসল গেম / ম্যাচ সার্ভার (UDP ও কাস্টম পোর্ট)" else "Real Game / Match Servers (UDP & Game Ports)",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.greenDark
            )
            matchServers.take(maxGameRows).forEach { server ->
                DetectedServerRow(server = server)
            }
        } else if (cdnServers.isNotEmpty()) {
            Text(
                text = if (language == AppLanguage.BN) "এখনো ম্যাচ UDP পাওয়া যায়নি (নিচে শুধু CDN/Lobby)" else "No match UDP yet (only CDN/Lobby traffic below)",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFB45309)
            )
        }

        if (cdnServers.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showCdn = !showCdn }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (language == AppLanguage.BN) {
                        "অন্যান্য / CDN ট্রাফিক (Port 80/443) • ${cdnServers.size}"
                    } else {
                        "Other / CDN Traffic (Port 80/443) • ${cdnServers.size}"
                    },
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.inkMuted
                )
                Icon(
                    imageVector = if (showCdn) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = AppColors.inkMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = showCdn) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    cdnServers.take(maxCdnRows).forEach { server ->
                        DetectedServerRow(server = server)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetectedServerRow(server: DetectedServerIp) {
    val role = classifyServerFlow(server)
    val (badgeLabel, badgeBg, badgeColor) = when (role) {
        ServerFlowRole.MATCH_UDP -> Triple("MATCH", AppColors.greenSoft, AppColors.greenDark)
        ServerFlowRole.GAME_TCP -> Triple("GAME TCP", AppColors.blueSoft, AppColors.blue)
        ServerFlowRole.WEB_CDN -> Triple("CDN ${server.protocol}", AppColors.surface, AppColors.inkMuted)
    }
    val totalBytes = server.bytesSent + server.bytesReceived
    val totalPkts = server.packetsSent + server.packetsReceived

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = if (role == ServerFlowRole.MATCH_UDP) AppColors.greenSoft.copy(alpha = 0.45f) else AppColors.surfaceAlt,
        border = BorderStroke(
            width = 1.dp,
            color = if (role == ServerFlowRole.MATCH_UDP) AppColors.greenSoftBorder else AppColors.border
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeBg)
                            .border(
                                width = 0.6.dp,
                                color = if (role == ServerFlowRole.WEB_CDN) AppColors.border else badgeColor.copy(alpha = 0.25f),
                                shape = RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = badgeColor
                        )
                    }
                    Text(
                        text = "${server.ip}:${server.port}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.ink
                    )
                }
                if (totalPkts > 0L) {
                    Text(
                        text = "↑${server.packetsSent} ↓${server.packetsReceived} pkts  •  ${formatByteCount(server.bytesSent)}↑ ${formatByteCount(server.bytesReceived)}↓",
                        fontSize = 10.sp,
                        color = AppColors.inkMuted
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = formatByteCount(totalBytes),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (role == ServerFlowRole.MATCH_UDP) AppColors.greenDark else AppColors.inkSoft,
                maxLines = 1
            )
        }
    }
}

private fun formatByteCount(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> "${"%.1f".format(Locale.US, bytes / (1024.0 * 1024.0))} MB"
        bytes >= 1024L -> "${"%.1f".format(Locale.US, bytes / 1024.0)} KB"
        else -> "$bytes B"
    }
}

@Composable
private fun LiveMetricTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(AppRadius.md),
        color = AppColors.surface,
        border = BorderStroke(1.dp, AppColors.border)
    ) {
        Column(
            modifier = Modifier.padding(AppSpacing.md),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.inkSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = accent,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun LiveCpuMetricCard(
    cpuAvgMhz: Int,
    cpuMaxMhz: Int,
    thermalHeadroomPct: Int,
    maxThermalStatus: Int,
    language: AppLanguage
) {
    val hasCpu = cpuAvgMhz > 0
    val hasHeadroom = thermalHeadroomPct >= 0
    val headroomAccent = when {
        hasHeadroom && thermalHeadroomPct >= 95 -> AppColors.red
        hasHeadroom && thermalHeadroomPct >= 80 -> Color(0xFFD97706)
        !hasHeadroom && maxThermalStatus >= 2 -> AppColors.red
        !hasHeadroom && maxThermalStatus == 1 -> Color(0xFFD97706)
        else -> AppColors.greenDark
    }
    val cpuAccent = if (hasCpu) AppColors.blue else AppColors.inkSoft
    val cpuValueText = if (hasCpu) formatCpuClockMhz(cpuAvgMhz) else "N/A"
    val cpuSubText = when {
        hasCpu && cpuMaxMhz > 0 -> "Max ${formatCpuClockMhz(cpuMaxMhz)}"
        hasCpu -> "cpufreq"
        else -> if (language == AppLanguage.BN) "সিস্টেম সীমাবদ্ধ" else "cpufreq blocked"
    }
    val headroomPillText = if (hasHeadroom) {
        "${Translations.tr("headroomLabel", language)}: $thermalHeadroomPct%"
    } else {
        "Thermal L$maxThermalStatus"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("game_lag_cpu_card"),
        shape = RoundedCornerShape(AppRadius.md),
        color = AppColors.surface,
        border = BorderStroke(1.dp, AppColors.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = Translations.tr("cpuMetricLabel", language),
                    tint = cpuAccent,
                    modifier = Modifier.size(20.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = Translations.tr("cpuMetricLabel", language),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.inkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = cpuValueText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = cpuAccent,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = cpuSubText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = AppColors.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(AppRadius.pill),
                color = headroomAccent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, headroomAccent.copy(alpha = 0.30f))
            ) {
                Text(
                    text = headroomPillText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = headroomAccent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun SummaryPillarCard(
    modifier: Modifier = Modifier,
    title: String,
    primary: String,
    secondary: String
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(AppRadius.md),
        color = AppColors.surface,
        border = BorderStroke(1.dp, AppColors.border)
    ) {
        Column(
            modifier = Modifier.padding(AppSpacing.md),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = primary,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = AppColors.ink,
                maxLines = 1
            )
            Text(
                text = secondary,
                fontSize = 10.5.sp,
                color = AppColors.inkSoft,
                maxLines = 2,
                lineHeight = 13.sp
            )
        }
    }
}

@Composable
private fun GameLogoBadge(
    preset: com.example.gamelag.GameServerPreset,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val fallbackCode = when {
        preset.id.startsWith("freefire") -> "FF"
        preset.id.startsWith("pubg") -> "PG"
        preset.id.startsWith("codm") -> "CD"
        preset.id.startsWith("valorant") -> "V"
        preset.id.startsWith("efootball") -> "eF"
        preset.id.startsWith("coc") -> "CoC"
        preset.id.startsWith("whatsapp") -> "WA"
        preset.id.startsWith("messenger") -> "MS"
        else -> preset.name.take(2).uppercase()
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(7.dp))
            .background(AppColors.surface)
            .border(0.8.dp, AppColors.border, RoundedCornerShape(7.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (preset.logoUrl.isNotBlank()) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(preset.logoUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = "${preset.name} logo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { GameMonogramFallback(code = fallbackCode) },
                error = { GameMonogramFallback(code = fallbackCode) }
            )
        } else {
            GameMonogramFallback(code = fallbackCode)
        }
    }
}

@Composable
private fun GameMonogramFallback(code: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.primarySoft),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = code,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = AppColors.primary,
            maxLines = 1
        )
    }
}

@Composable
private fun SmallInfoBadge(
    icon: ImageVector,
    text: String,
    tint: Color,
    bg: Color
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(AppRadius.pill))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = text,
            tint = tint,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = tint
        )
    }
}

private fun verdictPalette(verdict: GameLagVerdict): Triple<Color, Color, Color> {
    return when (verdict) {
        GameLagVerdict.HEALTHY -> Triple(AppColors.greenDark, AppColors.greenSoft, AppColors.greenSoftBorder)
        GameLagVerdict.ROUTER_WIFI_ISSUE -> Triple(AppColors.primary, AppColors.primarySoft, AppColors.primarySoftBorder)
        GameLagVerdict.ISP_UPSTREAM_ISSUE -> Triple(AppColors.red, AppColors.redSoft, AppColors.redSoftBorder)
        GameLagVerdict.GAME_SERVER_ISSUE -> Triple(Color(0xFFB45309), AppColors.yellowSoft, AppColors.yellowSoftBorder)
        GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> Triple(AppColors.purple, AppColors.purpleSoft, AppColors.purpleSoftBorder)
        GameLagVerdict.MULTI_CAUSE -> Triple(AppColors.red, AppColors.redSoft, AppColors.redSoftBorder)
    }
}

private fun verdictTitle(verdict: GameLagVerdict, lang: AppLanguage): String {
    return when (verdict) {
        GameLagVerdict.HEALTHY -> Translations.tr("verdictHealthyTitle", lang)
        GameLagVerdict.ROUTER_WIFI_ISSUE -> Translations.tr("verdictRouterTitle", lang)
        GameLagVerdict.ISP_UPSTREAM_ISSUE -> Translations.tr("verdictIspTitle", lang)
        GameLagVerdict.GAME_SERVER_ISSUE -> Translations.tr("verdictGameServerTitle", lang)
        GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> Translations.tr("verdictPhoneTitle", lang)
        GameLagVerdict.MULTI_CAUSE -> Translations.tr("verdictMultiTitle", lang)
    }
}

private fun verdictTip(verdict: GameLagVerdict, lang: AppLanguage): String {
    return when (verdict) {
        GameLagVerdict.HEALTHY -> Translations.tr("tipHealthy", lang)
        GameLagVerdict.ROUTER_WIFI_ISSUE -> Translations.tr("tipRouter", lang)
        GameLagVerdict.ISP_UPSTREAM_ISSUE -> Translations.tr("tipIsp", lang)
        GameLagVerdict.GAME_SERVER_ISSUE -> Translations.tr("tipGameServer", lang)
        GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> Translations.tr("tipPhone", lang)
        GameLagVerdict.MULTI_CAUSE -> Translations.tr("tipMulti", lang)
    }
}

private fun checkIgnoringBatteryOptimizations(context: android.content.Context): Boolean {
    return try {
        val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    } catch (_: Exception) {
        true
    }
}

private fun manufacturerBatteryTip(lang: AppLanguage): String {
    val maker = Build.MANUFACTURER.lowercase()
    return when {
        "samsung" in maker -> if (lang == AppLanguage.BN) {
            "Samsung: Battery → Unrestricted বেছে নিন।"
        } else {
            "Samsung One UI: Set app Battery usage to Unrestricted."
        }
        "xiaomi" in maker || "redmi" in maker || "poco" in maker -> if (lang == AppLanguage.BN) {
            "Xiaomi/HyperOS: Battery saver → No restrictions দিন।"
        } else {
            "Xiaomi/HyperOS: Set Battery saver to No restrictions."
        }
        "oppo" in maker || "realme" in maker || "oneplus" in maker -> if (lang == AppLanguage.BN) {
            "Oppo/ColorOS: Allow background activity চালু করুন।"
        } else {
            "Oppo/ColorOS: Enable Allow background activity."
        }
        "vivo" in maker || "iqoo" in maker -> if (lang == AppLanguage.BN) {
            "Vivo: Background power usage → High করুন।"
        } else {
            "Vivo: Allow high background power usage."
        }
        else -> if (lang == AppLanguage.BN) {
            "সেটিংস থেকে এই অ্যাপের ব্যাটারি অপ্টিমাইজেশন বন্ধ করুন।"
        } else {
            "Allow unrestricted background battery use for accurate sessions."
        }
    }
}

@Composable
private fun GameCaptureDebugLogDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lines by GameCaptureDebugLog.lines.collectAsState()
    val yamlConfig by GameCaptureDebugLog.yamlConfig.collectAsState()
    val nativeEngineLog by GameCaptureDebugLog.nativeEngineLog.collectAsState()
    val lastStackTrace by GameCaptureDebugLog.lastExceptionStackTrace.collectAsState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = AppColors.bg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = AppSpacing.md, vertical = AppSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.BugReport,
                            contentDescription = "Debug Logs",
                            tint = AppColors.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "Debug Logs",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.ink
                            )
                            Text(
                                text = "${lines.size} log lines • hev-socks5-tunnel",
                                fontSize = 11.sp,
                                color = AppColors.inkMuted
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { GameCaptureDebugLog.clear() },
                            modifier = Modifier.testTag("debug_logs_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Clear logs",
                                tint = AppColors.inkSoft,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Button(
                            onClick = {
                                val combined = GameCaptureDebugLog.buildCopyAllText()
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("GameCapture Debug Logs", combined))
                                Toast.makeText(context, "Copied all debug logs", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("debug_logs_copy_all_button"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(AppRadius.pill),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AppColors.primary,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Copy All",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("debug_logs_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close debug logs",
                                tint = AppColors.ink
                            )
                        }
                    }
                }

                // Scrollable monospace sections
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DebugMonoSection(
                        title = "Rolling Logs (newest first, ${lines.size})",
                        content = if (lines.isEmpty()) "(no log lines yet — start monitoring first)" else lines.joinToString("\n"),
                        maxHeightDp = 240
                    )
                    DebugMonoSection(
                        title = "hev-socks5-tunnel YAML Config",
                        content = yamlConfig.ifBlank { "(no YAML config captured yet)" },
                        maxHeightDp = 200
                    )
                    DebugMonoSection(
                        title = "Native hev-socks5-tunnel Log (hev_native.log)",
                        content = nativeEngineLog.ifBlank { "(empty — no native log lines yet)" },
                        maxHeightDp = 180
                    )
                    if (lastStackTrace.isNotBlank()) {
                        DebugMonoSection(
                            title = "Last Exception Stack Trace",
                            content = lastStackTrace,
                            maxHeightDp = 220,
                            borderColor = AppColors.red
                        )
                    } else {
                        DebugMonoSection(
                            title = "Last Exception Stack Trace",
                            content = "(no exception captured)",
                            maxHeightDp = 80
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DebugMonoSection(
    title: String,
    content: String,
    maxHeightDp: Int,
    borderColor: Color = AppColors.border
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppRadius.md),
        color = AppColors.surface,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.ink
            )
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp, max = maxHeightDp.dp),
                shape = RoundedCornerShape(8.dp),
                color = AppColors.surfaceAlt
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(8.dp)
                ) {
                    Text(
                        text = content,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        color = AppColors.inkSoft
                    )
                }
            }
        }
    }
}

