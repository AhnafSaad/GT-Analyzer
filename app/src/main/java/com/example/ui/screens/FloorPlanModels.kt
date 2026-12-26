package com.example.ui.screens

import com.example.model.NearbyWifiNetwork
import com.example.model.RoomMeasurement
import com.example.model.WifiInfoData
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class PlaceSize(
    val titleKey: String,
    val subtitleKey: String,
    val floorCount: Int,
    val width: Float,
    val depth: Float
) {
    SMALL(
        titleKey = "placeSmallFlat",
        subtitleKey = "placeSmallFlatSub",
        floorCount = 1,
        width = 3.6f,
        depth = 2.2f
    ),
    MEDIUM(
        titleKey = "placeMediumFlat",
        subtitleKey = "placeMediumFlatSub",
        floorCount = 1,
        width = 4.4f,
        depth = 2.3f
    ),
    LARGE(
        titleKey = "placeLargeFlat",
        subtitleKey = "placeLargeFlatSub",
        floorCount = 1,
        width = 5.0f,
        depth = 2.6f
    ),
    DUPLEX(
        titleKey = "placeDuplex",
        subtitleKey = "placeDuplexSub",
        floorCount = 2,
        width = 4.2f,
        depth = 2.3f
    )
}

enum class FurnitureType {
    SOFA_SET,
    DINING_TABLE,
    KITCHEN_COUNTER,
    BED,
    ROUTER
}

data class FloorPlanFurniture(
    val type: FurnitureType,
    val x: Float,
    val y: Float,
    val w: Float,
    val d: Float,
    val h: Float,
    val floor: Int = 0
)

data class FloorPlanRoom(
    val id: String,
    val labelKey: String,
    val xMin: Float,
    val yMin: Float,
    val xMax: Float,
    val yMax: Float,
    val floor: Int = 0,
    val wallPenaltyDb: Int = 0,
    val labelOffsetZ: Float = 0.56f,
    val estimatedRssiDbm: Int = -55,
    val measuredRssiDbm: Int? = null,
    val sampleCount: Int = 0
) {
    val centerX: Float get() = (xMin + xMax) * 0.5f
    val centerY: Float get() = (yMin + yMax) * 0.5f
    val displayRssiDbm: Int get() = measuredRssiDbm ?: estimatedRssiDbm
    val isMeasured: Boolean get() = measuredRssiDbm != null
    val signalBars: Int get() = rssiToSignalBars(displayRssiDbm)
}

data class FloorPlanSpec(
    val size: PlaceSize,
    val routerX: Float,
    val routerY: Float,
    val routerFloor: Int,
    val rooms: List<FloorPlanRoom>,
    val furniture: List<FloorPlanFurniture>
)

data class ScanSummaryMetrics(
    val totalNetworks: Int,
    val onYourChannel: Int,
    val airtimePercent: Int,
    val using5Ghz: Int,
    val currentSignalDbm: Int?,
    val linkSpeedMbps: Int?
)

data class HeatmapVerdict(
    val level: String, // "green", "yellow", "red"
    val weakestRoomKey: String,
    val weakestBars: Int,
    val isUpstairs: Boolean,
    val weakestDbm: Int,
    val allGood: Boolean,
    val isDifferentFloor: Boolean = false
)

fun rssiToSignalBars(rssiDbm: Int): Int = when {
    rssiDbm >= -56 -> 4
    rssiDbm >= -67 -> 3
    rssiDbm >= -76 -> 2
    else -> 1
}

fun frequencyToChannel(freqMhz: Int): Int = when {
    freqMhz == 2484 -> 14
    freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
    freqMhz in 5170..5825 -> (freqMhz - 5000) / 5
    freqMhz in 5955..7115 -> (freqMhz - 5950) / 5
    else -> 0
}

