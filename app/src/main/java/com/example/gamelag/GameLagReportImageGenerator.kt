package com.example.gamelag

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import com.example.localization.AppLanguage
import com.example.localization.Translations
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object GameLagReportImageGenerator {

    /**
     * Renders a clean, structured PNG image report for a completed Game Mode session.
     */
    fun generateReportBitmap(
        report: GameLagReport,
        language: AppLanguage
    ): Bitmap {
        val width = 900
        val padX = 44f
        val contentW = width - padX * 2f

        val hasChart = report.chartGame60.size >= 2 || report.chartGateway60.size >= 2
        val hasHop = report.bottleneckHop != null
        val hasControl = report.tracerouteRan
        val hasCgnat = report.cgnatDetected || (report.bottleneckHop?.isCgnat == true)
        val topDetectedServer = selectBestMatchServer(report.detectedServerIps)
        val hasDetectedServer = topDetectedServer != null
        val isLowSampleRun = report.durationSeconds >= 20L && report.sampleCount < (report.durationSeconds / 5L)

        val targetBlocked = report.gameStats.sampleCount > 0 &&
            report.gameStats.lossPct >= 99.0 &&
            report.tracerouteRan &&
            report.controlCheckLossPct < 20.0
        val verdictTipPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#181521")
            textSize = 18.5f
        }
        val vTipRaw = if (targetBlocked) {
            if (language == AppLanguage.BN) {
                "টার্গেট ICMP/TCP ব্লক করেছে — তবে ইন্টারনেট (1.1.1.1) স্বাভাবিক (${report.controlCheckAvgMs} ms)।"
            } else {
                "Target blocked ICMP/TCP — internet control (1.1.1.1) is healthy (${report.controlCheckAvgMs} ms)."
            }
        } else {
            GameLagDiagnosisEngine.buildVerdictReason(report, language)
        }
        val tipMaxW = (contentW - 48f).toInt().coerceAtLeast(100)
        @Suppress("DEPRECATION")
        val vTipLayout = StaticLayout(
            vTipRaw,
            verdictTipPaint,
            tipMaxW,
            Layout.Alignment.ALIGN_NORMAL,
            1.22f,
            0f,
            false
        )
        val verdictBannerH = maxOf(104f, 62f + vTipLayout.height.toFloat() + 20f)

        var totalHeight = 48f + 132f // top pad + header
        totalHeight += verdictBannerH + 22f // verdict banner + gap
        if (isLowSampleRun) {
            totalHeight += 62f // throttled background warning strip
        }
        totalHeight += 286f // 2x2 metric grid
        if (hasDetectedServer) {
            totalHeight += 62f
        }
        if (hasHop) {
            totalHeight += 124f
        } else if (hasCgnat) {
            totalHeight += 64f
        }
        if (hasControl) {
            totalHeight += 64f
        } else {
            totalHeight += 56f
        }
        if (hasChart) {
            totalHeight += 250f
        }
        totalHeight += 96f // footer

        val bitmap = Bitmap.createBitmap(width, totalHeight.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Background
        canvas.drawColor(Color.WHITE)

        // Top Brand Gradient Accent Stripe
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), 0f,
                Color.parseColor("#FF8A3D"),
                Color.parseColor("#EA560F"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), 12f, accentPaint)

        // Common Paints
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#ECEAF1")
            strokeWidth = 2f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#181521")
            textSize = 33f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5B5768")
            textSize = 20f
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9C97A8")
            textSize = 18f
        }

        var y = 48f

        // 1. Header
        val reportHeading = if (language == AppLanguage.BN) {
            "YT Wifi Analyzer — গেম মোড রিপোর্ট"
        } else {
            "YT Wifi Analyzer — Game Mode Report"
        }
        canvas.drawText(reportHeading, padX, y + 32f, titlePaint)

        val dateStr = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
            .format(Date(if (report.createdAtMs > 0L) report.createdAtMs else System.currentTimeMillis()))
        val durationStr = GameLagDiagnosisEngine.formatDuration(report.durationSeconds)
        val metaLine1 = "$dateStr  •  $durationStr  •  ${report.sampleCount} samples"
        canvas.drawText(metaLine1, padX, y + 66f, subPaint)

        val modeSuffix = if (report.isTcpFallback) "  •  TCP :443" else ""
        val metaLine2 = ellipsize(
            "Target: ${report.targetName} (${report.targetHost})  •  GW: ${report.gatewayIp}$modeSuffix",
            subPaint,
            contentW
        )
        canvas.drawText(metaLine2, padX, y + 96f, subPaint)

        y += 116f
        canvas.drawLine(padX, y, width - padX, y, dividerPaint)
        y += 22f

        // 2. Verdict Banner
        val (vMain, vBg, vBorder) = verdictHexPalette(report.verdict)
        val bannerRect = RectF(padX, y, width - padX, y + verdictBannerH)
        drawRoundedCard(canvas, bannerRect, 20f, vBg, vBorder, 2.5f)

        val verdictTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = vMain
            textSize = 27f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val vTitle = ellipsize(
            if (targetBlocked) {
                if (language == AppLanguage.BN) "টার্গেট রেসপন্স করেনি (ব্লকড/ডাউন)" else "Target Unreachable (Blocked/Down)"
            } else {
                verdictText(report.verdict, language)
            },
            verdictTitlePaint,
            contentW - 52f
        )

        // Indicator dot
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = vMain }
        canvas.drawCircle(padX + 28f, y + 36f, 9f, dotPaint)
        canvas.drawText(vTitle, padX + 48f, y + 45f, verdictTitlePaint)
        canvas.save()
        canvas.translate(padX + 24f, y + 60f)
        vTipLayout.draw(canvas)
        canvas.restore()

        y += verdictBannerH + 20f

        // Optional low-sample / OEM throttle notice
        if (isLowSampleRun) {
            val warnRect = RectF(padX, y, width - padX, y + 48f)
            drawRoundedCard(
                canvas, warnRect, 14f,
                Color.parseColor("#FFF7E0"),
                Color.parseColor("#F5E1A0"),
                1.5f
            )
            val warnPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#92400E")
                textSize = 17.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val warnMsg = ellipsize(
                if (language == AppLanguage.BN) {
                    "ব্যাকগ্রাউন্ড স্যাম্পল কম (${report.sampleCount}টি / $durationStr) — ব্যাটারি সেটিংসে Unrestricted দিন।"
                } else {
                    "Low sample count (${report.sampleCount} in $durationStr) — set Battery usage to Unrestricted."
                },
                warnPaint,
                contentW - 36f
            )
            canvas.drawText(warnMsg, padX + 18f, y + 30f, warnPaint)
            y += 62f
        }

        // 3. 2x2 Summary Metrics Grid
        val gap = 18f
        val cardW = (contentW - gap) / 2f
        val cardH = 122f

        val routerAllLost = report.routerStats.sampleCount > 0 && report.routerStats.lossPct >= 99.9
        val gameAllLost = report.gameStats.sampleCount > 0 && report.gameStats.lossPct >= 99.9

        // Row 1: Router & Game Ping
        drawMetricBox(
            canvas = canvas,
            rect = RectF(padX, y, padX + cardW, y + cardH),
            label = Translations.tr("routerMetricLabel", language) + " (${report.gatewayIp})",
            value = if (routerAllLost) "TIMEOUT" else "${report.routerStats.avgMs} ms",
            detail1 = if (routerAllLost) "No ICMP replies from router" else "P95: ${report.routerStats.p95Ms} ms  •  Max: ${report.routerStats.maxMs} ms",
            detail2 = "Jitter: ${report.routerStats.madJitterMs} ms  •  Loss: ${report.routerStats.lossPct}%",
            accentColor = Color.parseColor("#2563EB")
        )
        drawMetricBox(
            canvas = canvas,
            rect = RectF(padX + cardW + gap, y, width - padX, y + cardH),
            label = Translations.tr("gameMetricLabel", language),
            value = if (gameAllLost) "TIMEOUT" else "${report.gameStats.avgMs} ms",
            detail1 = if (gameAllLost) "No replies (ICMP/TCP blocked or down)" else "P95: ${report.gameStats.p95Ms} ms  •  Max: ${report.gameStats.maxMs} ms",
            detail2 = "Jitter: ${report.gameStats.madJitterMs} ms  •  Loss: ${report.gameStats.lossPct}%",
            accentColor = Color.parseColor("#EA560F")
        )
        y += cardH + gap

        // Row 2: Correlation & Device
        drawMetricBox(
            canvas = canvas,
            rect = RectF(padX, y, padX + cardW, y + cardH),
            label = if (language == AppLanguage.BN) "স্পাইক ও কোরিলেশন" else "Spike & Correlation",
            value = "r = ${report.pearsonR}",
            detail1 = "Co-spike ratio: ${report.coSpikeRatioPct}%",
            detail2 = "RFC3550 Jitter: ${report.gameStats.rfc3550JitterMs} ms",
            accentColor = Color.parseColor("#7C3AED")
        )
        val tempText = if (report.peakTempC > 0f) "${report.peakTempC}°C" else "--"
        val cpuSummary = if (report.avgCpuMhz > 0) {
            "CPU: ${formatCpuClockMhz(report.avgCpuMhz)}"
        } else {
            "CPU: N/A"
        }
        val thermalSummary = if (report.peakThermalHeadroomPct >= 0) {
            "Headroom: ${report.peakThermalHeadroomPct}%"
        } else {
            "Thermal L${report.maxThermalStatus}"
        }
        drawMetricBox(
            canvas = canvas,
            rect = RectF(padX + cardW + gap, y, width - padX, y + cardH),
            label = if (language == AppLanguage.BN) "ফোনের CPU, তাপ ও RAM" else "CPU, Heat & RAM",
            value = tempText,
            detail1 = "Peak RAM: ${report.peakRamPct}%  •  LowMem: ${report.lowMemoryHits}",
            detail2 = "$cpuSummary  •  $thermalSummary",
            accentColor = if (report.peakTempC >= 42f || report.maxThermalStatus >= 2 || report.peakThermalHeadroomPct >= 95) {
                Color.parseColor("#EF4444")
            } else {
                Color.parseColor("#047857")
            }
        )
        y += cardH + 22f

        // 3b. Detected Real Game Server Callout (proof of actual game server IP)
        if (topDetectedServer != null) {
            val role = classifyServerFlow(topDetectedServer)
            val isMatch = role == ServerFlowRole.MATCH_UDP
            val srvRect = RectF(padX, y, width - padX, y + 48f)
            drawRoundedCard(
                canvas, srvRect, 14f,
                if (isMatch) Color.parseColor("#E7F8EF") else Color.parseColor("#EFF6FF"),
                if (isMatch) Color.parseColor("#BEEAD1") else Color.parseColor("#BFDBFE"),
                1.5f
            )
            val srvPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isMatch) Color.parseColor("#047857") else Color.parseColor("#1D4ED8")
                textSize = 17.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val roleTag = when (role) {
                ServerFlowRole.MATCH_UDP -> "LIVE MATCH UDP"
                ServerFlowRole.GAME_TCP -> "GAME TCP"
                ServerFlowRole.WEB_CDN -> "CDN/WEB"
            }
            val totalKb = (topDetectedServer.bytesSent + topDetectedServer.bytesReceived) / 1024.0
            val pkts = topDetectedServer.packetsSent + topDetectedServer.packetsReceived
            val pktStr = if (pkts > 0L) "  •  $pkts pkts" else ""
            val msg = ellipsize(
                "$roleTag: ${topDetectedServer.ip}:${topDetectedServer.port}$pktStr  •  ${"%.1f".format(Locale.US, totalKb)} KB",
                srvPaint,
                contentW - 36f
            )
            canvas.drawText(msg, padX + 18f, y + 31f, srvPaint)
            y += 62f
        }

        // 4. Conditional Bottleneck Hop / CGNAT
        if (hasHop) {
            val hop = report.bottleneckHop!!
            val hopRect = RectF(padX, y, width - padX, y + 104f)
            drawRoundedCard(
                canvas, hopRect, 16f,
                Color.parseColor("#FDEBEA"),
                Color.parseColor("#F5C2BE"),
                2f
            )
            val hopTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#EF4444")
                textSize = 20f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val hopIpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#181521")
                textSize = 23f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val hopMetaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#5B5768")
                textSize = 18f
            }
            canvas.drawText(Translations.tr("bottleneckHopTitle", language), padX + 22f, y + 30f, hopTitlePaint)
            canvas.drawText("Hop #${hop.ttl} — ${hop.ip}", padX + 22f, y + 60f, hopIpPaint)
            val cgnatTag = if (hasCgnat) "  •  CGNAT (100.64.0.0/10)" else ""
            val detail = ellipsize(
                "${hop.rttMs} ms (+${hop.deltaMs} ms vs ${hop.baselineMs} ms baseline)$cgnatTag",
                hopMetaPaint,
                contentW - 44f
            )
            canvas.drawText(detail, padX + 22f, y + 86f, hopMetaPaint)
            y += 124f
        } else if (hasCgnat) {
            val cgnatRect = RectF(padX, y, width - padX, y + 48f)
            drawRoundedCard(
                canvas, cgnatRect, 14f,
                Color.parseColor("#EFF6FF"),
                Color.parseColor("#BFDBFE"),
                1.5f
            )
            val cgnatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2563EB")
                textSize = 19f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(Translations.tr("cgnatInfoLabel", language), padX + 20f, y + 31f, cgnatPaint)
            y += 64f
        }

        // Explicit Upstream / Control Check row
        if (hasControl) {
            val upstreamClean = !hasHop && report.controlCheckLossPct < 5.0 && report.controlCheckAvgMs < 100.0
            val ctrlRect = RectF(padX, y, width - padX, y + 48f)
            drawRoundedCard(
                canvas, ctrlRect, 14f,
                if (upstreamClean) Color.parseColor("#E7F8EF") else Color.parseColor("#FFF7E0"),
                if (upstreamClean) Color.parseColor("#BEEAD1") else Color.parseColor("#F5E1A0"),
                1.5f
            )
            val ctrlPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (upstreamClean) Color.parseColor("#047857") else Color.parseColor("#92400E")
                textSize = 17.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val traceLabel = if (hasHop) "Bottleneck detected" else "TTL 1–15: No bottleneck hop"
            val msg = ellipsize(
                "Upstream (1.1.1.1): Avg ${report.controlCheckAvgMs} ms • Loss ${report.controlCheckLossPct}%  |  $traceLabel",
                ctrlPaint,
                contentW - 36f
            )
            canvas.drawText(msg, padX + 18f, y + 31f, ctrlPaint)
            y += 64f
        } else {
            val ctrlRect = RectF(padX, y, width - padX, y + 42f)
            drawRoundedCard(
                canvas, ctrlRect, 12f,
                Color.parseColor("#FBFAFC"),
                Color.parseColor("#ECEAF1"),
                1.5f
            )
            val ctrlPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#64748B")
                textSize = 16.5f
            }
            val routerFlagged = GameLagDiagnosisEngine.isRouterFlagged(report)
            val msg = if (language == AppLanguage.BN) {
                if (routerFlagged) {
                    "Upstream Traceroute: চালানো হয়নি — মূল স্পাইক ও জিটার রাউটার/Wi-Fi হপেই পাওয়া গেছে।"
                } else {
                    "Upstream Traceroute: চালানো হয়নি — গেম পিং স্বাভাবিক সীমার মধ্যে ছিল।"
                }
            } else {
                if (routerFlagged) {
                    "Upstream Traceroute: Skipped — spikes and jitter were isolated to the local router/Wi-Fi hop."
                } else {
                    "Upstream Traceroute: Skipped — game link stayed within normal thresholds."
                }
            }
            canvas.drawText(ellipsize(msg, ctrlPaint, contentW - 36f), padX + 18f, y + 27f, ctrlPaint)
            y += 56f
        }

        // 5. Dual-Line Peak Chart
        if (hasChart) {
            val chartBoxRect = RectF(padX, y, width - padX, y + 230f)
            drawRoundedCard(
                canvas, chartBoxRect, 18f,
                Color.parseColor("#FBFAFC"),
                Color.parseColor("#ECEAF1"),
                1.5f
            )
            drawDualLineChartOnCanvas(
                canvas = canvas,
                box = chartBoxRect,
                gameSeries = report.chartGame60,
                routerSeries = report.chartGateway60,
                gameLabel = Translations.tr("gameMetricLabel", language),
                routerLabel = Translations.tr("routerMetricLabel", language)
            )
            y += 250f
        }

        // 6. Footer
        y += 8f
        canvas.drawLine(padX, y, width - padX, y, dividerPaint)
        y += 32f
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5B5768")
            textSize = 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("Generated by YT Wifi Analyzer • Game Mode", padX, y, footerPaint)
        val rightNote = "Share with ISP for routing checks"
        val rightW = mutedPaint.measureText(rightNote)
        canvas.drawText(rightNote, width - padX - rightW, y, mutedPaint)

        return bitmap
    }

    /**
     * Saves the report bitmap into app cache and returns a FileProvider Uri (zero storage permission).
     */
    fun saveBitmapToCache(context: Context, bitmap: Bitmap): Uri {
        val file = File(context.cacheDir, "YT_Wifi_Analyzer_Game_Report.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private fun drawMetricBox(
        canvas: Canvas,
        rect: RectF,
        label: String,
        value: String,
        detail1: String,
        detail2: String,
        accentColor: Int
    ) {
        drawRoundedCard(
            canvas, rect, 16f,
            Color.parseColor("#FBFAFC"),
            Color.parseColor("#ECEAF1"),
            1.5f
        )
        // Small left color bar
        val barRect = RectF(rect.left + 12f, rect.top + 18f, rect.left + 18f, rect.bottom - 18f)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        canvas.drawRoundRect(barRect, 4f, 4f, barPaint)

        val tx = rect.left + 30f
        val maxTextW = rect.width() - 44f

        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5B5768")
            textSize = 17.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 31f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val detailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 15.5f
        }

        canvas.drawText(ellipsize(label, labelPaint, maxTextW), tx, rect.top + 32f, labelPaint)
        canvas.drawText(value, tx, rect.top + 68f, valuePaint)
        canvas.drawText(ellipsize(detail1, detailPaint, maxTextW), tx, rect.top + 92f, detailPaint)
        canvas.drawText(ellipsize(detail2, detailPaint, maxTextW), tx, rect.top + 112f, detailPaint)
    }

    private fun drawDualLineChartOnCanvas(
        canvas: Canvas,
        box: RectF,
        gameSeries: List<Double>,
        routerSeries: List<Double>,
        gameLabel: String,
        routerLabel: String
    ) {
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#181521")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5B5768")
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E0E8")
            strokeWidth = 1.5f
        }
        val axisLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9C97A8")
            textSize = 15f
        }

        val gameColor = Color.parseColor("#EA560F")
        val routerColor = Color.parseColor("#2563EB")

        canvas.drawText("Peak Latency History (ms)", box.left + 22f, box.top + 34f, headerPaint)

        // Legend top-right
        val dotP = Paint(Paint.ANTI_ALIAS_FLAG)
        val rLabelW = legendPaint.measureText(routerLabel)
        val gLabelW = legendPaint.measureText(gameLabel)
        val gStartX = box.right - 22f - gLabelW
        dotP.color = gameColor
        canvas.drawCircle(gStartX - 12f, box.top + 28f, 6f, dotP)
        canvas.drawText(gameLabel, gStartX, box.top + 34f, legendPaint)

        val rStartX = gStartX - 36f - rLabelW
        dotP.color = routerColor
        canvas.drawCircle(rStartX - 12f, box.top + 28f, 6f, dotP)
        canvas.drawText(routerLabel, rStartX, box.top + 34f, legendPaint)

        val plotLeft = box.left + 64f
        val plotRight = box.right - 24f
        val plotTop = box.top + 56f
        val plotBottom = box.bottom - 24f
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        val validAll = (gameSeries + routerSeries).filter { it >= 0.0 }
        val maxVal = (validAll.maxOrNull() ?: 100.0).coerceAtLeast(20.0) * 1.1

        // Horizontal grid lines + y labels
        for (step in 0..2) {
            val frac = step / 2f
            val gy = plotBottom - frac * plotH
            canvas.drawLine(plotLeft, gy, plotRight, gy, gridPaint)
            val labelVal = "${(maxVal * frac).toInt()}"
            val tw = axisLabelPaint.measureText(labelVal)
            canvas.drawText(labelVal, plotLeft - 10f - tw, gy + 5f, axisLabelPaint)
        }

        // Draw router series (blue) — break line on loss instead of clamping to ceiling
        if (routerSeries.size >= 2) {
            val rPath = Path()
            val stepX = plotW / (routerSeries.size - 1).toFloat()
            var penDown = false
            routerSeries.forEachIndexed { idx, v ->
                if (v < 0.0) {
                    penDown = false
                } else {
                    val px = plotLeft + idx * stepX
                    val py = plotBottom - ((v / maxVal).toFloat().coerceIn(0f, 1f) * plotH)
                    if (!penDown) {
                        rPath.moveTo(px, py)
                        penDown = true
                    } else {
                        rPath.lineTo(px, py)
                    }
                }
            }
            val rStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = routerColor
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawPath(rPath, rStroke)
        }

        // Draw game series (orange) — break on loss and mark timeouts as small red dots at top
        val gameValidCount = gameSeries.count { it >= 0.0 }
        if (gameSeries.size >= 2 && gameValidCount > 0) {
            val stepX = plotW / (gameSeries.size - 1).toFloat()
            val gStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = gameColor
                style = Paint.Style.STROKE
                strokeWidth = 4f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val lossDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#EF4444")
            }

            var segLine = Path()
            var segFill = Path()
            var segStartX = plotLeft
            var segLastX = plotLeft
            var penDown = false

            fun flushSegment() {
                if (!penDown) return
                segFill.lineTo(segLastX, plotBottom)
                segFill.close()
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, plotTop, 0f, plotBottom,
                        Color.argb(65, 234, 86, 15),
                        Color.argb(5, 234, 86, 15),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawPath(segFill, fillPaint)
                canvas.drawPath(segLine, gStroke)
                segLine = Path()
                segFill = Path()
                penDown = false
            }

            gameSeries.forEachIndexed { idx, v ->
                val px = plotLeft + idx * stepX
                if (v < 0.0) {
                    flushSegment()
                    canvas.drawCircle(px, plotTop + 4f, 4f, lossDotPaint)
                } else {
                    val py = plotBottom - ((v / maxVal).toFloat().coerceIn(0f, 1f) * plotH)
                    if (!penDown) {
                        segStartX = px
                        segLine.moveTo(px, py)
                        segFill.moveTo(segStartX, plotBottom)
                        segFill.lineTo(px, py)
                        penDown = true
                    } else {
                        segLine.lineTo(px, py)
                        segFill.lineTo(px, py)
                    }
                    segLastX = px
                }
            }
            flushSegment()
        } else if (gameSeries.isNotEmpty() && gameValidCount == 0) {
            val noDataPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#EF4444")
                textSize = 16.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val msg = "No valid game target replies (100% timeout / blocked)"
            val tw = noDataPaint.measureText(msg)
            canvas.drawText(msg, plotLeft + ((plotW - tw) / 2f).coerceAtLeast(0f), plotTop + 26f, noDataPaint)
        }
    }

    private fun drawRoundedCard(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        fillColor: Int,
        borderColor: Int,
        strokeWidth: Float
    ) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, stroke)
    }

    private fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): String {
        return TextUtils.ellipsize(text, paint, maxWidth, TextUtils.TruncateAt.END).toString()
    }

    private fun verdictHexPalette(verdict: GameLagVerdict): Triple<Int, Int, Int> {
        return when (verdict) {
            GameLagVerdict.HEALTHY -> Triple(
                Color.parseColor("#047857"),
                Color.parseColor("#E7F8EF"),
                Color.parseColor("#BEEAD1")
            )
            GameLagVerdict.ROUTER_WIFI_ISSUE -> Triple(
                Color.parseColor("#EA560F"),
                Color.parseColor("#FFF1E8"),
                Color.parseColor("#FFD9BC")
            )
            GameLagVerdict.ISP_UPSTREAM_ISSUE -> Triple(
                Color.parseColor("#EF4444"),
                Color.parseColor("#FDEBEA"),
                Color.parseColor("#F5C2BE")
            )
            GameLagVerdict.GAME_SERVER_ISSUE -> Triple(
                Color.parseColor("#B45309"),
                Color.parseColor("#FFF7E0"),
                Color.parseColor("#F5E1A0")
            )
            GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> Triple(
                Color.parseColor("#7C3AED"),
                Color.parseColor("#F3E8FF"),
                Color.parseColor("#D8B4FE")
            )
            GameLagVerdict.MULTI_CAUSE -> Triple(
                Color.parseColor("#EF4444"),
                Color.parseColor("#FDEBEA"),
                Color.parseColor("#F5C2BE")
            )
        }
    }

    private fun verdictText(verdict: GameLagVerdict, lang: AppLanguage): String {
        return when (verdict) {
            GameLagVerdict.HEALTHY -> Translations.tr("verdictHealthyTitle", lang)
            GameLagVerdict.ROUTER_WIFI_ISSUE -> Translations.tr("verdictRouterTitle", lang)
            GameLagVerdict.ISP_UPSTREAM_ISSUE -> Translations.tr("verdictIspTitle", lang)
            GameLagVerdict.GAME_SERVER_ISSUE -> Translations.tr("verdictGameServerTitle", lang)
            GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> Translations.tr("verdictPhoneTitle", lang)
            GameLagVerdict.MULTI_CAUSE -> Translations.tr("verdictMultiTitle", lang)
        }
    }

    private fun verdictTip(verdict: GameLagVerdict, lang: AppLanguage): String {
        return when (verdict) {
            GameLagVerdict.HEALTHY -> Translations.tr("tipHealthy", lang)
            GameLagVerdict.ROUTER_WIFI_ISSUE -> Translations.tr("tipRouter", lang)
            GameLagVerdict.ISP_UPSTREAM_ISSUE -> Translations.tr("tipIsp", lang)
            GameLagVerdict.GAME_SERVER_ISSUE -> Translations.tr("tipGameServer", lang)
            GameLagVerdict.PHONE_THERMAL_RAM_ISSUE -> Translations.tr("tipPhone", lang)
            GameLagVerdict.MULTI_CAUSE -> Translations.tr("tipMulti", lang)
        }
    }
}
