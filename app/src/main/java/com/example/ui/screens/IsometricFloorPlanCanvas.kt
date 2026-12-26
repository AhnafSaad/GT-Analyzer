package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.localization.AppLanguage
import com.example.localization.Translations
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private data class Vec3(val x: Float, val y: Float, val z: Float)

private data class ProjectedPoint(val x: Float, val y: Float, val depth: Float)

private class IsoProjector(
    val centerX: Float,
    val centerY: Float,
    val scale: Float,
    yawDeg: Float,
    pitchDeg: Float
) {
    private val yawRad = yawDeg * (PI.toFloat() / 180f)
    private val pitchRad = pitchDeg * (PI.toFloat() / 180f)
    private val cosY = cos(yawRad)
    private val sinY = sin(yawRad)
    private val cosP = cos(pitchRad)
    private val sinP = sin(pitchRad)

    fun project(x: Float, y: Float, z: Float): ProjectedPoint {
        val rx = x * cosY - y * sinY
        val ry = x * sinY + y * cosY
        val sx = centerX + rx * scale
        val sy = centerY + (ry * sinP - z * cosP) * scale
        val depth = ry * cosP + z * sinP
        return ProjectedPoint(sx, sy, depth)
    }

    fun project(v: Vec3): ProjectedPoint = project(v.x, v.y, v.z)

    fun unprojectToPlane(sx: Float, sy: Float, z: Float): Pair<Float, Float> {
        val safeSinP = if (kotlin.math.abs(sinP) < 0.05f) 0.05f else sinP
        val rx = (sx - centerX) / scale
        val ry = ((sy - centerY) / scale + z * cosP) / safeSinP
        val wx = rx * cosY + ry * sinY
        val wy = -rx * sinY + ry * cosY
        return wx to wy
    }

    fun unprojectToGround(sx: Float, sy: Float): Pair<Float, Float> = unprojectToPlane(sx, sy, 0f)
}

private data class RouterTarget(val x: Float, val y: Float, val floor: Int)

private fun resolveRouterTarget(
    sx: Float,
    sy: Float,
    projector: IsoProjector,
    spec: FloorPlanSpec,
    upperFloorElevation: Float,
    allowClampOutside: Boolean
): RouterTarget? {
    val halfW = spec.size.width * 0.5f
    val halfD = spec.size.depth * 0.5f
    val clampX = { v: Float -> v.coerceIn(-halfW + 0.18f, halfW - 0.18f) }
    val clampY = { v: Float -> v.coerceIn(-halfD + 0.18f, halfD - 0.18f) }

    if (spec.size.floorCount <= 1) {
        val (gx, gy) = projector.unprojectToPlane(sx, sy, 0f)
        val inside = gx in (-halfW - 0.18f)..(halfW + 0.18f) && gy in (-halfD - 0.18f)..(halfD + 0.18f)
        return if (inside || allowClampOutside) RouterTarget(clampX(gx), clampY(gy), 0) else null
    }

    // Check upper floor first since it renders above the ground slab in isometric view
    val (ux, uy) = projector.unprojectToPlane(sx, sy, upperFloorElevation)
    val inUpper = ux in (-halfW - 0.04f)..(halfW + 0.04f) && uy in (-halfD - 0.04f)..(halfD + 0.04f)
    if (inUpper) {
        return RouterTarget(clampX(ux), clampY(uy), 1)
    }

    val (gx, gy) = projector.unprojectToPlane(sx, sy, 0f)
    val inGround = gx in (-halfW - 0.14f)..(halfW + 0.14f) && gy in (-halfD - 0.14f)..(halfD + 0.14f)
    if (inGround) {
        return RouterTarget(clampX(gx), clampY(gy), 0)
    }

    if (!allowClampOutside) return null

    val upperCenterY = projector.project(0f, 0f, upperFloorElevation).y
    val groundCenterY = projector.project(0f, 0f, 0f).y
    return if (kotlin.math.abs(sy - upperCenterY) < kotlin.math.abs(sy - groundCenterY)) {
        RouterTarget(clampX(ux), clampY(uy), 1)
    } else {
        RouterTarget(clampX(gx), clampY(gy), 0)
    }
}

private data class DrawableWall(
    val a: Vec3,
    val b: Vec3,
    val height: Float,
    val midDepth: Float,
    val isOuter: Boolean
)