fun computeScanSummary(
    wifiInfo: WifiInfoData,
    networks: List<NearbyWifiNetwork>
): ScanSummaryMetrics {
    val total = networks.size
    val using5Ghz = networks.count { it.band.contains("5") || it.frequencyMhz >= 4900 }
    val userChannel = frequencyToChannel(wifiInfo.frequencyMhz)
    val userIs5g = wifiInfo.frequencyMhz >= 4900

    val sameChannel = if (userChannel > 0) {
        networks.count { net ->
            val netCh = frequencyToChannel(net.frequencyMhz)
            val netIs5g = net.frequencyMhz >= 4900
            if (userIs5g && netIs5g) {
                abs(netCh - userChannel) <= 4
            } else if (!userIs5g && !netIs5g) {
                abs(netCh - userChannel) <= 2
            } else {
                false
            }
        }
    } else {
        0
    }

    // Honest channel congestion estimate based on co-channel AP count and signal strength
    val weightedLoad = networks.sumOf { net ->
        val netCh = frequencyToChannel(net.frequencyMhz)
        val overlap = when {
            userChannel <= 0 -> 0.3
            netCh == userChannel -> 1.0
            !userIs5g && net.frequencyMhz < 4900 && abs(netCh - userChannel) <= 2 -> 0.65
            userIs5g && net.frequencyMhz >= 4900 && abs(netCh - userChannel) <= 4 -> 0.5
            else -> 0.12
        }
        val powerFactor = when {
            net.rssiDbm >= -55 -> 16.0
            net.rssiDbm >= -70 -> 11.0
            net.rssiDbm >= -82 -> 6.0
            else -> 3.0
        }
        overlap * powerFactor
    }

    val airtime = if (total == 0) 0 else weightedLoad.roundToInt().coerceIn(8, 92)

    return ScanSummaryMetrics(
        totalNetworks = total,
        onYourChannel = sameChannel,
        airtimePercent = airtime,
        using5Ghz = using5Ghz,
        currentSignalDbm = if (wifiInfo.isConnected && wifiInfo.rssiDbm in -120..-1) wifiInfo.rssiDbm else null,
        linkSpeedMbps = if (wifiInfo.isConnected && wifiInfo.linkSpeedMbps > 0) wifiInfo.linkSpeedMbps else null
    )
}

fun defaultRouterPosition(size: PlaceSize): Pair<Float, Float> = when (size) {
    PlaceSize.SMALL -> -1.25f to 0.42f
    PlaceSize.MEDIUM -> -1.65f to 0.42f
    PlaceSize.LARGE -> -1.92f to 0.02f
    PlaceSize.DUPLEX -> -1.52f to 0.42f
}

