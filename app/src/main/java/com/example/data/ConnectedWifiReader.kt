package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Reads connected Wi-Fi RSSI using ConnectivityManager.NetworkCallback with
 * FLAG_INCLUDE_LOCATION_INFO on API 31+, and WifiManager.connectionInfo below API 31.
 */
object ConnectedWifiReader {

    private const val VALID_RSSI_MIN = -120
    private const val VALID_RSSI_MAX = -1
    private const val SAMPLE_TIMEOUT_MS = 450L

    fun isConnectedToWifi(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNetwork = cm?.activeNetwork
            val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (caps != null) {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            } else {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val info = wifiManager?.connectionInfo
                wifiManager?.isWifiEnabled == true && info != null && info.networkId != -1
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Collects Wi-Fi RSSI readings every [intervalMs] for [durationMs] (default 3s / 500ms = 6 samples)
     * and returns Pair(averageRssiDbm, sampleCount), or null if no valid reading (-120..-1 dBm) was obtained.
     */
    suspend fun measureAverageRssi(
        context: Context,
        durationMs: Long = 3000L,
        intervalMs: Long = 500L,
        onProgress: (Float) -> Unit = {}
    ): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val totalSamples = (durationMs / intervalMs).toInt().coerceAtLeast(1)
        val validSamples = mutableListOf<Int>()

        for (index in 0 until totalSamples) {
            val sampleStart = System.currentTimeMillis()
            val rssi = readSingleRssi(context)
            if (rssi != null && rssi in VALID_RSSI_MIN..VALID_RSSI_MAX) {
                validSamples.add(rssi)
            }

            val progress = (index + 1).toFloat() / totalSamples.toFloat()
            withContext(Dispatchers.Main) {
                onProgress(progress.coerceIn(0f, 1f))
            }

            if (index < totalSamples - 1) {
                val elapsed = System.currentTimeMillis() - sampleStart
                val remainingDelay = (intervalMs - elapsed).coerceAtLeast(0L)
                if (remainingDelay > 0L) {
                    delay(remainingDelay)
                }
            }
        }

        if (validSamples.isEmpty()) {
            return@withContext null
        }

        val averageDbm = validSamples.average().roundToInt().coerceIn(VALID_RSSI_MIN, VALID_RSSI_MAX)
        Pair(averageDbm, validSamples.size)
    }

    private suspend fun readSingleRssi(context: Context): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callbackRssi = readRssiViaNetworkCallback(context)
            if (callbackRssi != null && callbackRssi in VALID_RSSI_MIN..VALID_RSSI_MAX) {
                return callbackRssi
            }
            return null
        }
        return readRssiLegacy(context)
    }

    private suspend fun readRssiViaNetworkCallback(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null

        return withTimeoutOrNull(SAMPLE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val resumed = AtomicBoolean(false)

                val callback = object : ConnectivityManager.NetworkCallback(
                    FLAG_INCLUDE_LOCATION_INFO
                ) {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities
                    ) {
                        if (!networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                            return
                        }
                        val wifiInfo = networkCapabilities.transportInfo as? WifiInfo ?: return
                        val rssi = wifiInfo.rssi
                        if (rssi in VALID_RSSI_MIN..VALID_RSSI_MAX && resumed.compareAndSet(false, true)) {
                            try {
                                cm.unregisterNetworkCallback(this)
                            } catch (_: Exception) {}
                            if (continuation.isActive) {
                                continuation.resume(rssi)
                            }
                        }
                    }

                    override fun onLost(network: Network) {
                        if (resumed.compareAndSet(false, true)) {
                            try {
                                cm.unregisterNetworkCallback(this)
                            } catch (_: Exception) {}
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    }
                }

                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()

                try {
                    cm.registerNetworkCallback(request, callback)
                } catch (_: Exception) {
                    if (resumed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(null)
                    }
                }

                continuation.invokeOnCancellation {
                    try {
                        cm.unregisterNetworkCallback(callback)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readRssiLegacy(context: Context): Int? {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val wifiInfo = wifiManager?.connectionInfo ?: return null
            val rssi = wifiInfo.rssi
            if (rssi in VALID_RSSI_MIN..VALID_RSSI_MAX) rssi else null
        } catch (_: Exception) {
            null
        }
    }
}