private fun heatmapColorForRssi(rssiDbm: Float): Color {
    return when {
        rssiDbm >= -50f -> Color(0xFF23863F)
        rssiDbm >= -62f -> {
            val t = (-50f - rssiDbm) / 12f
            lerp(Color(0xFF23863F), Color(0xFF499E3D), t)
        }
        rssiDbm >= -71f -> {
            val t = (-62f - rssiDbm) / 9f
            lerp(Color(0xFF499E3D), Color(0xFFC29E27), t)
        }
        rssiDbm >= -79f -> {
            val t = (-71f - rssiDbm) / 8f
            lerp(Color(0xFFC29E27), Color(0xFFC96828), t)
        }
        else -> {
            val t = ((-79f - rssiDbm) / 10f).coerceIn(0f, 1f)
            lerp(Color(0xFFC96828), Color(0xFF9F2A26), t)
        }
    }
}

private fun signalBarAccentColor(bars: Int): Color = when {
    bars >= 3 -> Color(0xFF22C55E)
    bars == 2 -> Color(0xFFF59E0B)
    else -> Color(0xFFEF4444)
}

@Composable
fun IsometricFloorPlanStage(
    spec: FloorPlanSpec,
    anchorRssiDbm: Int,
    selectedRoomId: String?,
    isMeasuring: Boolean,
    language: AppLanguage,
    hasCustomRouterPos: Boolean = false,
    onRoomSelected: (FloorPlanRoom) -> Unit,
    onRouterMoved: (Float, Float, Int) -> Unit = { _, _, _ -> },
    onResetRouter: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var userYaw by remember { mutableFloatStateOf(-34f) }
    var userPitch by remember { mutableFloatStateOf(35f) }
    var isDragging by remember { mutableStateOf(false) }
    var isDraggingRouter by remember { mutableStateOf(false) }

    val smoothYaw by animateFloatAsState(
        targetValue = userYaw,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "isoYaw"
    )
    val smoothPitch by animateFloatAsState(
        targetValue = userPitch,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "isoPitch"
    )
    val upperFloorElevation by animateFloatAsState(
        targetValue = if (spec.size == PlaceSize.DUPLEX) 1.38f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessLow, dampingRatio = 0.78f),
        label = "upperFloorElevation"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "heatmapAnimations")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isMeasuring) 1800 else 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wifiWavePhase"
    )
    val ledPulse by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "routerLedPulse"
    )
    val idleSway by infiniteTransition.animateFloat(
        initialValue = -2.8f,
        targetValue = 2.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idleSway"
    )

    val activeYaw = smoothYaw + if (isDragging || isDraggingRouter) 0f else idleSway
    val activePitch = smoothPitch

    val stageBg = remember {
        Brush.radialGradient(
            colors = listOf(Color(0xFF1E2433), Color(0xFF12151E))
        )
    }

    val density = LocalDensity.current
    val routerHitRadiusPx = with(density) { 46.dp.toPx() }
    val currentOnRouterMoved by rememberUpdatedState(onRouterMoved)
    val currentSpec by rememberUpdatedState(spec)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(stageBg)
            .testTag("isometric_floor_plan_stage")
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        val floorSpanX = spec.size.width
        val floorSpanY = spec.size.depth
        val verticalSpan = if (spec.size == PlaceSize.DUPLEX) 2.55f else 1.1f
        val maxFootprint = (floorSpanX * 0.78f + floorSpanY * 0.78f).coerceAtLeast(3.6f)
        val scale = min(
            (widthPx * 0.80f) / maxFootprint,
            (heightPx * 0.76f) / (maxFootprint * 0.52f + verticalSpan * 0.62f)
        )

        val centerY = heightPx * if (spec.size == PlaceSize.DUPLEX) 0.67f else 0.55f
        val projector = IsoProjector(
            centerX = widthPx * 0.5f,
            centerY = centerY,
            scale = scale,
            yawDeg = activeYaw,
            pitchDeg = activePitch
        )
        val currentProjector by rememberUpdatedState(projector)
        val currentUpperElevation by rememberUpdatedState(upperFloorElevation)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { tapOffset ->
                        val target = resolveRouterTarget(
                            sx = tapOffset.x,
                            sy = tapOffset.y,
                            projector = currentProjector,
                            spec = currentSpec,
                            upperFloorElevation = currentUpperElevation,
                            allowClampOutside = false
                        )
                        if (target != null) {
                            currentOnRouterMoved(target.x, target.y, target.floor)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val routerZ = currentSpec.routerFloor * currentUpperElevation + 0.08f
                            val routerScreen = currentProjector.project(
                                currentSpec.routerX,
                                currentSpec.routerY,
                                routerZ
                            )
                            val distPx = kotlin.math.hypot(
                                startOffset.x - routerScreen.x,
                                startOffset.y - routerScreen.y
                            )
                            if (distPx <= routerHitRadiusPx) {
                                isDraggingRouter = true
                                isDragging = false
                            } else {
                                isDraggingRouter = false
                                isDragging = true
                            }
                        },
                        onDragEnd = {
                            isDragging = false
                            isDraggingRouter = false
                        },
                        onDragCancel = {
                            isDragging = false
                            isDraggingRouter = false
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (isDraggingRouter) {
                                val target = resolveRouterTarget(
                                    sx = change.position.x,
                                    sy = change.position.y,
                                    projector = currentProjector,
                                    spec = currentSpec,
                                    upperFloorElevation = currentUpperElevation,
                                    allowClampOutside = true
                                )
                                if (target != null) {
                                    currentOnRouterMoved(target.x, target.y, target.floor)
                                }
                            } else {
                                userYaw = (userYaw + dragAmount.x * 0.42f).coerceIn(-180f, 180f)
                                userPitch = (userPitch + dragAmount.y * 0.22f).coerceIn(20f, 52f)
                            }
                        }
                    )
                }
        ) {
            val wallHeight = 0.34f
            val slabThickness = 0.08f
            val waveColor = if (isMeasuring || isDraggingRouter) Color(0xFFFF8A3D) else Color(0xFF38BDF8)

            // Outer ambient concentric Wi-Fi waves on the router's floor plane
            drawWifiWaveRings(
                projector = projector,
                cx = spec.routerX,
                cy = spec.routerY,
                z = spec.routerFloor * upperFloorElevation + 0.01f,
                phase = wavePhase,
                maxRadius = floorSpanX * 0.92f,
                ringColor = waveColor,
                alphaScale = 0.42f
            )

            // Render floors bottom-to-top
            val floors = (0 until spec.size.floorCount).toList()
            for (floorIndex in floors) {
                val floorZ = floorIndex * upperFloorElevation
                val floorRooms = spec.rooms.filter { it.floor == floorIndex }

                // Floor drop shadow for Duplex upper floor
                if (floorIndex > 0) {
                    drawSlabBox(
                        projector = projector,
                        xMin = -floorSpanX / 2f,
                        yMin = -floorSpanY / 2f,
                        xMax = floorSpanX / 2f,
                        yMax = floorSpanY / 2f,
                        zTop = floorZ,
                        thickness = slabThickness,
                        sideColor = Color(0xFF64748B).copy(alpha = 0.34f),
                        edgeColor = Color(0xFFCBD5E1).copy(alpha = 0.55f)
                    )
                } else {
                    drawSlabBox(
                        projector = projector,
                        xMin = -floorSpanX / 2f,
                        yMin = -floorSpanY / 2f,
                        xMax = floorSpanX / 2f,
                        yMax = floorSpanY / 2f,
                        zTop = floorZ,
                        thickness = slabThickness + 0.02f,
                        sideColor = Color(0xFF3B4657).copy(alpha = 0.65f),
                        edgeColor = Color(0xFF94A3B8).copy(alpha = 0.55f)
                    )
                }

                // Heatmap grid tiles
                drawHeatmapFloorGrid(
                    spec = spec,
                    projector = projector,
                    anchorRssiDbm = anchorRssiDbm,
                    floorIndex = floorIndex,
                    floorZ = floorZ,
                    selectedRoomId = selectedRoomId
                )

                // Bright Wi-Fi waves on the router's floor; soft attenuated echo on the other floor
                val isRouterFloor = floorIndex == spec.routerFloor
                drawWifiWaveRings(
                    projector = projector,
                    cx = spec.routerX,
                    cy = spec.routerY,
                    z = floorZ + 0.02f,
                    phase = (wavePhase + if (isRouterFloor) 0.33f else 0.15f) % 1f,
                    maxRadius = floorSpanX * if (isRouterFloor) 0.55f else 0.45f,
                    ringColor = waveColor,
                    alphaScale = if (isRouterFloor) 0.62f else 0.25f
                )

                // Furniture sorted back-to-front
                val floorFurniture = spec.furniture
                    .filter { it.floor == floorIndex }
                    .sortedBy { projector.project(it.x, it.y, floorZ).depth }

                for (item in floorFurniture) {
                    drawFurniture(
                        item = item,
                        projector = projector,
                        floorZ = floorZ,
                        ledPulse = ledPulse,
                        isMeasuring = isMeasuring,
                        isDraggingRouter = isDraggingRouter
                    )
                }

                // Frosted translucent glass walls sorted back-to-front
                val walls = buildFloorWalls(floorRooms, floorZ, wallHeight, floorSpanX, floorSpanY)
                walls.sortedBy { wall ->
                    projector.project(
                        (wall.a.x + wall.b.x) * 0.5f,
                        (wall.a.y + wall.b.y) * 0.5f,
                        wall.a.z + wall.height * 0.5f
                    ).depth
                }.forEach { wall ->
                    drawGlassWall(projector, wall)
                }
            }
        }

        // Floating Room Pill Badges anchored slightly higher so furniture stays visible
        spec.rooms.forEach { room ->
            val floorZ = room.floor * upperFloorElevation
            val anchor = projector.project(room.centerX, room.centerY, floorZ + room.labelOffsetZ + 0.14f)
            val isSelected = selectedRoomId == room.id
            var badgeSize by remember(room.id) { mutableStateOf(IntSize.Zero) }

            RoomSignalPillBadge(
                name = Translations.tr(room.labelKey, language),
                bars = room.signalBars,
                rssiDbm = room.displayRssiDbm,
                isMeasured = room.isMeasured,
                isSelected = isSelected,
                onClick = { onRoomSelected(room) },
                modifier = Modifier
                    .onSizeChanged { badgeSize = it }
                    .offset {
                        IntOffset(
                            x = (anchor.x - badgeSize.width / 2f).roundToInt(),
                            y = (anchor.y - badgeSize.height / 2f).roundToInt()
                        )
                    }
            )
        }

        // Compact 1F / 2F router floor toggle pill (Duplex only)
        if (spec.size.floorCount > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 8.dp, top = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF0E121B).copy(alpha = 0.62f))
                    .padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(
                    0 to Translations.tr("floor1Label", language),
                    1 to Translations.tr("floor2Label", language)
                ).forEach { (floorIdx, label) ->
                    val isActive = spec.routerFloor == floorIdx
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                onRouterMoved(spec.routerX, spec.routerY, floorIdx)
                            }
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isActive) Color(0xFFEA560F).copy(alpha = 0.90f)
                                    else Color.Transparent
                                )
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                                .testTag("router_floor_${floorIdx}_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                color = Color.White.copy(alpha = if (isActive) 0.98f else 0.72f),
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Optional compact Reset Router pill in top-right when moved from default
        if (hasCustomRouterPos) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 6.dp, top = 2.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onResetRouter)
                    .padding(horizontal = 4.dp)
                    .testTag("reset_router_position_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF0E121B).copy(alpha = 0.62f))
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = Translations.tr("resetRouter", language),
                        tint = Color(0xFFFF8A3D),
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = Translations.tr("resetRouter", language),
                        fontSize = 10.sp,
                        color = Color.White.copy(alpha = 0.90f),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Subtle interactive hint at bottom-left
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = if (isDragging || isDraggingRouter) 0.56f else 0.34f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.OpenWith,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (isDragging || isDraggingRouter) 0.95f else 0.72f),
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = Translations.tr("moveRouterHint", language),
                fontSize = 9.5.sp,
                color = Color.White.copy(alpha = if (isDragging || isDraggingRouter) 0.95f else 0.74f),
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RoomSignalPillBadge(
    name: String,
    bars: Int,
    rssiDbm: Int,
    isMeasured: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val barColor by animateColorAsState(
        targetValue = signalBarAccentColor(bars),
        animationSpec = tween(300),
        label = "pillBarColor"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isSelected -> Color(0xFFFF8A3D).copy(alpha = 0.85f)
            bars <= 2 -> barColor.copy(alpha = 0.52f)
            else -> Color.White.copy(alpha = 0.18f)
        },
        animationSpec = tween(260),
        label = "pillBorderColor"
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .testTag("floor_room_badge_$name"),
        shape = RoundedCornerShape(999.dp),
        color = Color(0xFF0E121B).copy(alpha = if (isSelected) 0.58f else 0.38f),
        border = BorderStroke(if (isSelected) 0.9.dp else 0.6.dp, borderColor),
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.5.dp)
        ) {
            if (isMeasured) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = barColor,
                    modifier = Modifier.size(9.dp)
                )
            }
            Text(
                text = name,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Light,
                color = Color.White.copy(alpha = if (isSelected) 0.96f else 0.84f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            MiniSignalBars(bars = bars, activeColor = barColor)
        }
    }
}

