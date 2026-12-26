package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.localization.AppLanguage
import com.example.localization.Translations
import com.example.model.DnsResolver
import com.example.model.GlobalThresholds
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.AppSpacing
import com.example.ui.theme.getStatusColors

@Composable
fun DnsCheckScreen(
    resolvers: List<DnsResolver>,
    thresholds: GlobalThresholds,
    language: AppLanguage
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = AppSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.sm),
        contentPadding = PaddingValues(top = AppSpacing.sm, bottom = 100.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(top = AppSpacing.xs, bottom = AppSpacing.xs)) {
                Text(
                    text = Translations.tr("dnsResolvers", language),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.ink
                )
                Text(
                    text = "Parallel DoH resolution • 3-point rolling average",
                    fontSize = 11.5.sp,
                    color = AppColors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        items(resolvers, key = { it.id }) { resolver ->
            DnsResolverCard(
                resolver = resolver,
                thresholds = thresholds,
                language = language
            )
        }
    }
}

@Composable
private fun DnsResolverCard(
    resolver: DnsResolver,
    thresholds: GlobalThresholds,
    language: AppLanguage
) {
    val ping = resolver.pingMs
    val hasValidPing = resolver.recentPings.isNotEmpty() && ping > 0.0
    val (statusKey, statusLevel) = when {
        !hasValidPing && resolver.status == "red" -> Pair("unstable", "red")
        !hasValidPing -> Pair("checking", "neutral")
        ping <= thresholds.dnsSmoothMax -> Pair("stable", "green")
        ping <= thresholds.dnsPlayableMax -> Pair("slightlySlow", "yellow")
        else -> Pair("unstable", "red")
    }
    val statusPalette = getStatusColors(statusLevel)
    val statusText = if (statusKey == "checking") {
        if (language == AppLanguage.BN) "পরীক্ষা..." else "Testing..."
    } else {
        Translations.tr(statusKey, language)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 1.5.dp, shape = RoundedCornerShape(AppRadius.md), spotColor = AppColors.ink)
            .border(1.dp, AppColors.border, RoundedCornerShape(AppRadius.md))
            .testTag("dns_resolver_card_${resolver.id}"),
        shape = RoundedCornerShape(AppRadius.md),
        color = AppColors.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DnsLogoBadge(
                    resolver = resolver,
                    modifier = Modifier.size(34.dp)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolver.name,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = resolver.url.removePrefix("https://").substringBefore("?"),
                        fontSize = 10.5.sp,
                        color = AppColors.inkMuted,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(AppRadius.pill))
                            .background(statusPalette.soft)
                            .border(0.8.dp, statusPalette.border, RoundedCornerShape(AppRadius.pill))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(statusPalette.main)
                        )
                        Text(
                            text = statusText,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = statusPalette.main,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = if (hasValidPing) "${"%.1f".format(ping)}" else "—",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = AppColors.ink
                        )
                        if (hasValidPing) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "ms",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.inkMuted,
                                modifier = Modifier.padding(bottom = 1.dp)
                            )
                        }
                    }
                }
            }

            if (resolver.recentPings.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "3x Avg:",
                        fontSize = 9.5.sp,
                        color = AppColors.inkMuted,
                        fontWeight = FontWeight.Medium
                    )
                    resolver.recentPings.takeLast(3).forEach { p ->
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = AppColors.surfaceAlt,
                            border = BorderStroke(0.8.dp, AppColors.border)
                        ) {
                            Text(
                                text = "${"%.1f".format(p)} ms",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.inkSoft,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DnsLogoBadge(
    resolver: DnsResolver,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val fallbackCode = when (resolver.id) {
        "google" -> "G"
        "cloudflare" -> "CF"
        "quad9" -> "Q9"
        "adguard" -> "AG"
        "opendns" -> "OD"
        "controld" -> "CD"
        "cleanbrowsing" -> "CB"
        "alidns" -> "AL"
        else -> resolver.name.take(2).uppercase()
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.surface)
            .border(1.dp, AppColors.border, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (resolver.logoUrl.isNotBlank()) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(resolver.logoUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = "${resolver.name} logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp),
                loading = {
                    DnsMonogramFallback(code = fallbackCode)
                },
                error = {
                    DnsMonogramFallback(code = fallbackCode)
                }
            )
        } else {
            DnsMonogramFallback(code = fallbackCode)
        }
    }
}

@Composable
private fun DnsMonogramFallback(code: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(6.dp))
            .background(AppColors.primarySoft),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = code,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            color = AppColors.primary,
            maxLines = 1
        )
    }
}
