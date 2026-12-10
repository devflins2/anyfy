package com.example.ui.screens.mix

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.Track
import com.example.service.mix.ReplayMixResult
import com.example.service.mix.ReplayMixVariant
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongRow
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme

@Composable
fun ReplayMixScreen(
    mix: ReplayMixResult,
    selectedVariant: ReplayMixVariant,
    isRefreshing: Boolean,
    currentPlayingTrack: Track?,
    likedTrackIds: Set<String>,
    onSelectVariant: (ReplayMixVariant) -> Unit,
    onRefresh: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    onAddMixToQueue: () -> Unit,
    onTrackClick: (Track, List<Track>) -> Unit,
    onLikeToggle: (String) -> Unit,
    onTrackOptionsClick: (Track) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FlinsTheme.colors.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 170.dp)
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
                    GlassIconButton(onClick = onBack, size = 40.dp, testTag = "replay_mix_back") {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FlinsTheme.colors.textPrimary)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("PERSONALIZED", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                        Text(selectedVariant.label, style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
                    }
                }
                GlassIconButton(onClick = onRefresh, size = 38.dp, testTag = "replay_mix_refresh") {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(0xFFE0E0E0))
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Mix", tint = Color(0xFFE0E0E0), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Variant Selector Pills
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReplayMixVariant.entries.forEach { variant ->
                    val isSel = variant == selectedVariant
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(if (isSel) Color(0xFF454545) else Color(0xFF202020))
                            .border(1.dp, if (isSel) Color(0xFFBDBDBD) else Color(0xFF353535), RoundedCornerShape(FlinsTheme.radii.pill))
                            .clickable { onSelectVariant(variant) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(variant.label, style = FlinsTheme.typography.label, color = if (isSel) Color(0xFFF0F0F0) else FlinsTheme.colors.textSecondary)
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        item {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(selectedVariant.subtitle, style = FlinsTheme.typography.bodyMedium, color = FlinsTheme.colors.textSecondary)
                    if (mix.topArtistsSummary.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Featuring ${mix.topArtistsSummary.joinToString(", ")}",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted
                        )
                    }
                    if (mix.tracks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlassButton(onClick = onPlayAll, variant = GlassButtonVariant.PRIMARY, testTag = "replay_mix_play") {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = FlinsDarkBg, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Play Mix", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                            }
                            GlassIconButton(onClick = onShuffleAll, size = 44.dp) {
                                Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = Color(0xFFE0E0E0))
                            }
                            GlassIconButton(onClick = onAddMixToQueue, size = 44.dp, testTag = "replay_mix_queue") {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add Mix to Queue", tint = Color(0xFFE0E0E0))
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        if (mix.tracks.isEmpty()) {
            item {
                EmptyState(
                    title = "Listening history needed",
                    subtitle = "Play songs for 10+ seconds or like tracks to generate your authentic Replay Mix.",
                    icon = Icons.Default.GraphicEq
                )
            }
        } else {
            item {
                SectionHeader(overline = "${mix.tracks.size} tracks • ${mix.basedOnEventsCount} logged sessions", title = "Mix Queue")
            }
            items(mix.tracks, key = { "replay_${selectedVariant.name}_${it.id}" }) { track ->
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) {
                    SongRow(
                        track = track,
                        onTrackClick = { onTrackClick(track, mix.tracks) },
                        isCurrentPlaying = track.id == currentPlayingTrack?.id,
                        isLiked = likedTrackIds.contains(track.id),
                        onLikeToggle = { onLikeToggle(track.id) },
                        onMoreClick = { onTrackOptionsClick(track) }
                    )
                }
            }
        }
    }
}