@Composable
private fun MiniSignalBars(bars: Int, activeColor: Color) {
    Row(
        modifier = Modifier
            .width(12.dp)
            .height(9.dp),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        val heights = listOf(2.5.dp, 4.5.dp, 6.5.dp, 8.5.dp)
        for (i in 0 until 4) {
            val active = i < bars
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(heights[i])
                    .clip(RoundedCornerShape(0.8.dp))
                    .background(if (active) activeColor.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.20f))
            )
        }
    }
}

private fun DrawScope.drawHeatmapFloorGrid(
    spec: FloorPlanSpec,
    projector: IsoProjector,
    anchorRssiDbm: Int,
    floorIndex: Int,
    floorZ: Float,
    selectedRoomId: String?
) {
    val cols = 16
    val rows = 10
    val xMin = -spec.size.width / 2f
    val yMin = -spec.size.depth / 2f
    val dx = spec.size.width / cols
    val dy = spec.size.depth / rows

    val gridAlpha = if (floorIndex > 0) 0.78f else 0.90f
    val path = Path()

    for (c in 0 until cols) {
        for (r in 0 until rows) {
            val gx0 = xMin + c * dx
            val gy0 = yMin + r * dy
            val gx1 = gx0 + dx
            val gy1 = gy0 + dy
            val cx = (gx0 + gx1) * 0.5f
            val cy = (gy0 + gy1) * 0.5f

            val rssi = estimatePointRssi(spec, anchorRssiDbm, cx, cy, floorIndex)
            val isInSelectedRoom = selectedRoomId != null && spec.rooms.any { room ->
                room.id == selectedRoomId &&
                    room.floor == floorIndex &&
                    cx in room.xMin..room.xMax &&
                    cy in room.yMin..room.yMax
            }
            val baseColor = heatmapColorForRssi(rssi)
            val tileColor = if (isInSelectedRoom) {
                lerp(baseColor, Color.White, 0.14f).copy(alpha = (gridAlpha + 0.08f).coerceAtMost(0.96f))
            } else {
                baseColor.copy(alpha = gridAlpha)
            }

            val p0 = projector.project(gx0, gy0, floorZ)
            val p1 = projector.project(gx1, gy0, floorZ)
            val p2 = projector.project(gx1, gy1, floorZ)
            val p3 = projector.project(gx0, gy1, floorZ)

            path.reset()
            path.moveTo(p0.x, p0.y)
            path.lineTo(p1.x, p1.y)
            path.lineTo(p2.x, p2.y)
            path.lineTo(p3.x, p3.y)
            path.close()

            drawPath(path = path, color = tileColor)
            drawPath(
                path = path,
                color = Color.White.copy(alpha = 0.07f),
                style = Stroke(width = 1f)
            )
        }
    }
}

