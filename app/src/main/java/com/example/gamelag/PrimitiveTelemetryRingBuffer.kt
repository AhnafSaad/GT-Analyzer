package com.example.gamelag

/**
 * Thread-safe, fixed-size Primitive Structure-of-Arrays (SoA) ring buffer.
 *
 * Capacity defaults to 3600 samples (2 hours at 2-second intervals, ~93 KB total RAM)
 * with zero per-tick object allocations. Uses -1f sentinel for RTT timeout/packet loss
 * and Short.MIN_VALUE when Wi-Fi RSSI is unavailable.
 */
class PrimitiveTelemetryRingBuffer(val capacity: Int = DEFAULT_CAPACITY) {

    init {
        require(capacity > 0) { "Ring buffer capacity must be positive" }
    }

    private val timestampsMs = LongArray(capacity)
    private val gatewayRttMs = FloatArray(capacity)
    private val gameRttMs = FloatArray(capacity)
    private val wifiRssiDbm = ShortArray(capacity)
    private val ramUsedPct = FloatArray(capacity)
    private val batteryTempTenthC = ShortArray(capacity)
    private val thermalStatus = ByteArray(capacity)
    private val flags = ByteArray(capacity)
    private val cpuAvgMhz = ShortArray(capacity)
    private val thermalHeadroomPct = ShortArray(capacity)

    private var writeIndex = 0
    private var count = 0

    @Synchronized
    fun append(
        timestampMs: Long,
        gatewayRtt: Float,
        gameRtt: Float,
        rssiDbm: Short,
        ramPct: Float,
        tempTenthC: Short,
        thermal: Byte,
        sampleFlags: Byte,
        avgCpuMhz: Short = CPU_MHZ_UNAVAILABLE,
        thermalHeadroom: Short = HEADROOM_UNAVAILABLE
    ) {
        val idx = writeIndex
        timestampsMs[idx] = timestampMs
        gatewayRttMs[idx] = gatewayRtt
        gameRttMs[idx] = gameRtt
        wifiRssiDbm[idx] = rssiDbm
        ramUsedPct[idx] = ramPct
        batteryTempTenthC[idx] = tempTenthC
        thermalStatus[idx] = thermal
        flags[idx] = sampleFlags
        cpuAvgMhz[idx] = avgCpuMhz
        thermalHeadroomPct[idx] = thermalHeadroom

        writeIndex = (idx + 1) % capacity
        if (count < capacity) {
            count++
        }
    }

    @Synchronized
    fun clear() {
        writeIndex = 0
        count = 0
    }

    @Synchronized
    fun size(): Int = count

    @Synchronized
    fun snapshot(): TelemetrySnapshot = snapshotInternal(count)

    @Synchronized
    fun snapshotRecent(maxCount: Int): TelemetrySnapshot {
        val takeCount = count.coerceAtMost(maxCount.coerceAtLeast(0))
        return snapshotInternal(takeCount)
    }

    private fun snapshotInternal(takeCount: Int): TelemetrySnapshot {
        if (takeCount == 0) {
            return TelemetrySnapshot.EMPTY
        }
        val tsOut = LongArray(takeCount)
        val gwOut = FloatArray(takeCount)
        val gameOut = FloatArray(takeCount)
        val rssiOut = ShortArray(takeCount)
        val ramOut = FloatArray(takeCount)
        val tempOut = ShortArray(takeCount)
        val thermalOut = ByteArray(takeCount)
        val flagsOut = ByteArray(takeCount)
        val cpuOut = ShortArray(takeCount)
        val headroomOut = ShortArray(takeCount)

        val startOffset = (writeIndex - takeCount + capacity) % capacity
        for (i in 0 until takeCount) {
            val src = (startOffset + i) % capacity
            tsOut[i] = timestampsMs[src]
            gwOut[i] = gatewayRttMs[src]
            gameOut[i] = gameRttMs[src]
            rssiOut[i] = wifiRssiDbm[src]
            ramOut[i] = ramUsedPct[src]
            tempOut[i] = batteryTempTenthC[src]
            thermalOut[i] = thermalStatus[src]
            flagsOut[i] = flags[src]
            cpuOut[i] = cpuAvgMhz[src]
            headroomOut[i] = thermalHeadroomPct[src]
        }

        return TelemetrySnapshot(
            timestampsMs = tsOut,
            gatewayRttMs = gwOut,
            gameRttMs = gameOut,
            wifiRssiDbm = rssiOut,
            ramUsedPct = ramOut,
            batteryTempTenthC = tempOut,
            thermalStatus = thermalOut,
            flags = flagsOut,
            cpuAvgMhz = cpuOut,
            thermalHeadroomPct = headroomOut
        )
    }

    companion object {
        const val DEFAULT_CAPACITY = 3600
        const val RTT_LOSS_SENTINEL = -1f
        const val RSSI_UNAVAILABLE: Short = Short.MIN_VALUE
        const val CPU_MHZ_UNAVAILABLE: Short = -1
        const val HEADROOM_UNAVAILABLE: Short = -1

        const val FLAG_IS_WIFI: Int = 1
        const val FLAG_TCP_FALLBACK: Int = 2
        const val FLAG_LOW_MEMORY: Int = 4
    }
}

class TelemetrySnapshot(
    val timestampsMs: LongArray,
    val gatewayRttMs: FloatArray,
    val gameRttMs: FloatArray,
    val wifiRssiDbm: ShortArray,
    val ramUsedPct: FloatArray,
    val batteryTempTenthC: ShortArray,
    val thermalStatus: ByteArray,
    val flags: ByteArray,
    val cpuAvgMhz: ShortArray = ShortArray(0),
    val thermalHeadroomPct: ShortArray = ShortArray(0)
) {
    val size: Int get() = timestampsMs.size

    companion object {
        val EMPTY = TelemetrySnapshot(
            timestampsMs = LongArray(0),
            gatewayRttMs = FloatArray(0),
            gameRttMs = FloatArray(0),
            wifiRssiDbm = ShortArray(0),
            ramUsedPct = FloatArray(0),
            batteryTempTenthC = ShortArray(0),
            thermalStatus = ByteArray(0),
            flags = ByteArray(0),
            cpuAvgMhz = ShortArray(0),
            thermalHeadroomPct = ShortArray(0)
        )
    }
}
