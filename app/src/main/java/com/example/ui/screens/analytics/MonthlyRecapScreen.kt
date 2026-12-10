/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Dynamic Monthly Recap playlist generation adapted from SimpMusic v2.7.0
 * (LibraryDynamicPlaylistViewModel.kt) for Anyfy.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.ui.screens.analytics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.service.analytics.MonthlyRecapReport
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme

@Composable
fun MonthlyRecapScreen(
    recap: MonthlyRecapReport,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    onSaveAsPlaylist: () -> Unit,
    onBack: () -> Unit,
    onTrackClick: (String) -> Unit = {},
    onArtistClick: (String, String) -> Unit = { _, _ -> },
    onAlbumClick: (String, String, String) -> Unit = { _, _, _ -> },
    onShareRecap: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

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
                    GlassIconButton(onClick = onBack, size = 40.dp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FlinsTheme.colors.textPrimary)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("RECAP", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                        Text("Monthly Recap", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(onClick = onPreviousMonth, size = 36.dp) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous Month", tint = FlinsTheme.colors.textPrimary)
                    }
                    GlassIconButton(onClick = onNextMonth, size = 36.dp) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next Month", tint = FlinsTheme.colors.textPrimary)
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(recap.monthLabel.uppercase(), style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                    Spacer(modifier = Modifier.height(6.dp))
                    val durationHeadline = when {
                        recap.totalMinutes > 0 -> "${recap.totalMinutes} minutes"
                        recap.totalSeconds > 0 -> "<1 minute (${recap.totalSeconds}s)"
                        else -> "0 minutes"
                    }
                    Text(
                        text = "$durationHeadline • ${recap.totalPlays} plays",
                        style = FlinsTheme.typography.title.copy(fontWeight = FontWeight.Bold),
                        color = FlinsTheme.colors.textPrimary
                    )
                    if (recap.deltaMinutesPct != null) {
                        val sign = if (recap.deltaMinutesPct >= 0) "+" else ""
                        Text(
                            text = "$sign${recap.deltaMinutesPct}% compared to prior month",
                            style = FlinsTheme.typography.metadata,
                            color = Color(0xFFBDBDBD)
                        )
                    }
                    if (recap.totalPlays > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${recap.activeDays} active days • ${recap.uniqueTracks} tracks • ${recap.uniqueArtists} artists",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted
                        )
                        Text(
                            text = "Peak day: ${recap.peakDayDateLabel} (${recap.mostActiveDayLabel}) • Peak hour: ${recap.peakHourLabel}",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted
                        )
                        Text(
                            text = "Longest streak: ${recap.longestStreakDays}d • ${recap.newDiscoveriesCount} discoveries • ${recap.replayedTracksCount} replayed",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted
                        )
                    }
                    if (recap.dataStartLabel.isNotBlank() || recap.recordedDateRange.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = recap.recordedDateRange.ifBlank { recap.dataStartLabel },
                            style = FlinsTheme.typography.metadata,
                            color = Color(0xFF8C8C8C)
                        )
                    }
                    if (recap.dailyMinutes.any { it.totalSeconds > 0 }) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("DAILY LISTENING RHYTHM", style = FlinsTheme.typography.overline, color = Color(0xFF9E9E9E))
                        Spacer(modifier = Modifier.height(6.dp))
                        val maxDaySec = recap.dailyMinutes.maxOfOrNull { it.totalSeconds }?.coerceAtLeast(1) ?: 1
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(58.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            recap.dailyMinutes.forEach { d ->
                                val frac = if (d.totalSeconds > 0) (d.totalSeconds.toFloat() / maxDaySec).coerceIn(0.14f, 1f) else 0.06f
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height((48f * frac).dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(if (d.totalSeconds > 0) Color(0xFFE0E0E0) else Color(0xFF282828))
                                )
                            }
                        }
                    }
                    if (recap.topTracks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlassButton(onClick = onPlayAll, variant = GlassButtonVariant.PRIMARY) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = FlinsDarkBg, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Play", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                            }
                            GlassIconButton(onClick = onShuffleAll, size = 44.dp) {
                                Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = Color(0xFFE0E0E0))
                            }
                            GlassIconButton(onClick = onSaveAsPlaylist, size = 44.dp) {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Save as Playlist", tint = Color(0xFFE0E0E0))
                            }
                            GlassIconButton(onClick = onShareRecap, size = 44.dp) {
                                Icon(Icons.Default.Share, contentDescription = "Share Recap", tint = Color(0xFFE0E0E0))
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        if (recap.topTracks.isEmpty()) {
            item {
                val emptySub = if (recap.recordedDateRange.isNotBlank()) {
                    "No genuine listening activity recorded in Anyfy for ${recap.monthLabel}. ${recap.recordedDateRange}."
                } else {
                    "No genuine listening activity recorded in Anyfy for ${recap.monthLabel} yet. Play tracks for at least 10 seconds to build your real recap."
                }
                EmptyState(
                    title = "Your listening story is just getting started.",
                    subtitle = emptySub,
                    icon = Icons.Default.CalendarMonth
                )
            }
        } else {
            item { SectionHeader(overline = "Most Played", title = "Top Tracks") }
            itemsIndexed(recap.topTracks, key = { idx, it -> "recap_trk_${idx}_${it.id}" }) { idx, stat ->
                RankedStatRow(rank = idx + 1, stat = stat, onClick = { onTrackClick(stat.id) })
            }
            if (recap.topArtists.isNotEmpty()) {
                item { Spacer(modifier = Modifier.height(10.dp)); SectionHeader(overline = "Spotlight", title = "Top Artists") }
                itemsIndexed(recap.topArtists, key = { idx, it -> "recap_art_${idx}_${it.id}" }) { idx, stat ->
                    RankedStatRow(rank = idx + 1, stat = stat, isArtist = true, onClick = { onArtistClick(stat.title, stat.id) })
                }
            }
            if (recap.topAlbums.isNotEmpty()) {
                item { Spacer(modifier = Modifier.height(10.dp)); SectionHeader(overline = "Records", title = "Top Albums") }
                itemsIndexed(recap.topAlbums, key = { idx, it -> "recap_alb_${idx}_${it.id}" }) { idx, stat ->
                    RankedStatRow(rank = idx + 1, stat = stat, onClick = { onAlbumClick(stat.title, stat.subtitle, stat.id) })
                }
            }
        }

        if (recap.ytHistoryTracks.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(14.dp))
                SectionHeader(
                    overline = "Imported Reference • Unmeasured Durations",
                    title = "YouTube Music History"
                )
            }
            itemsIndexed(recap.ytHistoryTracks.take(15), key = { idx, tr -> "yt_hist_${idx}_${tr.id}" }) { _, tr ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onTrackClick(tr.id) }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF282828)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (tr.displayArtwork.isNotBlank()) {
                            AsyncImage(
                                model = tr.displayArtwork,
                                contentDescription = tr.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color(0xFF8C8C8C), modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr.title, style = FlinsTheme.typography.body, color = FlinsTheme.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tr.artist.ifBlank { "YouTube Music" }, style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("YTM", style = FlinsTheme.typography.label, color = Color(0xFF9E9E9E))
                }
            }
        }
    }
}
