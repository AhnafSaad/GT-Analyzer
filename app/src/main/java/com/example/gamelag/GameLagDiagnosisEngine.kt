package com.example.gamelag

import android.os.Build
import android.util.Log
import com.example.localization.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.sqrt

object GameLagDiagnosisEngine {

    private const val TAG = "GameLagEngine"
    private const val LOSS = PrimitiveTelemetryRingBuffer.RTT_LOSS_SENTINEL

    private val SAFE_HOST_REGEX = Regex("^[a-zA-Z0-9._:-]+$")
    private val RTT_PATTERN = Pattern.compile("time[=<]\\s*([0-9]+(?:[.,][0-9]+)?)")
    private val IP_PATTERN = Pattern.compile(
        "(?:from|From)\\s+(?:[^(\\s]+\\s*\\()?([0-9]{1,3}(?:\\.[0-9]{1,3}){3})\\)?"
    )

    private data class TracerouteHopSample(
        val ttl: Int,
        val ip: String?,
        val medianRttMs: Double
    )

    data class SmartTracerouteResult(
        val controlAvgMs: Double,
        val controlLossPct: Double,
        val bottleneckHop: BottleneckHopInfo?,
        val cgnatDetected: Boolean
    )

    fun sanitizeHost(raw: String, fallback: String = "1.1.1.1"): String {
        val cleaned = raw.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore("?")
            .trim()
        return if (cleaned.isNotEmpty() && SAFE_HOST_REGEX.matches(cleaned)) cleaned else fallback
    }

    /**
     * Resolves a hostname to a literal IPv4 address once at session start so
     * individual 2-second ticks never block on slow DNS lookups.
     */
    fun resolveToIpv4(host: String): String {
        val clean = sanitizeHost(host)
        return try {
            val all = InetAddress.getAllByName(clean)
            val v4 = all.firstOrNull { it is Inet4Address } ?: all.firstOrNull()
            v4?.hostAddress ?: clean
        } catch (_: Exception) {
            clean
        }
    }

