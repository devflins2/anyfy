/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Analytics visualizations (24h clock, 5-axis fingerprint radar) adapted from SimpMusic v2.7.0
 * (AnalyticsCharts.kt) for Anyfy monochrome dark UI.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.ui.screens.analytics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.service.analytics.AnalyticsRange
import com.example.service.analytics.AnalyticsReport
import com.example.service.analytics.FingerprintMetrics
import com.example.service.analytics.RankedItemStat
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.FlinsTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun AnalyticsScreen(
    report: AnalyticsReport,
    selectedRange: AnalyticsRange,
    onRangeChange: (AnalyticsRange) -> Unit,
    onOpenMonthlyRecap: () -> Unit,
    onOpenWrapped: () -> Unit,
    onShareReceipt: () -> Unit,
    onClearOlderThanDays: (Int) -> Unit,
    onClearAllHistory: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var showCleanupDialog by remember { mutableStateOf(false) }

    if (showCleanupDialog) {
        AlertDialog(
            onDismissRequest = { showCleanupDialog = false },
            containerColor = Color(0xFF181818),
            title = { Text("Manage Listening History", color = FlinsTheme.colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Prune older listening events stored on this device. This does not delete playlists or liked songs.",
                        style = FlinsTheme.typography.bodyMedium,
                        color = FlinsTheme.colors.textSecondary
                    )
                    GlassButton(
                        onClick = { onClearOlderThanDays(30); showCleanupDialog = false },
                        variant = GlassButtonVariant.SECONDARY,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Remove events older than 30 days", color = FlinsTheme.colors.textPrimary)
                    }
                    GlassButton(
                        onClick = { onClearOlderThanDays(90); showCleanupDialog = false },
                        variant = GlassButtonVariant.SECONDARY,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Remove events older than 90 days", color = FlinsTheme.colors.textPrimary)
                    }
                    GlassButton(
                        onClick = { onClearAllHistory(); showCleanupDialog = false },
                        variant = GlassButtonVariant.OUTLINE,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Clear all listening analytics", color = com.example.ui.theme.FlinsError)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCleanupDialog = false }) {
                    Text("Close", color = FlinsTheme.colors.textPrimary)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FlinsTheme.colors.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 160.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(onClick = onBack, size = 40.dp, testTag = "analytics_back_button") {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FlinsTheme.colors.textPrimary)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("INSIGHTS", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                        Text("Listening Analytics", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconButton(onClick = onShareReceipt, size = 38.dp, testTag = "analytics_share_receipt") {
                        Icon(Icons.Default.ReceiptLong, contentDescription = "Export Receipt", tint = Color(0xFFE0E0E0), modifier = Modifier.size(18.dp))
                    }
                    GlassIconButton(onClick = { showCleanupDialog = true }, size = 38.dp) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Manage Data", tint = Color(0xFFBDBDBD), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Launch Recap & Wrapped Quick Cards
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassCard(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenMonthlyRecap() },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = Color(0xFFF0F0F0), modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Monthly Recap", style = FlinsTheme.typography.label, color = FlinsTheme.colors.textPrimary)
                            Text("Top mixes by month", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted)
                        }
                    }
                }
                GlassCard(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenWrapped() },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color(0xFFF0F0F0), modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Yearly Wrapped", style = FlinsTheme.typography.label, color = FlinsTheme.colors.textPrimary)
                            Text("Annual highlights", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Time Range Selector
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnalyticsRange.entries.forEach { range ->
                    val selected = range == selectedRange
                    Box(
                        modifier = Modifier
                            .testTag("analytics_range_${range.name}")
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(if (selected) Color(0xFF454545) else Color(0xFF202020))
                            .border(1.dp, if (selected) Color(0xFFBDBDBD) else Color(0xFF383838), RoundedCornerShape(FlinsTheme.radii.pill))
                            .clickable { onRangeChange(range) }
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Text(range.label, style = FlinsTheme.typography.label, color = if (selected) Color(0xFFF0F0F0) else FlinsTheme.colors.textSecondary)
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        if (report.totalPlays == 0) {
            item {
                EmptyState(
                    title = "No listening telemetry yet",
                    subtitle = "Play songs for at least 10 seconds to build your real listening clock, fingerprint, and top charts.",
                    icon = Icons.Default.BarChart
                )
            }
        } else {
            // Summary Metric Cards
            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricCard(
                            label = "LISTENING TIME",
                            value = "${report.totalMinutes} min",
                            deltaPct = report.minutesDeltaPct,
                            modifier = Modifier.weight(1f)
                        )
                        MetricCard(
                            label = "SESSIONS",
                            value = "${report.totalPlays}",
                            deltaPct = report.playsDeltaPct,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricCard(
                            label = "STREAK",
                            value = "${report.currentStreakDays}d (Best ${report.longestStreakDays}d)",
                            deltaPct = null,
                            modifier = Modifier.weight(1f)
                        )
                        MetricCard(
                            label = "COMPLETION",
                            value = "${report.completionRatePct}% • ${report.uniqueArtists} artists",
                            deltaPct = null,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
            }

            // 5-Axis Listening Fingerprint + 24h Clock
            item {
                SectionHeader(overline = "Profile", title = "Listening Fingerprint & Clock")
                Column(modifier = Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                        Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("5-AXIS LISTENING FINGERPRINT", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                            Spacer(modifier = Modifier.height(10.dp))
                            FingerprintRadarCanvas(metrics = report.fingerprint, modifier = Modifier.size(190.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Discovery ${(report.fingerprint.discovery * 100).toInt()}% • Loyalty ${(report.fingerprint.loyalty * 100).toInt()}% • Depth ${(report.fingerprint.depth * 100).toInt()}%",
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textSecondary
                            )
                        }
                    }

                    GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                        Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("24-HOUR LISTENING CLOCK", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                            Spacer(modifier = Modifier.height(10.dp))
                            ListeningClockCanvas(hourlyMinutes = report.hourlyMinutes, modifier = Modifier.size(190.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            val peakLabel = report.peakHour?.let { String.format("%02d:00", it) } ?: "—"
                            Text("Peak hour: $peakLabel", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textSecondary)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            if (report.decades.isNotEmpty()) {
                item {
                    SectionHeader(overline = "Eras", title = "Decade Distribution")
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            report.decades.forEach { d ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(d.label, style = FlinsTheme.typography.label, color = FlinsTheme.colors.textPrimary, modifier = Modifier.width(56.dp))
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFF282828))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(d.fraction.coerceIn(0.05f, 1f))
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color(0xFFBDBDBD))
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text("${d.plays}", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted)
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }

            if (report.topSongs.isNotEmpty()) {
                item { SectionHeader(overline = "Heavy Rotation", title = "Top Songs") }
                itemsIndexed(report.topSongs.take(10), key = { idx, item -> "top_s_${idx}_${item.id}" }) { idx, stat ->
                    RankedStatRow(rank = idx + 1, stat = stat)
                }
            }

            if (report.topArtists.isNotEmpty()) {
                item { Spacer(modifier = Modifier.height(10.dp)); SectionHeader(overline = "Creators", title = "Top Artists") }
                itemsIndexed(report.topArtists.take(10), key = { idx, item -> "top_a_${idx}_${item.id}" }) { idx, stat ->
                    RankedStatRow(rank = idx + 1, stat = stat, isArtist = true)
                }
            }

            if (report.topAlbums.isNotEmpty()) {
                item { Spacer(modifier = Modifier.height(10.dp)); SectionHeader(overline = "Records", title = "Top Albums") }
                itemsIndexed(report.topAlbums.take(8), key = { idx, item -> "top_alb_${idx}_${item.id}" }) { idx, stat ->
                    RankedStatRow(rank = idx + 1, stat = stat)
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    deltaPct: Int?,
    modifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier, shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(label, style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, style = FlinsTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = FlinsTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (deltaPct != null) {
                val sign = if (deltaPct >= 0) "+" else ""
                Text("$sign$deltaPct% vs prior", style = FlinsTheme.typography.metadata, color = Color(0xFFBDBDBD))
            }
        }
    }
}

fun formatMeasuredDuration(minutes: Int, totalSeconds: Int): String {
    return when {
        minutes >= 60 -> "${minutes / 60}h ${minutes % 60}m"
        minutes > 0 -> "${minutes}m"
        totalSeconds > 0 -> "<1m"
        else -> "0m"
    }
}

@Composable
fun RankedStatRow(
    rank: Int,
    stat: RankedItemStat,
    isArtist: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$rank",
            style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.Bold),
            color = FlinsTheme.colors.textMuted,
            modifier = Modifier.width(26.dp)
        )
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(if (isArtist) CircleShape else RoundedCornerShape(10.dp))
                .background(Color(0xFF282828)),
            contentAlignment = Alignment.Center
        ) {
            if (stat.artwork.isNotBlank()) {
                AsyncImage(
                    model = stat.artwork,
                    contentDescription = stat.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    imageVector = if (isArtist) Icons.Default.Person else Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = Color(0xFF8C8C8C),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(stat.title, style = FlinsTheme.typography.body, color = FlinsTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stat.subtitle, style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${stat.plays}x", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
            Text(formatMeasuredDuration(stat.minutes, stat.totalSeconds), style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted)
        }
    }
}

@Composable
private fun FingerprintRadarCanvas(metrics: FingerprintMetrics, modifier: Modifier = Modifier) {
    val values = remember(metrics) {
        listOf(metrics.discovery, metrics.loyalty, metrics.depth, metrics.variety, metrics.cadence)
    }
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * 0.42f
        val axes = 5
        val angleStep = (2f * PI / axes).toFloat()

        // Web rings
        listOf(0.33f, 0.66f, 1.0f).forEach { scale ->
            val path = Path()
            for (i in 0 until axes) {
                val angle = -PI.toFloat() / 2f + i * angleStep
                val px = cx + cos(angle) * radius * scale
                val py = cy + sin(angle) * radius * scale
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            drawPath(path, Color(0xFF333333), style = Stroke(width = 1.5f))
        }

        // Data polygon
        val dataPath = Path()
        for (i in 0 until axes) {
            val angle = -PI.toFloat() / 2f + i * angleStep
            val v = values[i].coerceIn(0.08f, 1f)
            val px = cx + cos(angle) * radius * v
            val py = cy + sin(angle) * radius * v
            if (i == 0) dataPath.moveTo(px, py) else dataPath.lineTo(px, py)
            drawLine(Color(0xFF383838), Offset(cx, cy), Offset(cx + cos(angle) * radius, cy + sin(angle) * radius), strokeWidth = 1f)
        }
        dataPath.close()
        drawPath(dataPath, Color(0x44F0F0F0))
        drawPath(dataPath, Color(0xFFE0E0E0), style = Stroke(width = 2.5f))
    }
}

@Composable
private fun ListeningClockCanvas(hourlyMinutes: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val innerR = size.minDimension * 0.22f
        val maxSpan = size.minDimension * 0.24f
        val maxMin = (hourlyMinutes.maxOrNull() ?: 1f).coerceAtLeast(1f)

        drawCircle(Color(0xFF2E2E2E), radius = innerR, center = Offset(cx, cy), style = Stroke(width = 2f))

        for (h in 0 until 24) {
            val angle = (-PI / 2.0 + h * (2.0 * PI / 24.0)).toFloat()
            val frac = (hourlyMinutes.getOrElse(h) { 0f } / maxMin).coerceIn(0f, 1f)
            val rEnd = innerR + maxSpan * (0.12f + 0.88f * frac)
            val start = Offset(cx + cos(angle) * innerR, cy + sin(angle) * innerR)
            val end = Offset(cx + cos(angle) * rEnd, cy + sin(angle) * rEnd)
            val strokeColor = if (frac > 0.6f) Color(0xFFF0F0F0) else if (frac > 0.2f) Color(0xFFA0A0A0) else Color(0xFF424242)
            drawLine(strokeColor, start, end, strokeWidth = 6f, cap = StrokeCap.Round)
        }
    }
}
