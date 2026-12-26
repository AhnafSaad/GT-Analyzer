package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.localization.AppLanguage
import com.example.localization.Translations
import com.example.model.NearbyWifiNetwork
import com.example.model.RoomMeasurement
import com.example.model.WifiInfoData
import com.example.ui.components.CardContainer
import com.example.ui.components.PrimaryButton
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.AppSpacing

private enum class HeatmapSubTab(val key: String) {
    MY_SIGNAL("mySignalSubTab"),
    NEIGHBOURS("neighboursSubTab")
}

@Composable
fun NearbyNetworksScreen(
    networks: List<NearbyWifiNetwork>,
    isScanning: Boolean,
    language: AppLanguage,
    onScan: () -> Unit,
    roomMeasurements: List<RoomMeasurement> = emptyList(),
    isMeasuringRoom: Boolean = false,
    roomMeasureProgress: Float = 0f,
    roomMeasureErrorKey: String? = null,
    onMeasureRoom: (String) -> Unit = {},
    onDeleteRoom: (String) -> Unit = {},
    onClearRooms: () -> Unit = {},
    onDismissRoomError: () -> Unit = {},
    wifiInfo: WifiInfoData = WifiInfoData()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var selectedSubTab by remember { mutableStateOf(HeatmapSubTab.MY_SIGNAL) }

    // 1. Initial State Check: Initialize actively with system permission state.
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // 2. Reactive Update: Observe lifecycle ON_RESUME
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
        if (isGranted) onScan()
    }

    val permissionsToRequest = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }.toTypedArray()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Segmented Pill Control ("My Signal" default / "Neighbours")
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.lg, vertical = AppSpacing.sm),
            shape = RoundedCornerShape(AppRadius.xl),
            color = AppColors.surface,
            tonalElevation = 2.dp,
            shadowElevation = 4.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeatmapSubTab.values().forEach { subTab ->
                    val isSelected = selectedSubTab == subTab
                    val bgColor by animateColorAsState(
                        targetValue = if (isSelected) AppColors.primary else Color.Transparent,
                        label = "heatmapSubTabBg"
                    )
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) AppColors.white else AppColors.inkSoft,
                        label = "heatmapSubTabText"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(AppRadius.pill))
                            .background(bgColor)
                            .clickable { selectedSubTab = subTab }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag(
                                if (subTab == HeatmapSubTab.MY_SIGNAL) "heatmap_tab_my_signal"
                                else "heatmap_tab_neighbours"
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = Translations.tr(subTab.key, language),
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        when (selectedSubTab) {
            HeatmapSubTab.MY_SIGNAL -> {
                MySignalContent(
                    wifiInfo = wifiInfo,
                    nearbyNetworks = networks,
                    measurements = roomMeasurements,
                    isMeasuring = isMeasuringRoom,
                    measureProgress = roomMeasureProgress,
                    measureErrorKey = roomMeasureErrorKey,
                    hasLocationPermission = hasLocationPermission,
                    language = language,
                    onRequestPermission = { permissionLauncher.launch(permissionsToRequest) },
                    onMeasureRoom = onMeasureRoom,
                    onDeleteRoom = onDeleteRoom,
                    onClearAll = onClearRooms,
                    onDismissError = onDismissRoomError
                )
            }

            HeatmapSubTab.NEIGHBOURS -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = AppSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.md),
                    contentPadding = PaddingValues(top = AppSpacing.xs, bottom = 100.dp)
                ) {
                    // Location Permission Banner if not granted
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
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(AppRadius.pill))
                                .background(AppColors.primary)
                                .clickable { permissionLauncher.launch(permissionsToRequest) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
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

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = Translations.tr("nearby", language),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.ink
                    )
                    Text(
                        text = if (language == AppLanguage.BN) {
                            "${networks.size}${Translations.tr("networksDiscovered", language)}"
                        } else {
                            "${networks.size} ${Translations.tr("networksDiscovered", language)}"
                        },
                        fontSize = 12.sp,
                        color = AppColors.inkMuted
                    )
                }

                Surface(
                    onClick = {
                        if (!hasLocationPermission) {
                            permissionLauncher.launch(permissionsToRequest)
                        } else if (!isScanning) {
                            onScan()
                        }
                    },
                    enabled = !isScanning,
                    shape = RoundedCornerShape(AppRadius.pill),
                    color = AppColors.greenSoft,
                    border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.greenSoftBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("scan_nearby_networks_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = AppColors.greenDark,
                                strokeWidth = 2.dp
                            )
                        }
                        Text(
                            text = if (isScanning) Translations.tr("scanning", language) else Translations.tr("scanNetworks", language),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.greenDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (networks.isEmpty() && !isScanning) {
            item {
                CardContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = AppSpacing.xxl),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Wifi,
                            contentDescription = null,
                            tint = AppColors.inkMuted,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(AppSpacing.sm))
                        Text(
                            text = Translations.tr("noNetworksFound", language),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.inkSoft
                        )
                    }
                }
            }
        }

        items(networks, key = { it.bssid + it.ssid }) { network ->
            NearbyNetworkItem(network = network)
        }
                }
            }
        }
    }
}

@Composable
private fun NearbyNetworkItem(network: NearbyWifiNetwork) {
    val barColor = when (network.signalBars) {
        4 -> AppColors.green
        3 -> AppColors.green
        2 -> AppColors.yellow
        else -> AppColors.red
    }

    CardContainer {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.md),
                modifier = Modifier.weight(1f)
            ) {
                // Signal Bars indicator (1 to 4 bars)
                SignalBarsIndicator(bars = network.signalBars, activeColor = barColor)

                Column {
                    Text(
                        text = network.ssid,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.ink
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = network.bssid,
                            fontSize = 11.sp,
                            color = AppColors.inkMuted,
                            fontWeight = FontWeight.Medium
                        )
                        Box(modifier = Modifier.size(3.dp).clip(CircleShape).background(AppColors.border))
                        Text(
                            text = "${network.frequencyMhz} MHz",
                            fontSize = 11.sp,
                            color = AppColors.inkSoft,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (network.capabilities == "Open") Icons.Default.LockOpen else Icons.Default.Lock,
                        contentDescription = null,
                        tint = if (network.capabilities == "Open") AppColors.inkMuted else AppColors.inkSoft,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = network.capabilities,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.inkSoft
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(AppColors.primarySoft)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = network.band,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.primary
                        )
                    }

                    Text(
                        text = "${network.rssiDbm} dBm",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = barColor
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalBarsIndicator(bars: Int, activeColor: Color) {
    Row(
        modifier = Modifier
            .width(24.dp)
            .height(24.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        val barHeights = listOf(6.dp, 10.dp, 15.dp, 20.dp)
        for (i in 0 until 4) {
            val isActive = i < bars
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(barHeights[i])
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (isActive) activeColor else AppColors.border)
            )
        }
    }
}