private fun DrawScope.drawSlabBox(
    projector: IsoProjector,
    xMin: Float,
    yMin: Float,
    xMax: Float,
    yMax: Float,
    zTop: Float,
    thickness: Float,
    sideColor: Color,
    edgeColor: Color
) {
    val zBot = zTop - thickness
    val cornersTop = listOf(
        Vec3(xMin, yMin, zTop),
        Vec3(xMax, yMin, zTop),
        Vec3(xMax, yMax, zTop),
        Vec3(xMin, yMax, zTop)
    )
    val cornersBot = listOf(
        Vec3(xMin, yMin, zBot),
        Vec3(xMax, yMin, zBot),
        Vec3(xMax, yMax, zBot),
        Vec3(xMin, yMax, zBot)
    )

    val faces = (0 until 4).map { i ->
        val next = (i + 1) % 4
        val mid = Vec3(
            (cornersTop[i].x + cornersTop[next].x) * 0.5f,
            (cornersTop[i].y + cornersTop[next].y) * 0.5f,
            (zTop + zBot) * 0.5f
        )
        Triple(i, next, projector.project(mid).depth)
    }.sortedBy { it.third }

    val path = Path()
    for ((i, next, _) in faces) {
        val p0 = projector.project(cornersTop[i])
        val p1 = projector.project(cornersTop[next])
        val p2 = projector.project(cornersBot[next])
        val p3 = projector.project(cornersBot[i])
        path.reset()
        path.moveTo(p0.x, p0.y)
        path.lineTo(p1.x, p1.y)
        path.lineTo(p2.x, p2.y)
        path.lineTo(p3.x, p3.y)
        path.close()
        drawPath(path, sideColor)
        drawPath(path, edgeColor, style = Stroke(width = 1.2f, join = StrokeJoin.Round))
    }
}

