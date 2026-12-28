package com.example.gamelag

import android.net.VpnService
import android.util.Log
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Tiny embedded RFC 1928 SOCKS5 server bound strictly to 127.0.0.1:<ephemeralPort>.
 *
 * Paired with native `hev-socks5-tunnel` (C + lwIP):
 * - hev-socks5-tunnel handles the full TCP/IP & UDP stack on the Android TUN interface.
 * - This relay accepts local SOCKS5 TCP CONNECT and UDP ASSOCIATE requests from
 *   hev-socks5-tunnel and forwards them directly to the real destination over OS sockets
 *   protected with the exact live [VpnService] instance via [VpnService.protect].
 * - Uses [SocketChannel.open] for TCP sockets so an underlying OS socket file descriptor
 *   exists BEFORE [VpnService.protect] is called (a bare `Socket()` has no fd until
 *   bind/connect, causing `protect(socket)` to return false on Android).
 * - Reports exact destination IP:port, byte counts, and packet counts via [Listener].
 */
internal class LocalSocks5DirectRelay(
    private val vpnService: VpnService,
    private val bindTcpRetry: (Socket) -> Unit,
    private val bindUdpRetry: (DatagramSocket) -> Unit,
    private val resolveDomain: (String) -> InetAddress,
    private val listener: Listener
) {

    interface Listener {
        fun onTraffic(
            ip: String,
            port: Int,
            protocol: String,
            sentBytes: Long,
            recvBytes: Long,
            sentPackets: Long = 0L,
            recvPackets: Long = 0L
        )
        fun onTcpConnectResult(success: Boolean)
        fun onUdpPacket(outbound: Boolean, isDns: Boolean)
        fun onProtectFailure(protocol: String, target: String)
        fun onError(message: String)
    }

    private val running = AtomicBoolean(false)
    private val acceptedClients = AtomicLong(0L)
    private val activeCloseables = ConcurrentHashMap.newKeySet<Closeable>()

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var executor: ExecutorService? = null

    val listenPort: Int
        get() = serverSocket?.localPort ?: -1

    fun start(): Int {
        if (!running.compareAndSet(false, true)) {
            return listenPort
        }
        val loopback = InetAddress.getByName(LOOPBACK_ADDR)
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(loopback, 0), ACCEPT_BACKLOG)
        serverSocket = server
        GameCaptureDebugLog.log(
            "[2] LocalSocks5DirectRelay bound and listening on $LOOPBACK_ADDR:${server.localPort} (vpnService=${vpnServiceIdentity()})"
        )

        executor = Executors.newCachedThreadPool { r ->
            Thread(r, "Socks5Relay-Worker").apply { isDaemon = true }
        }

        acceptThread = Thread({ runAcceptLoop(server) }, "Socks5Relay-Accept").apply {
            isDaemon = true
            start()
        }
        return server.localPort
    }

    fun stop() {
        if (!running.getAndSet(false) && serverSocket == null) return
        closeQuietly(serverSocket)
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null

        val snapshot = activeCloseables.toList()
        activeCloseables.clear()
        snapshot.forEach { closeQuietly(it) }

        try {
            executor?.shutdownNow()
        } catch (_: Exception) {}
        executor = null
    }

    private fun runAcceptLoop(server: ServerSocket) {
        while (running.get() && !Thread.currentThread().isInterrupted) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                if (!running.get()) break
                continue
            }
            if (!running.get()) {
                closeQuietly(client)
                break
            }
            // Strict loopback defense-in-depth
            if (client.inetAddress?.isLoopbackAddress != true) {
                closeQuietly(client)
                continue
            }
            val pool = executor
            if (pool == null || pool.isShutdown) {
                closeQuietly(client)
                break
            }
            val count = acceptedClients.incrementAndGet()
            if (count <= 5L || count % 25L == 0L) {
                GameCaptureDebugLog.log("SOCKS5 accepted client #$count from ${client.inetAddress?.hostAddress}:${client.port}")
            }
            activeCloseables.add(client)
            pool.execute {
                try {
                    handleClient(client)
                } finally {
                    activeCloseables.remove(client)
                    closeQuietly(client)
                }
            }
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(client.getInputStream(), 4096))
            val output = client.getOutputStream()

            // 1. RFC 1928 Greeting: VER | NMETHODS | METHODS
            val version = input.readUnsignedByte()
            if (version != SOCKS_VERSION) {
                return
            }
            val nMethods = input.readUnsignedByte()
            val methods = ByteArray(nMethods)
            input.readFully(methods)
            val supportsNoAuth = methods.any { (it.toInt() and 0xFF) == AUTH_NO_AUTH }
            if (!supportsNoAuth) {
                output.write(byteArrayOf(SOCKS_VERSION.toByte(), AUTH_NO_ACCEPTABLE.toByte()))
                output.flush()
                return
            }
            output.write(byteArrayOf(SOCKS_VERSION.toByte(), AUTH_NO_AUTH.toByte()))
            output.flush()

            // 2. RFC 1928 Request: VER | CMD | RSV | ATYP | DST.ADDR | DST.PORT
            val reqVer = input.readUnsignedByte()
            if (reqVer != SOCKS_VERSION) return
            val cmd = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val atyp = input.readUnsignedByte()
            val dst = readSocksAddress(input, atyp) ?: run {
                sendReply(output, REPLY_ATYP_NOT_SUPPORTED, null, 0)
                return
            }
            val dstPort = input.readUnsignedShort()

            when (cmd) {
                CMD_CONNECT -> handleTcpConnect(client, input, output, dst, dstPort)
                CMD_UDP_ASSOCIATE -> handleUdpAssociate(client, input, output)
                else -> sendReply(output, REPLY_CMD_NOT_SUPPORTED, null, 0)
            }
        } catch (_: EOFException) {
            // Client closed cleanly during handshake
        } catch (e: IOException) {
            if (running.get()) {
                Log.d(TAG, "SOCKS5 client closed: ${e.message}")
            }
        } catch (e: Exception) {
            if (running.get()) {
                GameCaptureDebugLog.logError("SOCKS5 ${e.javaClass.simpleName}: ${e.message}", e)
                listener.onError("SOCKS5 ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun handleTcpConnect(
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        dst: ParsedAddress,
        dstPort: Int
    ) {
        val resolvedAddr = try {
            dst.inetAddress ?: resolveDomain(dst.host)
        } catch (e: Exception) {
            listener.onTcpConnectResult(false)
            GameCaptureDebugLog.logError("DNS failed ${dst.host}:$dstPort ${e.javaClass.simpleName}: ${e.message}")
            listener.onError("DNS ${dst.host}:$dstPort ${e.javaClass.simpleName}")
            sendReply(clientOut, REPLY_HOST_UNREACHABLE, null, 0, "${dst.host}:$dstPort (dns)")
            return
        }
        val reportedIp = resolvedAddr.hostAddress ?: dst.host
        val label = "$reportedIp:$dstPort"
        listener.onTraffic(reportedIp, dstPort, "TCP", sentBytes = 0L, recvBytes = 0L)

        val connectResult = try {
            openProtectedTcpSocket(resolvedAddr, dstPort, reportedIp)
        } catch (t: Throwable) {
            GameCaptureDebugLog.logError("TCP connect unexpected throwable $label", t)
            ConnectResult.Failure(REPLY_GENERAL_FAILURE, t.javaClass.simpleName)
        }

        val upstream = when (connectResult) {
            is ConnectResult.Success -> connectResult
            is ConnectResult.Failure -> {
                listener.onTcpConnectResult(false)
                sendReply(clientOut, connectResult.replyCode, null, 0, "$label (${connectResult.reason})")
                return
            }
        }

        activeCloseables.add(upstream.channel)
        activeCloseables.add(upstream.socket)
        try {
            listener.onTcpConnectResult(true)
            client.soTimeout = 0
            // Always send standard 10-byte IPv4 BND.ADDR (0.0.0.0:0) so hev-socks5-tunnel never
            // sees an IPv4-mapped Inet6Address ATYP=0x04 reply when IPv6 is unconfigured.
            sendReply(clientOut, REPLY_SUCCEEDED, null, 0, label)

            val pool = executor ?: return
            pumpTcpFullDuplex(
                pool = pool,
                client = client,
                clientIn = clientIn,
                clientOut = clientOut,
                upstreamChannel = upstream.channel,
                reportedIp = reportedIp,
                dstPort = dstPort,
                label = label
            )
        } finally {
            activeCloseables.remove(upstream.channel)
            activeCloseables.remove(upstream.socket)
            closeQuietly(upstream.channel)
            closeQuietly(upstream.socket)
        }
    }

    /**
     * Full-duplex relay with ZERO shared-channel blockingLock deadlock:
     * - Worker thread ONLY reads from pure `java.net.Socket` (`clientIn`) and pushes
     *   chunks onto [toServerQueue], waking [selector].
     * - Current thread is the ONLY thread that ever calls read/write/shutdownOutput on
     *   [upstreamChannel] (non-blocking mode driven by [Selector]).
     */
    private fun pumpTcpFullDuplex(
        pool: ExecutorService,
        client: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamChannel: SocketChannel,
        reportedIp: String,
        dstPort: Int,
        label: String
    ) {
        upstreamChannel.configureBlocking(false)
        val selector = try {
            Selector.open()
        } catch (e: IOException) {
            GameCaptureDebugLog.logError("TCP $label Selector.open failed: ${e.message}")
            return
        }

        val toServerQueue = ConcurrentLinkedQueue<ByteBuffer>()
        val clientClosedRead = AtomicBoolean(false)
        val clientReadDone = AtomicBoolean(false)
        val stopRelay = AtomicBoolean(false)
        val serverHalfClosedSent = AtomicBoolean(false)
        var txBytes = 0L
        var rxBytes = 0L
        var txChunks = 0
        var rxChunks = 0
        var closeReason = "normal"

        // Dedicated reader thread for client -> server (pure accepted Socket, NOT SocketChannel)
        val clientReaderTask = pool.submit {
            val buf = ByteArray(STREAM_BUFFER_BYTES)
            try {
                while (running.get() && !stopRelay.get()) {
                    val n = clientIn.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    toServerQueue.offer(ByteBuffer.wrap(buf.copyOf(n)))
                    selector.wakeup()
                }
            } catch (e: IOException) {
                if (running.get() && !stopRelay.get()) {
                    closeReason = "client_io_${e.javaClass.simpleName}"
                }
            } finally {
                clientClosedRead.set(true)
                clientReadDone.set(true)
                selector.wakeup()
            }
        }

        try {
            val key = upstreamChannel.register(selector, SelectionKey.OP_READ)
            val readBuf = ByteArray(STREAM_BUFFER_BYTES)
            val readByteBuf = ByteBuffer.wrap(readBuf)
            var pendingWrite: ByteBuffer? = null
            var lastActiveMs = System.currentTimeMillis()
            var serverReadEof = false

            while (running.get() && !stopRelay.get()) {
                // 1. Flush any queued client->server bytes strictly from this single thread
                while (pendingWrite == null) {
                    val next = toServerQueue.poll() ?: break
                    pendingWrite = next
                    val chunkLen = next.remaining()
                    txChunks++
                    txBytes += chunkLen.toLong()
                    if (txChunks <= 2) {
                        GameCaptureDebugLog.log("TCP $label client->server chunk #$txChunks ($chunkLen bytes)")
                    }
                    listener.onTraffic(
                        reportedIp,
                        dstPort,
                        "TCP",
                        sentBytes = chunkLen.toLong(),
                        recvBytes = 0L,
                        sentPackets = 1L
                    )
                }

                while (pendingWrite != null) {
                    val written = upstreamChannel.write(pendingWrite)
                    if (written > 0) {
                        lastActiveMs = System.currentTimeMillis()
                    }
                    if (!pendingWrite.hasRemaining()) {
                        pendingWrite = null
                        val next = toServerQueue.poll()
                        if (next != null) {
                            val chunkLen = next.remaining()
                            txChunks++
                            txBytes += chunkLen.toLong()
                            if (txChunks <= 2) {
                                GameCaptureDebugLog.log("TCP $label client->server chunk #$txChunks ($chunkLen bytes)")
                            }
                            listener.onTraffic(
                                reportedIp,
                                dstPort,
                                "TCP",
                                sentBytes = chunkLen.toLong(),
                                recvBytes = 0L,
                                sentPackets = 1L
                            )
                            pendingWrite = next
                        }
                    } else {
                        break // Kernel send buffer full; wait for OP_WRITE
                    }
                }

                // 2. Propagate client half-close strictly after draining all queued TX bytes
                if (clientClosedRead.get() && pendingWrite == null && toServerQueue.isEmpty() && !serverHalfClosedSent.get()) {
                    serverHalfClosedSent.set(true)
                    try {
                        upstreamChannel.shutdownOutput()
                    } catch (_: IOException) {}
                    if (serverReadEof) {
                        closeReason = "both_eof"
                        break
                    }
                }

                // 3. Configure selector interest ops cleanly
                if (key.isValid) {
                    var ops = 0
                    if (!serverReadEof) ops = ops or SelectionKey.OP_READ
                    if (pendingWrite != null) ops = ops or SelectionKey.OP_WRITE
                    if (ops == 0) {
                        closeReason = "idle_both_closed"
                        break
                    }
                    key.interestOps(ops)
                } else {
                    closeReason = "key_invalid"
                    break
                }

                val selected = selector.select(SELECTOR_POLL_MS)
                val now = System.currentTimeMillis()
                if (selected == 0) {
                    // Check idle timeout (and re-check pending queue from wakeup)
                    if (pendingWrite == null && toServerQueue.isEmpty() && now - lastActiveMs > TCP_SO_TIMEOUT_MS) {
                        closeReason = "idle_timeout_${now - lastActiveMs}ms"
                        break
                    }
                    continue
                }

                val iter = selector.selectedKeys().iterator()
                while (iter.hasNext()) {
                    val sk = iter.next()
                    iter.remove()
                    if (!sk.isValid) continue

                    if (sk.isReadable) {
                        while (!serverReadEof) {
                            readByteBuf.clear()
                            val n = upstreamChannel.read(readByteBuf)
                            if (n == 0) break // No more data right now
                            if (n < 0) {
                                serverReadEof = true
                                try {
                                    client.shutdownOutput()
                                } catch (_: Exception) {}
                                if (serverHalfClosedSent.get() || (clientClosedRead.get() && pendingWrite == null && toServerQueue.isEmpty())) {
                                    closeReason = "server_eof"
                                    stopRelay.set(true)
                                }
                                break
                            }
                            lastActiveMs = System.currentTimeMillis()
                            rxChunks++
                            rxBytes += n.toLong()
                            if (rxChunks <= 2) {
                                GameCaptureDebugLog.log("TCP $label server->client chunk #$rxChunks ($n bytes)")
                            }
                            clientOut.write(readBuf, 0, n)
                            clientOut.flush()
                            listener.onTraffic(
                                reportedIp,
                                dstPort,
                                "TCP",
                                sentBytes = 0L,
                                recvBytes = n.toLong(),
                                recvPackets = 1L
                            )
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (running.get()) {
                closeReason = "relay_${e.javaClass.simpleName}:${e.message}"
            }
        } finally {
            stopRelay.set(true)
            try { selector.close() } catch (_: Exception) {}
            if (!clientReadDone.get()) {
                try { client.close() } catch (_: Exception) {}
                clientReaderTask.cancel(true)
            }
            GameCaptureDebugLog.log("TCP $label CLOSED (tx=${txBytes}B/${txChunks}c, rx=${rxBytes}B/${rxChunks}c, reason=$closeReason)")
        }
    }

    private fun vpnServiceIdentity(): String {
        val hex = Integer.toHexString(System.identityHashCode(vpnService))
        return "${vpnService.javaClass.simpleName}@$hex"
    }

    private fun protectTcpWithLog(socket: Socket, target: String): Boolean {
        val ok = vpnService.protect(socket)
        GameCaptureDebugLog.log(
            "protect(TCP $target) -> $ok [vpnService=${vpnServiceIdentity()}, bound=${socket.isBound}, connected=${socket.isConnected}, closed=${socket.isClosed}]"
        )
        return ok
    }

    private fun protectUdpWithLog(socket: DatagramSocket, target: String): Boolean {
        val ok = vpnService.protect(socket)
        GameCaptureDebugLog.log(
            "protect(UDP $target) -> $ok [vpnService=${vpnServiceIdentity()}, bound=${socket.isBound}, connected=${socket.isConnected}, closed=${socket.isClosed}]"
        )
        return ok
    }

    private fun openProtectedTcpSocket(
        targetAddr: InetAddress,
        port: Int,
        reportedIp: String
    ): ConnectResult {
        val target = InetSocketAddress(targetAddr, port)
        val label = "$reportedIp:$port"

        val primary = attemptProtectedTcpConnect(
            target = target,
            label = label,
            timeoutMs = TCP_PRIMARY_CONNECT_TIMEOUT_MS,
            bindToPhysical = false
        )
        if (primary is ConnectResult.Success || !running.get()) {
            return primary
        }
        // Only retry once on the bound physical network if primary failed with non-protect error
        if (primary is ConnectResult.Failure && primary.reason == "protect_failed") {
            return primary
        }
        return attemptProtectedTcpConnect(
            target = target,
            label = "$label(retry)",
            timeoutMs = TCP_RETRY_CONNECT_TIMEOUT_MS,
            bindToPhysical = true
        )
    }

    /**
     * Connects using a non-blocking [SocketChannel] + [Selector.select] with a strict timeout
     * (Android blocking SocketAdaptor.connect() can occasionally stall past its timeout).
     * Always calls [VpnService.protect] BEFORE initiating connect().
     */
    private fun attemptProtectedTcpConnect(
        target: InetSocketAddress,
        label: String,
        timeoutMs: Long,
        bindToPhysical: Boolean
    ): ConnectResult {
        val channel = try {
            SocketChannel.open()
        } catch (e: IOException) {
            listener.onError("TCP open $label ${e.javaClass.simpleName}: ${e.message}")
            return ConnectResult.Failure(REPLY_GENERAL_FAILURE, e.javaClass.simpleName)
        }
        val socket = channel.socket()
        var startMs = 0L
        return try {
            if (!protectTcpWithLog(socket, label)) {
                closeQuietly(channel)
                listener.onProtectFailure("TCP", label)
                return ConnectResult.Failure(REPLY_GENERAL_FAILURE, "protect_failed")
            }
            if (bindToPhysical) {
                bindTcpRetry(socket)
            }
            configureTcpSocket(socket)

            // Strict OS-enforced connect timeout via non-blocking SocketChannel + Selector
            channel.configureBlocking(false)
            startMs = System.currentTimeMillis()
            GameCaptureDebugLog.log("connect START TCP $label (timeout=${timeoutMs}ms, bindPhysical=$bindToPhysical)")

            val connectedImmediately = channel.connect(target)
            if (!connectedImmediately) {
                val selector = Selector.open()
                try {
                    channel.register(selector, SelectionKey.OP_CONNECT)
                    val ready = selector.select(timeoutMs)
                    if (ready == 0) {
                        throw SocketTimeoutException("selector timeout after ${timeoutMs}ms")
                    }
                    if (!channel.finishConnect()) {
                        throw IOException("finishConnect returned false")
                    }
                } finally {
                    try { selector.close() } catch (_: Exception) {}
                }
            }

            val elapsedMs = System.currentTimeMillis() - startMs
            GameCaptureDebugLog.log("connect OK TCP $label in ${elapsedMs}ms")
            ConnectResult.Success(channel, socket)
        } catch (e: SocketTimeoutException) {
            val elapsedMs = if (startMs > 0L) System.currentTimeMillis() - startMs else 0L
            closeQuietly(channel)
            GameCaptureDebugLog.logError("connect TIMEOUT TCP $label after ${elapsedMs}ms (limit=${timeoutMs}ms): ${e.message}")
            listener.onError("TCP timeout $label (${elapsedMs}ms)")
            ConnectResult.Failure(REPLY_HOST_UNREACHABLE, "timeout_${elapsedMs}ms")
        } catch (e: IOException) {
            val elapsedMs = if (startMs > 0L) System.currentTimeMillis() - startMs else 0L
            closeQuietly(channel)
            val replyCode = when (e) {
                is ConnectException -> REPLY_CONNECTION_REFUSED
                is NoRouteToHostException, is UnknownHostException -> REPLY_HOST_UNREACHABLE
                else -> REPLY_GENERAL_FAILURE
            }
            GameCaptureDebugLog.logError("connect ERROR TCP $label after ${elapsedMs}ms: ${e.javaClass.simpleName}: ${e.message}")
            listener.onError("TCP $label ${e.javaClass.simpleName}: ${e.message}")
            ConnectResult.Failure(replyCode, e.javaClass.simpleName)
        } catch (t: Throwable) {
            val elapsedMs = if (startMs > 0L) System.currentTimeMillis() - startMs else 0L
            closeQuietly(channel)
            GameCaptureDebugLog.logError("connect FATAL TCP $label after ${elapsedMs}ms: ${t.javaClass.simpleName}: ${t.message}", t)
            ConnectResult.Failure(REPLY_GENERAL_FAILURE, t.javaClass.simpleName)
        }
    }

    private sealed class ConnectResult {
        class Success(val channel: SocketChannel, val socket: Socket) : ConnectResult()
        class Failure(val replyCode: Int, val reason: String) : ConnectResult()
    }

    private fun configureTcpSocket(socket: Socket) {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.soTimeout = TCP_SO_TIMEOUT_MS
        try {
            socket.receiveBufferSize = TCP_SOCKET_BUF_BYTES
            socket.sendBufferSize = TCP_SOCKET_BUF_BYTES
        } catch (_: Exception) {}
    }

    private fun handleUdpAssociate(
        controlSocket: Socket,
        controlIn: InputStream,
        controlOut: OutputStream
    ) {
        val loopback = InetAddress.getByName(LOOPBACK_ADDR)
        val relaySocket = try {
            DatagramSocket(0, loopback).apply {
                reuseAddress = true
                soTimeout = UDP_CONTROL_POLL_MS
                try {
                    receiveBufferSize = UDP_SOCKET_BUF_BYTES
                    sendBufferSize = UDP_SOCKET_BUF_BYTES
                } catch (_: Exception) {}
            }
        } catch (e: IOException) {
            listener.onError("UDP relay bind failed: ${e.message}")
            sendReply(controlOut, REPLY_GENERAL_FAILURE, null, 0)
            return
        }

        val upstreamSocket = try {
            DatagramSocket().apply {
                reuseAddress = true
                soTimeout = UDP_CONTROL_POLL_MS
                try {
                    receiveBufferSize = UDP_SOCKET_BUF_BYTES
                    sendBufferSize = UDP_SOCKET_BUF_BYTES
                } catch (_: Exception) {}
            }
        } catch (e: IOException) {
            closeQuietly(relaySocket)
            listener.onError("UDP upstream open failed: ${e.message}")
            sendReply(controlOut, REPLY_GENERAL_FAILURE, null, 0)
            return
        }

        if (!protectUdpWithLog(upstreamSocket, "associate")) {
            closeQuietly(relaySocket)
            closeQuietly(upstreamSocket)
            listener.onProtectFailure("UDP", "associate")
            sendReply(controlOut, REPLY_GENERAL_FAILURE, null, 0)
            return
        }
        bindUdpRetry(upstreamSocket)

        activeCloseables.add(relaySocket)
        activeCloseables.add(upstreamSocket)

        val assocOpen = AtomicBoolean(true)
        val lastActiveMs = AtomicLong(System.currentTimeMillis())
        val clientUdpAddr = AtomicReference<InetAddress?>(null)
        val clientUdpPort = AtomicInteger(-1)

        try {
            controlSocket.soTimeout = UDP_CONTROL_POLL_MS
            sendReply(controlOut, REPLY_SUCCEEDED, loopback, relaySocket.localPort)

            val pool = executor ?: return

            // Thread 1: Loopback (hev-socks5-tunnel) -> Upstream (real server)
            val outboundFuture = pool.submit {
                val buf = ByteArray(MAX_UDP_DATAGRAM_BYTES)
                while (running.get() && assocOpen.get()) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        relaySocket.receive(pkt)
                    } catch (_: SocketTimeoutException) {
                        if (System.currentTimeMillis() - lastActiveMs.get() > UDP_IDLE_TIMEOUT_MS) {
                            break
                        }
                        continue
                    } catch (_: IOException) {
                        break
                    }
                    if (pkt.address?.isLoopbackAddress != true) continue
                    val len = pkt.length
                    if (len < 10) continue // RSV(2)+FRAG(1)+ATYP(1)+IPv4(4)+PORT(2)
                    if (buf[2].toInt() != 0) continue // Skip fragmented SOCKS5 UDP frames

                    val parsed = parseSocksUdpHeader(buf, len) ?: continue
                    clientUdpAddr.set(pkt.address)
                    clientUdpPort.set(pkt.port)
                    lastActiveMs.set(System.currentTimeMillis())

                    val targetAddr = try {
                        parsed.address.inetAddress ?: resolveDomain(parsed.address.host)
                    } catch (_: Exception) {
                        continue
                    }
                    val reportedIp = targetAddr.hostAddress ?: parsed.address.host
                    val payloadLen = len - parsed.payloadOffset
                    if (payloadLen < 0) continue

                    val isDns = parsed.port == 53
                    listener.onUdpPacket(outbound = true, isDns = isDns)
                    listener.onTraffic(
                        reportedIp,
                        parsed.port,
                        "UDP",
                        sentBytes = payloadLen.toLong(),
                        recvBytes = 0L,
                        sentPackets = 1L
                    )

                    try {
                        val outPkt = DatagramPacket(buf, parsed.payloadOffset, payloadLen, targetAddr, parsed.port)
                        upstreamSocket.send(outPkt)
                    } catch (e: IOException) {
                        if (running.get() && assocOpen.get()) {
                            listener.onError("UDP send $reportedIp:${parsed.port} ${e.javaClass.simpleName}")
                        }
                    }
                }
                assocOpen.set(false)
            }

            // Thread 2: Upstream (real server) -> Loopback (hev-socks5-tunnel)
            val inboundFuture = pool.submit {
                val recvBuf = ByteArray(MAX_UDP_DATAGRAM_BYTES)
                while (running.get() && assocOpen.get()) {
                    val pkt = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        upstreamSocket.receive(pkt)
                    } catch (_: SocketTimeoutException) {
                        if (System.currentTimeMillis() - lastActiveMs.get() > UDP_IDLE_TIMEOUT_MS) {
                            break
                        }
                        continue
                    } catch (_: IOException) {
                        break
                    }
                    val replyAddr = clientUdpAddr.get() ?: continue
                    val replyPort = clientUdpPort.get()
                    if (replyPort <= 0) continue
                    val srcAddr = pkt.address ?: continue
                    val srcPort = pkt.port
                    val payloadLen = pkt.length
                    if (payloadLen < 0) continue
                    lastActiveMs.set(System.currentTimeMillis())

                    val reportedIp = srcAddr.hostAddress ?: ""
                    val isDns = srcPort == 53
                    listener.onUdpPacket(outbound = false, isDns = isDns)
                    if (reportedIp.isNotEmpty()) {
                        listener.onTraffic(
                            reportedIp,
                            srcPort,
                            "UDP",
                            sentBytes = 0L,
                            recvBytes = payloadLen.toLong(),
                            recvPackets = 1L
                        )
                    }

                    val framed = buildSocksUdpPacket(srcAddr, srcPort, recvBuf, payloadLen) ?: continue
                    try {
                        relaySocket.send(DatagramPacket(framed, framed.size, replyAddr, replyPort))
                    } catch (_: IOException) {
                        if (!running.get() || !assocOpen.get()) break
                    }
                }
                assocOpen.set(false)
            }

            // Current thread watches the RFC 1928 TCP control socket until closed
            val drain = ByteArray(64)
            while (running.get() && assocOpen.get()) {
                try {
                    val n = controlIn.read(drain)
                    if (n < 0) break
                } catch (_: SocketTimeoutException) {
                    if (System.currentTimeMillis() - lastActiveMs.get() > UDP_IDLE_TIMEOUT_MS) {
                        break
                    }
                } catch (_: IOException) {
                    break
                }
            }

            assocOpen.set(false)
            closeQuietly(relaySocket)
            closeQuietly(upstreamSocket)
            try { outboundFuture.cancel(true) } catch (_: Exception) {}
            try { inboundFuture.cancel(true) } catch (_: Exception) {}
        } finally {
            assocOpen.set(false)
            activeCloseables.remove(relaySocket)
            activeCloseables.remove(upstreamSocket)
            closeQuietly(relaySocket)
            closeQuietly(upstreamSocket)
        }
    }

    private fun readSocksAddress(input: DataInputStream, atyp: Int): ParsedAddress? {
        return when (atyp) {
            ATYP_IPV4 -> {
                val addrBytes = ByteArray(4)
                input.readFully(addrBytes)
                val inet = InetAddress.getByAddress(addrBytes)
                ParsedAddress(inet.hostAddress ?: "", inet)
            }
            ATYP_IPV6 -> {
                val addrBytes = ByteArray(16)
                input.readFully(addrBytes)
                val inet = InetAddress.getByAddress(addrBytes)
                ParsedAddress(inet.hostAddress ?: "", inet)
            }
            ATYP_DOMAIN -> {
                val len = input.readUnsignedByte()
                val domainBytes = ByteArray(len)
                input.readFully(domainBytes)
                val host = String(domainBytes, StandardCharsets.US_ASCII)
                ParsedAddress(host, null)
            }
            else -> null
        }
    }

    private fun parseSocksUdpHeader(buf: ByteArray, length: Int): ParsedUdpHeader? {
        var offset = 3
        if (offset >= length) return null
        val atyp = buf[offset++].toInt() and 0xFF
        val parsedAddr = when (atyp) {
            ATYP_IPV4 -> {
                if (offset + 4 + 2 > length) return null
                val bytes = buf.copyOfRange(offset, offset + 4)
                offset += 4
                val inet = InetAddress.getByAddress(bytes)
                ParsedAddress(inet.hostAddress ?: "", inet)
            }
            ATYP_IPV6 -> {
                if (offset + 16 + 2 > length) return null
                val bytes = buf.copyOfRange(offset, offset + 16)
                offset += 16
                val inet = InetAddress.getByAddress(bytes)
                ParsedAddress(inet.hostAddress ?: "", inet)
            }
            ATYP_DOMAIN -> {
                if (offset + 1 > length) return null
                val domLen = buf[offset++].toInt() and 0xFF
                if (offset + domLen + 2 > length) return null
                val host = String(buf, offset, domLen, StandardCharsets.US_ASCII)
                offset += domLen
                ParsedAddress(host, null)
            }
            else -> return null
        }
        val port = ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
        offset += 2
        return ParsedUdpHeader(parsedAddr, port, offset)
    }

    private fun buildSocksUdpPacket(
        srcAddr: InetAddress,
        srcPort: Int,
        payload: ByteArray,
        payloadLen: Int
    ): ByteArray? {
        val rawAddr = srcAddr.address
        val atyp = when (srcAddr) {
            is Inet4Address -> ATYP_IPV4
            is Inet6Address -> ATYP_IPV6
            else -> return null
        }
        val headerLen = 4 + rawAddr.size + 2
        val out = ByteArray(headerLen + payloadLen)
        out[0] = 0
        out[1] = 0
        out[2] = 0
        out[3] = atyp.toByte()
        System.arraycopy(rawAddr, 0, out, 4, rawAddr.size)
        val portOff = 4 + rawAddr.size
        out[portOff] = ((srcPort ushr 8) and 0xFF).toByte()
        out[portOff + 1] = (srcPort and 0xFF).toByte()
        if (payloadLen > 0) {
            System.arraycopy(payload, 0, out, headerLen, payloadLen)
        }
        return out
    }

    private fun sendReply(
        output: OutputStream,
        replyCode: Int,
        bindAddr: InetAddress?,
        bindPort: Int,
        label: String = ""
    ) {
        val isIpv6 = bindAddr is Inet6Address
        val addrBytes = when (bindAddr) {
            is Inet4Address -> bindAddr.address
            is Inet6Address -> bindAddr.address
            else -> byteArrayOf(0, 0, 0, 0)
        }
        val atyp = if (isIpv6) ATYP_IPV6 else ATYP_IPV4
        val reply = ByteArray(4 + addrBytes.size + 2)
        reply[0] = SOCKS_VERSION.toByte()
        reply[1] = replyCode.toByte()
        reply[2] = 0
        reply[3] = atyp.toByte()
        System.arraycopy(addrBytes, 0, reply, 4, addrBytes.size)
        val portOff = 4 + addrBytes.size
        reply[portOff] = ((bindPort ushr 8) and 0xFF).toByte()
        reply[portOff + 1] = (bindPort and 0xFF).toByte()
        try {
            output.write(reply)
            output.flush()
            if (label.isNotEmpty()) {
                GameCaptureDebugLog.log("SOCKS5 sendReply(REP=0x0$replyCode, atyp=$atyp, len=${reply.size}) for $label")
            }
        } catch (e: IOException) {
            if (label.isNotEmpty()) {
                GameCaptureDebugLog.logError("SOCKS5 sendReply(REP=0x0$replyCode) failed for $label: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (_: Exception) {}
    }

    private class ParsedAddress(
        val host: String,
        val inetAddress: InetAddress?
    )

    private class ParsedUdpHeader(
        val address: ParsedAddress,
        val port: Int,
        val payloadOffset: Int
    )

    companion object {
        private const val TAG = "LocalSocks5Relay"
        private const val LOOPBACK_ADDR = "127.0.0.1"
        private const val ACCEPT_BACKLOG = 128

        private const val SOCKS_VERSION = 0x05
        private const val AUTH_NO_AUTH = 0x00
        private const val AUTH_NO_ACCEPTABLE = 0xFF

        private const val CMD_CONNECT = 0x01
        private const val CMD_UDP_ASSOCIATE = 0x03

        private const val ATYP_IPV4 = 0x01
        private const val ATYP_DOMAIN = 0x03
        private const val ATYP_IPV6 = 0x04

        private const val REPLY_SUCCEEDED = 0x00
        private const val REPLY_GENERAL_FAILURE = 0x01
        private const val REPLY_HOST_UNREACHABLE = 0x04
        private const val REPLY_CONNECTION_REFUSED = 0x05
        private const val REPLY_CMD_NOT_SUPPORTED = 0x07
        private const val REPLY_ATYP_NOT_SUPPORTED = 0x08

        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        private const val TCP_PRIMARY_CONNECT_TIMEOUT_MS = 3_500L
        private const val TCP_RETRY_CONNECT_TIMEOUT_MS = 3_500L
        private const val TCP_SO_TIMEOUT_MS = 120_000
        private const val SELECTOR_POLL_MS = 1_000L
        private const val TCP_SOCKET_BUF_BYTES = 131_072
        private const val STREAM_BUFFER_BYTES = 16_384

        private const val UDP_CONTROL_POLL_MS = 2_000
        private const val UDP_IDLE_TIMEOUT_MS = 90_000L
        private const val UDP_SOCKET_BUF_BYTES = 262_144
        private const val MAX_UDP_DATAGRAM_BYTES = 65_507
    }
}