    /**
     * Executes a single native /system/bin/ping probe with locale-safe RTT parsing
     * and a strict process timeout so DNS/ICMP stalls can never freeze the loop.
     */
    fun pingOnceIcmp(host: String, timeoutSec: Int = 1, ttl: Int? = null): Pair<Float, String?> {
        if (!SAFE_HOST_REGEX.matches(host)) return LOSS to null
        var process: Process? = null
        return try {
            val cmd = mutableListOf("/system/bin/ping", "-c", "1", "-W", timeoutSec.coerceAtLeast(1).toString())
            if (ttl != null && ttl in 1..64) {
                cmd.add("-t")
                cmd.add(ttl.toString())
            }
            cmd.add(host)

            val startNs = System.nanoTime()
            process = Runtime.getRuntime().exec(cmd.toTypedArray())
            val output = StringBuilder()
            val finishedInTime = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ok = process.waitFor(timeoutSec + 1L, TimeUnit.SECONDS)
                if (!ok) {
                    process.destroyForcibly()
                }
                ok
            } else {
                true
            }
            if (!finishedInTime) {
                return LOSS to null
            }
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    output.append(line).append('\n')
                    line = reader.readLine()
                }
            }
            val exitCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                process.exitValue()
            } else {
                process.waitFor()
            }
            val text = output.toString()
            val ip = extractRespondingIp(text)
            val rtt = parseRttMs(text)
            if (rtt != null && rtt >= 0f) {
                rtt to ip
            } else if (exitCode == 0) {
                val elapsed = ((System.nanoTime() - startNs) / 1_000_000f).coerceAtLeast(0.1f)
                elapsed to ip
            } else {
                LOSS to ip
            }
        } catch (e: Exception) {
            Log.w(TAG, "ICMP ping failed for $host (ttl=$ttl): ${e.message}")
            LOSS to null
        } finally {
            try {
                process?.destroy()
            } catch (_: Exception) {}
        }
    }

    fun tcpConnectRttMs(host: String, port: Int = 443, timeoutMs: Int = 1000): Float {
        if (!SAFE_HOST_REGEX.matches(host)) return LOSS
        var socket: Socket? = null
        return try {
            socket = Socket()
            val startNs = System.nanoTime()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
            elapsedMs.coerceAtLeast(0.1f)
        } catch (_: Exception) {
            LOSS
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {}
        }
    }

    fun checkIcmpReachable(host: String): Boolean {
        val (rtt, _) = pingOnceIcmp(host, timeoutSec = 1)
        return rtt >= 0f
    }

    /**
     * Probes host using ICMP first, falling back cleanly to TCP :443 if ICMP fails or is blocked.
     */
    fun probeWithFallback(
        host: String,
        preferTcp: Boolean,
        timeoutMs: Int = 1000,
        tcpPort: Int = 443
    ): Pair<Float, Boolean> {
        if (preferTcp) {
            return tcpConnectRttMs(host, port = tcpPort, timeoutMs = timeoutMs) to true
        }
        val (icmpRtt, _) = pingOnceIcmp(host, timeoutSec = (timeoutMs / 1000).coerceAtLeast(1))
        if (icmpRtt >= 0f) {
            return icmpRtt to false
        }
        val tcpRtt = tcpConnectRttMs(host, port = tcpPort, timeoutMs = timeoutMs)
        return if (tcpRtt >= 0f) tcpRtt to true else LOSS to false
    }

    private fun parseRttMs(output: String): Float? {
        val matcher = RTT_PATTERN.matcher(output)
        if (!matcher.find()) return null
        val raw = matcher.group(1)?.replace(',', '.') ?: return null
        return raw.toFloatOrNull()
    }

    private fun extractRespondingIp(output: String): String? {
        val matcher = IP_PATTERN.matcher(output)
        return if (matcher.find()) matcher.group(1) else null
    }

    fun computeLinkMetrics(values: FloatArray): LinkMetricsSummary {
        if (values.isEmpty()) return LinkMetricsSummary()
        val valid = ArrayList<Float>(values.size)
        var lossCount = 0
        for (v in values) {
            if (v >= 0f) valid.add(v) else lossCount++
        }
        val total = values.size
        val lossPct = (lossCount.toDouble() / total.toDouble()) * 100.0
        if (valid.isEmpty()) {
            return LinkMetricsSummary(
                lossPct = round1(lossPct),
                sampleCount = total,
                lossCount = lossCount
            )
        }

        var sum = 0.0
        var maxV = 0.0
        for (v in valid) {
            val d = v.toDouble()
            sum += d
            if (d > maxV) maxV = d
        }
        val avg = sum / valid.size.toDouble()
        val sorted = valid.sorted()
        val p95Index = (ceil(sorted.size * 0.95).toInt() - 1).coerceIn(0, sorted.lastIndex)
        val p95 = sorted[p95Index].toDouble()

        var madSum = 0.0
        var madPairs = 0
        var rfcJitter = 0.0
        var prevValid = -1.0
        for (v in values) {
            if (v < 0f) continue
            val d = v.toDouble()
            if (prevValid >= 0.0) {
                val diff = abs(d - prevValid)
                madSum += diff
                madPairs++
                rfcJitter += (diff - rfcJitter) / 16.0
            }
            prevValid = d
        }
        val madJitter = if (madPairs > 0) madSum / madPairs.toDouble() else 0.0

        return LinkMetricsSummary(
            avgMs = round1(avg),
            p95Ms = round1(p95),
            maxMs = round1(maxV),
            lossPct = round1(lossPct),
            madJitterMs = round1(madJitter),
            rfc3550JitterMs = round1(rfcJitter),
            sampleCount = total,
            lossCount = lossCount
        )
    }

    fun computePearsonR(gw: FloatArray, game: FloatArray): Double {
        val n = minOf(gw.size, game.size)
        if (n < 3) return 0.0
        var count = 0
        var sumX = 0.0
        var sumY = 0.0
        for (i in 0 until n) {
            if (gw[i] >= 0f && game[i] >= 0f) {
                sumX += gw[i].toDouble()
                sumY += game[i].toDouble()
                count++
            }
        }
        if (count < 3) return 0.0
        val meanX = sumX / count
        val meanY = sumY / count
        var num = 0.0
        var denX = 0.0
        var denY = 0.0
        for (i in 0 until n) {
            if (gw[i] >= 0f && game[i] >= 0f) {
                val dx = gw[i].toDouble() - meanX
                val dy = game[i].toDouble() - meanY
                num += dx * dy
                denX += dx * dx
                denY += dy * dy
            }
        }
        val denom = sqrt(denX * denY)
        return if (denom > 1e-6) round2((num / denom).coerceIn(-1.0, 1.0)) else 0.0
    }

    fun computeCoSpikeRatioPct(gw: FloatArray, game: FloatArray): Double {
        val n = minOf(gw.size, game.size)
        var gameSpikes = 0
        var coSpikes = 0
        for (i in 0 until n) {
            val gVal = game[i]
            val rVal = gw[i]
            val gameBad = gVal > 100f || gVal < 0f
            if (gameBad) {
                gameSpikes++
                if (rVal > 25f || rVal < 0f) {
                    coSpikes++
                }
            }
        }
        return if (gameSpikes >= 2) round1((coSpikes.toDouble() / gameSpikes.toDouble()) * 100.0) else 0.0
    }

    /**
     * Max-preserving downsampling into at most [maxPoints] points so lag spikes
     * remain clearly visible on the post-session report chart.
     */
    fun downsampleMaxPreserving(values: FloatArray, maxPoints: Int = 60): List<Double> {
        if (values.isEmpty()) return emptyList()
        if (values.size <= maxPoints) {
            return values.map { if (it < 0f) -1.0 else round1(it.toDouble()) }
        }
        val result = ArrayList<Double>(maxPoints)
        val step = values.size.toDouble() / maxPoints.toDouble()
        for (b in 0 until maxPoints) {
            val start = (b * step).toInt().coerceIn(0, values.lastIndex)
            val end = (((b + 1) * step).toInt()).coerceIn(start + 1, values.size)
            var maxValid = -1f
            for (i in start until end) {
                if (values[i] >= 0f && values[i] > maxValid) {
                    maxValid = values[i]
                }
            }
            result.add(if (maxValid < 0f) -1.0 else round1(maxValid.toDouble()))
        }
        return result
    }

    fun isCgnatIp(ip: String?): Boolean {
        if (ip.isNullOrBlank()) return false
        val parts = ip.split(".")
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 100 && b in 64..127
    }

    /**
     * Runs a 5-probe control check to 1.1.1.1 and a concurrent non-root TTL 1..15 Smart Traceroute
     * (3 probes/hop), then applies Steenbergen's Hop Persistence Rule.
     */
    suspend fun runConditionalSmartTraceroute(
        targetHost: String,
        onStatus: (String) -> Unit
    ): SmartTracerouteResult = withContext(Dispatchers.IO) {
        onStatus("Checking control target 1.1.1.1…")
        val controlResults = coroutineScope {
            (1..5).map {
                async {
                    val (icmp, _) = pingOnceIcmp("1.1.1.1", timeoutSec = 1)
                    if (icmp >= 0f) icmp else tcpConnectRttMs("1.1.1.1", port = 443, timeoutMs = 1000)
                }
            }.awaitAll()
        }
        val controlMetrics = computeLinkMetrics(controlResults.toFloatArray())

        val traceIp = resolveToIpv4(targetHost)
        onStatus("Tracing hops (TTL 1–15)…")
        val hops = coroutineScope {
            (1..15).map { ttl ->
                async {
                    val replies = (1..3).map {
                        pingOnceIcmp(traceIp, timeoutSec = 1, ttl = ttl)
                    }
                    val validRtts = replies.mapNotNull { (rtt, _) -> rtt.takeIf { it >= 0f }?.toDouble() }.sorted()
                    val ip = replies.mapNotNull { it.second }.firstOrNull()
                    val median = if (validRtts.isEmpty()) -1.0 else validRtts[validRtts.size / 2]
                    TracerouteHopSample(ttl = ttl, ip = ip, medianRttMs = median)
                }
            }.awaitAll().sortedBy { it.ttl }
        }

        val cgnatFound = hops.any { isCgnatIp(it.ip) }
        val bottleneck = applySteenbergenPersistenceRule(hops)

        SmartTracerouteResult(
            controlAvgMs = controlMetrics.avgMs,
            controlLossPct = controlMetrics.lossPct,
            bottleneckHop = bottleneck,
            cgnatDetected = cgnatFound
        )
    }

    /**
     * Steenbergen's Hop Persistence Rule:
     * - Skip silent '*' hops without shifting baseline.
     * - Ignore control-plane ICMP rate-limiting hops where downstream hops recover
     *   below baseline + 0.7 * 30ms.
     * - Flag ONLY the first hop where latency jumps >= 30ms AND stays elevated through
     *   all downstream responding hops.
     */
    private fun applySteenbergenPersistenceRule(hops: List<TracerouteHopSample>): BottleneckHopInfo? {
        val responding = hops.filter { it.medianRttMs >= 0.0 && !it.ip.isNullOrBlank() }
        if (responding.size < 2) return null

        val jumpThresholdMs = 30.0
        val recoveryLimitDelta = 0.7 * jumpThresholdMs // 21ms

        var baseline = responding.first().medianRttMs
        for (i in 1 until responding.size) {
            val hop = responding[i]
            val delta = hop.medianRttMs - baseline
            if (delta >= jumpThresholdMs) {
                val downstream = responding.subList(i + 1, responding.size)
                val stayedElevated = if (downstream.isEmpty()) {
                    true
                } else {
                    downstream.all { it.medianRttMs >= baseline + recoveryLimitDelta }
                }
                if (stayedElevated) {
                    val isCgnat = isCgnatIp(hop.ip)
                    return BottleneckHopInfo(
                        ttl = hop.ttl,
                        ip = hop.ip ?: "Unknown",
                        rttMs = round1(hop.medianRttMs),
                        baselineMs = round1(baseline),
                        deltaMs = round1(delta),
                        isCgnat = isCgnat,
                        note = if (isCgnat) {
                            "Persistent +${round1(delta)}ms jump at CGNAT hop"
                        } else {
                            "Persistent +${round1(delta)}ms jump through downstream hops"
                        }
                    )
                }
                // Otherwise rate-limited ICMP hop: keep baseline unchanged
            } else if (hop.medianRttMs < baseline + 15.0) {
                baseline = hop.medianRttMs
            }
        }
        return null
    }

    suspend fun analyzeAndBuildReport(
        snapshot: TelemetrySnapshot,
        targetName: String,
        targetHost: String,
        gatewayIp: String,
        durationSeconds: Long,
        isTcpFallback: Boolean,
        isCheckpoint: Boolean,
        detectedServerIps: List<DetectedServerIp> = emptyList(),
        onStatus: (String) -> Unit = {}
    ): GameLagReport = withContext(Dispatchers.Default) {
        val routerStats = computeLinkMetrics(snapshot.gatewayRttMs)
        val gameStats = computeLinkMetrics(snapshot.gameRttMs)
        val pearsonR = computePearsonR(snapshot.gatewayRttMs, snapshot.gameRttMs)
        val coSpikeRatio = computeCoSpikeRatioPct(snapshot.gatewayRttMs, snapshot.gameRttMs)

        var peakRamPct = 0f
        var lowMemoryHits = 0
        var peakTempTenth = 0
        var maxThermal = 0
        var tcpFallbackUsed = isTcpFallback
        var cpuMhzSum = 0L
        var cpuMhzCount = 0
        var peakCpuMhz = -1
        var peakThermalHeadroomPct = -1

        for (i in 0 until snapshot.size) {
            if (snapshot.ramUsedPct[i] > peakRamPct) peakRamPct = snapshot.ramUsedPct[i]
            val f = snapshot.flags[i].toInt()
            if ((f and PrimitiveTelemetryRingBuffer.FLAG_LOW_MEMORY) != 0) lowMemoryHits++
            if ((f and PrimitiveTelemetryRingBuffer.FLAG_TCP_FALLBACK) != 0) tcpFallbackUsed = true
            val t = snapshot.batteryTempTenthC[i].toInt()
            if (t > peakTempTenth) peakTempTenth = t
            val th = snapshot.thermalStatus[i].toInt()
            if (th > maxThermal) maxThermal = th
            if (i < snapshot.cpuAvgMhz.size) {
                val mhz = snapshot.cpuAvgMhz[i].toInt()
                if (mhz > 0) {
                    cpuMhzSum += mhz
                    cpuMhzCount++
                    if (mhz > peakCpuMhz) peakCpuMhz = mhz
                }
            }
            if (i < snapshot.thermalHeadroomPct.size) {
                val h = snapshot.thermalHeadroomPct[i].toInt()
                if (h >= 0 && h > peakThermalHeadroomPct) {
                    peakThermalHeadroomPct = h
                }
            }
        }
        val avgCpuMhz = if (cpuMhzCount > 0) (cpuMhzSum / cpuMhzCount).toInt() else -1
        val peakTempC = if (peakTempTenth > 0) (peakTempTenth / 10f) else 0f

        val routerElevatedForCorrelation =
            routerStats.p95Ms >= 20.0 ||
                routerStats.madJitterMs >= 8.0 ||
                routerStats.lossPct >= 2.0
        val routerBad = routerStats.lossPct >= 5.0 ||
            routerStats.p95Ms >= 25.0 ||
            routerStats.madJitterMs >= 12.0 ||
            ((coSpikeRatio >= 50.0 || pearsonR >= 0.65) && routerElevatedForCorrelation)

        val netBad = gameStats.lossPct >= 3.0 ||
            gameStats.p95Ms >= 110.0 ||
            gameStats.madJitterMs >= 20.0

        val phoneBad = maxThermal >= 2 || peakTempC >= 42f || lowMemoryHits > 0 || peakRamPct >= 92f

        var tracerouteRan = false
        var controlAvgMs = 0.0
        var controlLossPct = 0.0
        var bottleneckHop: BottleneckHopInfo? = null
        var cgnatDetected = false

        val bestMatchServer = selectBestMatchServer(detectedServerIps)
        val highestTrafficIp = bestMatchServer?.ip

        if (!isCheckpoint && netBad && !routerBad) {
            tracerouteRan = true
            val traceTarget = when {
                !highestTrafficIp.isNullOrBlank() -> highestTrafficIp
                gameStats.lossPct >= 99.0 -> "1.1.1.1"
                else -> targetHost
            }
            val trace = runConditionalSmartTraceroute(traceTarget, onStatus)
            controlAvgMs = trace.controlAvgMs
            controlLossPct = trace.controlLossPct
            bottleneckHop = trace.bottleneckHop
            cgnatDetected = trace.cgnatDetected
        }

        val controlBad = tracerouteRan && (controlAvgMs >= 100.0 || controlLossPct >= 5.0)
        val verdict = when {
            (routerBad || netBad) && phoneBad -> GameLagVerdict.MULTI_CAUSE
            routerBad -> GameLagVerdict.ROUTER_WIFI_ISSUE
            netBad && (bottleneckHop != null || controlBad) -> GameLagVerdict.ISP_UPSTREAM_ISSUE
            netBad -> GameLagVerdict.GAME_SERVER_ISSUE
            phoneBad -> GameLagVerdict.PHONE_THERMAL_RAM_ISSUE
            else -> GameLagVerdict.HEALTHY
        }

        GameLagReport(
            id = UUID.randomUUID().toString(),
            createdAtMs = System.currentTimeMillis(),
            durationSeconds = durationSeconds,
            sampleCount = snapshot.size,
            targetName = targetName,
            targetHost = targetHost,
            gatewayIp = gatewayIp,
            routerStats = routerStats,
            gameStats = gameStats,
            pearsonR = pearsonR,
            coSpikeRatioPct = coSpikeRatio,
            peakRamPct = (round(peakRamPct * 10f) / 10f),
            lowMemoryHits = lowMemoryHits,
            peakTempC = (round(peakTempC * 10f) / 10f),
            maxThermalStatus = maxThermal,
            isTcpFallback = tcpFallbackUsed,
            tracerouteRan = tracerouteRan,
            controlCheckAvgMs = controlAvgMs,
            controlCheckLossPct = controlLossPct,
            bottleneckHop = bottleneckHop,
            cgnatDetected = cgnatDetected,
            verdict = verdict,
            chartGateway60 = downsampleMaxPreserving(snapshot.gatewayRttMs, 60),
            chartGame60 = downsampleMaxPreserving(snapshot.gameRttMs, 60),
            isCheckpoint = isCheckpoint,
            detectedServerIps = detectedServerIps.sortedByDescending { it.matchServerScore() },
            avgCpuMhz = avgCpuMhz,
            peakCpuMhz = peakCpuMhz,
            peakThermalHeadroomPct = peakThermalHeadroomPct
        )
    }

    fun isRouterFlagged(report: GameLagReport): Boolean {
        val r = report.routerStats
        val elevatedForCorrelation = r.p95Ms >= 20.0 || r.madJitterMs >= 8.0 || r.lossPct >= 2.0
        return r.lossPct >= 5.0 ||
            r.p95Ms >= 25.0 ||
            r.madJitterMs >= 12.0 ||
            ((report.coSpikeRatioPct >= 50.0 || report.pearsonR >= 0.65) && elevatedForCorrelation)
    }

    fun buildVerdictReason(report: GameLagReport, language: AppLanguage): String {
        val r = report.routerStats
        val g = report.gameStats
        val isBn = language == AppLanguage.BN

        val routerReasons = buildList {
            if (r.lossPct >= 5.0) {
                add(if (isBn) "লস ${r.lossPct}%" else "loss ${r.lossPct}%")
            }
            if (r.p95Ms >= 25.0) {
                add("P95 ${r.p95Ms} ms")
            }
            if (r.madJitterMs >= 12.0) {
                add(if (isBn) "জিটার ${r.madJitterMs} ms" else "jitter ${r.madJitterMs} ms")
            }
            if (report.coSpikeRatioPct >= 50.0) {
                add(if (isBn) "কো-স্পাইক ${report.coSpikeRatioPct}%" else "co-spike ${report.coSpikeRatioPct}%")
            }
            if (report.pearsonR >= 0.65) {
                add("r=${report.pearsonR}")
            }
        }

        val gameReasons = buildList {
            if (g.lossPct >= 3.0) {
                add(if (isBn) "লস ${g.lossPct}%" else "loss ${g.lossPct}%")
            }
            if (g.p95Ms >= 110.0) {
                add("P95 ${g.p95Ms} ms")
            }
            if (g.madJitterMs >= 20.0) {
                add(if (isBn) "জিটার ${g.madJitterMs} ms" else "jitter ${g.madJitterMs} ms")
            }
        }

        val phoneReasons = buildList {
            if (report.peakTempC >= 42f) {
                add(if (isBn) "তাপ ${report.peakTempC}°C" else "temp ${report.peakTempC}°C")
            }
            if (report.maxThermalStatus >= 2) {
                add("thermal L${report.maxThermalStatus}")
            }
            if (report.peakThermalHeadroomPct >= 85) {
                add("CPU headroom ${report.peakThermalHeadroomPct}%")
            }
            if (report.peakRamPct >= 92f) {
                add("RAM ${report.peakRamPct}%")
            }
            if (report.lowMemoryHits > 0) {
                add("LowMem ${report.lowMemoryHits}")
            }
        }

        return when (report.verdict) {
            GameLagVerdict.HEALTHY -> if (isBn) {
                "রাউটার, গেম পিং ও ফোনের তাপ/RAM সবকিছু স্বাভাবিক ছিল।"
            } else {
                "No significant spikes, packet loss, or device throttling detected."
            }

            GameLagVerdict.ROUTER_WIFI_ISSUE -> {
                val details = routerReasons.joinToString(", ")
                if (r.lossPct < 5.0 && details.isNotEmpty()) {
                    if (isBn) {
                        "রাউটারে লস কম (${r.lossPct}%), কিন্তু স্পাইক ও জিটার বেশি ($details) — রাউটার রিস্টার্ট বা চ্যানেল/ব্যাকগ্রাউন্ড লোড চেক করুন।"
                    } else {
                        "Low router loss (${r.lossPct}%), but high latency spikes/jitter ($details) — reboot router or check channel/load."
                    }
                } else if (details.isNotEmpty()) {
                    if (isBn) {
                        "রাউটার/Wi-Fi-এ সমস্যা ($details) — রাউটারের কাছে আসুন বা রিস্টার্ট করুন।"
                    } else {
                        "Router/Wi-Fi issue ($details) — move closer to the router or reboot it."
                    }
                } else {
                    if (isBn) {
                        "রাউটার/Wi-Fi সিগন্যাল অস্থিতিশীল ছিল — রাউটার রিস্টার্ট বা লোড চেক করুন।"
                    } else {
                        "Router/Wi-Fi link was unstable — reboot router or check network load."
                    }
                }
            }

            GameLagVerdict.ISP_UPSTREAM_ISSUE -> {
                val hop = report.bottleneckHop
                if (hop != null) {
                    if (isBn) {
                        "রাউটার স্বাভাবিক; সমস্যা ISP হপ #${hop.ttl} (${hop.ip}, +${hop.deltaMs} ms)-এ। রিপোর্টটি ISP-কে পাঠান।"
                    } else {
                        "Router looks clean; bottleneck at ISP hop #${hop.ttl} (${hop.ip}, +${hop.deltaMs} ms). Share this report with your ISP."
                    }
                } else {
                    val ctrl = if (isBn) {
                        "কন্ট্রোল (1.1.1.1): Avg ${report.controlCheckAvgMs} ms, লস ${report.controlCheckLossPct}%"
                    } else {
                        "Control (1.1.1.1): Avg ${report.controlCheckAvgMs} ms, loss ${report.controlCheckLossPct}%"
                    }
                    if (isBn) {
                        "রাউটার স্বাভাবিক; সমস্যা ISP আপস্ট্রিমে ($ctrl)।"
                    } else {
                        "Router looks clean; issue is upstream on your ISP ($ctrl)."
                    }
                }
            }

            GameLagVerdict.GAME_SERVER_ISSUE -> {
                val details = gameReasons.joinToString(", ")
                if (isBn) {
                    val part = if (details.isNotEmpty()) " ($details)" else ""
                    "রাউটার ও ISP স্বাভাবিক; সমস্যা গেম সার্ভার/রুটে$part। অন্য রিজিয়ন চেষ্টা করুন।"
                } else {
                    val part = if (details.isNotEmpty()) " ($details)" else ""
                    "Router & ISP look clean; issue is on the game server/route$part. Try another region."
                }
            }

            GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> {
                val details = phoneReasons.joinToString(", ")
                if (isBn) {
                    val part = if (details.isNotEmpty()) " ($details)" else ""
                    "নেটওয়ার্ক স্বাভাবিক; সমস্যা ফোনের তাপ/RAM-এ$part। ব্যাকগ্রাউন্ড অ্যাপ বন্ধ করুন।"
                } else {
                    val part = if (details.isNotEmpty()) " ($details)" else ""
                    "Network looks clean; phone thermal/RAM issue$part. Close background apps."
                }
            }

            GameLagVerdict.MULTI_CAUSE -> {
                val parts = buildList {
                    if (isRouterFlagged(report) && routerReasons.isNotEmpty()) {
                        add((if (isBn) "রাউটার: " else "Router: ") + routerReasons.joinToString(", "))
                    } else if (gameReasons.isNotEmpty()) {
                        add((if (isBn) "নেটওয়ার্ক: " else "Network: ") + gameReasons.joinToString(", "))
                    }
                    if (phoneReasons.isNotEmpty()) {
                        add((if (isBn) "ফোন: " else "Phone: ") + phoneReasons.joinToString(", "))
                    }
                }.joinToString(" • ")
                if (isBn) {
                    if (parts.isNotEmpty()) "একাধিক সমস্যা: $parts" else "নেটওয়ার্ক ও ফোনের তাপ/RAM দুটোতেই চাপ রয়েছে।"
                } else {
                    if (parts.isNotEmpty()) "Multiple causes: $parts" else "Both network instability and phone heat/RAM pressure were detected."
                }
            }
        }
    }

    fun formatShareableReport(report: GameLagReport, language: AppLanguage): String {
        val verdictText = when (report.verdict) {
            GameLagVerdict.HEALTHY -> if (language == AppLanguage.BN) "সব কিছু স্বাভাবিক" else "Healthy"
            GameLagVerdict.ROUTER_WIFI_ISSUE -> if (language == AppLanguage.BN) "রাউটার / Wi-Fi সমস্যা" else "Router / Wi-Fi Issue"
            GameLagVerdict.ISP_UPSTREAM_ISSUE -> if (language == AppLanguage.BN) "ISP আপস্ট্রিম সমস্যা" else "ISP Upstream Issue"
            GameLagVerdict.GAME_SERVER_ISSUE -> if (language == AppLanguage.BN) "গেম সার্ভার সমস্যা" else "Game Server Issue"
            GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> if (language == AppLanguage.BN) "ফোন গরম / RAM চাপ" else "Phone Thermal / RAM Issue"
            GameLagVerdict.MULTI_CAUSE -> if (language == AppLanguage.BN) "একাধিক সমস্যা শনাক্ত" else "Multiple Causes Detected"
        }
        val sb = StringBuilder()
        sb.appendLine("YT Wifi Analyzer — Game Mode Diagnostic Report")
        sb.appendLine("Target: ${report.targetName} (${report.targetHost})")
        sb.appendLine("Gateway: ${report.gatewayIp}")
        sb.appendLine("Duration: ${formatDuration(report.durationSeconds)} (${report.sampleCount} samples)")
        sb.appendLine("Verdict: $verdictText")
        sb.appendLine("Reason: ${buildVerdictReason(report, language)}")
        if (report.isTcpFallback) sb.appendLine("Probe Mode: TCP :443 fallback")
        sb.appendLine()
        sb.appendLine("Router -> Avg: ${report.routerStats.avgMs} ms | P95: ${report.routerStats.p95Ms} ms | Jitter: ${report.routerStats.madJitterMs} ms | Loss: ${report.routerStats.lossPct}%")
        sb.appendLine("Game   -> Avg: ${report.gameStats.avgMs} ms | P95: ${report.gameStats.p95Ms} ms | Jitter: ${report.gameStats.madJitterMs} ms | Loss: ${report.gameStats.lossPct}%")
        sb.appendLine("Correlation r: ${report.pearsonR} | Co-spike ratio: ${report.coSpikeRatioPct}%")
        sb.appendLine("Device -> Peak RAM: ${report.peakRamPct}% | Peak Temp: ${report.peakTempC}°C | Thermal Level: ${report.maxThermalStatus}")
        val cpuPart = if (report.avgCpuMhz > 0) {
            "Avg: ${formatCpuClockMhz(report.avgCpuMhz)} (Peak: ${formatCpuClockMhz(report.peakCpuMhz)})"
        } else {
            "N/A (restricted)"
        }
        val headroomPart = if (report.peakThermalHeadroomPct >= 0) {
            "Thermal Headroom: ${report.peakThermalHeadroomPct}%"
        } else {
            "Thermal Headroom: N/A"
        }
        sb.appendLine("CPU    -> $cpuPart | $headroomPart")
        if (report.tracerouteRan) {
            sb.appendLine("Control (1.1.1.1) -> Avg: ${report.controlCheckAvgMs} ms | Loss: ${report.controlCheckLossPct}%")
        }
        report.bottleneckHop?.let { hop ->
            sb.appendLine("Bottleneck Hop #${hop.ttl}: ${hop.ip} (${hop.rttMs} ms, +${hop.deltaMs} ms vs ${hop.baselineMs} ms baseline)")
        }
        if (report.cgnatDetected) {
            sb.appendLine("Note: CGNAT (100.64.0.0/10) detected on route (informational).")
        }
        if (report.detectedServerIps.isNotEmpty()) {
            sb.appendLine("Detected Server IPs:")
            report.detectedServerIps.take(6).forEach { srv ->
                val roleLabel = when (classifyServerFlow(srv)) {
                    ServerFlowRole.MATCH_UDP -> "MATCH UDP"
                    ServerFlowRole.GAME_TCP -> "GAME TCP"
                    ServerFlowRole.WEB_CDN -> "WEB/CDN"
                }
                val totalKb = (srv.bytesSent + srv.bytesReceived) / 1024.0
                val pkts = srv.packetsSent + srv.packetsReceived
                val pktPart = if (pkts > 0L) " • ${pkts} pkts" else ""
                sb.appendLine("  - [$roleLabel] ${srv.ip}:${srv.port} (${srv.protocol})$pktPart • ${"%.1f".format(Locale.US, totalKb)} KB")
            }
        }
        return sb.toString().trim()
    }

    fun formatDuration(seconds: Long): String {
        val m = seconds / 60
        val s = seconds % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    private fun round1(v: Double): Double = round(v * 10.0) / 10.0
    private fun round2(v: Double): Double = round(v * 100.0) / 100.0
}
