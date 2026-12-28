package com.example.gamelag

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import org.amnezia.awg.hevtunnel.TProxyService
import java.io.File
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * On-device per-app VpnService that captures real IPv4 server IP:port endpoints
 * contacted by the selected game.
 *
 * Uses the native C/lwIP `hev-socks5-tunnel` engine (`com.zaneschepke:hevtunnel:1.0.1`,
 * 16 KB page-size aligned across all ABIs) paired with [LocalSocks5DirectRelay] bound to
 * 127.0.0.1:<ephemeralPort>. This replaces the previous hand-rolled Kotlin TCP/IP packet
 * relay entirely:
 * - lwIP handles TCP handshake, window scaling, congestion control, retransmission,
 *   SACK/OOO reassembly, MSS clamping, FIN/RST teardown, and IP fragmentation.
 * - [LocalSocks5DirectRelay] relays TCP CONNECT and UDP ASSOCIATE directly to each real
 *   destination over OS sockets protected with [VpnService.protect] and reports every
 *   flow's IP:port, byte counts, and packet counts to [GameLagSessionBus].
 */
class GameTrafficCaptureService : VpnService() {

    private val isRunning = AtomicBoolean(false)

    @Volatile
    private var vpnInterface: ParcelFileDescriptor? = null
    @Volatile
    private var underlyingNetwork: Network? = null
    @Volatile
    private var socksRelay: LocalSocks5DirectRelay? = null
    @Volatile
    private var configFile: File? = null
    @Volatile
    private var nativeLogFile: File? = null
    @Volatile
    private var tunnelThread: Thread? = null
    @Volatile
    private var statsThread: Thread? = null

    private val activeDnsServers = ConcurrentHashMap.newKeySet<String>()
    private val detectedStats = ConcurrentHashMap<FlowStatsKey, MutableFlowStats>()
    private val lastEmitMs = AtomicLong(0L)

