package com.example.localization

enum class AppLanguage(val code: String, val label: String) {
    BN("bn", "বাংলা"),
    EN("en", "English")
}

object Translations {
    private val strings = mapOf(
        "appName" to mapOf(AppLanguage.BN to "ওয়াইটি ওয়াইফাই অ্যানালাইজার", AppLanguage.EN to "YT Wifi Analyzer"),
        "dashboard" to mapOf(AppLanguage.BN to "ড্যাশবোর্ড", AppLanguage.EN to "Dashboard"),
        "gaming" to mapOf(AppLanguage.BN to "গেমিং", AppLanguage.EN to "Gaming"),
        "dns" to mapOf(AppLanguage.BN to "ডিএনএস", AppLanguage.EN to "DNS Check"),
        "nearby" to mapOf(AppLanguage.BN to "আশেপাশে", AppLanguage.EN to "Nearby"),
        "speed" to mapOf(AppLanguage.BN to "স্পিড", AppLanguage.EN to "Speed"),
        "diagnostic" to mapOf(AppLanguage.BN to "ডায়াগনস্টিক", AppLanguage.EN to "Diagnostic"),
        "runDiagnostic" to mapOf(AppLanguage.BN to "ডায়াগনস্টিক চালান", AppLanguage.EN to "Run Diagnostic"),
        "runDiagnosticShortcut" to mapOf(AppLanguage.BN to "ডায়াগনস্টিক করুন", AppLanguage.EN to "Run Diagnostic"),
        "quickDiagnostic" to mapOf(AppLanguage.BN to "কুইক ডায়াগনস্টিক", AppLanguage.EN to "Quick Diagnostic"),
        "fullDiagnostic" to mapOf(AppLanguage.BN to "ফুল ডায়াগনস্টিক", AppLanguage.EN to "Full Diagnostic"),
        "running" to mapOf(AppLanguage.BN to "চলছে...", AppLanguage.EN to "Running..."),
        "homeRouter" to mapOf(AppLanguage.BN to "হোম ওয়াইফাই রাউটার", AppLanguage.EN to "Home Wifi Router"),
        "homeWifiRouter" to mapOf(AppLanguage.BN to "হোম ওয়াইফাই রাউটার", AppLanguage.EN to "Home Wifi Router"),
        "upstreamGateway1" to mapOf(AppLanguage.BN to "আপস্ট্রিম গেটওয়ে ১", AppLanguage.EN to "Upstream Gateway 1"),
        "upstreamGateway2" to mapOf(AppLanguage.BN to "আপস্ট্রিম গেটওয়ে ২", AppLanguage.EN to "Upstream Gateway 2"),
        "ispRouter" to mapOf(AppLanguage.BN to "আইএসপি রাউটার", AppLanguage.EN to "ISP Router"),
        "localGateway" to mapOf(AppLanguage.BN to "লোকাল গেটওয়ে", AppLanguage.EN to "Local Gateway"),
        "upstreamGateway" to mapOf(AppLanguage.BN to "পরবর্তি ডিভাইস", AppLanguage.EN to "Next Device"),
        "ipAddress" to mapOf(AppLanguage.BN to "আইপি অ্যাড্রেস", AppLanguage.EN to "IP Address"),
        "hopNumber" to mapOf(AppLanguage.BN to "হপ নম্বর", AppLanguage.EN to "Hop Number"),
        "latency" to mapOf(AppLanguage.BN to "লেটেন্সি", AppLanguage.EN to "Latency"),
        "diagnosticInfo" to mapOf(AppLanguage.BN to "এই তথ্য কীভাবে কাজ করে?", AppLanguage.EN to "How does this work?"),
        "diagnosticExplain" to mapOf(
            AppLanguage.BN to "ট্রেসরুট ও পিং প্রটোকল ব্যবহার করে নেটওয়ার্ক পাথ বিশ্লেষণ করা হয়। Gateway 1 হলো লোকাল হোম রাউটার। WAN বা আইএসপি গেটওয়ে নিশ্চিত না হলে 'Unknown' দেখানো হয় এবং ট্রেসরুটকে কেবল পাথ অ্যানালাইসিসের জন্য ব্যবহার করা হয়।",
            AppLanguage.EN to "Probes and traceroute analyze path behavior. Gateway 1 is your local router. The actual upstream WAN gateway is verified via discovery protocols or reported as Unknown, using traceroute strictly for path analysis."
        ),
        "gatewayNotFound" to mapOf(AppLanguage.BN to "গেটওয়ে পাওয়া যায়নি", AppLanguage.EN to "Gateway not found"),
        "diagnosticFailed" to mapOf(AppLanguage.BN to "ডায়াগনস্টিক ব্যর্থ হয়েছে", AppLanguage.EN to "Diagnostic failed"),
        "yourDevice" to mapOf(AppLanguage.BN to "আপনার ডিভাইস", AppLanguage.EN to "Your Device"),
        "internet" to mapOf(AppLanguage.BN to "ইন্টারনেট", AppLanguage.EN to "Internet"),
        "ping" to mapOf(AppLanguage.BN to "পিং", AppLanguage.EN to "Ping"),
        "jitter" to mapOf(AppLanguage.BN to "জিটার", AppLanguage.EN to "Jitter"),
        "packetLoss" to mapOf(AppLanguage.BN to "প্যাকেট লস", AppLanguage.EN to "Packet Loss"),
        "signalStrength" to mapOf(AppLanguage.BN to "সিগন্যাল ক্ষমতা", AppLanguage.EN to "Signal Strength"),
        "frequency" to mapOf(AppLanguage.BN to "ফ্রিকোয়েন্সি", AppLanguage.EN to "Frequency"),
        "linkSpeed" to mapOf(AppLanguage.BN to "লিঙ্ক স্পিড", AppLanguage.EN to "Link Speed"),
        "verdict" to mapOf(AppLanguage.BN to "সার্বিক অবস্থা", AppLanguage.EN to "Overall Verdict"),
        "excellent" to mapOf(AppLanguage.BN to "চমৎকার", AppLanguage.EN to "Excellent"),
        "good" to mapOf(AppLanguage.BN to "ভালো", AppLanguage.EN to "Good"),
        "fair" to mapOf(AppLanguage.BN to "মোটামুটি", AppLanguage.EN to "Fair"),
        "poor" to mapOf(AppLanguage.BN to "দুর্বল", AppLanguage.EN to "Poor"),
        "smooth" to mapOf(AppLanguage.BN to "স্মুথ", AppLanguage.EN to "Smooth"),
        "playable" to mapOf(AppLanguage.BN to "খেলার উপযোগী", AppLanguage.EN to "Playable"),
        "laggy" to mapOf(AppLanguage.BN to "ল্যাগি", AppLanguage.EN to "Laggy"),
        "stable" to mapOf(AppLanguage.BN to "স্থিতিশীল", AppLanguage.EN to "Stable"),
        "slightlySlow" to mapOf(AppLanguage.BN to "সামান্য ধীর", AppLanguage.EN to "Slightly Slow"),
        "unstable" to mapOf(AppLanguage.BN to "অস্থিতিশীল", AppLanguage.EN to "Unstable"),
        "bestRoute" to mapOf(AppLanguage.BN to "সেরা রুট", AppLanguage.EN to "Best Route"),
        "hosts" to mapOf(AppLanguage.BN to "হোস্টসমূহ", AppLanguage.EN to "Hosts"),
        "startTest" to mapOf(AppLanguage.BN to "টেস্ট শুরু করুন", AppLanguage.EN to "Start Speed Test"),
        "stopTest" to mapOf(AppLanguage.BN to "টেস্ট থামান", AppLanguage.EN to "Stop Test"),
        "testing" to mapOf(AppLanguage.BN to "পরিমাপ চলছে...", AppLanguage.EN to "Testing..."),
        "download" to mapOf(AppLanguage.BN to "ডাউনলোড", AppLanguage.EN to "Download"),
        "upload" to mapOf(AppLanguage.BN to "আপলোড", AppLanguage.EN to "Upload"),
        "scanNetworks" to mapOf(AppLanguage.BN to "স্ক্যান করুন", AppLanguage.EN to "Scan Networks"),
        "scanning" to mapOf(AppLanguage.BN to "স্ক্যান হচ্ছে...", AppLanguage.EN to "Scanning..."),
        "noNetworksFound" to mapOf(AppLanguage.BN to "কোনো ওয়াইফাই পাওয়া যায়নি", AppLanguage.EN to "No networks found"),
        "locationPermissionRequired" to mapOf(
            AppLanguage.BN to "ওয়াইফাই স্ক্যান ও এসএসআইডি দেখার জন্য লোকেশন পারমিশন প্রয়োজন।",
            AppLanguage.EN to "Location permission is required on Android to scan nearby WiFi networks."
        ),
        "grantPermission" to mapOf(AppLanguage.BN to "পারমিশন দিন", AppLanguage.EN to "Grant Permission"),
        "backendNotice" to mapOf(
            AppLanguage.BN to "ব্যাকএন্ড সার্ভার (10.26.8.122:3000) অফলাইন। লোকাল ডিভাইস টপোলজি ও প্রব ব্যবহার করা হচ্ছে।",
            AppLanguage.EN to "Backend server (10.26.8.122:3000) unreachable. Using on-device local topology probe."
        ),
        "serverSettings" to mapOf(AppLanguage.BN to "সার্ভার কনফিগ", AppLanguage.EN to "Server Config"),
        "serverUrl" to mapOf(AppLanguage.BN to "সার্ভার URL", AppLanguage.EN to "Server URL"),
        "save" to mapOf(AppLanguage.BN to "সংরক্ষণ", AppLanguage.EN to "Save"),
        "cancel" to mapOf(AppLanguage.BN to "বাতিল", AppLanguage.EN to "Cancel"),
        "connectedWifi" to mapOf(AppLanguage.BN to "সংযুক্ত নেটওয়ার্ক", AppLanguage.EN to "Connected Network"),
        "routerBrand" to mapOf(AppLanguage.BN to "রাউটার ব্র্যান্ড", AppLanguage.EN to "Router Brand"),
        "detecting" to mapOf(AppLanguage.BN to "শনাক্ত হচ্ছে…", AppLanguage.EN to "Detecting…"),
        "unknownBrand" to mapOf(AppLanguage.BN to "অজানা", AppLanguage.EN to "Unknown"),
        "history" to mapOf(AppLanguage.BN to "লাইভ গ্রাফ হিস্টোরি", AppLanguage.EN to "Live Graph History"),
        "gameLatency" to mapOf(AppLanguage.BN to "গেমিং সার্ভার লেটেন্সি", AppLanguage.EN to "Game Server Latency"),
        "dnsResolvers" to mapOf(AppLanguage.BN to "DoH রিজলভার পারফরম্যান্স", AppLanguage.EN to "DoH Resolver Performance"),
        "reload" to mapOf(AppLanguage.BN to "রিফ্রেশ", AppLanguage.EN to "Refresh"),
        "ms" to mapOf(AppLanguage.BN to "মি.সে.", AppLanguage.EN to "ms"),
        "mbps" to mapOf(AppLanguage.BN to "মেগাবিট/সে.", AppLanguage.EN to "Mbps"),
        "networkTopology" to mapOf(AppLanguage.BN to "নেটওয়ার্ক টপোলজি ইনফোগ্রাফিক", AppLanguage.EN to "Network Topology Infographic"),
        "healthScore" to mapOf(AppLanguage.BN to "রুট হেলথ স্কোর", AppLanguage.EN to "Route Health Score"),
        "latencyDistribution" to mapOf(AppLanguage.BN to "হপ লেটেন্সি বিশ্লেষণ", AppLanguage.EN to "Hop Latency Breakdown"),
        "packetJourney" to mapOf(AppLanguage.BN to "টিটিএল প্যাকেট জার্নি", AppLanguage.EN to "TTL Packet Journey"),
        "hop1WiFi" to mapOf(AppLanguage.BN to "হপ ১: হোম ওয়াইফাই", AppLanguage.EN to "Hop 1: Home WiFi"),
        "hop2ISP" to mapOf(AppLanguage.BN to "হপ ২: আইএসপি কোর", AppLanguage.EN to "Hop 2: ISP Core"),
        "hop3Cloud" to mapOf(AppLanguage.BN to "হপ ৩: ক্লাউড ব্যাকবোন", AppLanguage.EN to "Hop 3: Cloud Backbone"),
        "routeQuality" to mapOf(AppLanguage.BN to "রুট মান", AppLanguage.EN to "Route Quality"),
        "nodeDetails" to mapOf(AppLanguage.BN to "নোড বিস্তারিত", AppLanguage.EN to "Node Details"),
        "tapNodeHint" to mapOf(AppLanguage.BN to "বিস্তারিত দেখতে যেকোনো নোডে ট্যাপ করুন", AppLanguage.EN to "Tap any node above to inspect details"),
        "runAgain" to mapOf(AppLanguage.BN to "পুনরায় ডায়াগনস্টিক চালান", AppLanguage.EN to "Run Diagnostic Again"),
        "diagnosisVerdict" to mapOf(AppLanguage.BN to "ডায়াগনস্টিক সিদ্ধান্ত", AppLanguage.EN to "Diagnostic Verdict"),
        "diagnosisEvidence" to mapOf(AppLanguage.BN to "প্রমাণ ও পরিমাপ তালিকা", AppLanguage.EN to "Evidence & Measurements"),
        "upstreamUnknownNote" to mapOf(
            AppLanguage.BN to "ল্যান ক্লায়েন্টের কাছে রাউটার এর WAN গেটওয়ে আইপি উন্মুক্ত নয় (Unknown)",
            AppLanguage.EN to "WAN Next-Hop not exposed over LAN by router (Reported as Unknown)"
        ),
        "icmpRateLimitNote" to mapOf(
            AppLanguage.BN to "কিছু হপে টাইমআউট দেখানো স্বাভাবিক কারণ ট্রানজিট রাউটারগুলো ICMP TTL-expired মেসেজ সীমিত বা ড্রপ করে (RFC 1812)। এটি সংযোগ বিচ্যুতি নয়।",
            AppLanguage.EN to "Timeouts at certain hops are normal as transit routers deprioritize or block ICMP TTL-expired replies (RFC 1812). This is not packet loss."
        ),
        "tracerouteHops" to mapOf(AppLanguage.BN to "ট্রেসরুট পাথ হপসমূহ", AppLanguage.EN to "Traceroute Path Hops"),
        "upstreamInspection" to mapOf(AppLanguage.BN to "আপস্ট্রিম গেটওয়ে ডিবাগ ও পর্যবেক্ষণ", AppLanguage.EN to "Upstream Gateway Inspection & Debug"),
        "localIpLabel" to mapOf(AppLanguage.BN to "লোকাল আইপি", AppLanguage.EN to "Local IP"),
        "localGatewayLabel" to mapOf(AppLanguage.BN to "লোকাল গেটওয়ে", AppLanguage.EN to "Local Gateway"),
        "detectedUpstreamLabel" to mapOf(AppLanguage.BN to "শনাক্তকৃত আপস্ট্রিম গেটওয়ে", AppLanguage.EN to "Detected Upstream Gateway"),
        "detectionMethodLabel" to mapOf(AppLanguage.BN to "শনাক্তকরণ পদ্ধতি", AppLanguage.EN to "Detection Method"),
        "confidenceLabel" to mapOf(AppLanguage.BN to "বিশ্বাসযোগ্যতা মাত্রা", AppLanguage.EN to "Confidence Level"),
        "tracerouteFirstHopLabel" to mapOf(AppLanguage.BN to "ট্রেসরুট প্রথম হপ", AppLanguage.EN to "Traceroute First Hop"),
        "tracerouteCandidatesLabel" to mapOf(AppLanguage.BN to "সম্ভাব্য আপস্ট্রিম হপসমূহ", AppLanguage.EN to "Candidate Upstream Hops"),
        "reasoningEvidenceLabel" to mapOf(AppLanguage.BN to "যুক্তি ও প্রটোকল প্রমাণ লগ", AppLanguage.EN to "Reasoning & Evidence Log"),
        "confirmedGateway" to mapOf(AppLanguage.BN to "প্রমাণিত গেটওয়ে", AppLanguage.EN to "Confirmed Actual Gateway"),
        "inferredCandidate" to mapOf(AppLanguage.BN to "অনুমানকৃত সম্ভাব্য রাউটার", AppLanguage.EN to "Inferred Candidate Router"),
        "statusGood" to mapOf(AppLanguage.BN to "ভালো", AppLanguage.EN to "Good"),
        "statusProblem" to mapOf(AppLanguage.BN to "সমস্যা", AppLanguage.EN to "Problem"),
        "statusUnknown" to mapOf(AppLanguage.BN to "অজানা", AppLanguage.EN to "Unknown"),
        "workflowDiagram" to mapOf(AppLanguage.BN to "নেটওয়ার্ক ওয়ার্কফ্লো ডায়াগ্রাম", AppLanguage.EN to "Network Workflow Diagram"),
        "workflowSubtitle" to mapOf(
            AppLanguage.BN to "ডিভাইস ➔ হোম ওয়াইফাই রাউটার ➔ আপস্ট্রিম গেটওয়ে ১ ➔ আপস্ট্রিম গেটওয়ে ২ ➔ ইন্টারনেট",
            AppLanguage.EN to "Device ➔ Home Wifi Router ➔ Upstream Gateway 1 ➔ Upstream Gateway 2 ➔ Internet"
        ),
        "discoveredPppoeGateway" to mapOf(
            AppLanguage.BN to "শনাক্তকৃত পিপিপিওই গেটওয়ে",
            AppLanguage.EN to "Discovered PPPoE Gateway"
        ),
        "pppoeDiscoveryMethod" to mapOf(
            AppLanguage.BN to "পদ্ধতি",
            AppLanguage.EN to "Discovery Method"
        ),
        "upnpStrategy" to mapOf(
            AppLanguage.BN to "১. UPnP/IGD প্রোটোকল কোয়েরি",
            AppLanguage.EN to "Strategy 1: UPnP/IGD Protocol (SOAP)"
        ),
        "tracerouteHop2Strategy" to mapOf(
            AppLanguage.BN to "২. ২য় হপ ট্রেসরুট আইসোলেশন (TTL=2)",
            AppLanguage.EN to "Strategy 2: 2nd-Hop Traceroute (TTL=2)"
        ),
        "wanExternalIp" to mapOf(
            AppLanguage.BN to "রাউটার WAN বাহ্যিক আইপি",
            AppLanguage.EN to "Router WAN External IP"
        ),
        "wanStatus" to mapOf(
            AppLanguage.BN to "WAN সংযোগ স্থিতি",
            AppLanguage.EN to "WAN Connection Status"
        ),
        "troubleshootingTitle" to mapOf(
            AppLanguage.BN to "ট্রাবলশুটিং নোট",
            AppLanguage.EN to "Troubleshooting Note"
        ),
        "troubleshootingRouterIssue" to mapOf(
            AppLanguage.BN to "আপনার ডিভাইস থেকে হোম রাউটারে সমস্যা। এটি ঠিক করে তারপর আবার ডায়াগনস্টিক দিন।",
            AppLanguage.EN to "Problem connecting from your device to the home router. Fix this and then run diagnostic again."
        ),
        "troubleshootingUpstreamIssue" to mapOf(
            AppLanguage.BN to "আপনার রাউটার থেকে পরবর্তি ডিভাইসে সমস্যা।",
            AppLanguage.EN to "Problem connecting from your router to the next device."
        ),
        "troubleshootingInternetIssue" to mapOf(
            AppLanguage.BN to "আপনার ইন্টারনেটে সমস্যা, আইএসপি (ISP)-এর সাথে যোগাযোগ করুন।",
            AppLanguage.EN to "Internet connection issue, please contact your ISP."
        ),
        "troubleshootingSuccess" to mapOf(
            AppLanguage.BN to "আপনার নেটওয়ার্ক সংযোগ সম্পূর্ণ স্বাভাবিক আছে।",
            AppLanguage.EN to "Your network connection is completely normal."
        ),
        "wifiNotConnectedSignalUnavailable" to mapOf(
            AppLanguage.BN to "WiFi সংযুক্ত নেই — সিগন্যাল তথ্য অনুপলব্ধ",
            AppLanguage.EN to "WiFi Not Connected — Signal info unavailable"
        ),
        "connectWifiForData" to mapOf(
            AppLanguage.BN to "ডেটা পাওয়ার জন্য WiFi-তে সংযুক্ত হন",
            AppLanguage.EN to "Connect to WiFi to view data"
        ),
        "connectWifiFirst" to mapOf(
            AppLanguage.BN to "আগে WiFi-তে সংযুক্ত হন",
            AppLanguage.EN to "Connect to WiFi first"
        ),
        "heatmap" to mapOf(AppLanguage.BN to "হিটম্যাপ", AppLanguage.EN to "Heatmap"),
        "heatmapTab" to mapOf(AppLanguage.BN to "হিটম্যাপ", AppLanguage.EN to "Heatmap"),
        "mySignalSubTab" to mapOf(AppLanguage.BN to "আমার সিগন্যাল", AppLanguage.EN to "My Signal"),
        "neighboursSubTab" to mapOf(AppLanguage.BN to "প্রতিবেশী", AppLanguage.EN to "Neighbours"),
        "measureRoom" to mapOf(AppLanguage.BN to "এখানে পরিমাপ করুন", AppLanguage.EN to "Measure Here"),
        "measuring" to mapOf(AppLanguage.BN to "পরিমাপ হচ্ছে...", AppLanguage.EN to "Measuring..."),
        "roomExcellent" to mapOf(AppLanguage.BN to "চমৎকার", AppLanguage.EN to "Excellent"),
        "roomVeryGood" to mapOf(AppLanguage.BN to "খুব ভালো", AppLanguage.EN to "Very Good"),
        "roomFair" to mapOf(AppLanguage.BN to "মোটামুটি", AppLanguage.EN to "Fair"),
        "roomWeak" to mapOf(AppLanguage.BN to "দুর্বল", AppLanguage.EN to "Weak"),
        "roomDeadZone" to mapOf(AppLanguage.BN to "ডেড জোন", AppLanguage.EN to "Dead Zone"),
        "selectRoom" to mapOf(AppLanguage.BN to "রুম নির্বাচন করুন", AppLanguage.EN to "Select Room"),
        "customRoomName" to mapOf(AppLanguage.BN to "কাস্টম রুমের নাম", AppLanguage.EN to "Custom Room Name"),
        "roomNamePlaceholder" to mapOf(AppLanguage.BN to "যেমন: লিভিং রুম", AppLanguage.EN to "e.g. Living Room"),
        "roomLivingRoom" to mapOf(AppLanguage.BN to "লিভিং রুম", AppLanguage.EN to "Living Room"),
        "roomBedroom" to mapOf(AppLanguage.BN to "বেডরুম", AppLanguage.EN to "Bedroom"),
        "roomKitchen" to mapOf(AppLanguage.BN to "রান্নাঘর", AppLanguage.EN to "Kitchen"),
        "roomBalcony" to mapOf(AppLanguage.BN to "বারান্দা", AppLanguage.EN to "Balcony"),
        "roomDining" to mapOf(AppLanguage.BN to "ডাইনিং", AppLanguage.EN to "Dining"),
        "noRoomMeasurements" to mapOf(AppLanguage.BN to "এখনও কোনো রুম পরিমাপ করা হয়নি", AppLanguage.EN to "No rooms measured yet"),
        "noRoomMeasurementsHint" to mapOf(
            AppLanguage.BN to "একটি রুম বেছে নিন এবং ৩ সেকেন্ডের গড় সিগন্যাল মাপতে 'এখানে পরিমাপ করুন' বাটনে ট্যাপ করুন।",
            AppLanguage.EN to "Pick a room above and tap Measure Here to record a 3-second average signal."
        ),
        "roomMeasureSubtitle" to mapOf(
            AppLanguage.BN to "দুর্বল সিগন্যালগুলো আগে দেখানো হয়",
            AppLanguage.EN to "Sorted weakest signal first"
        ),
        "roomMeasurePermissionRequired" to mapOf(
            AppLanguage.BN to "রুমের Wi-Fi সিগন্যাল সঠিকভাবে পড়তে লোকেশন পারমিশন প্রয়োজন।",
            AppLanguage.EN to "Location permission is required to read Wi-Fi signal strength accurately."
        ),
        "roomMeasureFailed" to mapOf(
            AppLanguage.BN to "সঠিক সিগন্যাল পাওয়া যায়নি। WiFi সংযোগ ও লোকেশন পারমিশন পরীক্ষা করুন।",
            AppLanguage.EN to "Could not read a valid Wi-Fi signal. Check Wi-Fi connection and location permission."
        ),
        "roomSamplesLabel" to mapOf(AppLanguage.BN to "স্যাম্পল", AppLanguage.EN to "samples"),
        "clearAllRooms" to mapOf(AppLanguage.BN to "সব মুছুন", AppLanguage.EN to "Clear All"),
        "deleteRoom" to mapOf(AppLanguage.BN to "রুম মুছুন", AppLanguage.EN to "Delete room"),
        "networksDiscovered" to mapOf(AppLanguage.BN to "টি নেটওয়ার্ক পাওয়া গেছে", AppLanguage.EN to "networks discovered"),
        "measuredRoomsCount" to mapOf(AppLanguage.BN to "টি রুম পরিমাপ করা হয়েছে", AppLanguage.EN to "rooms measured"),
        "scanSummaryTitle" to mapOf(AppLanguage.BN to "এই স্ক্যানে যা পাওয়া গেছে", AppLanguage.EN to "WHAT THIS SCAN ALREADY SAW"),
        "networksAroundYou" to mapOf(AppLanguage.BN to "আপনার আশেপাশে", AppLanguage.EN to "networks around you"),
        "onYourChannel" to mapOf(AppLanguage.BN to "আপনার চ্যানেলে", AppLanguage.EN to "on your channel"),
        "airtimeTaken" to mapOf(AppLanguage.BN to "এয়ারটাইম লোড (আনুমানিক)", AppLanguage.EN to "est. airtime load"),
        "using5Ghz" to mapOf(AppLanguage.BN to "৫ GHz ব্যবহার করছে", AppLanguage.EN to "using 5 GHz"),
        "yourSignalHere" to mapOf(AppLanguage.BN to "এখানে আপনার সিগন্যাল", AppLanguage.EN to "your signal here"),
        "currentLink" to mapOf(AppLanguage.BN to "বর্তমান লিঙ্ক স্পিড", AppLanguage.EN to "current link"),
        "howBigIsThePlace" to mapOf(AppLanguage.BN to "বাসাটির আকার কেমন?", AppLanguage.EN to "How big is the place?"),
        "dragToTurn" to mapOf(AppLanguage.BN to "ঘোরাতে ড্র্যাগ করুন", AppLanguage.EN to "Drag to turn"),
        "estimatedBadge" to mapOf(AppLanguage.BN to "আনুমানিক", AppLanguage.EN to "est."),
        "measuredBadge" to mapOf(AppLanguage.BN to "পরিমাপকৃত", AppLanguage.EN to "measured"),
        "placeSmallFlat" to mapOf(AppLanguage.BN to "ছোট ফ্ল্যাট", AppLanguage.EN to "Small flat"),
        "placeSmallFlatSub" to mapOf(AppLanguage.BN to "১–২ রুম", AppLanguage.EN to "1–2 rooms"),
        "placeMediumFlat" to mapOf(AppLanguage.BN to "মাঝারি ফ্ল্যাট", AppLanguage.EN to "Medium flat"),
        "placeMediumFlatSub" to mapOf(AppLanguage.BN to "৩ রুম", AppLanguage.EN to "3 rooms"),
        "placeLargeFlat" to mapOf(AppLanguage.BN to "বড় ফ্ল্যাট", AppLanguage.EN to "Large flat"),
        "placeLargeFlatSub" to mapOf(AppLanguage.BN to "৪+ রুম", AppLanguage.EN to "4+ rooms"),
        "placeDuplex" to mapOf(AppLanguage.BN to "ডুপ্লেক্স / বাড়ি", AppLanguage.EN to "Duplex / house"),
        "placeDuplexSub" to mapOf(AppLanguage.BN to "২+ তলা", AppLanguage.EN to "2+ floors"),
        "roomBedroom2" to mapOf(AppLanguage.BN to "বেডরুম ২", AppLanguage.EN to "Bedroom 2"),
        "roomBedroom3" to mapOf(AppLanguage.BN to "বেডরুম ৩", AppLanguage.EN to "Bedroom 3"),
        "upstairsTag" to mapOf(AppLanguage.BN to "(উপরতলা)", AppLanguage.EN to "(upstairs)"),
        "verdictAllGood" to mapOf(
            AppLanguage.BN to "প্রতিটি রুমে ৩–৪ বার পাচ্ছে — একটি রাউটারই যথেষ্ট।",
            AppLanguage.EN to "Every room gets 3–4 bars — one router is enough here."
        ),
        "verdictRoom2Bars" to mapOf(
            AppLanguage.BN to "২ বার পাচ্ছে — রাউটার থেকে দূরে। মেশ বা শক্তিশালী রাউটার ভালো হবে।",
            AppLanguage.EN to "gets 2 bars — too far from the router. Mesh or a stronger router fixes it."
        ),
        "verdictRoom1Bar" to mapOf(
            AppLanguage.BN to "১ বার পাচ্ছে — রাউটার থেকে অনেক দূরে। মেশ বা শক্তিশালী রাউটার প্রয়োজন।",
            AppLanguage.EN to "gets 1 bar — too far from the router. Mesh or a stronger router fixes it."
        ),
        "verdictFloorBlocks" to mapOf(
            AppLanguage.BN to "১ বার পাচ্ছে — মেঝে সিগন্যাল আটকে দিচ্ছে। মেশ বা শক্তিশালী রাউটার প্রয়োজন।",
            AppLanguage.EN to "gets 1 bar — the floor blocks the signal. Mesh or a stronger router fixes it."
        ),
        "measureSelectedRoomTitle" to mapOf(
            AppLanguage.BN to "রিয়েল সিগন্যাল পরিমাপ করুন",
            AppLanguage.EN to "Measure Real Room Signal"
        ),
        "measureSelectedRoomHint" to mapOf(
            AppLanguage.BN to "একটি রুম বেছে নিয়ে সেখানে গিয়ে ৩ সেকেন্ডের গড় সিগন্যাল মাপলে ৩D ম্যাপটি রিয়েল ডেটায় আপডেট হবে।",
            AppLanguage.EN to "Walk to a room, select it below, and record a 3s average to update the 3D map with real data."
        ),
        "measureRoomNow" to mapOf(AppLanguage.BN to "এই রুমে মাপুন", AppLanguage.EN to "Measure"),
        "resetMap" to mapOf(AppLanguage.BN to "রিসেট", AppLanguage.EN to "Reset"),
        "barWord" to mapOf(AppLanguage.BN to "বার", AppLanguage.EN to "bars"),
        "notConnectedShort" to mapOf(AppLanguage.BN to "সংযুক্ত নয়", AppLanguage.EN to "Offline"),
        "moveRouterHint" to mapOf(
            AppLanguage.BN to "রাউটার ট্যাপ/ড্র্যাগ করে সরান • বাইরে ড্র্যাগে ঘোরান",
            AppLanguage.EN to "Tap/drag floor to move router • Drag outside to turn"
        ),
        "resetRouter" to mapOf(AppLanguage.BN to "রাউটার রিসেট", AppLanguage.EN to "Reset router"),
        "downstairsTag" to mapOf(AppLanguage.BN to "(নিচতলা)", AppLanguage.EN to "(downstairs)"),
        "floor1Label" to mapOf(AppLanguage.BN to "নিচতলা", AppLanguage.EN to "1F"),
        "floor2Label" to mapOf(AppLanguage.BN to "দোতলা", AppLanguage.EN to "2F"),
        "gameModeTab" to mapOf(AppLanguage.BN to "গেম মোড", AppLanguage.EN to "Game Mode"),
        "gameModeTitle" to mapOf(AppLanguage.BN to "গেম মোড ল্যাগ মনিটর", AppLanguage.EN to "Game Mode Lag Monitor"),
        "gameModeSubtitle" to mapOf(
            AppLanguage.BN to "ব্যাকগ্রাউন্ডে রাউটার, গেম পিং, RAM ও তাপমাত্রা ট্র্যাক করে অটো রিপোর্ট তৈরি করুন",
            AppLanguage.EN to "Track router, game ping, RAM & heat in background with auto diagnosis on stop"
        ),
        "selectGameTarget" to mapOf(AppLanguage.BN to "গেম সার্ভার নির্বাচন করুন", AppLanguage.EN to "Select Game Server"),
        "customHostLabel" to mapOf(AppLanguage.BN to "কাস্টম হোস্ট / IP", AppLanguage.EN to "Custom Host / IP"),
        "customHostHint" to mapOf(AppLanguage.BN to "যেমন: 8.8.8.8 বা asia.game.com", AppLanguage.EN to "e.g. 8.8.8.8 or asia.game.com"),
        "startMonitoring" to mapOf(AppLanguage.BN to "মনিটরিং শুরু করুন", AppLanguage.EN to "Start Monitoring"),
        "stopAndReport" to mapOf(AppLanguage.BN to "থামান ও রিপোর্ট তৈরি করুন", AppLanguage.EN to "Stop & Generate Report"),
        "minimizeAndPlayHint" to mapOf(
            AppLanguage.BN to "অ্যাপটি মিনিমাইজ করে আপনার গেম খেলুন — ব্যাকগ্রাউন্ডে ডেটা সংগ্রহ চলছে",
            AppLanguage.EN to "Minimize app & play your game — recording telemetry in background"
        ),
        "analyzingTitle" to mapOf(AppLanguage.BN to "সেশন বিশ্লেষণ করা হচ্ছে…", AppLanguage.EN to "Analyzing session…"),
        "analyzingDesc" to mapOf(
            AppLanguage.BN to "রাউটার বনাম গেম স্পাইক, কোরিলেশন ও রুট যাচাই করা হচ্ছে",
            AppLanguage.EN to "Checking spike correlation, jitter, thermal stats & conditional route hops"
        ),
        "lastSavedReport" to mapOf(AppLanguage.BN to "সর্বশেষ সেভ করা রিপোর্ট", AppLanguage.EN to "Last Saved Report"),
        "viewReport" to mapOf(AppLanguage.BN to "দেখুন", AppLanguage.EN to "View"),
        "routerMetricLabel" to mapOf(AppLanguage.BN to "রাউটার", AppLanguage.EN to "Router"),
        "gameMetricLabel" to mapOf(AppLanguage.BN to "গেম পিং", AppLanguage.EN to "Game Ping"),
        "ramMetricLabel" to mapOf(AppLanguage.BN to "RAM", AppLanguage.EN to "RAM"),
        "tempMetricLabel" to mapOf(AppLanguage.BN to "তাপমাত্রা", AppLanguage.EN to "Temp"),
        "cpuMetricLabel" to mapOf(AppLanguage.BN to "CPU", AppLanguage.EN to "CPU"),
        "headroomLabel" to mapOf(AppLanguage.BN to "হেডরুম", AppLanguage.EN to "Headroom"),
        "batteryBannerTitle" to mapOf(
            AppLanguage.BN to "ব্যাকগ্রাউন্ড প্রোটেকশন চালু করুন",
            AppLanguage.EN to "Keep monitoring alive in background"
        ),
        "batteryBannerAction" to mapOf(AppLanguage.BN to "সেটিংস", AppLanguage.EN to "Open Settings"),
        "shareIspReport" to mapOf(AppLanguage.BN to "ISP রিপোর্ট শেয়ার করুন", AppLanguage.EN to "Share / Copy ISP Report"),
        "startNewCheck" to mapOf(AppLanguage.BN to "নতুন চেক শুরু করুন", AppLanguage.EN to "Start New Check"),
        "bottleneckHopTitle" to mapOf(AppLanguage.BN to "বটলনেক হপ পাওয়া গেছে", AppLanguage.EN to "Bottleneck Hop Detected"),
        "cgnatInfoLabel" to mapOf(AppLanguage.BN to "CGNAT (100.64.0.0/10) — তথ্যমূলক", AppLanguage.EN to "CGNAT (100.64.0.0/10) — informational"),
        "tcpFallbackBadge" to mapOf(AppLanguage.BN to "TCP :443 ফলব্যাক", AppLanguage.EN to "TCP :443 fallback"),
        "verdictHealthyTitle" to mapOf(AppLanguage.BN to "সব কিছু স্বাভাবিক", AppLanguage.EN to "Connection & Device Healthy"),
        "verdictRouterTitle" to mapOf(AppLanguage.BN to "রাউটার / Wi-Fi সমস্যা", AppLanguage.EN to "Router / Wi-Fi Issue"),
        "verdictIspTitle" to mapOf(AppLanguage.BN to "ISP আপস্ট্রিম সমস্যা", AppLanguage.EN to "ISP Upstream Issue"),
        "verdictGameServerTitle" to mapOf(AppLanguage.BN to "গেম সার্ভার সমস্যা", AppLanguage.EN to "Game Server Issue"),
        "verdictPhoneTitle" to mapOf(AppLanguage.BN to "ফোন গরম / RAM চাপ", AppLanguage.EN to "Phone Thermal / RAM Issue"),
        "verdictMultiTitle" to mapOf(AppLanguage.BN to "একাধিক সমস্যা শনাক্ত", AppLanguage.EN to "Multiple Causes Detected"),
        "tipHealthy" to mapOf(
            AppLanguage.BN to "কোনো বড় ল্যাগ বা থার্মাল থ্রটলিং পাওয়া যায়নি।",
            AppLanguage.EN to "No significant spikes, packet loss, or device throttling detected."
        ),
        "tipRouter" to mapOf(
            AppLanguage.BN to "রাউটারের কাছে আসুন, চ্যানেল বা লোড চেক করুন অথবা রাউটার রিস্টার্ট করুন।",
            AppLanguage.EN to "Move closer to the router, check channel/load, or reboot your router."
        ),
        "tipIsp" to mapOf(
            AppLanguage.BN to "আপনার ISP-কে নিচের শেয়ারেবল রিপোর্ট ও বটলনেক হপটি পাঠান।",
            AppLanguage.EN to "Share this report and bottleneck hop with your ISP for routing checks."
        ),
        "tipGameServer" to mapOf(
            AppLanguage.BN to "ইন্টারনেট ভালো আছে — গেমের রিজিয়ন বদলান বা সার্ভার স্ট্যাটাস দেখুন।",
            AppLanguage.EN to "Your ISP looks clean — try another game server region or wait out server load."
        ),
        "tipPhone" to mapOf(
            AppLanguage.BN to "ব্যাকগ্রাউন্ড অ্যাপ বন্ধ করুন, ফোনের কেস খুলুন বা গ্রাফিক্স কমান।",
            AppLanguage.EN to "Close background apps, remove phone case, or lower graphics to reduce heat."
        ),
        "tipMulti" to mapOf(
            AppLanguage.BN to "নেটওয়ার্ক ও ফোনের তাপ/RAM দুটোতেই চাপ রয়েছে — দুটোই ঠিক করুন।",
            AppLanguage.EN to "Both network instability and phone heat/RAM pressure were detected."
        ),
        "detectedGameServersTitle" to mapOf(
            AppLanguage.BN to "শনাক্তকৃত গেম সার্ভার",
            AppLanguage.EN to "Detected Game Servers"
        ),
        "detectedServerIpsReportTitle" to mapOf(
            AppLanguage.BN to "শনাক্তকৃত সার্ভার IP সমূহ",
            AppLanguage.EN to "Detected Server IPs"
        ),
        "liveDetectionUnavailableNote" to mapOf(
            AppLanguage.BN to "এই গেম বা পারমিশনের জন্য লাইভ সার্ভার শনাক্তকরণ অনুপলব্ধ",
            AppLanguage.EN to "Live server detection unavailable for this title/permission"
        ),
        "valorantNoAndroidPkgNote" to mapOf(
            AppLanguage.BN to "এই গেমের Android অ্যাপ না থাকায় লাইভ IP শনাক্তকরণ পাওয়া যাবে না — হোস্টনেম দিয়ে পিং চলবে।",
            AppLanguage.EN to "Live IP detection isn't available for this title — continuing with hostname-based pinging."
        ),
        "gameAppNotInstalledNote" to mapOf(
            AppLanguage.BN to "গেমটি এই ফোনে ইনস্টল করা নেই — ফলব্যাক সার্ভার দিয়ে পিং চলবে।",
            AppLanguage.EN to "Game app not installed — using fallback regional servers."
        ),
        "waitingForGameTraffic" to mapOf(
            AppLanguage.BN to "লাইভ সার্ভার IP দেখতে গেমটি খুলে ম্যাচ শুরু করুন…",
            AppLanguage.EN to "Open the game and play to detect live server IPs…"
        ),
        "noServerIpsCaptured" to mapOf(
            AppLanguage.BN to "এই সেশনে কোনো লাইভ গেম সার্ভার IP ক্যাপচার হয়নি।",
            AppLanguage.EN to "No live game server IPs were captured in this session."
        ),
        "savedRealIpLabel" to mapOf(
            AppLanguage.BN to "সংরক্ষিত রিয়েল IP (পরবর্তী সেশনে ব্যবহৃত হবে):",
            AppLanguage.EN to "Saved real IP (preferred next session):"
        )
    )

    fun tr(key: String, lang: AppLanguage): String {
        return strings[key]?.get(lang) ?: strings[key]?.get(AppLanguage.BN) ?: key
    }
}
