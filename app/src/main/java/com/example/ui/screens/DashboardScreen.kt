package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SignalWifiOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.example.data.RouterBrandDetector
import com.example.localization.AppLanguage
import com.example.localization.Translations
import com.example.model.GlobalThresholds
import com.example.model.PingMetrics
import com.example.model.RouterBrandInfo
import com.example.model.WifiInfoData
import com.example.ui.components.CardContainer
import com.example.ui.components.LiveLineChart
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SignalGauge
import com.example.ui.components.VerdictBadge
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.AppSpacing

@Composable
fun DashboardScreen(
    wifiInfo: WifiInfoData,
    pingMetrics: PingMetrics,
    thresholds: GlobalThresholds,
    language: AppLanguage,
    onRefresh: () -> Unit,
    onNavigateToDiagnostic: () -> Unit = {},
    wifiNotConnected: Boolean = false,
    onResetWifiNotConnected: () -> Unit = {},
    isWifiConnected: Boolean = wifiInfo.isConnected
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(wifiNotConnected) {
        if (wifiNotConnected) {
            Toast.makeText(context, "ওয়াইফাই কানেক্ট নেই!", Toast.LENGTH_SHORT).show()
            onResetWifiNotConnected()
        }
    }

    // 1. Initial State Check: Initialize actively with system permission state.
    // If true on launch, the banner will never render.
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // 2. Reactive Update: Observe lifecycle ON_RESUME so that if permission is granted
    // at startup or via system settings, the banner hides immediately.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasLocationPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Also update if wifiInfo refreshes following an external permission grant
    LaunchedEffect(wifiInfo) {
        hasLocationPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    val permissionsToRequest = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }.toTypedArray()
    }

    // 2. Reactive Update: Immediately update state when user grants permission via the button
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionsMap ->
        val isGranted = permissionsMap[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
        hasLocationPermission = isGranted
        if (isGranted) {
            onRefresh()
        }
    }

    // Aggressive Real-Time WiFi RSSI (dBm) State & History
    val wifiManager = remember {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }
    var currentDbm by remember(wifiInfo.rssiDbm, isWifiConnected) {
        mutableIntStateOf(if (isWifiConnected) wifiInfo.rssiDbm else -127)
    }
    val dbmHistory = remember {
        mutableStateListOf<Double>().apply {
            if (isWifiConnected) {
                if (pingMetrics.dbmHistory.isNotEmpty()) {
                    addAll(pingMetrics.dbmHistory.map { it.toDouble() })
                } else {
                    repeat(15) { add(wifiInfo.rssiDbm.toDouble()) }
                }
            }
        }
    }

    // Lifecycle-Aware Aggressive Polling Loop (200ms delay ~ 5 times/sec)
    // Only poll when isWifiConnected == true; clear history and pause when disconnected
    LaunchedEffect(lifecycleOwner, isWifiConnected) {
        if (!isWifiConnected) {
            dbmHistory.clear()
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val rawRssi = try {
                    @Suppress("DEPRECATION")
                    wifiManager?.connectionInfo?.rssi
                } catch (e: Exception) {
                    null
                }

                val validRssi = if (rawRssi != null && rawRssi != 0 && rawRssi != -127) {
                    rawRssi
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                    (caps?.transportInfo as? android.net.wifi.WifiInfo)?.rssi?.takeIf { it != 0 && it != -127 }
                } else {
                    null
                }

                if (validRssi != null) {
                    currentDbm = validRssi
                    dbmHistory.add(validRssi.toDouble())
                    if (dbmHistory.size > 20) {
                        dbmHistory.removeAt(0)
                    }
                }
                delay(200L)
            }
        }
    }

    val displayDbm = if (currentDbm != 0 && currentDbm != -127) currentDbm else wifiInfo.rssiDbm

    // Auto-detect router brand & model on Wi-Fi connection / gateway change
    var routerBrandInfo by remember { mutableStateOf(RouterBrandInfo()) }
    var brandRefreshNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(isWifiConnected, wifiInfo.gatewayIp, wifiInfo.bssid, brandRefreshNonce) {
        if (!isWifiConnected) {
            routerBrandInfo = RouterBrandInfo()
            return@LaunchedEffect
        }
        routerBrandInfo = routerBrandInfo.copy(isDetecting = true)
        routerBrandInfo = RouterBrandDetector.detect(
            gatewayIp = wifiInfo.gatewayIp,
            bssid = wifiInfo.bssid,
            forceRefresh = brandRefreshNonce > 0
        )
    }

    // Dynamic Overall Status & Color mapping based on real-time dBm threshold rules:
    // 1. Excellent: >= -50 dBm -> Green (#10B981)
    // 2. Fair / Moderate: between -50 dBm and -65 dBm -> Amber / Orange (#F59E0B)
    // 3. Weak / Poor: < -65 dBm -> Red (#EF4444)
    val (statusTitle, statusColor, statusLevel) = when {
        displayDbm >= -50 -> Triple(
            if (language == AppLanguage.BN) "সার্বিক অবস্থা: চমৎকার" else "Overall Status: Excellent",
            Color(0xFF10B981),
            "green"
        )
        displayDbm >= -65 -> Triple(
            if (language == AppLanguage.BN) "সার্বিক অবস্থা: মোটামুটি ভালো" else "Overall Status: Fair",
            Color(0xFFF59E0B),
            "yellow"
        )
        else -> Triple(
            if (language == AppLanguage.BN) "সার্বিক অবস্থা: দুর্বল" else "Overall Status: Weak",
            Color(0xFFEF4444),
            "red"
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = AppSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.md),
        contentPadding = PaddingValues(top = AppSpacing.md, bottom = 100.dp)
    ) {
        // Location permission notice if needed
        if (!hasLocationPermission) {
            item {
                Surface(
                    color = AppColors.yellowSoft,
                    shape = RoundedCornerShape(AppRadius.md),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AppColors.yellowSoftBorder, RoundedCornerShape(AppRadius.md))
                ) {
                    Row(
                        modifier = Modifier.padding(AppSpacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.md)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = AppColors.yellow,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = Translations.tr("locationPermissionRequired", language),
                                fontSize = 12.sp,
                                color = AppColors.ink,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(AppRadius.pill))
                                .background(AppColors.primary)
                                .clickable { permissionLauncher.launch(permissionsToRequest) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = Translations.tr("grantPermission", language),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.white
                            )
                        }
                    }
                }
            }
        }

        // 1. Signal Gauge & Verdict Section with Diagnostic Shortcut
        item {
            CardContainer {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isWifiConnected) {
                        SignalGauge(
                            dbm = displayDbm,
                            label = Translations.tr("signalStrength", language)
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        VerdictBadge(
                            title = statusTitle,
                            scoreText = "$displayDbm dBm • ${"%.1f".format(pingMetrics.currentPingMs)} ms",
                            level = statusLevel,
                            customColor = statusColor
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                    } else {
                        // Neutral placeholder message when WiFi is disconnected
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = AppSpacing.lg),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(AppColors.border.copy(alpha = 0.5f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.WifiOff,
                                    contentDescription = null,
                                    tint = AppColors.inkMuted,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = Translations.tr("wifiNotConnectedSignalUnavailable", language),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.inkMuted,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    // Keep "ডায়াগনস্টিক করুন" button visible but disabled (greyed out) with a short explanation if tapped while disconnected
                    PrimaryButton(
                        text = Translations.tr("runDiagnosticShortcut", language),
                        onClick = onNavigateToDiagnostic,
                        enabled = isWifiConnected,
                        disabledClick = {
                            Toast.makeText(
                                context,
                                Translations.tr("connectWifiFirst", language),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 2. Connected WiFi Details Card
        item {
            CardContainer {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (isWifiConnected) AppColors.primarySoft else AppColors.border.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isWifiConnected) Icons.Default.Router else Icons.Default.WifiOff,
                            contentDescription = null,
                            tint = if (isWifiConnected) AppColors.primary else AppColors.inkMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = Translations.tr("connectedWifi", language),
                            fontSize = 11.sp,
                            color = AppColors.inkMuted,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (isWifiConnected) wifiInfo.ssid else (if (language == AppLanguage.BN) "সংযুক্ত নেই" else "Not Connected"),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isWifiConnected) AppColors.ink else AppColors.inkMuted
                        )
                    }
                    if (isWifiConnected) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(AppColors.greenSoft)
                                .border(1.dp, AppColors.greenSoftBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = wifiInfo.band,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppColors.green
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Network details grid
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricChip(
                        label = Translations.tr("linkSpeed", language),
                        value = if (isWifiConnected) "${wifiInfo.linkSpeedMbps} Mbps" else "—"
                    )
                    MetricChip(
                        label = Translations.tr("frequency", language),
                        value = if (isWifiConnected) "${wifiInfo.frequencyMhz} MHz" else "—"
                    )
                    MetricChip(
                        label = Translations.tr("localGateway", language),
                        value = if (isWifiConnected) wifiInfo.gatewayIp else "—"
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricChip(
                        label = Translations.tr("ipAddress", language),
                        value = if (isWifiConnected) wifiInfo.ipAddress else "—"
                    )
                    MetricChip(
                        label = "BSSID",
                        value = if (isWifiConnected) wifiInfo.bssid else "—"
                    )
                    MetricChip(
                        label = Translations.tr("signalStrength", language),
                        value = if (isWifiConnected) "$displayDbm dBm" else "—"
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = AppColors.border.copy(alpha = 0.7f), thickness = 1.dp)
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = Translations.tr("routerBrand", language),
                            fontSize = 11.sp,
                            color = AppColors.inkMuted,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = when {
                                !isWifiConnected -> "—"
                                routerBrandInfo.isDetecting -> Translations.tr("detecting", language)
                                routerBrandInfo.isDetected -> routerBrandInfo.displayText()
                                else -> Translations.tr("unknownBrand", language)
                            },
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isWifiConnected && routerBrandInfo.isDetected) AppColors.ink else AppColors.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("dashboard_router_brand_text")
                        )
                    }
                    if (isWifiConnected) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!routerBrandInfo.isDetecting && routerBrandInfo.isDetected && routerBrandInfo.method != "NONE") {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(AppColors.primarySoft)
                                        .border(1.dp, AppColors.primarySoftBorder, RoundedCornerShape(999.dp))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = routerBrandInfo.method,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppColors.primary
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    if (!routerBrandInfo.isDetecting) {
                                        brandRefreshNonce++
                                    }
                                },
                                modifier = Modifier.testTag("dashboard_detect_router_brand_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = Translations.tr("routerBrand", language),
                                    tint = AppColors.inkSoft,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Live Metrics Row (Ping, Jitter, Packet Loss)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
            ) {
                val pingLatency = pingMetrics.currentPingMs
                val pingColor = when {
                    !isWifiConnected -> AppColors.inkMuted
                    pingLatency <= 30.0 -> Color(0xFF10B981) // Green
                    pingLatency <= 80.0 -> Color(0xFFF59E0B) // Amber/Orange
                    else -> Color(0xFFEF4444)                // Red
                }
                MetricMiniCard(
                    title = Translations.tr("ping", language),
                    value = if (isWifiConnected) "%.1f".format(pingLatency) else "—",
                    unit = if (isWifiConnected) Translations.tr("ms", language) else "",
                    status = if (isWifiConnected) (if (pingLatency <= 30.0) "green" else if (pingLatency <= 80.0) "yellow" else "red") else "grey",
                    valueColor = pingColor,
                    enabled = isWifiConnected,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniCard(
                    title = Translations.tr("jitter", language),
                    value = if (isWifiConnected) "%.1f".format(pingMetrics.jitterMs) else "—",
                    unit = if (isWifiConnected) Translations.tr("ms", language) else "",
                    status = if (isWifiConnected) (if (pingMetrics.jitterMs <= thresholds.jitterGoodMax) "green" else if (pingMetrics.jitterMs <= thresholds.jitterFairMax) "yellow" else "red") else "grey",
                    enabled = isWifiConnected,
                    modifier = Modifier.weight(1f)
                )
                MetricMiniCard(
                    title = Translations.tr("packetLoss", language),
                    value = if (isWifiConnected) "%.1f".format(pingMetrics.packetLossPercent) else "—",
                    unit = if (isWifiConnected) "%" else "",
                    status = if (isWifiConnected) (if (pingMetrics.packetLossPercent <= thresholds.packetLossGoodMax) "green" else "red") else "grey",
                    enabled = isWifiConnected,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 4. Live Line Chart (Ping & dBm History)
        item {
            if (isWifiConnected && pingMetrics.pingHistory.isNotEmpty()) {
                LiveLineChart(
                    title = "${Translations.tr("ping", language)} ${Translations.tr("history", language)}",
                    data = pingMetrics.pingHistory,
                    unit = Translations.tr("ms", language),
                    lineColor = AppColors.primary
                )
            } else {
                EmptyChartCard(
                    title = "${Translations.tr("ping", language)} ${Translations.tr("history", language)}",
                    emptyMessage = Translations.tr("connectWifiForData", language)
                )
            }
        }

        item {
            if (isWifiConnected && dbmHistory.isNotEmpty()) {
                LiveLineChart(
                    title = "${Translations.tr("signalStrength", language)} ${Translations.tr("history", language)}",
                    data = dbmHistory,
                    unit = "dBm",
                    lineColor = statusColor
                )
            } else {
                EmptyChartCard(
                    title = "${Translations.tr("signalStrength", language)} ${Translations.tr("history", language)}",
                    emptyMessage = Translations.tr("connectWifiForData", language)
                )
            }
        }
    }
}

@Composable
private fun EmptyChartCard(
    title: String,
    emptyMessage: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AppRadius.md))
            .background(AppColors.surface)
            .border(1.dp, AppColors.border, RoundedCornerShape(AppRadius.md))
            .padding(AppSpacing.md)
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.ink
        )
        Spacer(modifier = Modifier.height(16.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(90.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.SignalWifiOff,
                contentDescription = null,
                tint = AppColors.inkMuted,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = emptyMessage,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = AppColors.inkMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Column {
        Text(text = label, fontSize = 11.sp, color = AppColors.inkMuted, fontWeight = FontWeight.Medium)
        Text(text = value, fontSize = 13.sp, color = AppColors.ink, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MetricMiniCard(
    title: String,
    value: String,
    unit: String,
    status: String,
    modifier: Modifier = Modifier,
    valueColor: Color? = null,
    enabled: Boolean = true
) {
    val levelColor = when {
        !enabled || status == "grey" -> AppColors.inkMuted.copy(alpha = 0.4f)
        status == "green" -> AppColors.green
        status == "yellow" -> AppColors.yellow
        else -> AppColors.red
    }

    Surface(
        shape = RoundedCornerShape(AppRadius.md),
        color = if (enabled) AppColors.surface else AppColors.surface.copy(alpha = 0.5f),
        modifier = modifier
            .border(1.dp, if (enabled) AppColors.border else AppColors.border.copy(alpha = 0.5f), RoundedCornerShape(AppRadius.md))
    ) {
        Column(
            modifier = Modifier.padding(AppSpacing.md),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(levelColor)
                )
                Text(
                    text = title,
                    fontSize = 11.sp,
                    color = if (enabled) AppColors.inkMuted else AppColors.inkMuted.copy(alpha = 0.5f),
                    fontWeight = FontWeight.Medium
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (enabled) (valueColor ?: AppColors.ink) else AppColors.inkMuted
                )
                if (unit.isNotBlank()) {
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = unit,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (enabled) AppColors.inkSoft else AppColors.inkMuted.copy(alpha = 0.5f),
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }
        }
    }
}
