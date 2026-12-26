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
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.gamelag.GameLagDiagnosisEngine
import com.example.gamelag.GameLagLiveStats
import com.example.gamelag.GameLagPhase
import com.example.gamelag.GameLagReport
import com.example.gamelag.GameLagReportImageGenerator
import com.example.gamelag.GameLagVerdict
import com.example.gamelag.PrimitiveTelemetryRingBuffer
import com.example.gamelag.defaultGameServerPresets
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
    language: AppLanguage,
    onStartMonitoring: (targetName: String, targetHost: String) -> Unit,
    onStopMonitoring: () -> Unit,
    onResetToIdle: () -> Unit,
    onViewSavedReport: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val presets = remember { defaultGameServerPresets() }
    var selectedPresetId by remember { mutableStateOf(presets.first().id) }
    var customHost by remember { mutableStateOf("") }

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
    val effectiveHost = customHost.trim().ifEmpty { activePreset.host }
    val effectiveName = if (customHost.trim().isNotEmpty()) {
        customHost.trim().substringBefore("/").take(22)
    } else {
        activePreset.name
    }

    // Request POST_NOTIFICATIONS on Android 13+, never blocking start if denied
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onStartMonitoring(effectiveName, effectiveHost)
    }

    val launchStartFlow = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                onStartMonitoring(effectiveName, effectiveHost)
            } else {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            onStartMonitoring(effectiveName, effectiveHost)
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
                onViewSavedReport = onViewSavedReport
            )

            GameLagPhase.MONITORING -> MonitoringContent(
                liveStats = liveStats,
                language = language,
                onStopClick = onStopMonitoring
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
}

@Composable
private fun IdleContent(
    presets: List<com.example.gamelag.GameServerPreset>,
    selectedPresetId: String,
    onSelectPreset: (String) -> Unit,
    customHost: String,
    onCustomHostChange: (String) -> Unit,
    isIgnoringBatteryOpt: Boolean,
    lastSavedReport: GameLagReport?,
    language: AppLanguage,
    onOpenBatterySettings: () -> Unit,
    onStartClick: () -> Unit,
    onViewSavedReport: () -> Unit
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(AppRadius.pill))
                                    .background(vSoft)
                                    .border(1.dp, vBorder, RoundedCornerShape(AppRadius.pill))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = verdictTitle(lastSavedReport.verdict, language),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = vColor
                                )
                            }
                            Text(
                                text = GameLagDiagnosisEngine.formatDuration(lastSavedReport.durationSeconds),
                                fontSize = 11.sp,
                                color = AppColors.inkMuted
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
    language: AppLanguage,
    onStopClick: () -> Unit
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

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = Translations.tr("minimizeAndPlayHint", language),
            fontSize = 12.sp,
            color = AppColors.inkSoft,
            lineHeight = 16.sp
        )

        if (liveStats.isTcpFallback || liveStats.latestWifiRssiDbm != PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
