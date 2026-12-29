package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.AppSpacing

@Composable
fun LiveLineChart(
    title: String,
    data: List<Double>,
    unit: String = "ms",
    lineColor: Color = AppColors.primary,
    gradientStartColor: Color = AppColors.primarySoft,
    modifier: Modifier = Modifier,
    secondaryData: List<Double> = emptyList(),
    secondaryLineColor: Color = AppColors.blue,
    primaryLabel: String = "",
    secondaryLabel: String = ""
) {
    val cleanData = if (data.isEmpty()) listOf(0.0, 0.0) else data
    val hasSecondary = secondaryData.size >= 2
    val cleanSecondary = if (hasSecondary) secondaryData else emptyList()
    val isDbm = !hasSecondary && (unit.contains("dBm", ignoreCase = true) || cleanData.any { it < 0 })

    // Dynamic color resolution based on real-time dBm threshold rules
    val dynamicDbmColor = if (isDbm) {
        val latestVal = cleanData.lastOrNull() ?: -60.0
        when {
            latestVal >= -50.0 -> Color(0xFF10B981) // Green (#10B981)
            latestVal >= -65.0 -> Color(0xFFF59E0B) // Amber / Orange (#F59E0B)
            else -> Color(0xFFEF4444)             // Red (#EF4444)
        }
    } else {
        lineColor
    }

    val effectiveColor = if (isDbm) dynamicDbmColor else lineColor

    val animatedLineColor by animateColorAsState(
        targetValue = effectiveColor,
        animationSpec = tween(durationMillis = 300),
        label = "chartColorAnimation"
    )

    val combinedValid = if (hasSecondary) {
        (cleanData + cleanSecondary).filter { it >= 0.0 }.ifEmpty { listOf(0.0) }
    } else {
        cleanData
    }
    val minVal = if (isDbm) -100.0 else (combinedValid.minOrNull() ?: 0.0)
    val maxVal = if (isDbm) -30.0 else (combinedValid.maxOrNull() ?: 100.0).coerceAtLeast(minVal + 10.0)
    val statsSource = if (isDbm) {
        cleanData.filter { it < 0.0 && it > -127.0 }.ifEmpty { cleanData }
    } else {
        cleanData.filter { it >= 0.0 }.ifEmpty { listOf(0.0) }
    }
    val avgVal = statsSource.average()
    val displayMax = statsSource.maxOrNull() ?: 0.0

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AppRadius.md))
            .background(AppColors.surface)
            .border(1.dp, AppColors.border, RoundedCornerShape(AppRadius.md))
            .padding(AppSpacing.md)
    ) {
        if (hasSecondary && (primaryLabel.isNotBlank() || secondaryLabel.isNotBlank())) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (secondaryLabel.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(secondaryLineColor)
                            )
                            Text(
                                text = secondaryLabel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.inkSoft,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    if (primaryLabel.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(animatedLineColor)
                            )
                            Text(
                                text = primaryLabel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.inkSoft,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Avg: ${"%.1f".format(avgVal)} $unit",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.inkSoft,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "Max: ${"%.1f".format(displayMax)} $unit",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.inkMuted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (hasSecondary) 108.dp else 85.dp)
        ) {
            val width = size.width
            val height = size.height
            val padY = 5.dp.toPx()
            val usableH = height - padY * 2f
            val valRange = (maxVal - minVal).toFloat().coerceAtLeast(1f)

            fun mapPoints(series: List<Double>): List<Offset> {
                val count = series.size
                if (count < 2) return emptyList()
                val stepX = width / (count - 1).toFloat()
                return series.mapIndexed { idx, v ->
                    val clamped = if (v < 0.0 && !isDbm) maxVal else v
                    val normalized = if (isDbm) {
                        val clampedDbm = clamped.toFloat().coerceIn(-100f, -30f)
                        ((clampedDbm - (-100f)) / (-30f - (-100f))).coerceIn(0f, 1f)
                    } else {
                        ((clamped.toFloat() - minVal.toFloat()) / valRange).coerceIn(0f, 1f)
                    }
                    Offset(idx * stepX, height - (normalized * usableH) - padY)
                }
            }

            if (hasSecondary) {
                val secPoints = mapPoints(cleanSecondary)
                if (secPoints.size >= 2) {
                    val secPath = Path().apply {
                        moveTo(secPoints.first().x, secPoints.first().y)
                        for (i in 1 until secPoints.size) {
                            val p0 = secPoints[i - 1]
                            val p1 = secPoints[i]
                            val controlX = (p0.x + p1.x) / 2f
                            cubicTo(controlX, p0.y, controlX, p1.y, p1.x, p1.y)
                        }
                    }
                    drawPath(
                        path = secPath,
                        color = secondaryLineColor.copy(alpha = 0.85f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            val points = mapPoints(cleanData)
            if (points.size < 2) return@Canvas

            val linePath = Path()
            val fillPath = Path()

            linePath.moveTo(points.first().x, points.first().y)
            fillPath.moveTo(points.first().x, height)
            fillPath.lineTo(points.first().x, points.first().y)

            for (i in 1 until points.size) {
                val p0 = points[i - 1]
                val p1 = points[i]
                val controlX = (p0.x + p1.x) / 2f
                linePath.cubicTo(controlX, p0.y, controlX, p1.y, p1.x, p1.y)
                fillPath.cubicTo(controlX, p0.y, controlX, p1.y, p1.x, p1.y)
            }

            fillPath.lineTo(points.last().x, height)
            fillPath.close()

            // Fill gradient below primary line
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        animatedLineColor.copy(alpha = 0.24f),
                        animatedLineColor.copy(alpha = 0.02f)
                    )
                )
            )

            // Draw primary line
            drawPath(
                path = linePath,
                color = animatedLineColor,
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )

            // Draw last point dot
            val lastPoint = points.last()
            drawCircle(
                color = Color.White,
                radius = 5.dp.toPx(),
                center = lastPoint
            )
            drawCircle(
                color = animatedLineColor,
                radius = 3.dp.toPx(),
                center = lastPoint
            )
        }
    }
}
