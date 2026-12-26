package com.example.gamelag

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

data class GameServerPreset(
    val id: String,
    val name: String,
    val host: String,
    val logoUrl: String = ""
)

fun defaultGameServerPresets(): List<GameServerPreset> = listOf(
    GameServerPreset(
        id = "freefire_sg",
        name = "Free Fire (SG)",
        host = "ec2.ap-southeast-1.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/f8/ab/78/f8ab78d0-9fe1-b199-1eb1-876345add998/AppIcon-1795753726-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "freefire_in",
        name = "Free Fire (IN)",
        host = "cvm.ap-mumbai.tencentcloudapi.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/f8/ab/78/f8ab78d0-9fe1-b199-1eb1-876345add998/AppIcon-1795753726-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "pubg_sg",
        name = "PUBG (SG)",
        host = "cvm.ap-singapore.tencentcloudapi.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/0c/1a/dc/0c1adcc0-b63f-6bdb-3cba-d74161aad06a/AppIcon-0-0-1x_U007emarketing-0-7-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "pubg_hk",
        name = "PUBG (HK)",
        host = "cvm.ap-hongkong.tencentcloudapi.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/0c/1a/dc/0c1adcc0-b63f-6bdb-3cba-d74161aad06a/AppIcon-0-0-1x_U007emarketing-0-7-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "efootball_ccu",
        name = "eFootball (CCU)",
        host = "alliancebroadband.co.in",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/08/ff/fc/08fffca4-d71d-9130-a64a-d1a96e47af79/PesMobile-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "efootball_in",
        name = "eFootball (BOM)",
        host = "ec2.ap-south-1.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/08/ff/fc/08fffca4-d71d-9130-a64a-d1a96e47af79/PesMobile-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "efootball_hyd",
        name = "eFootball (HYD)",
        host = "ec2.ap-south-2.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/08/ff/fc/08fffca4-d71d-9130-a64a-d1a96e47af79/PesMobile-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "efootball_sg",
        name = "eFootball (SG)",
        host = "dynamodb.ap-southeast-1.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/08/ff/fc/08fffca4-d71d-9130-a64a-d1a96e47af79/PesMobile-0-0-1x_U007emarketing-0-8-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "codm",
        name = "CODM (SG)",
        host = "s3.ap-southeast-1.amazonaws.com",
        logoUrl = "https://is1-ssl.mzstatic.com/image/thumb/Purple211/v4/2d/4c/30/2d4c300d-738d-a754-60aa-5e75e22f1e1a/AppIcon-0-0-1x_U007emarketing-0-10-0-85-220.png/100x100bb.jpg"
    ),
    GameServerPreset(
        id = "valorant",
        name = "Valorant (IN)",
        host = "dynamodb.ap-south-1.amazonaws.com",
        logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=playvalorant.com"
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
    val recentGame: List<Double> = emptyList()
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
    val isCheckpoint: Boolean = false
)

/**
 * Lightweight in-process state bus shared between GameLagMonitorService and MainViewModel.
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

    fun setPhase(phase: GameLagPhase) {
        _phase.value = phase
    }

    fun updateLiveStats(stats: GameLagLiveStats) {
        _liveStats.value = stats
    }

    fun setAnalysisStatus(status: String) {
        _analysisStatus.value = status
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
        }
    }
}