fun buildFloorPlan(
    size: PlaceSize,
    anchorRssiDbm: Int,
    measurements: List<RoomMeasurement>,
    roomLabelLookup: (String) -> String,
    customRouterPos: Pair<Float, Float>? = null,
    customRouterFloor: Int = 0
): FloorPlanSpec {
    val baseRssi = anchorRssiDbm.coerceIn(-88, -32)
    val defaultPos = defaultRouterPosition(size)
    val halfW = size.width * 0.5f
    val halfD = size.depth * 0.5f
    val routerX = (customRouterPos?.first ?: defaultPos.first).coerceIn(-halfW + 0.18f, halfW - 0.18f)
    val routerY = (customRouterPos?.second ?: defaultPos.second).coerceIn(-halfD + 0.18f, halfD - 0.18f)
    val routerFloor = if (size.floorCount > 1) customRouterFloor.coerceIn(0, size.floorCount - 1) else 0

    val (rawRooms, furniture) = when (size) {
        PlaceSize.SMALL -> {
            val rooms = listOf(
                FloorPlanRoom("living", "roomLivingRoom", -1.8f, -1.1f, -0.22f, 1.1f, 0, wallPenaltyDb = 0, labelOffsetZ = 0.54f),
                FloorPlanRoom("dining", "roomDining", -0.22f, -1.1f, 0.46f, 1.1f, 0, wallPenaltyDb = 5, labelOffsetZ = 0.58f),
                FloorPlanRoom("kitchen", "roomKitchen", 0.46f, -1.1f, 1.8f, 0.05f, 0, wallPenaltyDb = 9, labelOffsetZ = 0.60f),
                FloorPlanRoom("bedroom", "roomBedroom", 0.46f, 0.05f, 1.8f, 1.1f, 0, wallPenaltyDb = 9, labelOffsetZ = 0.54f)
            )
            val furn = listOf(
                FloorPlanFurniture(FurnitureType.ROUTER, routerX, routerY, 0.26f, 0.20f, 0.14f, 0),
                FloorPlanFurniture(FurnitureType.SOFA_SET, -1.00f, -0.42f, 0.58f, 0.34f, 0.22f, 0),
                FloorPlanFurniture(FurnitureType.DINING_TABLE, 0.12f, 0.05f, 0.34f, 0.28f, 0.15f, 0),
                FloorPlanFurniture(FurnitureType.KITCHEN_COUNTER, 1.14f, -0.55f, 0.68f, 0.26f, 0.24f, 0),
                FloorPlanFurniture(FurnitureType.BED, 1.14f, 0.58f, 0.62f, 0.50f, 0.16f, 0)
            )
            rooms to furn
        }

        PlaceSize.MEDIUM -> {
            val rooms = listOf(
                FloorPlanRoom("living", "roomLivingRoom", -2.2f, -1.15f, -0.65f, 1.15f, 0, wallPenaltyDb = 0, labelOffsetZ = 0.54f),
                FloorPlanRoom("dining", "roomDining", -0.65f, -1.15f, 0.35f, -0.02f, 0, wallPenaltyDb = 5, labelOffsetZ = 0.62f),
                FloorPlanRoom("kitchen", "roomKitchen", -0.65f, -0.02f, 0.35f, 1.15f, 0, wallPenaltyDb = 7, labelOffsetZ = 0.50f),
                FloorPlanRoom("bedroom", "roomBedroom", 0.35f, -1.15f, 2.2f, 0.05f, 0, wallPenaltyDb = 11, labelOffsetZ = 0.64f),
                FloorPlanRoom("bedroom2", "roomBedroom2", 0.35f, 0.05f, 2.2f, 1.15f, 0, wallPenaltyDb = 12, labelOffsetZ = 0.54f)
            )
            val furn = listOf(
                FloorPlanFurniture(FurnitureType.ROUTER, routerX, routerY, 0.26f, 0.20f, 0.14f, 0),
                FloorPlanFurniture(FurnitureType.SOFA_SET, -1.42f, -0.40f, 0.60f, 0.34f, 0.22f, 0),
                FloorPlanFurniture(FurnitureType.DINING_TABLE, -0.15f, -0.58f, 0.38f, 0.30f, 0.15f, 0),
                FloorPlanFurniture(FurnitureType.KITCHEN_COUNTER, -0.15f, 0.62f, 0.68f, 0.26f, 0.24f, 0),
                FloorPlanFurniture(FurnitureType.BED, 1.30f, -0.55f, 0.60f, 0.52f, 0.16f, 0),
                FloorPlanFurniture(FurnitureType.BED, 1.30f, 0.62f, 0.60f, 0.52f, 0.16f, 0)
            )
            rooms to furn
        }

        PlaceSize.LARGE -> {
            val rooms = listOf(
                FloorPlanRoom("living", "roomLivingRoom", -2.5f, -1.3f, -0.82f, 0.35f, 0, wallPenaltyDb = 0, labelOffsetZ = 0.56f),
                FloorPlanRoom("kitchen", "roomKitchen", -2.5f, 0.35f, -0.82f, 1.3f, 0, wallPenaltyDb = 6, labelOffsetZ = 0.46f),
                FloorPlanRoom("dining", "roomDining", -0.82f, 0.22f, 0.56f, 1.3f, 0, wallPenaltyDb = 6, labelOffsetZ = 0.52f),
                FloorPlanRoom("bedroom", "roomBedroom", -0.82f, -1.3f, 0.56f, 0.22f, 0, wallPenaltyDb = 7, labelOffsetZ = 0.66f),
                FloorPlanRoom("bedroom2", "roomBedroom2", 0.56f, -1.3f, 2.5f, -0.02f, 0, wallPenaltyDb = 13, labelOffsetZ = 0.66f),
                FloorPlanRoom("bedroom3", "roomBedroom3", 0.56f, -0.02f, 2.5f, 1.3f, 0, wallPenaltyDb = 13, labelOffsetZ = 0.54f)
            )
            val furn = listOf(
                FloorPlanFurniture(FurnitureType.ROUTER, routerX, routerY, 0.26f, 0.20f, 0.14f, 0),
                FloorPlanFurniture(FurnitureType.SOFA_SET, -1.66f, -0.78f, 0.62f, 0.34f, 0.22f, 0),
                FloorPlanFurniture(FurnitureType.KITCHEN_COUNTER, -1.66f, 0.86f, 0.78f, 0.28f, 0.24f, 0),
                FloorPlanFurniture(FurnitureType.DINING_TABLE, -0.13f, 0.76f, 0.42f, 0.30f, 0.15f, 0),
                FloorPlanFurniture(FurnitureType.BED, -0.13f, -0.58f, 0.60f, 0.52f, 0.16f, 0),
                FloorPlanFurniture(FurnitureType.BED, 1.54f, -0.66f, 0.60f, 0.52f, 0.16f, 0),
                FloorPlanFurniture(FurnitureType.BED, 1.54f, 0.64f, 0.60f, 0.52f, 0.16f, 0)
            )
            rooms to furn
        }

        PlaceSize.DUPLEX -> {
            val rooms = listOf(
                FloorPlanRoom("living", "roomLivingRoom", -2.1f, -1.15f, -0.45f, 1.15f, 0, wallPenaltyDb = 0, labelOffsetZ = 0.50f),
                FloorPlanRoom("dining", "roomDining", -0.45f, -1.15f, 0.45f, 1.15f, 0, wallPenaltyDb = 5, labelOffsetZ = 0.52f),
                FloorPlanRoom("kitchen", "roomKitchen", 0.45f, -1.15f, 2.1f, 1.15f, 0, wallPenaltyDb = 9, labelOffsetZ = 0.50f),
                FloorPlanRoom("bedroom", "roomBedroom", -2.1f, -1.15f, 0.0f, 1.15f, 1, wallPenaltyDb = 11, labelOffsetZ = 0.54f),
                FloorPlanRoom("bedroom2", "roomBedroom2", 0.0f, -1.15f, 2.1f, 1.15f, 1, wallPenaltyDb = 17, labelOffsetZ = 0.54f)
            )
            val furn = listOf(
                FloorPlanFurniture(FurnitureType.ROUTER, routerX, routerY, 0.26f, 0.20f, 0.14f, routerFloor),
                FloorPlanFurniture(FurnitureType.SOFA_SET, -1.26f, -0.36f, 0.62f, 0.34f, 0.22f, 0),
                FloorPlanFurniture(FurnitureType.DINING_TABLE, 0.0f, 0.05f, 0.40f, 0.30f, 0.15f, 0),
                FloorPlanFurniture(FurnitureType.KITCHEN_COUNTER, 1.28f, 0.05f, 0.76f, 0.28f, 0.24f, 0),
                FloorPlanFurniture(FurnitureType.BED, -1.05f, -0.10f, 0.64f, 0.54f, 0.16f, 1),
                FloorPlanFurniture(FurnitureType.BED, 1.05f, -0.10f, 0.64f, 0.54f, 0.16f, 1)
            )
            rooms to furn
        }
    }

    val interiorWallsGround = collectInteriorWalls(rawRooms, floor = 0, halfW = halfW, halfD = halfD)
    val interiorWallsUpper = if (size.floorCount > 1) collectInteriorWalls(rawRooms, floor = 1, halfW = halfW, halfD = halfD) else emptyList()
    val measurementByRoomKey = measurements.associateBy { it.roomName.trim().lowercase() }

    val populatedRooms = rawRooms.map { room ->
        val dist = hypot(room.centerX - routerX, room.centerY - routerY)
        val floorLoss = if (room.floor != routerFloor) 13f else 0f
        val walls = if (room.floor > 0) interiorWallsUpper else interiorWallsGround
        val wallLoss = (countWallsCrossed(routerX, routerY, room.centerX, room.centerY, walls) * 5.8f)
            .coerceAtMost(17f)
        val distanceLoss = dist * 7.6f
        val estimated = (baseRssi - distanceLoss - wallLoss - floorLoss)
            .roundToInt()
            .coerceIn(-92, -30)

        val localizedName = roomLabelLookup(room.labelKey).trim().lowercase()
        val match = measurementByRoomKey[localizedName]
            ?: measurementByRoomKey[room.labelKey.lowercase()]
            ?: measurementByRoomKey[room.id.lowercase()]
            ?: measurements.firstOrNull { m ->
                val norm = m.roomName.trim().lowercase()
                (room.id == "living" && (norm.contains("living") || norm.contains("লিভিং"))) ||
                    (room.id == "dining" && (norm.contains("dining") || norm.contains("ডাইনিং"))) ||
                    (room.id == "kitchen" && (norm.contains("kitchen") || norm.contains("রান্না"))) ||
                    (room.id == "bedroom" && (norm == "bedroom" || norm == "বেডরুম")) ||
                    (room.id == "bedroom2" && (norm.contains("bedroom 2") || norm.contains("বেডরুম ২"))) ||
                    (room.id == "bedroom3" && (norm.contains("bedroom 3") || norm.contains("বেডরুম ৩")))
            }

        room.copy(
            estimatedRssiDbm = estimated,
            measuredRssiDbm = match?.rssiDbm,
            sampleCount = match?.sampleCount ?: 0
        )
    }

    return FloorPlanSpec(
        size = size,
        routerX = routerX,
        routerY = routerY,
        routerFloor = routerFloor,
        rooms = populatedRooms,
        furniture = furniture
    )
}