private fun buildFloorWalls(
    rooms: List<FloorPlanRoom>,
    floorZ: Float,
    wallHeight: Float,
    floorSpanX: Float,
    floorSpanY: Float
): List<DrawableWall> {
    val eps = 0.05f
    val seen = mutableSetOf<String>()
    val walls = mutableListOf<DrawableWall>()

    fun addSegment(x1: Float, y1: Float, x2: Float, y2: Float) {
        val aKey = "${(x1 * 20).roundToInt()},${(y1 * 20).roundToInt()}"
        val bKey = "${(x2 * 20).roundToInt()},${(y2 * 20).roundToInt()}"
        val key = if (aKey < bKey) "$aKey|$bKey" else "$bKey|$aKey"
        if (!seen.add(key)) return
        val isOuter =
            (x1 == x2 && (kotlin.math.abs(kotlin.math.abs(x1) - floorSpanX / 2f) < eps)) ||
                (y1 == y2 && (kotlin.math.abs(kotlin.math.abs(y1) - floorSpanY / 2f) < eps))
        walls.add(
            DrawableWall(
                a = Vec3(x1, y1, floorZ),
                b = Vec3(x2, y2, floorZ),
                height = wallHeight,
                midDepth = 0f,
                isOuter = isOuter
            )
        )
    }

    for (room in rooms) {
        addSegment(room.xMin, room.yMin, room.xMax, room.yMin)
        addSegment(room.xMax, room.yMin, room.xMax, room.yMax)
        addSegment(room.xMax, room.yMax, room.xMin, room.yMax)
        addSegment(room.xMin, room.yMax, room.xMin, room.yMin)
    }
    return walls
}

