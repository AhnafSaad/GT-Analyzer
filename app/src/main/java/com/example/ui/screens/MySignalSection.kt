package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlin.math.roundToInt

@Composable
fun MySignalContent(
    wifiInfo: WifiInfoData,
    nearbyNetworks: List<NearbyWifiNetwork>,
    measurements: List<RoomMeasurement>,
    isMeasuring: Boolean,
    measureProgress: Float,
    measureErrorKey: String?,
    hasLocationPermission: Boolean,
    language: AppLanguage,
    onRequestPermission: () -> Unit,
    onMeasureRoom: (String) -> Unit,
    onDeleteRoom: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismissError: () -> Unit
) {
    var selectedPlaceSize by remember { mutableStateOf(PlaceSize.MEDIUM) }
    var customRouterPos by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var customRouterFloor by remember { mutableIntStateOf(0) }

    val summary = remember(wifiInfo, nearbyNetworks) {
        computeScanSummary(wifiInfo, nearbyNetworks)
    }

    val anchorRssi = remember(wifiInfo) {
        if (wifiInfo.isConnected && wifiInfo.rssiDbm in -120..-1) wifiInfo.rssiDbm else -48
    }

    val floorPlanSpec = remember(selectedPlaceSize, anchorRssi, measurements, language, customRouterPos, customRouterFloor) {
        buildFloorPlan(
            size = selectedPlaceSize,
            anchorRssiDbm = anchorRssi,
            measurements = measurements,
            roomLabelLookup = { key -> Translations.tr(key, language) },
            customRouterPos = customRouterPos,
            customRouterFloor = customRouterFloor
        )
    }

    var selectedRoomId by remember { mutableStateOf("bedroom") }
    LaunchedEffect(selectedPlaceSize) {
        customRouterPos = null
        customRouterFloor = 0
        if (floorPlanSpec.rooms.none { it.id == selectedRoomId }) {
            selectedRoomId = floorPlanSpec.rooms.firstOrNull()?.id ?: "living"
        }
    }

    val selectedRoom = floorPlanSpec.rooms.firstOrNull { it.id == selectedRoomId }
        ?: floorPlanSpec.rooms.first()
    val verdict = remember(floorPlanSpec) { computeVerdict(floorPlanSpec) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = AppSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.md),
        contentPadding = PaddingValues(top = AppSpacing.xs, bottom = 110.dp)
    ) {
        // Location permission banner if not granted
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
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = Translations.tr("roomMeasurePermissionRequired", language),
                            fontSize = 12.sp,
                            color = AppColors.ink,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(AppRadius.pill))
                                .background(AppColors.primary)
                                .clickable(onClick = onRequestPermission)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("my_signal_grant_permission_button"),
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

        // 1. Section header + optional Reset button
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = Translations.tr("howBigIsThePlace", language),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink
                )
                if (measurements.isNotEmpty() && !isMeasuring) {
                    TextButton(
                        onClick = onClearAll,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("clear_all_rooms_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = AppColors.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(
                            text = Translations.tr("resetMap", language),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.primary
                        )
                    }
                }
            }
        }

        // 2. Interactive 3D Isometric Floor-Plan Heatmap + Attached Verdict Banner
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 4.dp,
                        shape = RoundedCornerShape(AppRadius.xl),
                        spotColor = AppColors.ink
                    )
                    .border(1.dp, AppColors.border, RoundedCornerShape(AppRadius.xl)),
                shape = RoundedCornerShape(AppRadius.xl),
                color = AppColors.surface
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(292.dp)
                            .clip(RoundedCornerShape(topStart = AppRadius.xl, topEnd = AppRadius.xl))
                    ) {
                        IsometricFloorPlanStage(
                            spec = floorPlanSpec,
                            anchorRssiDbm = anchorRssi,
                            selectedRoomId = selectedRoom.id,
                            isMeasuring = isMeasuring,
                            language = language,
                            hasCustomRouterPos = customRouterPos != null || customRouterFloor != 0,
                            onRoomSelected = { room ->
                                selectedRoomId = room.id
                                if (measureErrorKey != null) onDismissError()
                            },
                            onRouterMoved = { x, y, floor ->
                                customRouterPos = x to y
                                customRouterFloor = floor
                            },
                            onResetRouter = {
                                customRouterPos = null
                                customRouterFloor = 0
                            }
                        )
                    }

                    // Dynamic Verdict Banner directly beneath the 3D viewport
                    VerdictStrip(
                        verdict = verdict,
                        hasAnyMeasuredRoom = measurements.isNotEmpty(),
                        language = language
                    )
                }
            }
        }

        // 3. 2x2 Place-Size Selector Grid (matching reference screenshots, light orange theme)
        item {
            PlaceSizeSelectorGrid(
                selectedSize = selectedPlaceSize,
                language = language,
                onSelect = { size -> selectedPlaceSize = size }
            )
        }

        // 4. Real Room Measurement Card (tap room pill or chip, then measure 3s avg RSSI)
        item {
            RoomMeasureActionCard(
                rooms = floorPlanSpec.rooms,
                selectedRoom = selectedRoom,
                measurements = measurements,
                isMeasuring = isMeasuring,
                measureProgress = measureProgress,
                measureErrorKey = measureErrorKey,
                hasLocationPermission = hasLocationPermission,
                language = language,
                onSelectRoom = { room ->
                    selectedRoomId = room.id
                    if (measureErrorKey != null) onDismissError()
                },
                onMeasure = {
                    if (!hasLocationPermission) {
                        onRequestPermission()
                    } else {
                        val localizedName = Translations.tr(selectedRoom.labelKey, language)
                        onMeasureRoom(localizedName)
                    }
                },
                onDeleteMeasurement = onDeleteRoom,
                onDismissError = onDismissError
            )
        }

        // 5. Animated 4-segment indicator matching the selected flat size
        item {
            PlaceSizeProgressStrip(selectedPlaceSize = selectedPlaceSize)
        }

        // 6. Live 3x2 Scan Summary Card ("WHAT THIS SCAN ALREADY SAW")
        item {
            ScanSummaryCard(
                summary = summary,
                language = language
            )
        }
    }
}

