package com.example.data

import android.content.Context
import com.example.gamelag.matchServerScore
import com.example.model.DnsResolver
import com.example.model.GameServer
import com.example.model.GlobalThresholds
import com.example.model.RoomMeasurement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ConfigRepository {

    var apiBaseUrl: String = "http://10.26.8.122:3000"
        private set

    var pingTarget: String = "8.8.8.8"
        private set

    var thresholds = GlobalThresholds()
        private set

    var gameServers: List<GameServer> = defaultGameServers()
        private set

    var dnsResolvers: List<DnsResolver> = defaultDnsResolvers()
        private set

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    fun updateApiBaseUrl(newUrl: String) {
        apiBaseUrl = newUrl.trim().removeSuffix("/")
    }

    suspend fun fetchRemoteConfig(): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$apiBaseUrl/api/config")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string()
                    if (!body.isNullOrBlank()) {
                        parseConfigJson(body)
                        return@withContext true
                    }
                }
            }
        } catch (_: Exception) {
            // fallback to default config
        }
        return@withContext false
    }

    private fun parseConfigJson(jsonStr: String) {
        try {
            val json = JSONObject(jsonStr)
            if (json.has("pingTarget")) {
                pingTarget = json.getString("pingTarget")
            }
            if (json.has("globalThresholds")) {
                val gt = json.getJSONObject("globalThresholds")
                val ping = gt.optJSONObject("ping")
                val jitter = gt.optJSONObject("jitter")
                val packetLoss = gt.optJSONObject("packetLoss")
                val dbm = gt.optJSONObject("dbm")
                val dns = gt.optJSONObject("dns")

                thresholds = GlobalThresholds(
                    pingGoodMax = ping?.optDouble("goodMax", 50.0) ?: 50.0,
                    pingFairMax = ping?.optDouble("fairMax", 100.0) ?: 100.0,
                    jitterGoodMax = jitter?.optDouble("goodMax", 10.0) ?: 10.0,
                    jitterFairMax = jitter?.optDouble("fairMax", 30.0) ?: 30.0,
                    packetLossGoodMax = packetLoss?.optDouble("goodMax", 1.0) ?: 1.0,
                    packetLossFairMax = packetLoss?.optDouble("fairMax", 5.0) ?: 5.0,
                    dbmGoodMin = dbm?.optInt("goodMin", -65) ?: -65,
                    dbmFairMin = dbm?.optInt("fairMin", -85) ?: -85,
                    dnsSmoothMax = dns?.optDouble("smoothMax", 80.0) ?: 80.0,
                    dnsPlayableMax = dns?.optDouble("playableMax", 200.0) ?: 200.0
                )
            }
        } catch (_: Exception) { }
    }

    fun loadRoomMeasurements(context: Context): List<RoomMeasurement> {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_ROOM_MEASUREMENTS, null) ?: return emptyList()
            val array = JSONArray(raw)
            val list = mutableListOf<RoomMeasurement>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val roomName = obj.optString("roomName").takeIf { it.isNotBlank() } ?: continue
                val rssiDbm = obj.optInt("rssiDbm", 0)
                if (rssiDbm !in -120..-1) continue
                val sampleCount = obj.optInt("sampleCount", 1).coerceAtLeast(1)
                val timestampMillis = obj.optLong("timestampMillis", 0L)
                val normX = if (obj.has("normX") && !obj.isNull("normX")) {
                    obj.optDouble("normX").toFloat()
                } else {
                    null
                }
                val normY = if (obj.has("normY") && !obj.isNull("normY")) {
                    obj.optDouble("normY").toFloat()
                } else {
                    null
                }
                list.add(
                    RoomMeasurement(
                        id = id,
                        roomName = roomName,
                        rssiDbm = rssiDbm,
                        sampleCount = sampleCount,
                        timestampMillis = timestampMillis,
                        normX = normX,
                        normY = normY
                    )
                )
            }
            list.sortedBy { it.rssiDbm }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveRoomMeasurements(context: Context, measurements: List<RoomMeasurement>) {
        try {
            val array = JSONArray()
            for (m in measurements) {
                val obj = JSONObject().apply {
                    put("id", m.id)
                    put("roomName", m.roomName)
                    put("rssiDbm", m.rssiDbm)
                    put("sampleCount", m.sampleCount)
                    put("timestampMillis", m.timestampMillis)
                    put("normX", m.normX?.toDouble() ?: JSONObject.NULL)
                    put("normY", m.normY?.toDouble() ?: JSONObject.NULL)
                }
                array.put(obj)
            }
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_ROOM_MEASUREMENTS, array.toString()).apply()
        } catch (_: Exception) { }
    }

    fun saveGameLagReport(context: Context, report: com.example.gamelag.GameLagReport) {
        saveReportInternal(context, KEY_GAME_LAG_REPORT, report)
    }

    fun loadGameLagReport(context: Context): com.example.gamelag.GameLagReport? {
        return loadReportInternal(context, KEY_GAME_LAG_REPORT)
    }

    fun saveGameLagCheckpoint(context: Context, report: com.example.gamelag.GameLagReport) {
        saveReportInternal(context, KEY_GAME_LAG_CHECKPOINT, report.copy(isCheckpoint = true))
    }

    fun loadGameLagCheckpoint(context: Context): com.example.gamelag.GameLagReport? {
        return loadReportInternal(context, KEY_GAME_LAG_CHECKPOINT)
    }

    fun clearGameLagCheckpoint(context: Context) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().remove(KEY_GAME_LAG_CHECKPOINT).apply()
        } catch (_: Exception) { }
    }

    fun saveDiscoveredServersForPreset(
        context: Context,
        presetId: String,
        servers: List<com.example.gamelag.DetectedServerIp>
    ) {
        if (presetId.isBlank() || servers.isEmpty()) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val root = try {
                val raw = prefs.getString(KEY_DISCOVERED_SERVERS, null)
                if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
            } catch (_: Exception) {
                JSONObject()
            }
            val sorted = servers
                .sortedByDescending { it.matchServerScore() }
                .take(15)
            root.put(presetId, detectedServersToJsonArray(sorted))
            prefs.edit().putString(KEY_DISCOVERED_SERVERS, root.toString()).apply()
        } catch (_: Exception) { }
    }

    fun clearDiscoveredServersForPreset(context: Context, presetId: String) {
        if (presetId.isBlank()) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_DISCOVERED_SERVERS, null) ?: return
            val root = JSONObject(raw)
            root.remove(presetId)
            prefs.edit().putString(KEY_DISCOVERED_SERVERS, root.toString()).apply()
        } catch (_: Exception) { }
    }

    fun loadDiscoveredServersForPreset(
        context: Context,
        presetId: String
    ): List<com.example.gamelag.DetectedServerIp> {
        if (presetId.isBlank()) return emptyList()
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_DISCOVERED_SERVERS, null) ?: return emptyList()
            val root = JSONObject(raw)
            jsonArrayToDetectedServers(root.optJSONArray(presetId))
                .sortedByDescending { it.matchServerScore() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadAllDiscoveredTopServers(context: Context): Map<String, com.example.gamelag.DetectedServerIp> {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_DISCOVERED_SERVERS, null) ?: return emptyMap()
            val root = JSONObject(raw)
            val result = mutableMapOf<String, com.example.gamelag.DetectedServerIp>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val presetId = keys.next()
                val top = com.example.gamelag.selectBestMatchServer(
                    jsonArrayToDetectedServers(root.optJSONArray(presetId))
                )
                if (top != null && top.ip.isNotBlank()) {
                    result[presetId] = top
                }
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun loadAllDiscoveredTopIps(context: Context): Map<String, String> {
        return loadAllDiscoveredTopServers(context).mapValues { it.value.ip }
    }

    private fun saveReportInternal(context: Context, key: String, report: com.example.gamelag.GameLagReport) {
        try {
            val obj = JSONObject().apply {
                put("id", report.id)
                put("createdAtMs", report.createdAtMs)
                put("durationSeconds", report.durationSeconds)
                put("sampleCount", report.sampleCount)
                put("targetName", report.targetName)
                put("targetHost", report.targetHost)
                put("gatewayIp", report.gatewayIp)
                put("routerStats", linkStatsToJson(report.routerStats))
                put("gameStats", linkStatsToJson(report.gameStats))
                put("pearsonR", report.pearsonR)
                put("coSpikeRatioPct", report.coSpikeRatioPct)
                put("peakRamPct", report.peakRamPct.toDouble())
                put("lowMemoryHits", report.lowMemoryHits)
                put("peakTempC", report.peakTempC.toDouble())
                put("maxThermalStatus", report.maxThermalStatus)
                put("avgCpuMhz", report.avgCpuMhz)
                put("peakCpuMhz", report.peakCpuMhz)
                put("peakThermalHeadroomPct", report.peakThermalHeadroomPct)
                put("isTcpFallback", report.isTcpFallback)
                put("tracerouteRan", report.tracerouteRan)
                put("controlCheckAvgMs", report.controlCheckAvgMs)
                put("controlCheckLossPct", report.controlCheckLossPct)
                put("cgnatDetected", report.cgnatDetected)
                put("verdict", report.verdict.name)
                put("isCheckpoint", report.isCheckpoint)
                put("chartGateway60", JSONArray().apply { report.chartGateway60.forEach { put(it) } })
                put("chartGame60", JSONArray().apply { report.chartGame60.forEach { put(it) } })
                put("detectedServerIps", detectedServersToJsonArray(report.detectedServerIps))
                val hop = report.bottleneckHop
                if (hop != null) {
                    put("bottleneckHop", JSONObject().apply {
                        put("ttl", hop.ttl)
                        put("ip", hop.ip)
                        put("rttMs", hop.rttMs)
                        put("baselineMs", hop.baselineMs)
                        put("deltaMs", hop.deltaMs)
                        put("isCgnat", hop.isCgnat)
                        put("note", hop.note)
                    })
                } else {
                    put("bottleneckHop", JSONObject.NULL)
                }
            }
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(key, obj.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun loadReportInternal(context: Context, key: String): com.example.gamelag.GameLagReport? {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(key, null) ?: return null
            val obj = JSONObject(raw)
            val hopObj = if (obj.has("bottleneckHop") && !obj.isNull("bottleneckHop")) {
                obj.optJSONObject("bottleneckHop")
            } else {
                null
            }
            val hop = hopObj?.let {
                com.example.gamelag.BottleneckHopInfo(
                    ttl = it.optInt("ttl", 0),
                    ip = it.optString("ip", "Unknown"),
                    rttMs = it.optDouble("rttMs", 0.0),
                    baselineMs = it.optDouble("baselineMs", 0.0),
                    deltaMs = it.optDouble("deltaMs", 0.0),
                    isCgnat = it.optBoolean("isCgnat", false),
                    note = it.optString("note", "")
                )
            }
            val verdictName = obj.optString("verdict", com.example.gamelag.GameLagVerdict.HEALTHY.name)
            val verdict = try {
                com.example.gamelag.GameLagVerdict.valueOf(verdictName)
            } catch (_: Exception) {
                com.example.gamelag.GameLagVerdict.HEALTHY
            }
            com.example.gamelag.GameLagReport(
                id = obj.optString("id", ""),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                durationSeconds = obj.optLong("durationSeconds", 0L),
                sampleCount = obj.optInt("sampleCount", 0),
                targetName = obj.optString("targetName", "Game Server"),
                targetHost = obj.optString("targetHost", "1.1.1.1"),
                gatewayIp = obj.optString("gatewayIp", "192.168.0.1"),
                routerStats = jsonToLinkStats(obj.optJSONObject("routerStats")),
                gameStats = jsonToLinkStats(obj.optJSONObject("gameStats")),
                pearsonR = obj.optDouble("pearsonR", 0.0),
                coSpikeRatioPct = obj.optDouble("coSpikeRatioPct", 0.0),
                peakRamPct = obj.optDouble("peakRamPct", 0.0).toFloat(),
                lowMemoryHits = obj.optInt("lowMemoryHits", 0),
                peakTempC = obj.optDouble("peakTempC", 0.0).toFloat(),
                maxThermalStatus = obj.optInt("maxThermalStatus", 0),
                isTcpFallback = obj.optBoolean("isTcpFallback", false),
                tracerouteRan = obj.optBoolean("tracerouteRan", false),
                controlCheckAvgMs = obj.optDouble("controlCheckAvgMs", 0.0),
                controlCheckLossPct = obj.optDouble("controlCheckLossPct", 0.0),
                bottleneckHop = hop,
                cgnatDetected = obj.optBoolean("cgnatDetected", false),
                verdict = verdict,
                chartGateway60 = jsonArrayToDoubles(obj.optJSONArray("chartGateway60")),
                chartGame60 = jsonArrayToDoubles(obj.optJSONArray("chartGame60")),
                isCheckpoint = obj.optBoolean("isCheckpoint", false),
                detectedServerIps = jsonArrayToDetectedServers(obj.optJSONArray("detectedServerIps")),
                avgCpuMhz = obj.optInt("avgCpuMhz", -1),
                peakCpuMhz = obj.optInt("peakCpuMhz", -1),
                peakThermalHeadroomPct = obj.optInt("peakThermalHeadroomPct", -1)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun linkStatsToJson(s: com.example.gamelag.LinkMetricsSummary): JSONObject {
        return JSONObject().apply {
            put("avgMs", s.avgMs)
            put("p95Ms", s.p95Ms)
            put("maxMs", s.maxMs)
            put("lossPct", s.lossPct)
            put("madJitterMs", s.madJitterMs)
            put("rfc3550JitterMs", s.rfc3550JitterMs)
            put("sampleCount", s.sampleCount)
            put("lossCount", s.lossCount)
        }
    }

    private fun jsonToLinkStats(obj: JSONObject?): com.example.gamelag.LinkMetricsSummary {
        if (obj == null) return com.example.gamelag.LinkMetricsSummary()
        return com.example.gamelag.LinkMetricsSummary(
            avgMs = obj.optDouble("avgMs", 0.0),
            p95Ms = obj.optDouble("p95Ms", 0.0),
            maxMs = obj.optDouble("maxMs", 0.0),
            lossPct = obj.optDouble("lossPct", 0.0),
            madJitterMs = obj.optDouble("madJitterMs", 0.0),
            rfc3550JitterMs = obj.optDouble("rfc3550JitterMs", 0.0),
            sampleCount = obj.optInt("sampleCount", 0),
            lossCount = obj.optInt("lossCount", 0)
        )
    }

    private fun jsonArrayToDoubles(arr: JSONArray?): List<Double> {
        if (arr == null) return emptyList()
        val list = ArrayList<Double>(arr.length())
        for (i in 0 until arr.length()) {
            list.add(arr.optDouble(i, 0.0))
        }
        return list
    }

    private fun detectedServersToJsonArray(servers: List<com.example.gamelag.DetectedServerIp>): JSONArray {
        return JSONArray().apply {
            servers.forEach { s ->
                put(JSONObject().apply {
                    put("ip", s.ip)
                    put("port", s.port)
                    put("protocol", s.protocol)
                    put("bytesSent", s.bytesSent)
                    put("bytesReceived", s.bytesReceived)
                    put("firstSeenMs", s.firstSeenMs)
                    put("lastSeenMs", s.lastSeenMs)
                    put("packetsSent", s.packetsSent)
                    put("packetsReceived", s.packetsReceived)
                })
            }
        }
    }

    private fun jsonArrayToDetectedServers(arr: JSONArray?): List<com.example.gamelag.DetectedServerIp> {
        if (arr == null) return emptyList()
        val list = ArrayList<com.example.gamelag.DetectedServerIp>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val ip = obj.optString("ip").takeIf { it.isNotBlank() } ?: continue
            list.add(
                com.example.gamelag.DetectedServerIp(
                    ip = ip,
                    port = obj.optInt("port", 0),
                    protocol = obj.optString("protocol", "UDP"),
                    bytesSent = obj.optLong("bytesSent", 0L),
                    bytesReceived = obj.optLong("bytesReceived", 0L),
                    firstSeenMs = obj.optLong("firstSeenMs", 0L),
                    lastSeenMs = obj.optLong("lastSeenMs", 0L),
                    packetsSent = obj.optLong("packetsSent", 0L),
                    packetsReceived = obj.optLong("packetsReceived", 0L)
                )
            )
        }
        return list
    }

    companion object {
        private const val PREFS_NAME = "gt_wifi_analyzer_prefs"
        private const val KEY_ROOM_MEASUREMENTS = "room_measurements_json"
        private const val KEY_GAME_LAG_REPORT = "game_lag_last_report_json"
        private const val KEY_GAME_LAG_CHECKPOINT = "game_lag_checkpoint_json"
        private const val KEY_DISCOVERED_SERVERS = "game_lag_discovered_servers_json"

        fun defaultGameServers(): List<GameServer> = listOf(
            GameServer(
                id = "pubg",
                name = "PUBG Mobile Asia (SG/HK)",
                hosts = listOf("cvm.ap-singapore.tencentcloudapi.com", "cvm.ap-hongkong.tencentcloudapi.com", "1.1.1.1")
            ),
            GameServer(
                id = "freefire",
                name = "Free Fire BD (SG/IN)",
                hosts = listOf("ec2.ap-southeast-1.amazonaws.com", "cvm.ap-mumbai.tencentcloudapi.com", "8.8.8.8")
            ),
            GameServer(
                id = "efootball",
                name = "eFootball Mobile (CCU/BOM/HYD/SG)",
                hosts = listOf(
                    "alliancebroadband.co.in",
                    "ec2.ap-south-1.amazonaws.com",
                    "ec2.ap-south-2.amazonaws.com",
                    "lg.nixi.in",
                    "dynamodb.ap-southeast-1.amazonaws.com"
                )
            ),
            GameServer(
                id = "valorant",
                name = "Valorant Mumbai",
                hosts = listOf("dynamodb.ap-south-1.amazonaws.com", "ec2.ap-south-1.amazonaws.com", "1.0.0.1")
            ),
            GameServer(
                id = "mlbb",
                name = "Mobile Legends SEA",
                hosts = listOf("s3.ap-southeast-1.amazonaws.com", "8.8.4.4", "1.1.1.1")
            ),
            GameServer(
                id = "codm",
                name = "Call of Duty Mobile (SG)",
                hosts = listOf("s3.ap-southeast-1.amazonaws.com", "ec2.ap-southeast-1.amazonaws.com", "8.8.8.8")
            )
        )

        fun defaultDnsResolvers(): List<DnsResolver> = listOf(
            DnsResolver(
                id = "google",
                name = "Google DNS",
                url = "https://dns.google/resolve",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=google.com",
                fallbackDohUrl = "https://8.8.8.8/resolve",
                fallbackIp = "8.8.8.8"
            ),
            DnsResolver(
                id = "cloudflare",
                name = "Cloudflare DNS",
                url = "https://cloudflare-dns.com/dns-query",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=cloudflare.com",
                fallbackDohUrl = "https://1.1.1.1/dns-query",
                fallbackIp = "1.1.1.1"
            ),
            DnsResolver(
                id = "quad9",
                name = "Quad9 DNS",
                url = "https://dns.quad9.net/dns-query",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=quad9.net",
                fallbackDohUrl = "https://9.9.9.9/dns-query",
                fallbackIp = "9.9.9.9"
            ),
            DnsResolver(
                id = "adguard",
                name = "AdGuard DNS",
                url = "https://dns.adguard-dns.com/dns-query",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=adguard-dns.com",
                fallbackDohUrl = "https://94.140.14.14/dns-query",
                fallbackIp = "94.140.14.14"
            ),
            DnsResolver(
                id = "opendns",
                name = "OpenDNS",
                url = "https://doh.opendns.com/dns-query",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=opendns.com",
                fallbackDohUrl = "https://208.67.222.222/dns-query",
                fallbackIp = "208.67.222.222"
            ),
            DnsResolver(
                id = "controld",
                name = "Control D",
                url = "https://freedns.controld.com/p0",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=controld.com",
                fallbackDohUrl = "",
                fallbackIp = "76.76.2.0"
            ),
            DnsResolver(
                id = "cleanbrowsing",
                name = "CleanBrowsing",
                url = "https://doh.cleanbrowsing.org/doh/security-filter/",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=cleanbrowsing.org",
                fallbackDohUrl = "",
                fallbackIp = "185.228.168.9"
            ),
            DnsResolver(
                id = "alidns",
                name = "AliDNS",
                url = "https://dns.alidns.com/resolve",
                logoUrl = "https://www.google.com/s2/favicons?sz=128&domain=alidns.com",
                fallbackDohUrl = "https://223.5.5.5/resolve",
                fallbackIp = "223.5.5.5"
            )
        )

        val TEST_DOMAINS = listOf("google.com", "cloudflare.com", "wikipedia.org", "github.com")
    }
}