private fun DrawScope.drawGlassWall(projector: IsoProjector, wall: DrawableWall) {
    val p0 = projector.project(wall.a.x, wall.a.y, wall.a.z)
    val p1 = projector.project(wall.b.x, wall.b.y, wall.b.z)
    val p2 = projector.project(wall.b.x, wall.b.y, wall.b.z + wall.height)
    val p3 = projector.project(wall.a.x, wall.a.y, wall.a.z + wall.height)

    val path = Path().apply {
        moveTo(p0.x, p0.y)
        lineTo(p1.x, p1.y)
        lineTo(p2.x, p2.y)
        lineTo(p3.x, p3.y)
        close()
    }

    val fillAlpha = if (wall.isOuter) 0.14f else 0.19f
    val strokeAlpha = if (wall.isOuter) 0.56f else 0.68f

    drawPath(path, Color.White.copy(alpha = fillAlpha))
    drawPath(
        path,
        Color(0xFFE2E8F0).copy(alpha = strokeAlpha),
        style = Stroke(width = if (wall.isOuter) 1.5f else 1.8f, join = StrokeJoin.Round)
    )
    // Bright top rim highlight
    drawLine(
        color = Color.White.copy(alpha = 0.78f),
        start = Offset(p3.x, p3.y),
        end = Offset(p2.x, p2.y),
        strokeWidth = 2f,
        cap = StrokeCap.Round
    )
}

