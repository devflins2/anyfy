package com.example.ui.screens.browse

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.model.Playlist
import com.example.model.Track
import com.example.service.integrations.ytmusic.YtBrowseCategory
import com.example.service.integrations.ytmusic.YtMoodGenreSection
import com.example.ui.components.AlbumCard
import com.example.ui.components.ArtistCard
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassIconButton
import com.example.ui.components.LoadingSkeleton
import com.example.ui.components.PlaylistCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongRow
import com.example.ui.theme.FlinsTheme

data class BrowseShelfUiModel(
    val title: String,
    val subtitle: String = "",
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val playlists: List<Playlist> = emptyList()
)

@Composable
fun BrowseScreen(
    charts: List<BrowseShelfUiModel>,
    moodSections: List<YtMoodGenreSection>,
    selectedCategory: YtBrowseCategory?,
    categoryShelves: List<BrowseShelfUiModel>,
    isLoading: Boolean,
    currentPlayingTrack: Track?,
    likedTrackIds: Set<String>,
    onTrackClick: (Track, List<Track>) -> Unit,
    onLikeToggle: (String) -> Unit,
    onTrackOptionsClick: (Track) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onArtistClick: (Artist) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onSelectCategory: (YtBrowseCategory) -> Unit,
    onClearCategory: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    var activeTab by remember { mutableStateOf("Charts") }

    BackHandler {
        if (selectedCategory != null) onClearCategory() else onBack()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(FlinsTheme.colors.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 180.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    GlassIconButton(
                        onClick = { if (selectedCategory != null) onClearCategory() else onBack() },
                        size = 40.dp,
                        testTag = "browse_back_button"
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = FlinsTheme.colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = if (selectedCategory != null) "MOOD & GENRE" else "EXPLORE",
                            style = FlinsTheme.typography.overline,
                            color = FlinsTheme.colors.textMuted
                        )
                        Text(
                            text = selectedCategory?.title ?: "Charts & Moods",
                            style = FlinsTheme.typography.title,
                            color = FlinsTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                GlassIconButton(onClick = onRefresh, size = 38.dp) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = FlinsTheme.colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (selectedCategory == null) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf("Charts", "Moods & Genres").forEach { tab ->
                        val selected = tab == activeTab
                        Box(
                            modifier = Modifier
                                .testTag("browse_tab_$tab")
                                .height(38.dp)
                                .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                .background(if (selected) Color(0xFF424242) else Color(0xFF1B1B1B))
                                .border(
                                    1.dp,
                                    if (selected) Color(0xFFBDBDBD) else Color(0xFF333333),
                                    RoundedCornerShape(FlinsTheme.radii.pill)
                                )
                                .clickable { activeTab = tab }
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tab,
                                style = FlinsTheme.typography.label.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) Color(0xFFF5F5F5) else FlinsTheme.colors.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }

        if (isLoading) {
            item {
                LoadingSkeleton(itemCount = 6)
            }
        } else if (selectedCategory != null) {
            if (categoryShelves.isEmpty()) {
                item {
                    EmptyState(
                        title = "Nothing loaded for ${selectedCategory.title}",
                        subtitle = "Check your connection and tap refresh to reload this category.",
                        icon = Icons.Default.Explore
                    )
                }
            } else {
                renderBrowseShelves(
                    shelves = categoryShelves,
                    currentPlayingTrack = currentPlayingTrack,
                    likedTrackIds = likedTrackIds,
                    onTrackClick = onTrackClick,
                    onLikeToggle = onLikeToggle,
                    onTrackOptionsClick = onTrackOptionsClick,
                    onAlbumClick = onAlbumClick,
                    onArtistClick = onArtistClick,
                    onPlaylistClick = onPlaylistClick
                )
            }
        } else if (activeTab == "Charts") {
            if (charts.isEmpty()) {
                item {
                    EmptyState(
                        title = "Charts unavailable",
                        subtitle = "Unable to fetch global YouTube Music charts right now.",
                        icon = Icons.Default.GraphicEq
                    )
                }
            } else {
                renderBrowseShelves(
                    shelves = charts,
                    currentPlayingTrack = currentPlayingTrack,
                    likedTrackIds = likedTrackIds,
                    onTrackClick = onTrackClick,
                    onLikeToggle = onLikeToggle,
                    onTrackOptionsClick = onTrackOptionsClick,
                    onAlbumClick = onAlbumClick,
                    onArtistClick = onArtistClick,
                    onPlaylistClick = onPlaylistClick
                )
            }
        } else {
            if (moodSections.isEmpty()) {
                item {
                    EmptyState(
                        title = "Moods & Genres unavailable",
                        subtitle = "Unable to load YouTube Music mood and genre hubs right now.",
                        icon = Icons.Default.Explore
                    )
                }
            } else {
                moodSections.forEach { section ->
                    item(key = "mood_hdr_${section.title}") {
                        SectionHeader(overline = "Curated", title = section.title)
                    }
                    val pairs = section.categories.chunked(2)
                    items(pairs, key = { row -> "mood_row_${row.joinToString("_") { it.title }}" }) { pair ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { cat ->
                                val stripeTint = Color(cat.accentColorLong).let { c ->
                                    if (c.alpha == 0f || (c.red < 0.08f && c.green < 0.08f && c.blue < 0.08f)) {
                                        Color(0xFFBDBDBD)
                                    } else c
                                }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(56.dp)
                                        .testTag("mood_category_${cat.browseId}_${cat.title}")
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFF1D1D1D))
                                        .border(1.dp, Color(0xFF333333), RoundedCornerShape(14.dp))
                                        .clickable { onSelectCategory(cat) }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(4.dp)
                                            .height(26.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(stripeTint)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = cat.title,
                                        style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                                        color = FlinsTheme.colors.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.renderBrowseShelves(
    shelves: List<BrowseShelfUiModel>,
    currentPlayingTrack: Track?,
    likedTrackIds: Set<String>,
    onTrackClick: (Track, List<Track>) -> Unit,
    onLikeToggle: (String) -> Unit,
    onTrackOptionsClick: (Track) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onArtistClick: (Artist) -> Unit,
    onPlaylistClick: (Playlist) -> Unit
) {
    shelves.forEachIndexed { idx, shelf ->
        item(key = "browse_shelf_hdr_${idx}_${shelf.title}") {
            SectionHeader(
                overline = shelf.subtitle.ifBlank { "Charts" },
                title = shelf.title
            )
        }
        if (shelf.tracks.isNotEmpty()) {
            items(shelf.tracks.take(15), key = { tr -> "browse_trk_${idx}_${tr.id}" }) { track ->
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) {
                    SongRow(
                        track = track,
                        onTrackClick = { onTrackClick(track, shelf.tracks) },
                        isCurrentPlaying = track.id == currentPlayingTrack?.id,
                        isLiked = likedTrackIds.contains(track.id),
                        onLikeToggle = { onLikeToggle(track.id) },
                        onMoreClick = { onTrackOptionsClick(track) },
                        onArtistClick = { name ->
                            onArtistClick(
                                Artist(
                                    id = track.artistId.ifBlank { "art_${name.lowercase().replace(" ", "_")}" },
                                    name = name,
                                    artwork = ""
                                )
                            )
                        },
                        onAlbumClick = { albTitle ->
                            val cleanAlbId = track.albumId.takeIf { it.startsWith("MPRE") || it.startsWith("OLAK") }
                                ?: "alb_${(track.album.ifBlank { albTitle }).lowercase().replace(" ", "_")}"
                            onAlbumClick(
                                Album(
                                    id = cleanAlbId,
                                    title = track.album.ifBlank { albTitle },
                                    artist = track.artist,
                                    artistId = track.artistId,
                                    artwork = track.artwork,
                                    bannerArtwork = track.bannerArtwork
                                )
                            )
                        }
                    )
                }
            }
        }
        if (shelf.playlists.isNotEmpty()) {
            item(key = "browse_pl_row_$idx") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(shelf.playlists, key = { "browse_pl_${idx}_${it.id}" }) { pl ->
                        PlaylistCard(playlist = pl, onClick = { onPlaylistClick(pl) })
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
        if (shelf.albums.isNotEmpty()) {
            item(key = "browse_alb_row_$idx") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(shelf.albums, key = { "browse_alb_${idx}_${it.id}" }) { alb ->
                        AlbumCard(album = alb, onClick = { onAlbumClick(alb) })
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
        if (shelf.artists.isNotEmpty()) {
            item(key = "browse_art_row_$idx") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(shelf.artists, key = { "browse_art_${idx}_${it.id}" }) { art ->
                        ArtistCard(artist = art, onClick = { onArtistClick(art) })
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}
