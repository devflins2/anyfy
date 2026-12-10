package com.example.ui.screens.analytics

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.service.analytics.MonthlyRecapReport
import com.example.service.analytics.RankedItemStat
import com.example.service.analytics.RecapHubSummary
import com.example.service.analytics.WrappedReport
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.components.SectionHeader
import com.example.ui.theme.FlinsTheme

@Composable
fun RecapHubScreen(
    summary: RecapHubSummary,
    monthlyRecap: MonthlyRecapReport,
    wrappedReport: WrappedReport,
    onOpenMonthlyRecap: (year: Int, monthZeroBased: Int) -> Unit,
    onOpenWrapped: (year: Int) -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenReplayMix: () -> Unit,
    onTrackClick: (trackId: String) -> Unit,
    onArtistClick: (artistName: String, artistId: String) -> Unit,
    onAlbumClick: (albumTitle: String, artistName: String, albumId: String) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: androidx.compose.ui.unit.Dp = 120.dp
) {
    BackHandler(onBack = onBack)
    val overall = summary.overallReport
    val hasListeningHistory = overall.totalPlays > 0

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FlinsTheme.colors.background)
            .statusBarsPadding()
            .testTag("recap_hub_screen"),
        contentPadding = PaddingValues(bottom = bottomContentPadding)
    ) {
        item(key = "recap_hub_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    GlassIconButton(onClick = onBack, size = 40.dp, testTag = "recap_hub_back") {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color(0xFFF0F0F0),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "LISTENING INSIGHTS",
                            style = FlinsTheme.typography.overline,
                            color = FlinsTheme.colors.textMuted
                        )
                        Text(
                            text = "Recap Hub",
                            style = FlinsTheme.typography.hero,
                            color = FlinsTheme.colors.textPrimary
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconButton(
                        onClick = onOpenReplayMix,
                        size = 40.dp,
                        testTag = "recap_hub_replay_mix"
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Replay Mix",
                            tint = Color(0xFFD0D0D0),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    GlassIconButton(
                        onClick = onOpenAnalytics,
                        size = 40.dp,
                        testTag = "recap_hub_analytics"
                    ) {
                        Icon(
                            imageVector = Icons.Default.BarChart,
                            contentDescription = "Detailed Analytics",
                            tint = Color(0xFFD0D0D0),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Primary Entry Cards: Yearly Recap & Monthly Recap
        item(key = "recap_primary_cards") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Yearly Recap Card
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("recap_hub_yearly_card")
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF2B2B2B), Color(0xFF171717))
                            )
                        )
                        .border(0.8.dp, Color(0xFF3E3E3E), RoundedCornerShape(20.dp))
                        .clickable { onOpenWrapped(wrappedReport.year) }
                        .padding(16.dp)
                ) {
                    Column {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = Color(0xFFF0F0F0),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "${wrappedReport.year} Wrapped",
                            style = FlinsTheme.typography.title,
                            color = Color(0xFFF4F4F4),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (wrappedReport.totalPlays > 0) {
                                "${formatMinutesConcise(wrappedReport.totalMinutes)} • ${wrappedReport.totalPlays} plays"
                            } else {
                                "Tap to open story"
                            },
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Monthly Recap Card
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("recap_hub_monthly_card")
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF242424), Color(0xFF151515))
                            )
                        )
                        .border(0.8.dp, Color(0xFF383838), RoundedCornerShape(20.dp))
                        .clickable { onOpenMonthlyRecap(monthlyRecap.year, monthlyRecap.monthZeroBased) }
                        .padding(16.dp)
                ) {
                    Column {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = null,
                            tint = Color(0xFFE0E0E0),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Monthly Recap",
                            style = FlinsTheme.typography.title,
                            color = Color(0xFFF4F4F4),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (monthlyRecap.totalPlays > 0) {
                                "${monthlyRecap.monthLabel} • ${formatMinutesConcise(monthlyRecap.totalMinutes)}"
                            } else {
                                monthlyRecap.monthLabel
                            },
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }

        if (!hasListeningHistory) {
            item(key = "recap_hub_empty") {
                EmptyState(
                    title = "Your listening story is just getting started",
                    subtitle = "Play songs in Anyfy to unlock real listening statistics, Monthly Recaps, Yearly Wrapped, and your top artists and albums.",
                    icon = Icons.Default.AutoAwesome
                )
            }
        } else {
            // Listening Statistics Overview
            item(key = "recap_stats_overview") {
                SectionHeader(overline = "ALL-TIME TELEMETRY", title = "Listening Statistics")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RecapStatTile(
                            label = "Listening Time",
                            value = formatMinutesConcise(overall.totalMinutes),
                            modifier = Modifier.weight(1f)
                        )
                        RecapStatTile(
                            label = "Total Plays",
                            value = "${overall.totalPlays}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RecapStatTile(
                            label = "Unique Songs",
                            value = "${overall.uniqueSongs}",
                            modifier = Modifier.weight(1f)
                        )
                        RecapStatTile(
                            label = "Artists",
                            value = "${overall.uniqueArtists}",
                            modifier = Modifier.weight(1f)
                        )
                        RecapStatTile(
                            label = "Streak",
                            value = "${overall.currentStreakDays}d",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
            }

            // Previous Monthly Recaps
            if (summary.availableMonths.isNotEmpty()) {
                item(key = "recap_previous_months") {
                    SectionHeader(overline = "ARCHIVE", title = "Monthly Recaps")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(summary.availableMonths, key = { "${it.year}_${it.monthZeroBased}" }) { month ->
                            Column(
                                modifier = Modifier
                                    .width(146.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF1C1C1C))
                                    .border(0.6.dp, Color(0xFF323232), RoundedCornerShape(16.dp))
                                    .clickable { onOpenMonthlyRecap(month.year, month.monthZeroBased) }
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = month.label,
                                    style = FlinsTheme.typography.label,
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = formatMinutesConcise(month.totalMinutes),
                                    style = FlinsTheme.typography.title,
                                    color = Color(0xFFEAEAEA)
                                )
                                Text(
                                    text = "${month.totalPlays} plays",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }

            // Previous Yearly Recaps
            if (summary.availableYears.isNotEmpty()) {
                item(key = "recap_previous_years") {
                    SectionHeader(overline = "YEARLY ARCHIVE", title = "Yearly Recaps")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(summary.availableYears, key = { "yr_${it.year}" }) { yr ->
                            Column(
                                modifier = Modifier
                                    .width(140.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF1C1C1C))
                                    .border(0.6.dp, Color(0xFF323232), RoundedCornerShape(16.dp))
                                    .clickable { onOpenWrapped(yr.year) }
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = "${yr.year}",
                                    style = FlinsTheme.typography.title,
                                    color = Color(0xFFF2F2F2)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = formatMinutesConcise(yr.totalMinutes),
                                    style = FlinsTheme.typography.label,
                                    color = FlinsTheme.colors.textSecondary
                                )
                                Text(
                                    text = "${yr.totalPlays} plays • ${yr.uniqueArtists} artists",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }

            // Listening Trends (Monthly Bars for current Wrapped year)
            if (wrappedReport.monthlyMinutes.any { it.minutes > 0 }) {
                item(key = "recap_listening_trends") {
                    SectionHeader(overline = "${wrappedReport.year} TREND", title = "Listening Trends")
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        shape = RoundedCornerShape(18.dp),
                        backgroundColor = Color(0xFF191919),
                        borderColor = Color(0xFF2D2D2D)
                    ) {
                        val maxMin = wrappedReport.monthlyMinutes.maxOfOrNull { it.minutes }?.coerceAtLeast(1) ?: 1
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            wrappedReport.monthlyMinutes.forEach { bar ->
                                val ratio = (bar.minutes.toFloat() / maxMin.toFloat()).coerceIn(0f, 1f)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .height(64.dp)
                                            .width(10.dp),
                                        contentAlignment = Alignment.BottomCenter
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height((ratio * 60f).dp.coerceAtLeast(if (bar.plays > 0) 4.dp else 2.dp))
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (bar.minutes > 0) Color(0xFFE0E0E0) else Color(0xFF2D2D2D))
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = bar.monthShort.take(1),
                                        style = FlinsTheme.typography.metadata,
                                        color = FlinsTheme.colors.textMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }

            // Top Artists
            if (overall.topArtists.isNotEmpty()) {
                item(key = "recap_top_artists") {
                    SectionHeader(overline = "MOST LISTENED", title = "Top Artists")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(overall.topArtists.take(10), key = { "hub_art_${it.id}_${it.title}" }) { artist ->
                            Column(
                                modifier = Modifier
                                    .width(116.dp)
                                    .clickable { onArtistClick(artist.title, artist.id) },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(92.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF232323)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (artist.artwork.isNotBlank()) {
                                        AsyncImage(
                                            model = artist.artwork,
                                            contentDescription = artist.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Person,
                                            contentDescription = null,
                                            tint = FlinsTheme.colors.textMuted,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = artist.title,
                                    style = FlinsTheme.typography.label,
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${artist.plays} plays",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }

            // Top Songs
            if (overall.topSongs.isNotEmpty()) {
                item(key = "recap_top_songs_header") {
                    SectionHeader(overline = "ON REPEAT", title = "Top Songs")
                }
                itemsIndexed(overall.topSongs.take(10), key = { idx, s -> "hub_song_${idx}_${s.id}" }) { index, song ->
                    RecapRankedRow(
                        rank = index + 1,
                        stat = song,
                        onClick = { onTrackClick(song.id) }
                    )
                }
                item(key = "recap_top_songs_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            // Top Albums
            if (overall.topAlbums.isNotEmpty()) {
                item(key = "recap_top_albums") {
                    SectionHeader(overline = "RECORDS", title = "Top Albums")
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(overall.topAlbums.take(10), key = { "hub_alb_${it.id}_${it.title}" }) { alb ->
                            Column(
                                modifier = Modifier
                                    .width(136.dp)
                                    .clickable { onAlbumClick(alb.title, alb.subtitle, alb.id) }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(136.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFF222222)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (alb.artwork.isNotBlank()) {
                                        AsyncImage(
                                            model = alb.artwork,
                                            contentDescription = alb.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.MusicNote,
                                            contentDescription = null,
                                            tint = FlinsTheme.colors.textMuted,
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = alb.title,
                                    style = FlinsTheme.typography.label,
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${alb.subtitle.ifBlank { "Album" }} • ${alb.plays} plays",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                }
            }

            // Recently Discovered Music
            if (summary.recentlyDiscovered.isNotEmpty()) {
                item(key = "recap_discovered_header") {
                    SectionHeader(overline = "NEW TO YOUR EARS", title = "Recently Discovered")
                }
                items(summary.recentlyDiscovered.take(8), key = { "hub_disc_${it.id}" }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTrackClick(item.id) }
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF222222)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (item.artwork.isNotBlank()) {
                                AsyncImage(
                                    model = item.artwork,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Explore,
                                    contentDescription = null,
                                    tint = FlinsTheme.colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = FlinsTheme.typography.bodyMedium,
                                color = FlinsTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.subtitle,
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${item.plays}x",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecapStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1A1A1A))
            .border(0.6.dp, Color(0xFF2E2E2E), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = label,
            style = FlinsTheme.typography.metadata,
            color = FlinsTheme.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = FlinsTheme.typography.title.copy(fontWeight = FontWeight.SemiBold),
            color = FlinsTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RecapRankedRow(
    rank: Int,
    stat: RankedItemStat,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$rank",
            style = FlinsTheme.typography.label,
            color = FlinsTheme.colors.textMuted,
            modifier = Modifier.width(24.dp)
        )
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF222222)),
            contentAlignment = Alignment.Center
        ) {
            if (stat.artwork.isNotBlank()) {
                AsyncImage(
                    model = stat.artwork,
                    contentDescription = stat.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = FlinsTheme.colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stat.title,
                style = FlinsTheme.typography.bodyMedium,
                color = FlinsTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stat.subtitle,
                style = FlinsTheme.typography.metadata,
                color = FlinsTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "${stat.plays} plays",
            style = FlinsTheme.typography.metadata,
            color = FlinsTheme.colors.textMuted
        )
    }
}

private fun formatMinutesConcise(minutes: Int): String {
    if (minutes < 60) return "${minutes}m"
    val hrs = minutes / 60
    val rem = minutes % 60
    return if (rem == 0) "${hrs}h" else "${hrs}h ${rem}m"
}
