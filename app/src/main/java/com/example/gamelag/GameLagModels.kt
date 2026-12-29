package com.example.gamelag

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class GameLagPhase {
    IDLE,
    MONITORING,
    ANALYZING,
    REPORT_READY
}

enum class GameLagVerdict {
    HEALTHY,
    ROUTER_WIFI_ISSUE,
    ISP_UPSTREAM_ISSUE,
    GAME_SERVER_ISSUE,
    PHONE_THERMAL_RAM_ISSUE,
    MULTI_CAUSE
}

enum class ServerFlowRole {
    MATCH_UDP,
    GAME_TCP,
    WEB_CDN
}

data class DetectedServerIp(
    val ip: String,
    val port: Int,
    val protocol: String, // "TCP" or "UDP"
    val bytesSent: Long,
    val bytesReceived: Long,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val packetsSent: Long = 0L,
    val packetsReceived: Long = 0L
)

data class VpnRelayDiagnostics(
    val activePackage: String = "",
    val dnsServers: String = "",
    val tunRxPackets: Long = 0L,
    val tunTxPackets: Long = 0L,
    val tcpOk: Long = 0L,
    val tcpFail: Long = 0L,
    val udpTx: Long = 0L,
    val udpRx: Long = 0L,
    val dnsTx: Long = 0L,
    val dnsRx: Long = 0L,
    val tunDrops: Long = 0L,
    val ipv4FragmentsDropped: Long = 0L,
    val protectFailures: Long = 0L,
    val lastError: String = ""
)

private val NON_GAME_UDP_PORTS = setOf(53, 80, 443, 853, 123, 67, 68, 5353, 1900)
private val WEB_PORTS = setOf(80, 443, 8080, 8443, 853)

/**
 * Classifies a captured flow so real-time game match servers (non-443/80 UDP)
 * are separated cleanly from HTTPS/QUIC CDN, lobby web APIs, and asset downloads
 * (such as Amazon CloudFront / Google / Meta on port 443).
 */
fun classifyServerFlow(server: DetectedServerIp): ServerFlowRole {
    val isUdp = server.protocol.equals("UDP", ignoreCase = true)
    return when {
        isUdp && server.port !in NON_GAME_UDP_PORTS -> ServerFlowRole.MATCH_UDP
        !isUdp && server.port !in WEB_PORTS && server.port != 53 -> ServerFlowRole.GAME_TCP
        else -> ServerFlowRole.WEB_CDN
    }
}

/**
 * Ranks detected endpoints by likelihood of being the real live match server:
 * bidirectional non-443 UDP packets + sustained duration beat large one-shot CDN downloads.
 */
fun DetectedServerIp.matchServerScore(): Long {
    val role = classifyServerFlow(this)
    val totalPackets = packetsSent + packetsReceived
    val totalBytes = bytesSent + bytesReceived
    val durationSec = ((lastSeenMs - firstSeenMs) / 1000L).coerceAtLeast(0L)
    val bidirectionalBonus = when {
        packetsSent > 0L && packetsReceived > 0L -> 500_000L
        bytesSent > 0L && bytesReceived > 0L -> 400_000L
        else -> 0L
    }
    val roleBase = when (role) {
        ServerFlowRole.MATCH_UDP -> 10_000_000L
        ServerFlowRole.GAME_TCP -> 2_000_000L
        ServerFlowRole.WEB_CDN -> 0L
    }
    val packetScore = if (totalPackets > 0L) {
        totalPackets * 1_000L
    } else {
        (totalBytes / 256L)
    }
    return roleBase + bidirectionalBonus + packetScore + (durationSec * 250L)
}

fun selectBestMatchServer(
    servers: List<DetectedServerIp>,
    requireRealMatchRole: Boolean = false,
    allowGameTcp: Boolean = false
): DetectedServerIp? {
    if (servers.isEmpty()) return null
    val pool = if (requireRealMatchRole) {
        servers.filter {
            val role = classifyServerFlow(it)
            role == ServerFlowRole.MATCH_UDP || (allowGameTcp && role == ServerFlowRole.GAME_TCP)
        }
    } else {
        servers
    }
    return pool.maxByOrNull { it.matchServerScore() }
}

