package com.example.data

import com.example.model.RouterBrandInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Multi-signal, privacy-preserving on-device router brand & model detector.
 *
 * Detection priority (highest confidence first):
 * 1. SSDP / UPnP root description XML (<manufacturer>, <modelName>, <friendlyName>)
 *    strictly scoped to the local private gateway IP.
 * 2. Unauthenticated local gateway HTTP headers, cookies, redirects, title, and body
 *    fingerprints (strictly same-host, no credentials sent, no external redirects).
 * 3. Read-only local gateway TLS certificate Subject/Issuer inspection (aborts handshake
 *    immediately after reading public cert fields — zero app data exchanged).
 * 4. Verified IEEE OUI prefix match against gateway ARP MAC (if readable) or Wi-Fi BSSID.
 */
object RouterBrandDetector {

    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val MAX_BODY_CHARS = 49152 // 48 KB cap

    private data class DetectionCandidate(
        val brand: String,
        val model: String? = null,
        val method: String
    )

    private data class HttpSnapshot(
        val serverHeader: String,
        val authHeader: String,
        val cookieHeader: String,
        val locationHeader: String,
        val body: String,
        val title: String
    )

    private data class BrandSignature(
        val brand: String,
        val strongTokens: List<String>,
        val modelRegex: Regex? = null
    )

