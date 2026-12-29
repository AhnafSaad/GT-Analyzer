package com.example.gamelag

import java.io.File
import java.util.Locale

/**
 * Best-effort, Google Play compliant CPU clock-speed reader using standard sysfs cpufreq nodes.
 *
 * Reports real active CPU clock frequency (MHz / GHz) across readable cores. Never computes or
 * pretends to show fake % CPU utilization, and returns unavailable (-1) when SELinux or vendor
 * firmware blocks cpufreq access.
 */
data class CpuClockReading(
    val avgMhz: Int = -1,
    val maxMhz: Int = -1,
    val activeCores: Int = 0
) {
    val isAvailable: Boolean get() = avgMhz > 0

    companion object {
        val UNAVAILABLE = CpuClockReading()
    }
}

fun formatCpuClockMhz(mhz: Int): String {
    return when {
        mhz <= 0 -> "N/A"
        mhz >= 1000 -> "${"%.2f".format(Locale.US, mhz / 1000.0)} GHz"
        else -> "$mhz MHz"
    }
}

class DeviceCpuReader {

    private data class CoreEntry(
        val curFreqFile: File,
        val maxFreqKhz: Long
    )

    @Volatile
    private var initialized = false

    @Volatile
    private var cores: List<CoreEntry> = emptyList()

    fun read(): CpuClockReading {
        val cachedCores = ensureInitialized()
        if (cachedCores.isEmpty()) return CpuClockReading.UNAVAILABLE

        var curKhzSum = 0L
        var maxCurKhz = 0L
        var maxCapKhz = 0L
        var readableCount = 0

        for (i in cachedCores.indices) {
            val core = cachedCores[i]
            val curKhz = readPositiveLong(core.curFreqFile) ?: continue
            curKhzSum += curKhz
            if (curKhz > maxCurKhz) maxCurKhz = curKhz
            if (core.maxFreqKhz > maxCapKhz) maxCapKhz = core.maxFreqKhz
            readableCount++
        }

        if (readableCount == 0) return CpuClockReading.UNAVAILABLE

        val avgMhz = ((curKhzSum / readableCount) / 1000L).toInt().coerceAtLeast(1)
        val maxMhz = (maxOf(maxCurKhz, maxCapKhz) / 1000L).toInt().coerceAtLeast(avgMhz)
        return CpuClockReading(
            avgMhz = avgMhz,
            maxMhz = maxMhz,
            activeCores = readableCount
        )
    }

    @Synchronized
    private fun ensureInitialized(): List<CoreEntry> {
        if (initialized) return cores
        initialized = true
        val coreLimit = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)
        val found = ArrayList<CoreEntry>(coreLimit)
        for (i in 0 until coreLimit) {
            val baseDir = File("/sys/devices/system/cpu/cpu$i/cpufreq")
            val curFile = File(baseDir, "scaling_cur_freq")
            if (readPositiveLong(curFile) != null) {
                val maxKhz = readPositiveLong(File(baseDir, "cpuinfo_max_freq"))
                    ?: readPositiveLong(File(baseDir, "scaling_max_freq"))
                    ?: 0L
                found.add(CoreEntry(curFreqFile = curFile, maxFreqKhz = maxKhz))
            }
        }
        cores = found
        return found
    }

    private fun readPositiveLong(file: File): Long? {
        return try {
            if (!file.canRead()) return null
            val text = file.bufferedReader(bufferSize = 64).use { it.readLine() } ?: return null
            val value = text.trim().toLongOrNull() ?: return null
            if (value > 0L) value else null
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