private fun DrawScope.drawWifiWaveRings(
    projector: IsoProjector,
    cx: Float,
    cy: Float,
    z: Float,
    phase: Float,
    maxRadius: Float,
    ringColor: Color,
    alphaScale: Float
) {
    val ringCount = 3
    val segments = 48
    val path = Path()

    for (i in 0 until ringCount) {
        val t = (phase + i.toFloat() / ringCount) % 1f
        val radius = 0.16f + t * maxRadius
        val alpha = ((1f - t) * (1f - t * 0.35f) * alphaScale).coerceIn(0f, 1f)
        if (alpha <= 0.02f) continue

        path.reset()
        for (s in 0..segments) {
            val angle = (s.toFloat() / segments) * (2f * PI.toFloat())
            val pt = projector.project(
                cx + cos(angle) * radius,
                cy + sin(angle) * radius,
                z
            )
            if (s == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        path.close()
        drawPath(
            path = path,
            color = ringColor.copy(alpha = alpha),
            style = Stroke(width = 2.2f * (1f - t * 0.4f))
        )
    }
}

private fun DrawScope.drawFurniture(
    item: FloorPlanFurniture,
    projector: IsoProjector,
    floorZ: Float,
    ledPulse: Float,
    isMeasuring: Boolean,
    isDraggingRouter: Boolean = false
) {
    when (item.type) {
        FurnitureType.ROUTER -> {
            // Subtle floor anchor / active orange target ring when moving
            val ringColor = if (isDraggingRouter || isMeasuring) Color(0xFFFF8A3D) else Color(0xFF38BDF8)
            val ringPath = Path()
            val ringRadius = if (isDraggingRouter) 0.42f else 0.28f
            val segments = 32
            for (s in 0..segments) {
                val angle = (s.toFloat() / segments) * (2f * PI.toFloat())
                val pt = projector.project(
                    item.x + cos(angle) * ringRadius,
                    item.y + sin(angle) * ringRadius,
                    floorZ + 0.015f
                )
                if (s == 0) ringPath.moveTo(pt.x, pt.y) else ringPath.lineTo(pt.x, pt.y)
            }
            ringPath.close()
            drawPath(
                path = ringPath,
                color = ringColor.copy(alpha = if (isDraggingRouter) 0.24f else 0.12f)
            )
            drawPath(
                path = ringPath,
                color = ringColor.copy(alpha = if (isDraggingRouter) 0.90f else 0.42f),
                style = Stroke(width = if (isDraggingRouter) 2.2f else 1.2f)
            )

            val lift = if (isDraggingRouter) 0.09f else 0.01f
            drawIsoBox(
                projector = projector,
                cx = item.x, cy = item.y, zBase = floorZ + lift,
                w = item.w, d = item.d, h = item.h,
                topColor = if (isDraggingRouter) Color(0xFFFFA55C) else Color(0xFF38BDF8),
                leftColor = if (isDraggingRouter) Color(0xFFEA560F) else Color(0xFF0284C7),
                rightColor = if (isDraggingRouter) Color(0xFFC2410C) else Color(0xFF0369A1)
            )
            // Twin router antennas
            for (offset in listOf(-0.07f, 0.07f)) {
                val base = projector.project(item.x + offset, item.y - 0.05f, floorZ + lift + item.h)
                val tip = projector.project(item.x + offset, item.y - 0.05f, floorZ + lift + item.h + 0.22f)
                drawLine(
                    color = if (isDraggingRouter) Color(0xFFFFD9BC) else Color(0xFF7DD3FC),
                    start = Offset(base.x, base.y),
                    end = Offset(tip.x, tip.y),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
            }
            // Pulsing LED halo
            val ledPos = projector.project(item.x, item.y, floorZ + lift + item.h + 0.02f)
            val ledColor = if (isMeasuring || isDraggingRouter) Color(0xFFFF8A3D) else Color(0xFF38BDF8)
            drawCircle(
                color = ledColor.copy(alpha = 0.28f * ledPulse),
                radius = 12f + 10f * ledPulse,
                center = Offset(ledPos.x, ledPos.y)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.92f),
                radius = 3.2f,
                center = Offset(ledPos.x, ledPos.y)
            )
        }

        FurnitureType.SOFA_SET -> {
            // Sofa base
            drawIsoBox(
                projector, item.x, item.y, floorZ + 0.01f,
                item.w, item.d, item.h * 0.65f,
                topColor = Color(0xFF7C5A43),
                leftColor = Color(0xFF5D4030),
                rightColor = Color(0xFF4A3225)
            )
            // Sofa backrest
            drawIsoBox(
                projector, item.x, item.y - item.d * 0.36f, floorZ + item.h * 0.55f,
                item.w, item.d * 0.28f, item.h * 0.6f,
                topColor = Color(0xFF8C664C),
                leftColor = Color(0xFF684835),
                rightColor = Color(0xFF523829)
            )
            // Coffee table
            drawIsoBox(
                projector, item.x, item.y + item.d * 0.95f, floorZ + 0.01f,
                item.w * 0.58f, item.d * 0.52f, item.h * 0.42f,
                topColor = Color(0xFF3F4654),
                leftColor = Color(0xFF2E3440),
                rightColor = Color(0xFF232730)
            )
        }

        FurnitureType.DINING_TABLE -> {
            // Chairs around the dining table (long sides)
            val chairOffsetY = item.d * 0.5f + 0.075f
            for (dy in listOf(-chairOffsetY, chairOffsetY)) {
                for (dx in listOf(-item.w * 0.25f, item.w * 0.25f)) {
                    drawIsoBox(
                        projector, item.x + dx, item.y + dy, floorZ + 0.01f,
                        0.11f, 0.10f, item.h * 0.56f,
                        topColor = Color(0xFF94A3B8),
                        leftColor = Color(0xFF64748B),
                        rightColor = Color(0xFF475569)
                    )
                }
            }
            // Table pedestal base
            drawIsoBox(
                projector, item.x, item.y, floorZ + 0.01f,
                item.w * 0.48f, item.d * 0.46f, item.h * 0.72f,
                topColor = Color(0xFF3E2723),
                leftColor = Color(0xFF2D1B18),
                rightColor = Color(0xFF211411)
            )
            // Warm wooden tabletop
            drawIsoBox(
                projector, item.x, item.y, floorZ + item.h * 0.72f,
                item.w, item.d, item.h * 0.30f,
                topColor = Color(0xFFC69C6D),
                leftColor = Color(0xFFA47C51),
                rightColor = Color(0xFF8B663E)
            )
        }

        FurnitureType.KITCHEN_COUNTER -> {
            drawIsoBox(
                projector, item.x, item.y, floorZ + 0.01f,
                item.w, item.d, item.h,
                topColor = Color(0xFFE5E7EB),
                leftColor = Color(0xFFCBD5E1),
                rightColor = Color(0xFF94A3B8)
            )
            // Twin stove burners
            for (dx in listOf(-0.14f, 0.14f)) {
                drawIsoBox(
                    projector, item.x + dx, item.y, floorZ + item.h + 0.01f,
                    0.12f, 0.12f, 0.02f,
                    topColor = Color(0xFF1F2937),
                    leftColor = Color(0xFF111827),
                    rightColor = Color(0xFF030712)
                )
            }
        }

        FurnitureType.BED -> {
            // Bed mattress
            drawIsoBox(
                projector, item.x, item.y, floorZ + 0.01f,
                item.w, item.d, item.h,
                topColor = Color(0xFF64748B),
                leftColor = Color(0xFF475569),
                rightColor = Color(0xFF334155)
            )
            // Pillow
            drawIsoBox(
                projector, item.x, item.y - item.d * 0.30f, floorZ + item.h + 0.01f,
                item.w * 0.72f, item.d * 0.26f, 0.07f,
                topColor = Color(0xFFE2E8F0),
                leftColor = Color(0xFFCBD5E1),
                rightColor = Color(0xFF94A3B8)
            )
        }
    }
}

private fun DrawScope.drawIsoBox(
    projector: IsoProjector,
    cx: Float,
    cy: Float,
    zBase: Float,
    w: Float,
    d: Float,
    h: Float,
    topColor: Color,
    leftColor: Color,
    rightColor: Color
) {
    val x0 = cx - w * 0.5f
    val x1 = cx + w * 0.5f
    val y0 = cy - d * 0.5f
    val y1 = cy + d * 0.5f
    val zTop = zBase + h

    val topPts = listOf(
        Vec3(x0, y0, zTop),
        Vec3(x1, y0, zTop),
        Vec3(x1, y1, zTop),
        Vec3(x0, y1, zTop)
    )
    val botPts = listOf(
        Vec3(x0, y0, zBase),
        Vec3(x1, y0, zBase),
        Vec3(x1, y1, zBase),
        Vec3(x0, y1, zBase)
    )

    val sides = (0 until 4).map { i ->
        val next = (i + 1) % 4
        val mid = Vec3(
            (topPts[i].x + topPts[next].x) * 0.5f,
            (topPts[i].y + topPts[next].y) * 0.5f,
            (zTop + zBase) * 0.5f
        )
        Triple(i, next, projector.project(mid).depth)
    }.sortedBy { it.third }

    val path = Path()
    for ((idx, pair) in sides.withIndex()) {
        val (i, next, _) = pair
        if (idx < 2) continue // Draw the two front-most visible faces
        val p0 = projector.project(topPts[i])
        val p1 = projector.project(topPts[next])
        val p2 = projector.project(botPts[next])
        val p3 = projector.project(botPts[i])
        path.reset()
        path.moveTo(p0.x, p0.y)
        path.lineTo(p1.x, p1.y)
        path.lineTo(p2.x, p2.y)
        path.lineTo(p3.x, p3.y)
        path.close()
        drawPath(path, if (idx == 2) leftColor else rightColor)
    }

    // Top face
    val pt0 = projector.project(topPts[0])
    val pt1 = projector.project(topPts[1])
    val pt2 = projector.project(topPts[2])
    val pt3 = projector.project(topPts[3])
    path.reset()
    path.moveTo(pt0.x, pt0.y)
    path.lineTo(pt1.x, pt1.y)
    path.lineTo(pt2.x, pt2.y)
    path.lineTo(pt3.x, pt3.y)
    path.close()
    drawPath(path, topColor)
}