    /**
     * Ordered from most-specific to broadest so sub-brands (e.g., Mercusys vs TP-Link,
     * Xiaomi vs generic OpenWrt/LuCI) always win cleanly.
     */
    private val BRAND_SIGNATURES = listOf(
        BrandSignature(
            brand = "Mercusys",
            strongTokens = listOf("mercusys", "mwlogin.net", "mercusys.com", "mercusys wireless"),
            modelRegex = Regex("""\b((?:MR|MW|ME|Halo\s*H)[0-9]{2,3}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Grandstream",
            strongTokens = listOf("grandstream", "gwn70", "gwn76", "gwn78", "gwn router", "gwn.cloud", "gdms", "gs_login"),
            modelRegex = Regex("""\b((?:GWN[0-9]{4}|HT[0-9]{3}|UCM[0-9]{4}|GRP[0-9]{4}|GXP[0-9]{4})[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "MikroTik",
            strongTokens = listOf("mikrotik", "mikrotik_httpd", "routeros", "webfig", "routerboard"),
            modelRegex = Regex("""\b(RB[0-9]{3,4}[A-Za-z0-9-]*|hEX\s*[A-Za-z0-9]*|hAP\s*[A-Za-z0-9]*|cAP\s*[A-Za-z0-9]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Tenda",
            strongTokens = listOf("tendawifi.com", "tendacn.com", "tenda wireless", "tenda technology", "/goform/login", "/goform/getonline", "tenda"),
            modelRegex = Regex("""\b((?:AC|TX|RX|AX|F|N|D|4G)[0-9]{1,4}[A-Za-z0-9-]*)\b""")
        ),
        BrandSignature(
            brand = "Netis",
            strongTokens = listOf("netis-systems.com", "netis wireless", "netis.cc", "skk_get.cgi", "skk_set.cgi", "netis"),
            modelRegex = Regex("""\b((?:WF|N|NC|MW)[0-9]{3,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Totolink",
            strongTokens = listOf("itotolink.net", "totolink", "zioncom", "cstecgi.cgi"),
            modelRegex = Regex("""\b((?:N|A|X|EX|T|LR)[0-9]{3,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Cudy",
            strongTokens = listOf("cudy.net", "cudy.com", "cudy wireless", "cudy"),
            modelRegex = Regex("""\b((?:WR|X|M|LT|TR|P)[0-9]{3,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "D-Link",
            strongTokens = listOf("dlinkrouter", "d-link", "alpha_http", "mydlink", "hnap1", "dlink systems"),
            modelRegex = Regex("""\b((?:DIR|DSL|DAP|R|M|COVR)-[A-Za-z0-9-]+|DIR[0-9]{3,4}[A-Za-z0-9]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Ruijie / Reyee",
            strongTokens = listOf("ruijie", "reyee", "rj-ew", "rg-ew", "rg-rap"),
            modelRegex = Regex("""\b((?:RG-EW|RG-RAP|RG-EG)[0-9A-Za-z-]+)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Xiaomi",
            strongTokens = listOf("miwifi.com", "xiaomi", "小米路由器", "redmi router", "mi router"),
            modelRegex = Regex("""\b((?:AX|AC|R)[0-9]{3,4}[A-Za-z0-9]*)\b""")
        ),
        BrandSignature(
            brand = "Huawei",
            strongTokens = listOf("huawei", "asp/getrandcount", "html/ssmp", "hilink", "huawei httpserver", "huawei technologies"),
            modelRegex = Regex("""\b((?:HG|EG|HS|DG|WS|AX|Q)[0-9]{3,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "ZTE",
            strongTokens = listOf("getpage.gch", "zte corporation", "zxhn", "zte gpon", "zte home gateway", "zte"),
            modelRegex = Regex("""\b((?:ZXHN\s*[A-Za-z0-9-]+|F[0-9]{3,4}[A-Za-z0-9]*))\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "FiberHome",
            strongTokens = listOf("fiberhome", "an5506", "hg6145", "hg6245"),
            modelRegex = Regex("""\b((?:AN|HG)[0-9]{4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "VSOL",
            strongTokens = listOf("v-sol", "vsol", "v2801", "v2802", "v2804"),
            modelRegex = Regex("""\b(V[0-9]{4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "BDCOM",
            strongTokens = listOf("bdcom", "gp1702", "gp1704", "p1501"),
            modelRegex = Regex("""\b((?:GP|P|S)[0-9]{4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Nokia",
            strongTokens = listOf("nokia", "alcatel-lucent", "g-2425", "g-140w", "g-240w"),
            modelRegex = Regex("""\b(G-[0-9]{3,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "ASUS",
            strongTokens = listOf("router.asus.com", "asuswrt", "asustek", "main_login.asp", "asus wireless", "asus"),
            modelRegex = Regex("""\b((?:RT|GT|XT|ET|TUF-AX)[-_]?[A-Za-z0-9]+)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Linksys",
            strongTokens = listOf("linksys", "myrouter.local", "smartwifi", "jnap"),
            modelRegex = Regex("""\b((?:EA|WRT|MR|MX|WHW)[0-9]{2,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Netgear",
            strongTokens = listOf("netgear", "routerlogin.net", "routerlogin.com", "nighthawk", "orbi"),
            modelRegex = Regex("""\b((?:R|RAX|RBR|RBK|XR)[0-9]{3,4}[A-Za-z0-9-]*)\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "Ubiquiti",
            strongTokens = listOf("ubiquiti", "unifi", "ubnt", "edgerouter", "airos"),
            modelRegex = Regex("""\b((?:ER-[A-Za-z0-9]+|UDM[A-Za-z0-9-]*|U6-[A-Za-z0-9-]+|UAP-[A-Za-z0-9-]+))\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "TP-Link",
            strongTokens = listOf(
                "tplinkwifi.net",
                "tplinklogin.net",
                "tp-link",
                "tplink",
                "ids.tp-link.com",
                "webpages/login.html",
                "archer ",
                "tl-wr",
                "tl-wa"
            ),
            modelRegex = Regex("""\b((?:Archer\s+[A-Z0-9-]+|TL-(?:WR|WA|WDR|AX)[0-9A-Z-]+|Deco\s+[A-Z0-9-]+|EC[0-9]{3}-[A-Z0-9]+))\b""", RegexOption.IGNORE_CASE)
        ),
        BrandSignature(
            brand = "OpenWrt",
            strongTokens = listOf("openwrt", "luci - lua configuration interface", "powered by luci")
        )
    )

    /**
     * Verified IEEE OUI prefixes (checked against IEEE / maclookup.app registrations).
     * Used strictly as a fallback when UPnP and HTTP fingerprints are unavailable or generic.
     */
    private val VERIFIED_OUI_MAP = mapOf(
        // TP-Link (Technologies & Systems)
        "E8:48:B8" to "TP-Link",
        "B0:BE:76" to "TP-Link",
        "D8:07:B6" to "TP-Link",
        "F4:F2:6D" to "TP-Link",
        "C0:25:E9" to "TP-Link",
        "50:C7:BF" to "TP-Link",
        "60:E3:27" to "TP-Link",
        "AC:84:C6" to "TP-Link",
        "90:9A:4A" to "TP-Link",
        "30:B5:C2" to "TP-Link",
        "14:CC:20" to "TP-Link",
        "F8:1A:67" to "TP-Link",
        "EC:08:6B" to "TP-Link",
        "A0:F3:C1" to "TP-Link",
        "28:2C:B2" to "TP-Link",
        "0C:82:68" to "TP-Link",
        "44:B3:2D" to "TP-Link",
        "1C:3B:F3" to "TP-Link",
        "50:3E:AA" to "TP-Link",
        "B0:4E:26" to "TP-Link",
        "70:4F:57" to "TP-Link",
        "48:22:54" to "TP-Link",
        "60:A4:B7" to "TP-Link",
        "9C:A2:F4" to "TP-Link",
        "C0:06:C3" to "TP-Link",
        "78:44:FD" to "TP-Link",
        // Tenda
        "C8:3A:35" to "Tenda",
        "50:2B:73" to "Tenda",
        "B4:0F:3B" to "Tenda",
        "04:95:E6" to "Tenda",
        "58:D9:D5" to "Tenda",
        "D8:32:14" to "Tenda",
        "CC:2D:21" to "Tenda",
        "08:40:F3" to "Tenda",
        "50:0F:F5" to "Tenda",
        // Netis
        "04:5E:A4" to "Netis",
        "00:72:63" to "Netis",
        // D-Link
        "E4:6F:13" to "D-Link",
        // MikroTik
        "00:0C:42" to "MikroTik",
        "48:8F:5A" to "MikroTik",
        "64:D1:54" to "MikroTik",
        "6C:3B:6B" to "MikroTik",
        "18:FD:74" to "MikroTik",
        "DC:2C:6E" to "MikroTik",
        "78:9A:18" to "MikroTik",
        // ASUS
        "14:DD:A9" to "ASUS",
        "04:D4:C4" to "ASUS",
        "2C:4D:54" to "ASUS",
        // Huawei
        "00:18:82" to "Huawei",
        "4C:1F:CC" to "Huawei",
        "78:B4:6A" to "Huawei",
        // ZTE
        "00:15:EB" to "ZTE",
        // Xiaomi
        "28:6C:07" to "Xiaomi",
        "64:09:80" to "Xiaomi",
        // Grandstream Networks
        "00:0B:82" to "Grandstream",
        "C0:74:AD" to "Grandstream",
        "EC:74:D7" to "Grandstream"
    )

    private val GENERIC_MODEL_WORDS = setOf(
        "router", "wireless router", "internet gateway device", "igd", "login",
        "index", "home", "admin", "linux", "miniupnpd", "unknown", "gateway",
        "home gateway", "wireless", "wi-fi router", "wifi router", "web"
    )

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedResult: RouterBrandInfo? = null

    fun clearCache() {
        cachedKey = null
        cachedResult = null
    }

    suspend fun detect(
        gatewayIp: String,
        bssid: String,
        forceRefresh: Boolean = false
    ): RouterBrandInfo = withContext(Dispatchers.IO) {
        val cleanGw = gatewayIp.trim()
        if (!isLocalPrivateIpv4(cleanGw)) {
            return@withContext RouterBrandInfo(brand = "Unknown", method = "NONE")
        }

        val cacheKey = "$cleanGw|${bssid.trim().uppercase(Locale.US)}"
        if (!forceRefresh && cachedKey == cacheKey && cachedResult != null) {
            return@withContext cachedResult!!
        }

        // 1. UPnP / SSDP discovery (highest confidence — often exposes exact Brand + Model)
        val upnpCandidate = detectViaUpnp(cleanGw)

        // 2. Local gateway HTTP fingerprint (fast, catches routers with UPnP disabled)
        val (httpCandidate, httpsRedirectPorts) = detectViaHttp(cleanGw)

        // 3. Read-only local gateway TLS cert inspection (handles routers redirecting HTTP -> self-signed HTTPS, e.g. Grandstream GWN)
        val tlsCandidate = if (upnpCandidate == null && httpCandidate == null) {
            detectViaTlsCert(cleanGw, httpsRedirectPorts)
        } else {
            null
        }

        // 4. Verified OUI lookup fallback (gateway ARP MAC if readable, else Wi-Fi BSSID)
        val ouiCandidate = detectViaOui(cleanGw, bssid)

        val merged = mergeCandidates(upnpCandidate, httpCandidate, tlsCandidate, ouiCandidate)
        cachedKey = cacheKey
        cachedResult = merged
        merged
    }

    private fun mergeCandidates(
        upnp: DetectionCandidate?,
        http: DetectionCandidate?,
        tls: DetectionCandidate?,
        oui: DetectionCandidate?
    ): RouterBrandInfo {
        val best = upnp ?: http ?: tls ?: oui
            ?: return RouterBrandInfo(brand = "Unknown", method = "NONE")

        // Prefer sub-brand HTTP match (e.g., Mercusys) over broader TP-Link UPnP/OUI
        val chosenBrand = when {
            http?.brand == "Mercusys" && (upnp?.brand == "TP-Link" || tls?.brand == "TP-Link" || oui?.brand == "TP-Link") -> "Mercusys"
            upnp != null -> upnp.brand
            http != null -> http.brand
            tls != null -> tls.brand
            else -> best.brand
        }

        val chosenModel = sanitizeModel(
            raw = upnp?.model ?: http?.model ?: tls?.model,
            brand = chosenBrand
        )

        val method = when {
            http?.brand == "Mercusys" && chosenBrand == "Mercusys" -> http.method
            upnp != null -> upnp.method
            http != null -> http.method
            tls != null -> tls.method
            else -> best.method
        }

        return RouterBrandInfo(
            brand = chosenBrand,
            model = chosenModel,
            method = method,
            isDetecting = false
        )
    }

    private fun detectViaUpnp(gatewayIp: String): DetectionCandidate? {
        val locations = LinkedHashSet<String>()

        // 1a. SSDP M-SEARCH multicast (filtered strictly to local gateway IP)
        val searchTargets = listOf(
            "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
            "upnp:rootdevice"
        )
        for (st in searchTargets) {
            if (locations.isNotEmpty()) break
            querySsdpLocations(gatewayIp, st).forEach { locations.add(it) }
        }

        // 1b. Direct fallback XML descriptors on common UPnP ports (in case multicast is filtered)
        if (locations.isEmpty()) {
            val probePorts = listOf(1900, 49152, 5000, 52869, 52881, 80)
            val probePaths = listOf("/rootDesc.xml", "/gatedesc.xml", "/igd.xml", "/description.xml")
            for (port in probePorts) {
                if (!isPortOpen(gatewayIp, port, 250)) continue
                for (path in probePaths) {
                    val xml = fetchLocalUrl(gatewayIp, "http://$gatewayIp:$port$path", 700)
                    if (!xml.isNullOrBlank() && xml.contains("<manufacturer", ignoreCase = true)) {
                        parseUpnpXml(xml)?.let { return it }
                    }
                }
            }
            return null
        }

        for (loc in locations) {
            val xml = fetchLocalUrl(gatewayIp, loc, 900) ?: continue
            parseUpnpXml(xml)?.let { return it }
        }
        return null
    }

    private fun querySsdpLocations(gatewayIp: String, st: String): List<String> {
        val found = mutableListOf<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            socket.soTimeout = 650
            val message = buildString {
                append("M-SEARCH * HTTP/1.1\r\n")
                append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
                append("MAN: \"ssdp:discover\"\r\n")
                append("MX: 1\r\n")
                append("ST: $st\r\n\r\n")
            }
            val bytes = message.toByteArray(Charsets.UTF_8)
            val group = InetAddress.getByName(SSDP_ADDRESS)
            socket.send(DatagramPacket(bytes, bytes.size, group, SSDP_PORT))

            val deadline = System.currentTimeMillis() + 900L
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: Exception) {
                    break
                }
                val senderIp = packet.address?.hostAddress ?: continue
                if (senderIp != gatewayIp) continue
                val resp = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val loc = Regex("""(?im)^LOCATION:\s*(\S+)""").find(resp)?.groupValues?.get(1)?.trim()
                if (!loc.isNullOrBlank() && isSameLocalHostUrl(loc, gatewayIp)) {
                    found.add(loc)
                }
            }
        } catch (_: Exception) {
            // Ignore multicast/socket restrictions
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {}
        }
        return found
    }

    private fun parseUpnpXml(xml: String): DetectionCandidate? {
        val manufacturer = extractXmlTag(xml, "manufacturer")
        val modelName = extractXmlTag(xml, "modelName")
        val modelDesc = extractXmlTag(xml, "modelDescription")
        val friendlyName = extractXmlTag(xml, "friendlyName")
        val modelNum = extractXmlTag(xml, "modelNumber")

        val combined = listOfNotNull(manufacturer, modelName, modelDesc, friendlyName).joinToString(" ")
        if (combined.isBlank()) return null

        val matchedSig = matchSignature(combined)
        val rawBrand = matchedSig?.brand ?: normalizeManufacturer(manufacturer)
        if (rawBrand.isNullOrBlank()) return null

        val rawModel = sequenceOf(modelName, modelNum, modelDesc, friendlyName)
            .mapNotNull { it?.trim() }
            .firstOrNull { isUsefulModel(it, rawBrand) }
            ?: matchedSig?.modelRegex?.find(combined)?.groupValues?.get(1)

        return DetectionCandidate(
            brand = rawBrand,
            model = sanitizeModel(rawModel, rawBrand),
            method = "UPnP"
        )
    }

    private fun detectViaHttp(gatewayIp: String): Pair<DetectionCandidate?, Set<Int>> {
        val baseUrls = listOf("http://$gatewayIp/", "http://$gatewayIp:8080/")
        val httpsPorts = LinkedHashSet<Int>()
        for (startUrl in baseUrls) {
            val snap = fetchHttpSnapshot(gatewayIp, startUrl) ?: continue
            extractHttpsPortsFromLocations(gatewayIp, snap.locationHeader).forEach { httpsPorts.add(it) }
            val combined = buildString {
                append(snap.serverHeader).append(' ')
                append(snap.authHeader).append(' ')
                append(snap.cookieHeader).append(' ')
                append(snap.locationHeader).append(' ')
                append(snap.title).append(' ')
                append(snap.body)
            }
            val sig = matchSignature(combined) ?: continue
            val rawModel = extractModelFromSnapshot(sig, snap)
            return DetectionCandidate(
                brand = sig.brand,
                model = sanitizeModel(rawModel, sig.brand),
                method = "HTTP"
            ) to httpsPorts
        }
        return null to httpsPorts
    }

    private fun extractHttpsPortsFromLocations(gatewayIp: String, locations: String): List<Int> {
        if (locations.isBlank()) return emptyList()
        val ports = mutableListOf<Int>()
        Regex("""https://[^\s]+""", RegexOption.IGNORE_CASE).findAll(locations).forEach { m ->
            try {
                val u = URL(m.value)
                if (u.host == gatewayIp) {
                    val p = if (u.port > 0) u.port else 443
                    if (p in 1..65535) ports.add(p)
                }
            } catch (_: Exception) {
            }
        }
        return ports
    }

    /**
     * Reads public X.509 certificate Subject & Issuer from the local gateway HTTPS port
     * and aborts the handshake immediately inside checkServerTrusted so zero application
     * data or credentials are ever sent over an unverified TLS session.
     */
    private fun detectViaTlsCert(gatewayIp: String, redirectedPorts: Set<Int>): DetectionCandidate? {
        val portsToTry = LinkedHashSet<Int>().apply {
            addAll(redirectedPorts)
            add(443)
            add(8443)
        }
        for (port in portsToTry) {
            if (!isPortOpen(gatewayIp, port, 300)) continue
            val certText = peekLocalTlsCertSubject(gatewayIp, port) ?: continue
            val sig = matchSignature(certText) ?: continue
            val rawModel = sig.modelRegex?.find(certText)?.groupValues?.get(1)
            return DetectionCandidate(
                brand = sig.brand,
                model = sanitizeModel(rawModel, sig.brand),
                method = "TLS"
            )
        }
        return null
    }

    private fun peekLocalTlsCertSubject(gatewayIp: String, port: Int): String? {
        var captured: String? = null
        val inspectOnlyTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                if (leaf != null) {
                    val subject = leaf.subjectX500Principal?.name.orEmpty()
                    val issuer = leaf.issuerX500Principal?.name.orEmpty()
                    captured = "$subject $issuer".trim()
                }
                throw CertificateException("INSPECT_ONLY")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = try {
            SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(inspectOnlyTm), SecureRandom())
            }
        } catch (_: Exception) {
            return null
        }

        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        return try {
            rawSocket = Socket()
            rawSocket.connect(InetSocketAddress(gatewayIp, port), 800)
            sslSocket = sslContext.socketFactory.createSocket(rawSocket, gatewayIp, port, true) as SSLSocket
            sslSocket.soTimeout = 900
            try {
                sslSocket.startHandshake()
            } catch (_: Exception) {
                // Expected: handshake intentionally aborted right after capturing cert metadata
            }
            captured?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            try {
                sslSocket?.close()
            } catch (_: Exception) {}
            try {
                rawSocket?.close()
            } catch (_: Exception) {}
        }
    }

    private fun fetchHttpSnapshot(gatewayIp: String, startUrl: String): HttpSnapshot? {
        var currentUrl = startUrl
        var redirects = 0
        var lastServer = ""
        var lastAuth = ""
        var lastCookie = ""
        var lastLocation = ""

        while (redirects <= 2) {
            if (!isSameLocalHostUrl(currentUrl, gatewayIp)) return null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return null
                conn.connectTimeout = 900
                conn.readTimeout = 1200
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Mobile")
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")

                val code = conn.responseCode
                lastServer = conn.getHeaderField("Server").orEmpty().ifBlank { lastServer }
                lastAuth = conn.getHeaderField("WWW-Authenticate").orEmpty().ifBlank { lastAuth }
                val cookies = conn.headerFields["Set-Cookie"]?.joinToString("; ").orEmpty()
                if (cookies.isNotBlank()) {
                    lastCookie = "$lastCookie $cookies".trim()
                }

                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location").orEmpty().trim()
                    lastLocation = "$lastLocation $loc".trim()
                    if (loc.isBlank()) break
                    val nextUrl = URL(URL(currentUrl), loc).toString()
                    if (!isSameLocalHostUrl(nextUrl, gatewayIp)) break
                    if (nextUrl.startsWith("https://", ignoreCase = true)) {
                        // Record redirect target for read-only TLS cert inspection instead of failing SSL handshake
                        lastLocation = "$lastLocation $nextUrl".trim()
                        break
                    }
                    currentUrl = nextUrl
                    redirects++
                    continue
                }

                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { readLimited(it.bufferedReader(Charsets.UTF_8)) }.orEmpty()
                val title = Regex("""(?is)<title[^>]*>(.*?)</title>""")
                    .find(body)?.groupValues?.get(1)
                    ?.replace(Regex("""\s+"""), " ")
                    ?.trim()
                    .orEmpty()

                return HttpSnapshot(
                    serverHeader = lastServer,
                    authHeader = lastAuth,
                    cookieHeader = lastCookie,
                    locationHeader = lastLocation,
                    body = body,
                    title = title
                )
            } catch (_: Exception) {
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return if (lastServer.isNotBlank() || lastAuth.isNotBlank() || lastCookie.isNotBlank() || lastLocation.isNotBlank()) {
            HttpSnapshot(lastServer, lastAuth, lastCookie, lastLocation, "", "")
        } else {
            null
        }
    }

    private fun fetchLocalUrl(gatewayIp: String, urlStr: String, timeoutMs: Int): String? {
        if (!isSameLocalHostUrl(urlStr, gatewayIp)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as? HttpURLConnection) ?: return null
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { readLimited(it) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun detectViaOui(gatewayIp: String, bssid: String): DetectionCandidate? {
        val arpMac = readGatewayMacFromArp(gatewayIp)
        if (!arpMac.isNullOrBlank()) {
            lookupOuiBrand(arpMac)?.let {
                return DetectionCandidate(brand = it, method = "OUI")
            }
        }
        lookupOuiBrand(bssid)?.let {
            return DetectionCandidate(brand = it, method = "OUI")
        }
        return null
    }

    private fun readGatewayMacFromArp(gatewayIp: String): String? {
        return try {
            val file = File("/proc/net/arp")
            if (!file.exists() || !file.canRead()) return null
            file.useLines { lines ->
                lines.firstNotNullOfOrNull { line ->
                    val parts = line.trim().split(Regex("""\s+"""))
                    if (parts.size >= 4 && parts[0] == gatewayIp) {
                        parts[3].takeIf { it != "00:00:00:00:00:00" }
                    } else {
                        null
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun lookupOuiBrand(mac: String): String? {
        val clean = mac.trim().uppercase(Locale.US)
        val parts = clean.split(":")
        if (parts.size < 3 || clean == "00:00:00:00:00:00" || clean == "02:00:00:00:00:00") {
            return null
        }
        // Skip locally administered / randomized MAC addresses
        val firstOctet = parts[0].toIntOrNull(16) ?: return null
        if ((firstOctet and 0x02) != 0) return null

        val prefix = "${parts[0]}:${parts[1]}:${parts[2]}"
        return VERIFIED_OUI_MAP[prefix]
    }

    private fun matchSignature(text: String): BrandSignature? {
        if (text.isBlank()) return null
        val lower = text.lowercase(Locale.US)
        for (sig in BRAND_SIGNATURES) {
            val matched = sig.strongTokens.any { token ->
                val needsBoundary = token.length <= 5 && token.all { it.isLetterOrDigit() }
                if (needsBoundary) {
                    Regex("""\b${Regex.escape(token)}\b""").containsMatchIn(lower)
                } else {
                    lower.contains(token)
                }
            }
            if (matched) return sig
        }
        return null
    }

    private fun extractModelFromSnapshot(sig: BrandSignature, snap: HttpSnapshot): String? {
        val regex = sig.modelRegex ?: return null
        // Prefer matches in <title>, Server, or WWW-Authenticate before scanning full HTML body
        regex.find(snap.title)?.groupValues?.get(1)?.let { return it }
        regex.find(snap.serverHeader)?.groupValues?.get(1)?.let { return it }
        regex.find(snap.authHeader)?.groupValues?.get(1)?.let { return it }
        return null
    }

    private fun normalizeManufacturer(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
        val lower = cleaned.lowercase(Locale.US)
        if (lower in GENERIC_MODEL_WORDS || lower.length < 2) return null
        return when {
            "mercusys" in lower -> "Mercusys"
            "tp-link" in lower || "tplink" in lower -> "TP-Link"
            "tenda" in lower -> "Tenda"
            "netis" in lower -> "Netis"
            "d-link" in lower || "dlink" in lower -> "D-Link"
            "grandstream" in lower -> "Grandstream"
            "mikrotik" in lower || "routerboard" in lower -> "MikroTik"
            "huawei" in lower -> "Huawei"
            "zte" in lower -> "ZTE"
            "xiaomi" in lower -> "Xiaomi"
            "totolink" in lower || "zioncom" in lower -> "Totolink"
            "cudy" in lower -> "Cudy"
            "ruijie" in lower || "reyee" in lower -> "Ruijie / Reyee"
            "asus" in lower -> "ASUS"
            "linksys" in lower -> "Linksys"
            "netgear" in lower -> "Netgear"
            "ubiquiti" in lower || "ubnt" in lower -> "Ubiquiti"
            "nokia" in lower || "alcatel" in lower -> "Nokia"
            "fiberhome" in lower -> "FiberHome"
            "v-sol" in lower || "vsol" in lower -> "VSOL"
            "bdcom" in lower -> "BDCOM"
            "openwrt" in lower -> "OpenWrt"
            cleaned.length <= 24 -> cleaned.replace(Regex("""(?i)\b(co\.?,?\s*ltd\.?|inc\.?|corp\.?|corporation|technologies|technology)\b"""), "").trim().ifBlank { null }
            else -> null
        }
    }

    private fun isUsefulModel(candidate: String, brand: String): Boolean {
        val c = candidate.trim()
        val lower = c.lowercase(Locale.US)
        if (c.length < 2 || c.length > 36) return false
        if (lower in GENERIC_MODEL_WORDS) return false
        if (lower == brand.lowercase(Locale.US)) return false
        if (c.all { it == '.' || it == '-' || it == '_' || it == '0' }) return false
        return true
    }

    private fun sanitizeModel(raw: String?, brand: String): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""(?i)\b(wireless\s+router|gpon\s+ont|home\s+gateway)\b"""), "")
            .trim(' ', '-', '_', '|', ':')
        return cleaned.takeIf { isUsefulModel(it, brand) }
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        return Regex("""(?is)<$tag[^>]*>(.*?)</$tag>""")
            .find(xml)?.groupValues?.get(1)
            ?.replace("&amp;", "&")
            ?.replace("&lt;", "<")
            ?.replace("&gt;", ">")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun readLimited(reader: java.io.BufferedReader): String {
        val sb = StringBuilder()
        val buf = CharArray(4096)
        while (sb.length < MAX_BODY_CHARS) {
            val read = reader.read(buf, 0, minOf(buf.size, MAX_BODY_CHARS - sb.length))
            if (read <= 0) break
            sb.append(buf, 0, read)
        }
        return sb.toString()
    }

    private fun isPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun isSameLocalHostUrl(urlStr: String, gatewayIp: String): Boolean {
        return try {
            val u = URL(urlStr)
            (u.protocol == "http" || u.protocol == "https") && u.host == gatewayIp
        } catch (_: Exception) {
            false
        }
    }

    private fun isLocalPrivateIpv4(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        if (ip == "0.0.0.0" || ip == "255.255.255.255") return false
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }
}
