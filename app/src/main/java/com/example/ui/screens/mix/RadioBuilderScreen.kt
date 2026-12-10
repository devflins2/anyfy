package com.example.ui.screens.mix

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import com.example.service.radio.RadioMixMode
import com.example.service.radio.RadioSeedSelection
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongRow
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme

private val RADIO_GENRES = listOf(
    "Chill", "Lo-Fi", "Synthwave", "Indie", "Hip-Hop", "Pop",
    "Ambient", "Electronic", "Acoustic", "Workout", "Focus", "Jazz"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadioBuilderScreen(
    availableTracks: List<Track>,
    availableArtists: List<Artist>,
    availableAlbums: List<Album>,
    builtQueue: List<Track>,
    isBuilding: Boolean,
    errorMessage: String?,
    currentPlayingTrack: Track?,
    likedTrackIds: Set<String>,
    onBuildRadio: (RadioSeedSelection) -> Unit,
    onPlayBuiltRadio: () -> Unit,
    onAddBuiltRadioToQueue: () -> Unit,
    onTrackClick: (Track, List<Track>) -> Unit,
    onLikeToggle: (String) -> Unit,
    onTrackOptionsClick: (Track) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val selectedTrackIds = remember { mutableStateListOf<String>() }
    val selectedArtistIds = remember { mutableStateListOf<String>() }
    val selectedAlbumIds = remember { mutableStateListOf<String>() }
    val selectedGenres = remember { mutableStateListOf<String>() }
    var selectedMode by remember { mutableStateOf(RadioMixMode.BALANCED) }
    var targetSize by remember { mutableStateOf(25) }

    val seedTracks = remember(selectedTrackIds.toList(), availableTracks) {
        availableTracks.filter { selectedTrackIds.contains(it.id) }
    }
    val seedArtists = remember(selectedArtistIds.toList(), availableArtists) {
        availableArtists.filter { selectedArtistIds.contains(it.id) }
    }
    val seedAlbums = remember(selectedAlbumIds.toList(), availableAlbums) {
        availableAlbums.filter { selectedAlbumIds.contains(it.id) }
    }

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
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(onClick = onBack, size = 40.dp, testTag = "radio_builder_back") {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FlinsTheme.colors.textPrimary)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("MULTI-SEED", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                    Text("Radio Builder", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
                }
            }
        }

        // Seed Summary + Launch Action Card
        item {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val totalSeeds = selectedTrackIds.size + selectedArtistIds.size + selectedAlbumIds.size + selectedGenres.size
                    Text(
                        text = if (totalSeeds == 0) "Pick songs, artists, albums, or genres below" else "$totalSeeds seed${if (totalSeeds == 1) "" else "s"} selected • ${selectedMode.label}",
                        style = FlinsTheme.typography.titleMedium,
                        color = FlinsTheme.colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = selectedMode.description,
                        style = FlinsTheme.typography.metadata,
                        color = FlinsTheme.colors.textMuted
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Mix mode selector
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioMixMode.entries.forEach { mode ->
                            val isSel = mode == selectedMode
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(if (isSel) Color(0xFF454545) else Color(0xFF222222))
                                    .border(1.dp, if (isSel) Color(0xFFBDBDBD) else Color(0xFF353535), RoundedCornerShape(FlinsTheme.radii.pill))
                                    .clickable { selectedMode = mode }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(mode.label, style = FlinsTheme.typography.metadata, color = if (isSel) Color(0xFFF0F0F0) else FlinsTheme.colors.textSecondary)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Queue size chips
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Tracks:", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textMuted)
                        listOf(15, 25, 40).forEach { count ->
                            val isSel = targetSize == count
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(if (isSel) Color(0xFF383838) else Color(0xFF1D1D1D))
                                    .clickable { targetSize = count }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("$count", style = FlinsTheme.typography.metadata, color = if (isSel) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassButton(
                            onClick = {
                                if (!isBuilding && totalSeeds > 0) {
                                    onBuildRadio(
                                        RadioSeedSelection(
                                            seedTracks = seedTracks,
                                            seedArtists = seedArtists,
                                            seedAlbums = seedAlbums,
                                            seedGenres = selectedGenres.toList(),
                                            mode = selectedMode,
                                            targetCount = targetSize
                                        )
                                    )
                                }
                            },
                            variant = if (totalSeeds > 0) GlassButtonVariant.PRIMARY else GlassButtonVariant.SECONDARY,
                            testTag = "build_radio_button"
                        ) {
                            if (isBuilding) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = FlinsDarkBg)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Building...", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                            } else {
                                Icon(Icons.Default.Radio, contentDescription = null, tint = FlinsDarkBg, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Generate Radio", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                            }
                        }

                        if (builtQueue.isNotEmpty()) {
                            GlassIconButton(onClick = onPlayBuiltRadio, size = 44.dp, testTag = "play_built_radio") {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Play Radio", tint = Color(0xFFF0F0F0))
                            }
                            GlassIconButton(onClick = onAddBuiltRadioToQueue, size = 44.dp, testTag = "queue_built_radio") {
                                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add Radio to Queue", tint = Color(0xFFE0E0E0))
                            }
                        }
                    }

                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(errorMessage, style = FlinsTheme.typography.metadata, color = com.example.ui.theme.FlinsError)
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Genre Seeds
        item {
            SectionHeader(overline = "Moods & Genres", title = "Vibe Seeds")
            FlowRow(
                modifier = Modifier.padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RADIO_GENRES.forEach { genre ->
                    val selected = selectedGenres.contains(genre)
                    SeedChip(
                        label = genre,
                        selected = selected,
                        onClick = {
                            if (selected) selectedGenres.remove(genre) else selectedGenres.add(genre)
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Artist Seeds
        if (availableArtists.isNotEmpty()) {
            item {
                SectionHeader(overline = "Artists", title = "Artist Seeds")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(availableArtists.take(20), key = { "r_art_${it.id}" }) { artist ->
                        val selected = selectedArtistIds.contains(artist.id)
                        SeedChip(
                            label = artist.name,
                            selected = selected,
                            onClick = {
                                if (selected) selectedArtistIds.remove(artist.id) else selectedArtistIds.add(artist.id)
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        // Album Seeds
        if (availableAlbums.isNotEmpty()) {
            item {
                SectionHeader(overline = "Albums", title = "Album Seeds")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(availableAlbums.take(20), key = { "r_alb_${it.id}" }) { album ->
                        val selected = selectedAlbumIds.contains(album.id)
                        SeedChip(
                            label = album.title,
                            selected = selected,
                            onClick = {
                                if (selected) selectedAlbumIds.remove(album.id) else selectedAlbumIds.add(album.id)
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        // Track Seeds
        if (availableTracks.isNotEmpty()) {
            item {
                SectionHeader(overline = "Songs", title = "Track Seeds")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(availableTracks.take(25), key = { "r_trk_${it.id}" }) { tr ->
                        val selected = selectedTrackIds.contains(tr.id)
                        SeedChip(
                            label = "${tr.title} — ${tr.artist}",
                            selected = selected,
                            onClick = {
                                if (selected) selectedTrackIds.remove(tr.id) else selectedTrackIds.add(tr.id)
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        // Generated Radio Queue
        if (builtQueue.isNotEmpty()) {
            item {
                SectionHeader(overline = "${builtQueue.size} tracks queued", title = "Generated Station")
            }
            items(builtQueue, key = { "built_q_${it.id}" }) { track ->
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) {
                    SongRow(
                        track = track,
                        onTrackClick = { onTrackClick(track, builtQueue) },
                        isCurrentPlaying = track.id == currentPlayingTrack?.id,
                        isLiked = likedTrackIds.contains(track.id),
                        onLikeToggle = { onLikeToggle(track.id) },
                        onMoreClick = { onTrackOptionsClick(track) }
                    )
                }
            }
        } else if (!isBuilding && availableTracks.isEmpty() && availableArtists.isEmpty()) {
            item {
                EmptyState(
                    title = "Seed your radio station",
                    subtitle = "Choose one or more genres above, then tap Generate Radio.",
                    icon = Icons.Default.Radio
                )
            }
        }
    }
}

@Composable
private fun SeedChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
            .background(if (selected) Color(0xFF484848) else Color(0xFF1D1D1D))
            .border(1.dp, if (selected) Color(0xFFF0F0F0) else Color(0xFF333333), RoundedCornerShape(FlinsTheme.radii.pill))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            style = FlinsTheme.typography.label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) Color(0xFFF5F5F5) else FlinsTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