@Composable
private fun ScanSummaryCard(
    summary: ScanSummaryMetrics,
    language: AppLanguage
) {
    CardContainer(backgroundColor = AppColors.surface, elevation = 2.dp) {
        Text(
            text = Translations.tr("scanSummaryTitle", language),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = AppColors.inkMuted
        )

        Spacer(modifier = Modifier.height(AppSpacing.md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
        ) {
            SummaryMetricCell(
                value = "${summary.totalNetworks}",
                label = Translations.tr("networksAroundYou", language),
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                value = "${summary.onYourChannel}",
                label = Translations.tr("onYourChannel", language),
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                value = "${summary.airtimePercent}%",
                label = Translations.tr("airtimeTaken", language),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(AppSpacing.md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
        ) {
            SummaryMetricCell(
                value = "${summary.using5Ghz}",
                label = Translations.tr("using5Ghz", language),
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                value = summary.currentSignalDbm?.let { "$it dBm" }
                    ?: Translations.tr("notConnectedShort", language),
                label = Translations.tr("yourSignalHere", language),
                valueColor = when {
                    summary.currentSignalDbm == null -> AppColors.inkMuted
                    summary.currentSignalDbm >= -60 -> AppColors.green
                    summary.currentSignalDbm >= -72 -> AppColors.yellow
                    else -> AppColors.red
                },
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCell(
                value = summary.linkSpeedMbps?.let { "$it Mbps" }
                    ?: "—",
                label = Translations.tr("currentLink", language),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SummaryMetricCell(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color = AppColors.ink
) {
    Column(modifier = modifier) {
        Text(
            text = value,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            color = AppColors.inkMuted,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PlaceSizeProgressStrip(selectedPlaceSize: PlaceSize) {
    val activeIndex = selectedPlaceSize.ordinal
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PlaceSize.values().forEachIndexed { idx, _ ->
            val bgColor by animateColorAsState(
                targetValue = if (idx <= activeIndex) AppColors.primary else AppColors.border,
                animationSpec = tween(280),
                label = "stepStripColor"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(AppRadius.pill))
                    .background(bgColor)
            )
        }
    }
}

@Composable
private fun VerdictStrip(
    verdict: HeatmapVerdict,
    hasAnyMeasuredRoom: Boolean,
    language: AppLanguage
) {
    val dotColor by animateColorAsState(
        targetValue = when (verdict.level) {
            "green" -> AppColors.green
            "yellow" -> AppColors.yellow
            else -> AppColors.red
        },
        animationSpec = tween(300),
        label = "verdictDotColor"
    )
    val bgTint by animateColorAsState(
        targetValue = when (verdict.level) {
            "green" -> AppColors.greenSoft
            "yellow" -> AppColors.yellowSoft
            else -> AppColors.redSoft
        },
        animationSpec = tween(300),
        label = "verdictBgTint"
    )

    val roomLabel = Translations.tr(verdict.weakestRoomKey, language)
    val floorSuffix = when {
        verdict.isDifferentFloor && verdict.isUpstairs -> " ${Translations.tr("upstairsTag", language)}"
        verdict.isDifferentFloor && !verdict.isUpstairs -> " ${Translations.tr("downstairsTag", language)}"
        verdict.isUpstairs -> " ${Translations.tr("upstairsTag", language)}"
        else -> ""
    }
    val verdictText = when {
        verdict.allGood -> Translations.tr("verdictAllGood", language)
        verdict.weakestBars == 2 -> "$roomLabel$floorSuffix ${Translations.tr("verdictRoom2Bars", language)}"
        verdict.isDifferentFloor -> "$roomLabel$floorSuffix ${Translations.tr("verdictFloorBlocks", language)}"
        else -> "$roomLabel ${Translations.tr("verdictRoom1Bar", language)}"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgTint)
            .padding(horizontal = AppSpacing.md, vertical = AppSpacing.md),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(9.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = verdictText,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.ink
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (hasAnyMeasuredRoom) {
                    "${Translations.tr("measuredBadge", language)} • ${verdict.weakestDbm} dBm"
                } else {
                    "${Translations.tr("estimatedBadge", language)} • ${verdict.weakestDbm} dBm"
                },
                fontSize = 11.sp,
                color = AppColors.inkSoft,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun PlaceSizeSelectorGrid(
    selectedSize: PlaceSize,
    language: AppLanguage,
    onSelect: (PlaceSize) -> Unit
) {
    val sizes = PlaceSize.values()
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
        ) {
            PlaceSizeOptionCard(
                size = sizes[0],
                isSelected = selectedSize == sizes[0],
                language = language,
                onClick = { onSelect(sizes[0]) },
                modifier = Modifier.weight(1f)
            )
            PlaceSizeOptionCard(
                size = sizes[1],
                isSelected = selectedSize == sizes[1],
                language = language,
                onClick = { onSelect(sizes[1]) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
        ) {
            PlaceSizeOptionCard(
                size = sizes[2],
                isSelected = selectedSize == sizes[2],
                language = language,
                onClick = { onSelect(sizes[2]) },
                modifier = Modifier.weight(1f)
            )
            PlaceSizeOptionCard(
                size = sizes[3],
                isSelected = selectedSize == sizes[3],
                language = language,
                onClick = { onSelect(sizes[3]) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun PlaceSizeOptionCard(
    size: PlaceSize,
    isSelected: Boolean,
    language: AppLanguage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) AppColors.primarySoft else AppColors.surface,
        animationSpec = tween(220),
        label = "placeCardBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) AppColors.primary else AppColors.border,
        animationSpec = tween(220),
        label = "placeCardBorder"
    )
    val subTextColor by animateColorAsState(
        targetValue = if (isSelected) AppColors.primary else AppColors.inkMuted,
        animationSpec = tween(220),
        label = "placeCardSub"
    )
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.015f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.7f),
        label = "placeCardScale"
    )

    Surface(
        modifier = modifier
            .scale(scale)
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(AppRadius.lg))
            .clickable(onClick = onClick)
            .testTag("place_size_${size.name.lowercase()}"),
        shape = RoundedCornerShape(AppRadius.lg),
        color = bgColor,
        border = BorderStroke(if (isSelected) 1.8.dp else 1.dp, borderColor),
        shadowElevation = if (isSelected) 4.dp else 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.md, vertical = AppSpacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = Translations.tr(size.titleKey, language),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = Translations.tr(size.subtitleKey, language),
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = subTextColor,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RoomMeasureActionCard(
    rooms: List<FloorPlanRoom>,
    selectedRoom: FloorPlanRoom,
    measurements: List<RoomMeasurement>,
    isMeasuring: Boolean,
    measureProgress: Float,
    measureErrorKey: String?,
    hasLocationPermission: Boolean,
    language: AppLanguage,
    onSelectRoom: (FloorPlanRoom) -> Unit,
    onMeasure: () -> Unit,
    onDeleteMeasurement: (String) -> Unit,
    onDismissError: () -> Unit
) {
    val selectedRoomName = Translations.tr(selectedRoom.labelKey, language)
    val selectedRoomBarColor = when {
        selectedRoom.signalBars >= 3 -> AppColors.green
        selectedRoom.signalBars == 2 -> AppColors.yellow
        else -> AppColors.red
    }

    CardContainer(backgroundColor = AppColors.surface, elevation = 2.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Translations.tr("measureSelectedRoomTitle", language),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = Translations.tr("measureSelectedRoomHint", language),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = AppColors.inkMuted
                )
            }
        }

        Spacer(modifier = Modifier.height(AppSpacing.md))

        // Selectable Room Chips synced with the 3D floor plan
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
        ) {
            rooms.forEach { room ->
                val isSelected = room.id == selectedRoom.id
                val label = Translations.tr(room.labelKey, language)
                val accent = when {
                    room.signalBars >= 3 -> AppColors.green
                    room.signalBars == 2 -> AppColors.yellow
                    else -> AppColors.red
                }
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(AppRadius.pill))
                        .clickable(enabled = !isMeasuring) { onSelectRoom(room) }
                        .testTag("room_chip_${room.id}"),
                    shape = RoundedCornerShape(AppRadius.pill),
                    color = if (isSelected) AppColors.primarySoft else AppColors.surfaceAlt,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) AppColors.primary else AppColors.border
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (room.isMeasured) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(14.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                        }
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) AppColors.primary else AppColors.inkSoft,
                            maxLines = 1
                        )
                        Text(
                            text = "${room.displayRssiDbm}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(AppSpacing.md))

        PrimaryButton(
            text = if (isMeasuring) {
                Translations.tr("measuring", language)
            } else {
                "${Translations.tr("measureRoomNow", language)}: $selectedRoomName (${selectedRoom.signalBars} ${Translations.tr("barWord", language)})"
            },
            onClick = onMeasure,
            isLoading = isMeasuring,
            modifier = Modifier.testTag("measure_room_button")
        )

        if (isMeasuring) {
            Spacer(modifier = Modifier.height(AppSpacing.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
            ) {
                LinearProgressIndicator(
                    progress = { measureProgress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(AppRadius.pill)),
                    color = AppColors.primary,
                    trackColor = AppColors.primarySoft
                )
                Text(
                    text = "${(measureProgress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.primary
                )
            }
        }

        if (measureErrorKey != null) {
            Spacer(modifier = Modifier.height(AppSpacing.sm))
            Surface(
                color = AppColors.redSoft,
                shape = RoundedCornerShape(AppRadius.sm),
                border = BorderStroke(1.dp, AppColors.redSoftBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = AppSpacing.md, vertical = AppSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.sm)
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = AppColors.red,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = Translations.tr(measureErrorKey, language),
                        fontSize = 12.sp,
                        color = AppColors.ink,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismissError,
                        modifier = Modifier.testTag("dismiss_measure_error_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = Translations.tr("cancel", language),
                            tint = AppColors.inkSoft,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Measured rooms summary row (if any real measurements saved)
        val matchedMeasurement = measurements.firstOrNull {
            it.roomName.trim().equals(selectedRoomName.trim(), ignoreCase = true)
        }
        if (matchedMeasurement != null && !isMeasuring) {
            Spacer(modifier = Modifier.height(AppSpacing.sm))
            Surface(
                color = AppColors.surfaceAlt,
                shape = RoundedCornerShape(AppRadius.md),
                border = BorderStroke(1.dp, AppColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(start = AppSpacing.md, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = selectedRoomBarColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${matchedMeasurement.roomName}: ${matchedMeasurement.rssiDbm} dBm (${matchedMeasurement.sampleCount} ${Translations.tr("roomSamplesLabel", language)})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onDeleteMeasurement(matchedMeasurement.id) },
                        modifier = Modifier.testTag("delete_selected_measurement_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = Translations.tr("deleteRoom", language),
                            tint = AppColors.inkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