fun isLikelyConfirmedMatchServer(server: DetectedServerIp): Boolean {
    val role = classifyServerFlow(server)
    val packets = server.packetsSent + server.packetsReceived
    val bytes = server.bytesSent + server.bytesReceived
    val bidirectional = (server.packetsSent > 0L && server.packetsReceived > 0L) ||
        (server.bytesSent > 0L && server.bytesReceived > 0L)
    return role == ServerFlowRole.MATCH_UDP && bidirectional && (packets >= 8L || bytes >= 2048L)
}

fun isLikelyConfirmedGameTcpServer(server: DetectedServerIp): Boolean {
    val role = classifyServerFlow(server)
    val packets = server.packetsSent + server.packetsReceived
    val bytes = server.bytesSent + server.bytesReceived
    val bidirectional = (server.packetsSent > 0L && server.packetsReceived > 0L) ||
        (server.bytesSent > 0L && server.bytesReceived > 0L)
    return role == ServerFlowRole.GAME_TCP && bidirectional && (packets >= 4L || bytes >= 512L)
}

data class GameServerPreset(
    val id: String,
    val name: String,
    val host: String,
    val logoUrl: String = "",
    val candidateHosts: List<String> = listOf(host),
    val packageName: String? = null,
    val altPackageNames: List<String> = emptyList()
)