    // Live diagnostics for on-device troubleshooting (no adb logcat required)
    @Volatile
    private var activeTargetPackageName: String = ""
    @Volatile
    private var lastRelayError: String = ""
    private val diagTunRxPackets = AtomicLong(0L)
    private val diagTunTxPackets = AtomicLong(0L)
    private val diagTcpOk = AtomicLong(0L)
    private val diagTcpFail = AtomicLong(0L)
    private val diagUdpTx = AtomicLong(0L)
    private val diagUdpRx = AtomicLong(0L)
    private val diagDnsTx = AtomicLong(0L)
    private val diagDnsRx = AtomicLong(0L)
    private val diagProtectFailures = AtomicLong(0L)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE)?.trim().orEmpty()
                if (targetPackage.isEmpty()) {
                    Log.w(TAG, "No target package supplied; skipping VPN capture.")
                    GameLagSessionBus.setCaptureUnavailableNote("title_unavailable")
                    stopSelf()
                    return START_NOT_STICKY
                }
                startCapture(targetPackage)
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        Log.w(TAG, "VPN permission revoked by system/user; stopping capture.")
        GameLagSessionBus.setCaptureUnavailableNote("permission_denied")
        stopCapture()
        stopSelf()
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    private fun startCapture(targetPackage: String) {
        if (!isRunning.compareAndSet(false, true)) {
            stopCapture()
            if (!isRunning.compareAndSet(false, true)) return
        }

        detectedStats.clear()
        activeDnsServers.clear()
        lastEmitMs.set(0L)
        activeTargetPackageName = targetPackage
        lastRelayError = ""
        diagTunRxPackets.set(0L)
        diagTunTxPackets.set(0L)
        diagTcpOk.set(0L)
        diagTcpFail.set(0L)
        diagUdpTx.set(0L)
        diagUdpRx.set(0L)
        diagDnsTx.set(0L)
        diagDnsRx.set(0L)
        diagProtectFailures.set(0L)

        val physicalNet = findUnderlyingPhysicalNetwork()
        underlyingNetwork = physicalNet
        val dnsServers = readCurrentIpv4DnsServers(physicalNet)
        activeDnsServers.addAll(dnsServers)

        // 1. Establish per-app VpnService TUN interface FIRST so `this` is an active tunnel
        //    before LocalSocks5DirectRelay is constructed or accepts any connections.
        val pfd = try {
            // IPv6 traffic for the monitored app is intentionally left unmanaged/bypassed to avoid connection failures, so any server IPs reached purely over IPv6 will not appear in Detected Server IPs (accepted limitation, not a bug).
            val builder = Builder()
                .setSession("YT Wifi Analyzer - Game Capture")
                .setMtu(TUN_MTU)
                .setBlocking(false)
                .addAddress(TUN_ADDRESS, 32)
                .addRoute("0.0.0.0", 0)
                .addAllowedApplication(targetPackage)

            // On Android 13+, let LAN/router DNS/link-local/multicast bypass userspace VPN directly.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(
                    "192.168.0.0" to 16,
                    "172.16.0.0" to 12,
                    "169.254.0.0" to 16,
                    "224.0.0.0" to 4
                ).forEach { (ip, prefixLen) ->
                    try {
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(ip), prefixLen))
                    } catch (e: Exception) {
                        Log.w(TAG, "excludeRoute $ip/$prefixLen skipped: ${e.message}")
                    }
                }
            }

            if (physicalNet != null) {
                try {
                    builder.setUnderlyingNetworks(arrayOf(physicalNet))
                } catch (e: Exception) {
                    Log.w(TAG, "setUnderlyingNetworks failed: ${e.message}")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            dnsServers.forEach { dns ->
                try {
                    builder.addDnsServer(dns)
                } catch (e: Exception) {
                    Log.w(TAG, "Skipping invalid DNS $dns: ${e.message}")
                }
            }
            builder.establish()
        } catch (e: Exception) {
            GameCaptureDebugLog.logError("Failed to establish VPN for $targetPackage", e)
            Log.e(TAG, "Failed to establish VPN for $targetPackage: ${e.message}")
            cleanupAfterFailedStart()
            GameLagSessionBus.setCaptureUnavailableNote("permission_denied")
            stopSelf()
            return
        }

        if (pfd == null) {
            GameCaptureDebugLog.logError("VpnService.Builder.establish() returned null (permission missing or revoked).")
            Log.w(TAG, "VpnService.Builder.establish() returned null (permission missing or revoked).")
            cleanupAfterFailedStart()
            GameLagSessionBus.setCaptureUnavailableNote("permission_denied")
            stopSelf()
            return
        }

        val tunFd = pfd.fd
        val serviceId = "${javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(this))}"
        GameCaptureDebugLog.log(
            "[1] VpnService.Builder.establish() succeeded (tunnel ready, vpnService=$serviceId, pkg=$targetPackage, tunFd=$tunFd, vpnBuilderDns=$dnsServers, physicalNet=${physicalNet != null})"
        )

        // 2. Construct and bind LocalSocks5DirectRelay directly with this live VpnService
        //    instance AFTER Builder.establish() succeeded (and BEFORE hev-socks5-tunnel starts).
        val relay = LocalSocks5DirectRelay(
            vpnService = this,
            bindTcpRetry = { socket -> bindToUnderlyingIfPossible(socket) },
            bindUdpRetry = { socket -> bindToUnderlyingIfPossible(socket) },
            resolveDomain = { host -> resolveDomainOnPhysicalNetwork(host) },
            listener = object : LocalSocks5DirectRelay.Listener {
                override fun onTraffic(
                    ip: String,
                    port: Int,
                    protocol: String,
                    sentBytes: Long,
                    recvBytes: Long,
                    sentPackets: Long,
                    recvPackets: Long
                ) {
                    recordTraffic(
                        ip = ip,
                        port = port,
                        protocol = protocol,
                        sentBytes = sentBytes,
                        recvBytes = recvBytes,
                        sentPackets = sentPackets,
                        recvPackets = recvPackets
                    )
                }

                override fun onTcpConnectResult(success: Boolean) {
                    if (success) diagTcpOk.incrementAndGet() else diagTcpFail.incrementAndGet()
                }

                override fun onUdpPacket(outbound: Boolean, isDns: Boolean) {
                    when {
                        outbound && isDns -> diagDnsTx.incrementAndGet()
                        !outbound && isDns -> diagDnsRx.incrementAndGet()
                        outbound -> diagUdpTx.incrementAndGet()
                        else -> diagUdpRx.incrementAndGet()
                    }
                }

                override fun onProtectFailure(protocol: String, target: String) {
                    diagProtectFailures.incrementAndGet()
                    GameCaptureDebugLog.logError("protect() failed $protocol $target [vpnService=$serviceId]")
                    recordError("protect() failed $protocol $target")
                }

                override fun onError(message: String) {
                    GameCaptureDebugLog.logError(message)
                    recordError(message)
                }
            }
        )

        val relayPort = try {
            relay.start()
        } catch (e: Exception) {
            GameCaptureDebugLog.logError("Failed to start local SOCKS5 relay", e)
            Log.e(TAG, "Failed to start local SOCKS5 relay: ${e.message}")
            try { pfd.close() } catch (_: Exception) {}
            cleanupAfterFailedStart()
            GameLagSessionBus.setCaptureUnavailableNote("permission_denied")
            stopSelf()
            return
        }
        socksRelay = relay

        // Reset native log file for a clean session capture
        val logFile = File(cacheDir, HEV_NATIVE_LOG_FILENAME).also {
            try { it.delete() } catch (_: Exception) {}
        }
        nativeLogFile = logFile

        // 3. Write hev-socks5-tunnel YAML config pointing at our loopback SOCKS5 relay.
        val yamlFile = try {
            writeHevConfig(relayPort, logFile)
        } catch (e: Exception) {
            GameCaptureDebugLog.logError("Failed to write hev-socks5-tunnel config", e)
            Log.e(TAG, "Failed to write hev-socks5-tunnel config: ${e.message}")
            try { pfd.close() } catch (_: Exception) {}
            cleanupAfterFailedStart()
            GameLagSessionBus.setCaptureUnavailableNote("permission_denied")
            stopSelf()
            return
        }

        vpnInterface = pfd
        configFile = yamlFile
        GameLagSessionBus.setCaptureUnavailableNote(null)
        emitDetectedList(force = true)

        // 4. Launch native C/lwIP hev-socks5-tunnel on a dedicated thread.
        tunnelThread = Thread({
            try {
                Log.i(
                    TAG,
                    "Starting hev-socks5-tunnel for $targetPackage (MTU=$TUN_MTU, relay=127.0.0.1:$relayPort, DNS=$dnsServers, underlyingNet=${physicalNet != null})"
                )
                GameCaptureDebugLog.log(
                    "[3] Starting hev-socks5-tunnel native engine (TProxyStartService, configPath=${yamlFile.absolutePath}, tunFd=$tunFd, relay=127.0.0.1:$relayPort)"
                )
                TProxyService.TProxyStartService(yamlFile.absolutePath, tunFd)
                GameCaptureDebugLog.log(
                    "[3b] hev-socks5-tunnel TProxyStartService returned (tunFd=$tunFd)"
                )
            } catch (t: Throwable) {
                GameCaptureDebugLog.logError(
                    "[5] hev-socks5-tunnel TProxyStartService threw ${t.javaClass.simpleName}: ${t.message}",
                    t
                )
                if (isRunning.get()) {
                    recordError("hev-tunnel ${t.javaClass.simpleName}: ${t.message}")
                    Log.e(TAG, "hev-socks5-tunnel error: ${t.message}", t)
                }
            } finally {
                GameCaptureDebugLog.refreshNativeLogFromFile(nativeLogFile)
            }
        }, "GameCapture-HevTunnel").apply {
            isDaemon = true
            start()
        }

        // 5. Poll native tunnel packet counters & push periodic updates to GameLagSessionBus.
        statsThread = Thread({ runStatsLoop() }, "GameCapture-Stats").apply {
            isDaemon = true
            start()
        }
    }

    private fun cleanupAfterFailedStart() {
        isRunning.set(false)
        socksRelay?.stop()
        socksRelay = null
        underlyingNetwork = null
    }

    private fun stopCapture() {
        if (!isRunning.getAndSet(false) && vpnInterface == null && socksRelay == null) return

        statsThread?.interrupt()
        statsThread = null

        // Stop native hev-socks5-tunnel BEFORE closing the TUN fd it owns/reads.
        try {
            TProxyService.TProxyStopService()
        } catch (t: Throwable) {
            GameCaptureDebugLog.logError(
                "[5] hev-socks5-tunnel TProxyStopService threw ${t.javaClass.simpleName}: ${t.message}",
                t
            )
            Log.w(TAG, "TProxyStopService warning: ${t.message}")
        }

        val tThread = tunnelThread
        tunnelThread = null
        if (tThread != null && tThread !== Thread.currentThread()) {
            try {
                tThread.join(STOP_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {}
        }

        socksRelay?.stop()
        socksRelay = null

        try {
            vpnInterface?.close()
        } catch (_: Exception) {}
        vpnInterface = null

        GameCaptureDebugLog.refreshNativeLogFromFile(nativeLogFile)

        try {
            configFile?.delete()
        } catch (_: Exception) {}
        configFile = null

        underlyingNetwork = null
        emitDetectedList(force = true)
    }

    private fun writeHevConfig(relayPort: Int, logFile: File): File {
        val file = File(cacheDir, HEV_CONFIG_FILENAME)
        val safeLogPath = logFile.absolutePath.replace("'", "")
        val yaml = buildString {
            appendLine("tunnel:")
            appendLine("  mtu: $TUN_MTU")
            appendLine("  ipv4: $TUN_ADDRESS")
            appendLine("socks5:")
            appendLine("  port: $relayPort")
            appendLine("  address: 127.0.0.1")
            appendLine("  udp: 'udp'")
            appendLine("misc:")
            appendLine("  task-stack-size: $HEV_TASK_STACK_SIZE")
            appendLine("  tcp-buffer-size: $HEV_TCP_BUFFER_SIZE")
            appendLine("  connect-timeout: $HEV_CONNECT_TIMEOUT_MS")
            appendLine("  read-write-timeout: $HEV_RW_TIMEOUT_MS")
            appendLine("  log-file: '$safeLogPath'")
            appendLine("  log-level: info")
        }
        file.writeText(yaml)
        GameCaptureDebugLog.setYamlConfig(yaml)
        GameCaptureDebugLog.log(
            "[4] DNS passed to VpnService.Builder=$activeDnsServers (note: hev-socks5-tunnel YAML has no DNS field). Exact YAML written to ${file.absolutePath}"
        )
        return file
    }

    private fun runStatsLoop() {
        while (isRunning.get() && !Thread.currentThread().isInterrupted) {
            try {
                Thread.sleep(STATS_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
            if (!isRunning.get()) break
            try {
                val stats = TProxyService.TProxyGetStats()
                // hev-socks5-tunnel returns [tx_packets, tx_bytes, rx_packets, rx_bytes]
                if (stats != null && stats.size >= 4) {
                    diagTunTxPackets.set(stats[0].coerceAtLeast(0L))
                    diagTunRxPackets.set(stats[2].coerceAtLeast(0L))
                }
            } catch (_: Throwable) {
                // Ignore if native library is shutting down
            }
            GameCaptureDebugLog.refreshNativeLogFromFile(nativeLogFile)
            emitDetectedList(force = false)
        }
    }

    // -------------------------------------------------------------------------
    // Underlying Physical Network Discovery & Binding
    // -------------------------------------------------------------------------

    private fun findUnderlyingPhysicalNetwork(): Network? {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        try {
            val active = cm.activeNetwork
            val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
            if (active != null && activeCaps != null &&
                !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                return active
            }
        } catch (_: Exception) {}

        return try {
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun bindToUnderlyingIfPossible(socket: Socket) {
        val net = underlyingNetwork ?: return
        try {
            net.bindSocket(socket)
        } catch (_: Exception) {
            // protect() already succeeded; ignore OEM bindSocket quirks
        }
    }

    private fun bindToUnderlyingIfPossible(socket: DatagramSocket) {
        val net = underlyingNetwork ?: return
        try {
            net.bindSocket(socket)
        } catch (_: Exception) {
            // protect() already succeeded; ignore OEM bindSocket quirks
        }
    }

    private fun resolveDomainOnPhysicalNetwork(host: String): InetAddress {
        val net = underlyingNetwork
        if (net != null) {
            try {
                return net.getByName(host)
            } catch (_: Exception) {}
        }
        return InetAddress.getByName(host)
    }

    // -------------------------------------------------------------------------
    // Detected Server IP Tracking (excludes DNS/local/multicast/loopback noise)
    // -------------------------------------------------------------------------

    private fun recordTraffic(
        ip: String,
        port: Int,
        protocol: String,
        sentBytes: Long,
        recvBytes: Long,
        sentPackets: Long = 0L,
        recvPackets: Long = 0L
    ) {
        if (!shouldReportServerIp(ip, port)) return
        val now = System.currentTimeMillis()
        val key = FlowStatsKey(ip, port, protocol)
        var isNew = false
        val stats = detectedStats.computeIfAbsent(key) {
            isNew = true
            MutableFlowStats(firstSeenMs = now, lastSeenMs = now)
        }
        if (sentBytes > 0L) stats.bytesSent.addAndGet(sentBytes)
        if (recvBytes > 0L) stats.bytesReceived.addAndGet(recvBytes)
        if (sentPackets > 0L) stats.packetsSent.addAndGet(sentPackets)
        if (recvPackets > 0L) stats.packetsReceived.addAndGet(recvPackets)
        stats.lastSeenMs.set(now)

        emitDetectedList(force = isNew)
    }

    private fun shouldReportServerIp(ip: String, port: Int): Boolean {
        if (port == 53 || port == 853 || port == 123 || port == 67 || port == 68) return false
        if (ip == TUN_ADDRESS || ip in activeDnsServers) return false
        val parts = ip.split(".")
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        if (a == 0 || a == 127 || a >= 224) return false
        if (a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)) {
            return false
        }
        return true
    }

    private fun emitDetectedList(force: Boolean) {
        val now = System.currentTimeMillis()
        val prev = lastEmitMs.get()
        if (!force && now - prev < 1000L) return
        if (!force && !lastEmitMs.compareAndSet(prev, now)) return
        if (force) lastEmitMs.set(now)

        val snapshot = detectedStats.entries.map { (k, v) ->
            DetectedServerIp(
                ip = k.ip,
                port = k.port,
                protocol = k.protocol,
                bytesSent = v.bytesSent.get(),
                bytesReceived = v.bytesReceived.get(),
                firstSeenMs = v.firstSeenMs,
                lastSeenMs = v.lastSeenMs.get(),
                packetsSent = v.packetsSent.get(),
                packetsReceived = v.packetsReceived.get()
            )
        }.sortedByDescending { it.matchServerScore() }
            .take(MAX_REPORTED_SERVERS)

        GameLagSessionBus.updateDetectedServerIps(snapshot)
        GameLagSessionBus.updateVpnDiagnostics(
            VpnRelayDiagnostics(
                activePackage = activeTargetPackageName,
                dnsServers = activeDnsServers.joinToString(","),
                tunRxPackets = diagTunRxPackets.get(),
                tunTxPackets = diagTunTxPackets.get(),
                tcpOk = diagTcpOk.get(),
                tcpFail = diagTcpFail.get(),
                udpTx = diagUdpTx.get(),
                udpRx = diagUdpRx.get(),
                dnsTx = diagDnsTx.get(),
                dnsRx = diagDnsRx.get(),
                tunDrops = 0L,
                ipv4FragmentsDropped = 0L,
                protectFailures = diagProtectFailures.get(),
                lastError = lastRelayError
            )
        )
    }

    private fun recordError(msg: String) {
        lastRelayError = msg.take(120)
        emitDetectedList(force = true)
    }

    private fun readCurrentIpv4DnsServers(preferredNetwork: Network?): List<String> {
        val result = LinkedHashSet<String>()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        try {
            preferredNetwork?.let { net ->
                cm?.getLinkProperties(net)?.dnsServers?.forEach { addr ->
                    if (addr is Inet4Address) {
                        addr.hostAddress?.takeIf { it.isNotBlank() && it != "0.0.0.0" }?.let { result.add(it) }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read DNS servers from preferred network: ${e.message}")
        }
        if (result.isEmpty() && cm != null) {
            try {
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach { net ->
                    val caps = cm.getNetworkCapabilities(net) ?: return@forEach
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        cm.getLinkProperties(net)?.dnsServers?.forEach { addr ->
                            if (addr is Inet4Address) {
                                addr.hostAddress?.takeIf { it.isNotBlank() && it != "0.0.0.0" }?.let { result.add(it) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        if (result.isEmpty()) {
            try {
                @Suppress("DEPRECATION")
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val dhcp = wm?.dhcpInfo
                if (dhcp != null) {
                    intToIpv4(dhcp.dns1)?.let { result.add(it) }
                    intToIpv4(dhcp.dns2)?.let { result.add(it) }
                }
            } catch (_: Exception) {}
        }
        // Only fall back when the OS exposes ZERO IPv4 DNS servers (e.g., IPv6-only Wi-Fi/cellular)
        if (result.isEmpty()) {
            Log.w(TAG, "No IPv4 DNS found from OS; using 1.1.1.1/8.8.8.8 fallback so game DNS keeps working.")
            result.add("1.1.1.1")
            result.add("8.8.8.8")
        }
        return result.toList()
    }

    private fun intToIpv4(ip: Int): String? {
        if (ip == 0) return null
        val bytes = byteArrayOf(
            (ip and 0xFF).toByte(),
            ((ip ushr 8) and 0xFF).toByte(),
            ((ip ushr 16) and 0xFF).toByte(),
            ((ip ushr 24) and 0xFF).toByte()
        )
        return "${bytes[0].toInt() and 0xFF}.${bytes[1].toInt() and 0xFF}.${bytes[2].toInt() and 0xFF}.${bytes[3].toInt() and 0xFF}"
            .takeIf { it != "0.0.0.0" }
    }

    private data class FlowStatsKey(
        val ip: String,
        val port: Int,
        val protocol: String
    )

    private class MutableFlowStats(
        val firstSeenMs: Long,
        lastSeenMs: Long
    ) {
        val bytesSent = AtomicLong(0L)
        val bytesReceived = AtomicLong(0L)
        val packetsSent = AtomicLong(0L)
        val packetsReceived = AtomicLong(0L)
        val lastSeenMs = AtomicLong(lastSeenMs)
    }

    companion object {
        private const val TAG = "GameTrafficCapture"
        private const val TUN_ADDRESS = "10.0.0.2"
        private const val TUN_MTU = 1400
        private const val MAX_REPORTED_SERVERS = 25

        private const val HEV_CONFIG_FILENAME = "hev_socks5_tunnel.yml"
        private const val HEV_NATIVE_LOG_FILENAME = "hev_native.log"
        private const val HEV_TASK_STACK_SIZE = 86016
        private const val HEV_TCP_BUFFER_SIZE = 65536
        private const val HEV_CONNECT_TIMEOUT_MS = 8000
        private const val HEV_RW_TIMEOUT_MS = 120000

        private const val STATS_POLL_INTERVAL_MS = 1000L
        private const val STOP_JOIN_TIMEOUT_MS = 2000L

        const val ACTION_START = "com.example.gamelag.VPN_ACTION_START"
        const val ACTION_STOP = "com.example.gamelag.VPN_ACTION_STOP"
        const val EXTRA_TARGET_PACKAGE = "extra_target_package"
    }
}