private data class WallSeg2D(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

private fun collectInteriorWalls(
    rooms: List<FloorPlanRoom>,
    floor: Int,
    halfW: Float,
    halfD: Float
): List<WallSeg2D> {
    val eps = 0.05f
    val seen = mutableSetOf<String>()
    val result = mutableListOf<WallSeg2D>()

    fun addIfInterior(x1: Float, y1: Float, x2: Float, y2: Float) {
        val isOuter =
            (abs(x1 - x2) < eps && abs(abs(x1) - halfW) < eps) ||
                (abs(y1 - y2) < eps && abs(abs(y1) - halfD) < eps)
        if (isOuter) return

        val aKey = "${(x1 * 20).roundToInt()},${(y1 * 20).roundToInt()}"
        val bKey = "${(x2 * 20).roundToInt()},${(y2 * 20).roundToInt()}"
        val key = if (aKey < bKey) "$aKey|$bKey" else "$bKey|$aKey"
        if (seen.add(key)) {
            result.add(WallSeg2D(x1, y1, x2, y2))
        }
    }

    rooms.filter { it.floor == floor }.forEach { room ->
        addIfInterior(room.xMin, room.yMin, room.xMax, room.yMin)
        addIfInterior(room.xMax, room.yMin, room.xMax, room.yMax)
        addIfInterior(room.xMax, room.yMax, room.xMin, room.yMax)
        addIfInterior(room.xMin, room.yMax, room.xMin, room.yMin)
    }
    return result
}

private fun countWallsCrossed(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    walls: List<WallSeg2D>
): Int {
    var count = 0
    for (w in walls) {
        if (segmentsIntersect(x1, y1, x2, y2, w.x1, w.y1, w.x2, w.y2)) {
            count++
        }
    }
    return count
}

private fun segmentsIntersect(
    ax: Float, ay: Float, bx: Float, by: Float,
    cx: Float, cy: Float, dx: Float, dy: Float
): Boolean {
    fun cross(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float): Float {
        return (qx - px) * (ry - py) - (qy - py) * (rx - px)
    }
    val d1 = cross(cx, cy, dx, dy, ax, ay)
    val d2 = cross(cx, cy, dx, dy, bx, by)
    val d3 = cross(ax, ay, bx, by, cx, cy)
    val d4 = cross(ax, ay, bx, by, dx, dy)

    return ((d1 > 0f && d2 < 0f) || (d1 < 0f && d2 > 0f)) &&
        ((d3 > 0f && d4 < 0f) || (d3 < 0f && d4 > 0f))
}

fun estimatePointRssi(
    spec: FloorPlanSpec,
    anchorRssiDbm: Int,
    px: Float,
    py: Float,
    floor: Int
): Float {
    val base = anchorRssiDbm.coerceIn(-88, -32).toFloat()
    val halfW = spec.size.width * 0.5f
    val halfD = spec.size.depth * 0.5f
    val walls = collectInteriorWalls(spec.rooms, floor, halfW, halfD)
    val wallLoss = (countWallsCrossed(spec.routerX, spec.routerY, px, py, walls) * 5.8f)
        .coerceAtMost(17f)
    val dist = hypot(px - spec.routerX, py - spec.routerY)
    val floorLoss = if (floor != spec.routerFloor) 13f else 0f

    val containingRoom = spec.rooms.firstOrNull { r ->
        r.floor == floor && px in r.xMin..r.xMax && py in r.yMin..r.yMax
    }

    val modelEstimate = (base - dist * 8.0f - wallLoss - floorLoss)
        .coerceIn(-94f, -30f)

    // If the room has a real measured RSSI, anchor the room's heatmap gradient to it
    val measured = containingRoom?.measuredRssiDbm?.toFloat()
    return if (measured != null) {
        val roomCenterDist = hypot(px - containingRoom.centerX, py - containingRoom.centerY)
        val variation = (modelEstimate - containingRoom.estimatedRssiDbm) * 0.35f
        val blend = (1f - (roomCenterDist / 1.4f)).coerceIn(0.45f, 1f)
        ((measured + variation) * blend + modelEstimate * (1f - blend)).coerceIn(-94f, -30f)
    } else {
        modelEstimate
    }
}

fun computeVerdict(spec: FloorPlanSpec): HeatmapVerdict {
    val weakest = spec.rooms.minByOrNull { it.displayRssiDbm }
        ?: return HeatmapVerdict("green", "roomLivingRoom", 4, false, -45, true, false)
    val bars = weakest.signalBars
    val differentFloor = weakest.floor != spec.routerFloor
    return when {
        bars >= 3 -> HeatmapVerdict(
            level = "green",
            weakestRoomKey = weakest.labelKey,
            weakestBars = bars,
            isUpstairs = weakest.floor > 0,
            weakestDbm = weakest.displayRssiDbm,
            allGood = true,
            isDifferentFloor = differentFloor
        )
        bars == 2 -> HeatmapVerdict(
            level = "yellow",
            weakestRoomKey = weakest.labelKey,
            weakestBars = bars,
            isUpstairs = weakest.floor > 0,
            weakestDbm = weakest.displayRssiDbm,
            allGood = false,
            isDifferentFloor = differentFloor
        )
        else -> HeatmapVerdict(
            level = "red",
            weakestRoomKey = weakest.labelKey,
            weakestBars = bars,
            isUpstairs = weakest.floor > 0,
            weakestDbm = weakest.displayRssiDbm,
            allGood = false,
            isDifferentFloor = differentFloor
        )
    }
}

private data class PlanTuple(
    val routerX: Float,
    val routerY: Float,
    val rooms: List<FloorPlanRoom>,
    val furniture: List<FloorPlanFurniture>
)