fun GameServerPreset.resolveInstalledPackage(context: Context): String? {
    val candidates = buildList {
        packageName?.takeIf { it.isNotBlank() }?.let { add(it) }
        altPackageNames.filter { it.isNotBlank() }.forEach { add(it) }
    }.distinct()
    if (candidates.isEmpty()) return null
    val pm = context.packageManager
    for (pkg in candidates) {
        val installed = try {
            pm.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
        if (installed) return pkg
    }
    return null
}

fun defaultGameServerPresets(): List<GameServerPreset> = listOf(
    GameServerPreset(
        id = "freefire",
        name = "Free Fire",
        host = "ec2.ap-southeast-1.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/f8/ab/78/f8ab78d0-9fe1-b199-1eb1-876345add998/AppIcon-1795753726-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg",
        candidateHosts = listOf(
            "ec2.ap-southeast-1.amazonaws.com",     // Singapore
            "cvm.ap-mumbai.tencentcloudapi.com"     // Mumbai
        ),
        packageName = "com.dts.freefireth",
        altPackageNames = listOf("com.dts.freefiremax")
    ),
    GameServerPreset(
        id = "pubg",
        name = "PUBG Mobile",
        host = "cvm.ap-singapore.tencentcloudapi.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/0c/1a/dc/0c1adcc0-b63f-6bdb-3cba-d74161aad06a/AppIcon-0-0-1x_U007emarketing-0-7-0-85-220.png/100x100bb.jpg",
        candidateHosts = listOf(
            "cvm.ap-singapore.tencentcloudapi.com", // Tencent SG
            "cvm.ap-hongkong.tencentcloudapi.com"   // Tencent HK
        ),
        packageName = "com.tencent.ig",
        altPackageNames = listOf("com.pubg.imobile", "com.pubg.krmobile", "com.vng.pubgmobile")
    ),
    GameServerPreset(
        id = "efootball",
        name = "eFootball",
        host = "alliancebroadband.co.in",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/08/ff/fc/08fffca4-d71d-9130-a64a-d1a96e47af79/PesMobile-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg",
        candidateHosts = listOf(
            "alliancebroadband.co.in",              // Kolkata
            "ec2.ap-south-1.amazonaws.com",         // Mumbai
            "ec2.ap-south-2.amazonaws.com",         // Hyderabad
            "dynamodb.ap-southeast-1.amazonaws.com" // Singapore
        ),
        packageName = "jp.konami.pesam",
        altPackageNames = listOf("com.konami.pesactivate")
    ),
    GameServerPreset(
        id = "codm",
        name = "CODM",
        host = "s3.ap-southeast-1.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple211/v4/2d/4c/30/2d4c300d-738d-a754-60aa-5e75e22f1e1a/AppIcon-0-0-1x_U007emarketing-0-10-0-85-220.png/100x100bb.jpg",
        candidateHosts = listOf(
            "s3.ap-southeast-1.amazonaws.com",      // Singapore
            "ec2.ap-southeast-1.amazonaws.com"      // Singapore backup
        ),
        packageName = "com.activision.callofduty.shooter",
        altPackageNames = listOf("com.garena.game.codm")
    ),
    GameServerPreset(
        id = "valorant",
        name = "Valorant",
        host = "dynamodb.ap-south-1.amazonaws.com",
        logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=playvalorant.com",
        candidateHosts = listOf(
            "dynamodb.ap-south-1.amazonaws.com",    // Mumbai
            "ec2.ap-south-1.amazonaws.com"          // Mumbai backup
        ),
        packageName = null
    ),
    GameServerPreset(
        id = "coc",
        name = "Clash of Clans",
        host = "gamea.clashofclans.com",
        logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=supercell.com",
        candidateHosts = listOf(
            "gamea.clashofclans.com",               // Supercell game server (TCP :9339)
            "ec2.ap-southeast-1.amazonaws.com"      // Singapore backup
        ),
        packageName = "com.supercell.clashofclans"
    ),
    GameServerPreset(
        id = "whatsapp",
        name = "WhatsApp",
        host = "g.whatsapp.net",
        logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=whatsapp.com",
        candidateHosts = listOf(
            "g.whatsapp.net",                       // WhatsApp chat/edge (TCP :5222 / :443, calls UDP :3478)
            "www.whatsapp.com"
        ),
        packageName = "com.whatsapp",
        altPackageNames = listOf("com.whatsapp.w4b")
    ),
    GameServerPreset(
        id = "messenger",
        name = "Messenger",
        host = "edge-mqtt.facebook.com",
        logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=messenger.com",
        candidateHosts = listOf(
            "edge-mqtt.facebook.com",               // Messenger MQTT edge (TCP :5222 / :443, calls UDP :3478)
            "graph.facebook.com"
        ),
        packageName = "com.facebook.orca",
        altPackageNames = listOf("com.facebook.mlite")
    )
)

data class LinkMetricsSummary(
    val avgMs: Double = 0.0,
    val p95Ms: Double = 0.0,
    val maxMs: Double = 0.0,
    val lossPct: Double = 0.0,
    val madJitterMs: Double = 0.0,
    val rfc3550JitterMs: Double = 0.0,
    val sampleCount: Int = 0,
    val lossCount: Int = 0
)

data class BottleneckHopInfo(
    val ttl: Int,
    val ip: String,
    val rttMs: Double,
    val baselineMs: Double,
    val deltaMs: Double,
    val isCgnat: Boolean,
    val note: String
)

data class GameLagLiveStats(
    val targetName: String = "",
    val targetHost: String = "",
    val gatewayIp: String = "",
    val elapsedSeconds: Long = 0L,
    val sampleCount: Int = 0,
    val latestGatewayMs: Float = -1f,
    val latestGameMs: Float = -1f,
    val latestWifiRssiDbm: Short = PrimitiveTelemetryRingBuffer.RSSI_UNAVAILABLE,
    val latestRamPct: Float = 0f,
    val latestTempC: Float = 0f,
    val maxThermalStatus: Int = 0,
    val isWifi: Boolean = true,
    val isTcpFallback: Boolean = false,
    val recentGateway: List<Double> = emptyList(),
    val recentGame: List<Double> = emptyList(),
    val lockedMatchServer: DetectedServerIp? = null,
    val isTargetIcmpBlocked: Boolean = false,
    val latestCpuAvgMhz: Int = -1,
    val latestCpuMaxMhz: Int = -1,
    val latestThermalHeadroomPct: Int = -1
)

data class GameLagReport(
    val id: String,
    val createdAtMs: Long,
    val durationSeconds: Long,
    val sampleCount: Int,
    val targetName: String,
    val targetHost: String,
    val gatewayIp: String,
    val routerStats: LinkMetricsSummary,
    val gameStats: LinkMetricsSummary,
    val pearsonR: Double,
    val coSpikeRatioPct: Double,
    val peakRamPct: Float,
    val lowMemoryHits: Int,
    val peakTempC: Float,
    val maxThermalStatus: Int,
    val isTcpFallback: Boolean,
    val tracerouteRan: Boolean,
    val controlCheckAvgMs: Double,
    val controlCheckLossPct: Double,
    val bottleneckHop: BottleneckHopInfo?,
    val cgnatDetected: Boolean,
    val verdict: GameLagVerdict,
    val chartGateway60: List<Double>,
    val chartGame60: List<Double>,
    val isCheckpoint: Boolean = false,
    val detectedServerIps: List<DetectedServerIp> = emptyList(),
    val avgCpuMhz: Int = -1,
    val peakCpuMhz: Int = -1,
    val peakThermalHeadroomPct: Int = -1
)

/**
 * Lightweight in-process state bus shared between GameLagMonitorService,
 * GameTrafficCaptureService, and MainViewModel.
 * Avoids ServiceConnection leaks and requires no extra dependencies.
 */
object GameLagSessionBus {
    private val _phase = MutableStateFlow(GameLagPhase.IDLE)
    val phase = _phase.asStateFlow()

    private val _liveStats = MutableStateFlow(GameLagLiveStats())
    val liveStats = _liveStats.asStateFlow()

    private val _analysisStatus = MutableStateFlow("")
    val analysisStatus = _analysisStatus.asStateFlow()

    private val _latestReport = MutableStateFlow<GameLagReport?>(null)
    val latestReport = _latestReport.asStateFlow()

    private val _lastSavedReport = MutableStateFlow<GameLagReport?>(null)
    val lastSavedReport = _lastSavedReport.asStateFlow()

    private val _detectedServerIps = MutableStateFlow<List<DetectedServerIp>>(emptyList())
    val detectedServerIps = _detectedServerIps.asStateFlow()

    private val _captureUnavailableNote = MutableStateFlow<String?>(null)
    val captureUnavailableNote = _captureUnavailableNote.asStateFlow()

    private val _vpnDiagnostics = MutableStateFlow<VpnRelayDiagnostics?>(null)
    val vpnDiagnostics = _vpnDiagnostics.asStateFlow()

    fun setPhase(phase: GameLagPhase) {
        _phase.value = phase
    }

    fun updateLiveStats(stats: GameLagLiveStats) {
        _liveStats.value = stats
    }

    fun setAnalysisStatus(status: String) {
        _analysisStatus.value = status
    }

    fun updateDetectedServerIps(list: List<DetectedServerIp>) {
        _detectedServerIps.value = list
    }

    fun updateVpnDiagnostics(diag: VpnRelayDiagnostics?) {
        _vpnDiagnostics.value = diag
    }

    fun clearDetectedServerIps() {
        _detectedServerIps.value = emptyList()
        _vpnDiagnostics.value = null
    }

    fun setCaptureUnavailableNote(note: String?) {
        _captureUnavailableNote.value = note
    }

    fun setCompletedReport(report: GameLagReport) {
        _latestReport.value = report
        _lastSavedReport.value = report
        _phase.value = GameLagPhase.REPORT_READY
    }

    fun seedSavedReport(report: GameLagReport?) {
        if (report != null) {
            _lastSavedReport.value = report
        }
    }

    fun viewSavedReport() {
        val saved = _lastSavedReport.value ?: return
        _latestReport.value = saved
        _phase.value = GameLagPhase.REPORT_READY
    }

    fun resetToIdle() {
        if (_phase.value != GameLagPhase.MONITORING && _phase.value != GameLagPhase.ANALYZING) {
            _phase.value = GameLagPhase.IDLE
            _liveStats.value = GameLagLiveStats()
            _analysisStatus.value = ""
            _detectedServerIps.value = emptyList()
            _captureUnavailableNote.value = null
            _vpnDiagnostics.value = null
        }
    }
}
