package com.example.gamelag

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ConfigRepository
import com.example.data.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class GameLagMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val configRepo = ConfigRepository()
    private val ringBuffer = PrimitiveTelemetryRingBuffer()
    private val cpuReader = DeviceCpuReader()
    private val isStopping = AtomicBoolean(false)

    private var monitorJob: Job? = null
    private var activePresetId: String = ""
    private var isCustomHostSession: Boolean = false
    private var activeTargetName: String = "Free Fire"
    private var activeTargetHost: String = "ec2.ap-southeast-1.amazonaws.com"
    private var activeGatewayIp: String = "192.168.0.1"
    private var startTimeMs: Long = 0L
    private var useTcpFallbackForTarget: Boolean = false

    private val cachedWifiRssi = AtomicInteger(PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE.toInt())
    private val cachedIsWifi = AtomicBoolean(false)
    private var networkCallbackRegistered = false

    private var connectivityManager: ConnectivityManager? = null
    private var powerManager: PowerManager? = null
    private var activityManager: ActivityManager? = null
    private var notificationManager: NotificationManager? = null
    private val reusableMemInfo = ActivityManager.MemoryInfo()

    private val wifiCallback: ConnectivityManager.NetworkCallback by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    updateWifiCacheFromCapabilities(caps)
                }

                override fun onLost(network: Network) {
                    cachedIsWifi.set(false)
                    cachedWifiRssi.set(PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE.toInt())
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    updateWifiCacheFromCapabilities(caps)
                }

                override fun onLost(network: Network) {
                    cachedIsWifi.set(false)
                    cachedWifiRssi.set(PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE.toInt())
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAndAnalyze()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (monitorJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                isStopping.set(false)
                val targetName = intent.getStringExtra(EXTRA_TARGET_NAME)?.trim().orEmpty().ifEmpty { "Game Server" }
                val rawHost = intent.getStringExtra(EXTRA_TARGET_HOST)?.trim().orEmpty()
                activePresetId = intent.getStringExtra(EXTRA_PRESET_ID)?.trim().orEmpty()
                isCustomHostSession = intent.getBooleanExtra(EXTRA_IS_CUSTOM_HOST, false)
                activeTargetName = targetName
                activeTargetHost = GameLagDiagnosisEngine.sanitizeHost(rawHost, fallback = "1.1.1.1")
                activeGatewayIp = NetworkUtils.getDefaultGateway(this)
                startTimeMs = System.currentTimeMillis()
                ringBuffer.clear()

                val initialNotification = buildNotification("Starting $activeTargetName monitor…")
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        startForeground(
                            NOTIFICATION_ID,
                            initialNotification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, initialNotification)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Unable to enter foreground: ${e.message}")
                    GameLagSessionBus.setPhase(GameLagPhase.IDLE)
                    stopSelf()
                    return START_NOT_STICKY
                }

                registerWifiCallback()
                GameLagSessionBus.setPhase(GameLagPhase.MONITORING)
                startTelemetryLoop()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout hit (startId=$startId, type=$fgsType); finalizing report.")
        stopAndAnalyze()
    }

    override fun onDestroy() {
        unregisterWifiCallback()
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTelemetryLoop() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            try {
                // Auto-select target: strictly prefer previously discovered REAL match servers (MATCH_UDP),
                // then custom-port GAME_TCP, then static candidateHosts.
                // Never let a port-443 CDN edge (e.g. CloudFront 54.192.x.x) hijack the ping target.
                val presetMatch = defaultGameServerPresets().firstOrNull {
                    (activePresetId.isNotBlank() && it.id.equals(activePresetId, ignoreCase = true)) ||
                        it.name.equals(activeTargetName, ignoreCase = true) ||
                        it.host.equals(activeTargetHost, ignoreCase = true)
                }
                if (activePresetId.isBlank() && presetMatch != null) {
                    activePresetId = presetMatch.id
                }
                val savedServers = if (!isCustomHostSession && activePresetId.isNotBlank()) {
                    configRepo.loadDiscoveredServersForPreset(this@GameLagMonitorService, activePresetId)
                } else {
                    emptyList()
                }
                val savedMatchServers = savedServers.filter { classifyServerFlow(it) == ServerFlowRole.MATCH_UDP }
                val savedGameTcp = savedServers.filter { classifyServerFlow(it) == ServerFlowRole.GAME_TCP }

                val fallbackHosts = if (isCustomHostSession) {
                    listOf(activeTargetHost)
                } else {
                    presetMatch?.candidateHosts?.distinct()?.takeIf { it.isNotEmpty() }
                        ?: listOf(activeTargetHost)
                }

                var lockedMatchServer: DetectedServerIp? = savedMatchServers.firstOrNull() ?: savedGameTcp.firstOrNull()
                var probeHost: String
                if (savedMatchServers.isNotEmpty()) {
                    // Use the highest-scoring real match server directly instead of picking lowest-RTT CDN
                    val topMatch = savedMatchServers.first()
                    activeTargetHost = topMatch.ip
                    probeHost = topMatch.ip
                    useTcpFallbackForTarget = false
                    Log.i(TAG, "Starting on saved REAL MATCH_UDP server for $activeTargetName: ${topMatch.ip}:${topMatch.port}")
                } else if (savedGameTcp.isNotEmpty()) {
                    val topTcp = savedGameTcp.first()
                    lockedMatchServer = topTcp
                    activeTargetHost = topTcp.ip
                    probeHost = topTcp.ip
                    useTcpFallbackForTarget = false
                    Log.i(TAG, "Starting on saved GAME_TCP server for $activeTargetName: ${topTcp.ip}:${topTcp.port}")
                } else {
                    val (bestHost, bestIp, bestUsedTcp) = selectFastestReachableTarget(fallbackHosts)
                    activeTargetHost = bestHost
                    probeHost = bestIp
                    useTcpFallbackForTarget = bestUsedTcp
                    Log.i(TAG, "Starting on fallback regional target for $activeTargetName: $bestHost ($probeHost), tcpFallback=$bestUsedTcp")
                }

                var tick = 0
                var maxThermalSeen = 0
                var lastHeadroomThermal = 0
                var lastHeadroomPct = -1
                var headroomUnsupported = false
                var consecutiveTargetMisses = 0

                while (isActive && !isStopping.get()) {
                    val tickStart = System.currentTimeMillis()

                    // Live Match Server Lock: lock onto a confirmed bidirectional MATCH_UDP server
                    // (games/voice-video calls) or GAME_TCP server (e.g., Clash of Clans :9339, WhatsApp/Messenger :5222).
                    // MATCH_UDP always outranks GAME_TCP in matchServerScore(), so active calls/matches upgrade automatically.
                    if (!isCustomHostSession) {
                        val liveCaptured = GameLagSessionBus.detectedServerIps.value
                        val liveMatch = selectBestMatchServer(
                            servers = liveCaptured,
                            requireRealMatchRole = true,
                            allowGameTcp = true
                        )
                        if (liveMatch != null && (isLikelyConfirmedMatchServer(liveMatch) || isLikelyConfirmedGameTcpServer(liveMatch))) {
                            val currentLocked = lockedMatchServer
                            val isNewMatchIp = currentLocked == null ||
                                currentLocked.ip != liveMatch.ip ||
                                currentLocked.port != liveMatch.port
                            val shouldSwitch = when {
                                currentLocked == null -> true
                                currentLocked.ip == liveMatch.ip -> {
                                    lockedMatchServer = liveMatch // refresh live packet/byte counters
                                    false
                                }
                                else -> {
                                    val oldSilent = (System.currentTimeMillis() - currentLocked.lastSeenMs) > 15_000L
                                    val newScore = liveMatch.matchServerScore()
                                    val oldScore = currentLocked.matchServerScore()
                                    oldSilent || newScore > (oldScore + 50_000L)
                                }
                            }
                            if (shouldSwitch && isNewMatchIp) {
                                lockedMatchServer = liveMatch
                                activeTargetHost = liveMatch.ip
                                probeHost = liveMatch.ip
                                useTcpFallbackForTarget = false
                                consecutiveTargetMisses = 0
                                val roleLabel = classifyServerFlow(liveMatch).name
                                Log.i(
                                    TAG,
                                    "LOCKED LIVE $roleLabel SERVER: ${liveMatch.ip}:${liveMatch.port} (${liveMatch.protocol}, pkts=${liveMatch.packetsSent + liveMatch.packetsReceived})"
                                )
                            } else if (currentLocked != null && currentLocked.ip == liveMatch.ip) {
                                lockedMatchServer = liveMatch
                            }
                        }
                    }

                    // Refresh gateway periodically in case DHCP/network changed
                    if (tick % 15 == 0) {
                        activeGatewayIp = NetworkUtils.getDefaultGateway(this@GameLagMonitorService)
                    }

                    // Concurrent Router + Game probes with strict per-tick timeout so timestamps stay aligned
                    val gwDeferred = async {
                        withTimeoutOrNull(1600L) {
                            GameLagDiagnosisEngine.probeWithFallback(
                                host = activeGatewayIp,
                                preferTcp = false,
                                timeoutMs = 1000
                            )
                        } ?: (PrimitiveTelemetryRingBuffer.RTT_LOSS_SENTINEL to false)
                    }
                    val lockedForProbe = lockedMatchServer
                    val targetTcpPort = if (
                        lockedForProbe != null &&
                        lockedForProbe.protocol.equals("TCP", ignoreCase = true) &&
                        lockedForProbe.port in 1..65535
                    ) {
                        lockedForProbe.port
                    } else {
                        443
                    }
                    val gameDeferred = async {
                        withTimeoutOrNull(1600L) {
                            GameLagDiagnosisEngine.probeWithFallback(
                                host = probeHost,
                                preferTcp = useTcpFallbackForTarget,
                                timeoutMs = 1000,
                                tcpPort = targetTcpPort
                            )
                        } ?: (PrimitiveTelemetryRingBuffer.RTT_LOSS_SENTINEL to useTcpFallbackForTarget)
                    }
                    val (gwRtt, _) = gwDeferred.await()
                    val (gameRtt, gameUsedTcp) = gameDeferred.await()
                    if (gameUsedTcp) {
                        useTcpFallbackForTarget = true
                    }
                    if (gameRtt < 0f) {
                        consecutiveTargetMisses++
                    } else {
                        consecutiveTargetMisses = 0
                    }
                    val targetIcmpBlocked = lockedMatchServer != null && consecutiveTargetMisses >= 2

                    // Wi-Fi RSSI (zero startScan() calls)
                    val isWifi = cachedIsWifi.get()
                    val rssiShort = if (isWifi) {
                        cachedWifiRssi.get().toShort()
                    } else {
                        PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE
                    }

                    // RAM via single reusable MemoryInfo object
                    val am = activityManager
                    var ramPct = 0f
                    var isLowMem = false
                    if (am != null) {
                        am.getMemoryInfo(reusableMemInfo)
                        val total = reusableMemInfo.totalMem.coerceAtLeast(1L)
                        val used = (total - reusableMemInfo.availMem).coerceAtLeast(0L)
                        ramPct = (used.toFloat() / total.toFloat()) * 100f
                        isLowMem = reusableMemInfo.lowMemory
                    }

                    // Battery temperature (tenths of C) universal fallback
                    val tempTenth = readBatteryTempTenthC()

                    // Thermal status + headroom strictly <= once every 12 seconds (every 6th tick)
                    var thermalLevel = readCurrentThermalStatus()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !headroomUnsupported && tick % 6 == 0) {
                        try {
                            val headroom = powerManager?.getThermalHeadroom(0) ?: Float.NaN
                            if (!headroom.isNaN() && headroom.isFinite() && headroom >= 0f) {
                                lastHeadroomPct = (headroom * 100f).roundToInt().coerceIn(0, 200)
                                lastHeadroomThermal = when {
                                    headroom > 1.0f -> 3 // Severe
                                    headroom > 0.95f -> 2 // Moderate
                                    headroom > 0.85f -> 1 // Light
                                    else -> 0
                                }
                            }
                        } catch (e: UnsupportedOperationException) {
                            headroomUnsupported = true
                            lastHeadroomPct = -1
                            Log.w(TAG, "getThermalHeadroom unsupported on this device; using battery temp only.")
                        } catch (e: Exception) {
                            Log.w(TAG, "getThermalHeadroom error: ${e.message}")
                        }
                    }
                    if (lastHeadroomThermal > thermalLevel) {
                        thermalLevel = lastHeadroomThermal
                    }
                    if (thermalLevel > maxThermalSeen) {
                        maxThermalSeen = thermalLevel
                    }

                    // Real active CPU clock frequency from sysfs cpufreq (returns -1 when blocked by SELinux).
                    val cpuReading = cpuReader.read()
                    val avgCpuMhzShort = if (cpuReading.isAvailable) {
                        cpuReading.avgMhz.coerceIn(1, Short.MAX_VALUE.toInt()).toShort()
                    } else {
                        PrimitiveTelemetryRingBuffer.CPU_MHZ_UNAVAILABLE
                    }
                    val headroomShort = if (lastHeadroomPct >= 0) {
                        lastHeadroomPct.toShort()
                    } else {
                        PrimitiveTelemetryRingBuffer.HEADROOM_UNAVAILABLE
                    }

                    var flagsMask = 0
                    if (isWifi) flagsMask = flagsMask or PrimitiveTelemetryRingBuffer.FLAG_IS_WIFI
                    if (gameUsedTcp || useTcpFallbackForTarget) {
                        flagsMask = flagsMask or PrimitiveTelemetryRingBuffer.FLAG_TCP_FALLBACK
                    }
                    if (isLowMem) flagsMask = flagsMask or PrimitiveTelemetryRingBuffer.FLAG_LOW_MEMORY

                    ringBuffer.append(
                        timestampMs = tickStart,
                        gatewayRtt = gwRtt,
                        gameRtt = gameRtt,
                        rssiDbm = rssiShort,
                        ramPct = ramPct,
                        tempTenthC = tempTenth,
                        thermal = thermalLevel.toByte(),
                        sampleFlags = flagsMask.toByte(),
                        avgCpuMhz = avgCpuMhzShort,
                        thermalHeadroom = headroomShort
                    )

                    val recent = ringBuffer.snapshotRecent(75)
                    val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000L).coerceAtLeast(0L)
                    GameLagSessionBus.updateLiveStats(
                        GameLagLiveStats(
                            targetName = activeTargetName,
                            targetHost = activeTargetHost,
                            gatewayIp = activeGatewayIp,
                            elapsedSeconds = elapsedSec,
                            sampleCount = ringBuffer.size(),
                            latestGatewayMs = gwRtt,
                            latestGameMs = gameRtt,
                            latestWifiRssiDbm = rssiShort,
                            latestRamPct = ramPct,
                            latestTempC = if (tempTenth > 0) tempTenth / 10f else 0f,
                            maxThermalStatus = maxThermalSeen,
                            isWifi = isWifi,
                            isTcpFallback = useTcpFallbackForTarget,
                            recentGateway = recent.gatewayRttMs.map { if (it < 0f) -1.0 else it.toDouble() },
                            recentGame = recent.gameRttMs.map { if (it < 0f) -1.0 else it.toDouble() },
                            lockedMatchServer = lockedMatchServer,
                            isTargetIcmpBlocked = targetIcmpBlocked,
                            latestCpuAvgMhz = cpuReading.avgMhz,
                            latestCpuMaxMhz = cpuReading.maxMhz,
                            latestThermalHeadroomPct = lastHeadroomPct
                        )
                    )

                    // Rate-limit notification text updates to every 6 seconds (every 3rd tick)
                    if (tick % 3 == 0) {
                        val gwLabel = if (gwRtt >= 0f) "${gwRtt.toInt()}ms" else "LOSS"
                        val gameLabel = if (gameRtt >= 0f) "${gameRtt.toInt()}ms" else "LOSS"
                        val text = "$activeTargetName: $gameLabel • Router: $gwLabel • ${GameLagDiagnosisEngine.formatDuration(elapsedSec)}"
                        notificationManager?.notify(NOTIFICATION_ID, buildNotification(text))
                    }

                    // Async lightweight checkpoint every 30 seconds (every 15th tick)
                    if (tick > 0 && tick % 15 == 0) {
                        val snap = ringBuffer.snapshot()
                        val targetNameCopy = activeTargetName
                        val targetHostCopy = activeTargetHost
                        val gwCopy = activeGatewayIp
                        val tcpCopy = useTcpFallbackForTarget
                        val capturedCopy = GameLagSessionBus.detectedServerIps.value
                        launch {
                            try {
                                val checkpoint = GameLagDiagnosisEngine.analyzeAndBuildReport(
                                    snapshot = snap,
                                    targetName = targetNameCopy,
                                    targetHost = targetHostCopy,
                                    gatewayIp = gwCopy,
                                    durationSeconds = elapsedSec,
                                    isTcpFallback = tcpCopy,
                                    isCheckpoint = true,
                                    detectedServerIps = capturedCopy
                                )
                                configRepo.saveGameLagCheckpoint(this@GameLagMonitorService, checkpoint)
                            } catch (e: Exception) {
                                Log.w(TAG, "Checkpoint save failed: ${e.message}")
                            }
                        }
                    }

                    tick++
                    val spent = System.currentTimeMillis() - tickStart
                    val waitMs = (TICK_INTERVAL_MS - spent).coerceAtLeast(250L)
                    delay(waitMs)
                }
            } catch (_: CancellationException) {
                // Normal shutdown
            } catch (e: Exception) {
                Log.e(TAG, "Telemetry loop crashed: ${e.message}")
            }
        }
    }

    private suspend fun selectFastestReachableTarget(candidates: List<String>): Triple<String, String, Boolean> {
        val results = coroutineScope {
            candidates.map { host ->
                async {
                    val ip = withTimeoutOrNull(2000L) {
                        GameLagDiagnosisEngine.resolveToIpv4(host)
                    } ?: host
                    val probe = withTimeoutOrNull(1800L) {
                        GameLagDiagnosisEngine.probeWithFallback(
                            host = ip,
                            preferTcp = false,
                            timeoutMs = 1000
                        )
                    } ?: (PrimitiveTelemetryRingBuffer.RTT_LOSS_SENTINEL to true)
                    Triple(host, ip, probe)
                }
            }.awaitAll()
        }

        val reachable = results
            .filter { it.third.first >= 0f }
            .minByOrNull { it.third.first }

        return if (reachable != null) {
            Triple(reachable.first, reachable.second, reachable.third.second)
        } else {
            val first = results.first()
            Triple(first.first, first.second, true)
        }
    }

    private fun stopAndAnalyze() {
        if (!isStopping.compareAndSet(false, true)) return
        monitorJob?.cancel()
        unregisterWifiCallback()
        GameLagSessionBus.setPhase(GameLagPhase.ANALYZING)
        GameLagSessionBus.setAnalysisStatus("Computing jitter, correlation & peaks…")

        val snap = ringBuffer.snapshot()
        val durationSec = if (startTimeMs > 0L) {
            ((System.currentTimeMillis() - startTimeMs) / 1000L).coerceAtLeast(0L)
        } else {
            (snap.size * 2L)
        }
        val targetNameCopy = activeTargetName
        val targetHostCopy = activeTargetHost
        val presetIdCopy = activePresetId
        val isCustomCopy = isCustomHostSession
        val gwCopy = activeGatewayIp
        val tcpCopy = useTcpFallbackForTarget
        val capturedSnapshotBeforeStop = GameLagSessionBus.detectedServerIps.value

        // Stop per-app VPN capture as well (important when triggered via notification action)
        stopTrafficCaptureService()

        // Update notification during analysis
        notificationManager?.notify(NOTIFICATION_ID, buildNotification("Analyzing session…"))

        serviceScope.launch {
            try {
                // Allow capture service a brief moment to emit final flushed byte counts
                delay(150L)
                val latestCaptured = GameLagSessionBus.detectedServerIps.value
                val finalCaptured = if (latestCaptured.size >= capturedSnapshotBeforeStop.size && latestCaptured.isNotEmpty()) {
                    latestCaptured
                } else {
                    capturedSnapshotBeforeStop
                }

                if (!isCustomCopy && presetIdCopy.isNotBlank() && finalCaptured.isNotEmpty()) {
                    configRepo.saveDiscoveredServersForPreset(
                        this@GameLagMonitorService,
                        presetIdCopy,
                        finalCaptured
                    )
                }

                val report = GameLagDiagnosisEngine.analyzeAndBuildReport(
                    snapshot = snap,
                    targetName = targetNameCopy,
                    targetHost = targetHostCopy,
                    gatewayIp = gwCopy,
                    durationSeconds = durationSec,
                    isTcpFallback = tcpCopy,
                    isCheckpoint = false,
                    detectedServerIps = finalCaptured,
                    onStatus = { status ->
                        GameLagSessionBus.setAnalysisStatus(status)
                    }
                )
                configRepo.saveGameLagReport(this@GameLagMonitorService, report)
                configRepo.clearGameLagCheckpoint(this@GameLagMonitorService)
                GameLagSessionBus.setCompletedReport(report)
            } catch (e: Exception) {
                Log.e(TAG, "Analysis failed: ${e.message}")
                GameLagSessionBus.setPhase(GameLagPhase.IDLE)
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun readCurrentThermalStatus(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                powerManager?.currentThermalStatus ?: 0
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }
    }

    private fun readBatteryTempTenthC(): Short {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (temp in 1..1200) temp.toShort() else 0
        } catch (_: Exception) {
            0
        }
    }

    private fun registerWifiCallback() {
        val cm = connectivityManager ?: return
        try {
            // Seed current Wi-Fi state immediately
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (caps != null) {
                updateWifiCacheFromCapabilities(caps)
            }
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(request, wifiCallback)
            networkCallbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "NetworkCallback registration failed: ${e.message}")
        }
    }

    private fun unregisterWifiCallback() {
        if (!networkCallbackRegistered) return
        try {
            connectivityManager?.unregisterNetworkCallback(wifiCallback)
        } catch (_: Exception) {}
        networkCallbackRegistered = false
    }

    @Suppress("DEPRECATION")
    private fun updateWifiCacheFromCapabilities(caps: NetworkCapabilities) {
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        cachedIsWifi.set(isWifi)
        if (!isWifi) {
            cachedWifiRssi.set(PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE.toInt())
            return
        }
        val rssiFromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val wifiInfo = caps.transportInfo as? WifiInfo
            wifiInfo?.rssi ?: caps.signalStrength
        } else {
            Int.MIN_VALUE
        }
        val rssi = if (rssiFromCaps in -120..-1) {
            rssiFromCaps
        } else {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                wm?.connectionInfo?.rssi ?: Int.MIN_VALUE
            } catch (_: Exception) {
                Int.MIN_VALUE
            }
        }
        if (rssi in -120..-1) {
            cachedWifiRssi.set(rssi)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.game_lag_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.game_lag_channel_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, GameLagMonitorService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.game_lag_notif_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(
                0,
                getString(R.string.game_lag_stop_action),
                stopPending
            )
            .build()
    }

    private fun stopTrafficCaptureService() {
        try {
            val stopVpn = Intent(this, GameTrafficCaptureService::class.java).apply {
                action = GameTrafficCaptureService.ACTION_STOP
            }
            startService(stopVpn)
        } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "GameLagService"
        private const val CHANNEL_ID = "game_lag_monitor_channel"
        private const val NOTIFICATION_ID = 4201
        private const val TICK_INTERVAL_MS = 2000L

        const val ACTION_START = "com.example.gamelag.ACTION_START"
        const val ACTION_STOP = "com.example.gamelag.ACTION_STOP"
        const val EXTRA_TARGET_NAME = "extra_target_name"
        const val EXTRA_TARGET_HOST = "extra_target_host"
        const val EXTRA_PRESET_ID = "extra_preset_id"
        const val EXTRA_IS_CUSTOM_HOST = "extra_is_custom_host"
    }
}
