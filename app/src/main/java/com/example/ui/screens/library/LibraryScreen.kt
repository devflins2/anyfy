package com.example.ui.screens.library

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import coil.compose.AsyncImage
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.PlaylistSourceType
import com.example.model.Track
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassIconButton
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsError
import com.example.ui.theme.FlinsTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    likedTrackIds: Set<String>,
    allTracks: List<Track>,
    playlists: List<Playlist>,
    albums: List<Album>,
    artists: List<Artist>,
    recentlyPlayed: List<Track>,
    currentPlayingTrack: Track?,
    onTrackClick: (Track, List<Track>) -> Unit,
    onLikeToggle: (String) -> Unit,
    onTrackOptionsClick: (Track) -> Unit,
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onCreatePlaylistClick: () -> Unit,
    onImportPlaylistClick: () -> Unit = {},
    onDeletePlaylist: (String) -> Unit,
    onSignOut: () -> Unit = {},
    onOpenSettingsClick: () -> Unit = {},
    onOpenSearchClick: () -> Unit = {},
    onOpenLikedSongs: () -> Unit = {},
    onOpenRecapHub: () -> Unit = {},
    likedTracksOrdered: List<Track> = emptyList(),
    preferredCategory: String? = null,
    isSyncingLibrary: Boolean = false,
    syncErrorMessage: String? = null,
    isYtAuthenticated: Boolean = false,
    onRefreshLibrarySync: () -> Unit = {},
    bottomContentPadding: androidx.compose.ui.unit.Dp = 140.dp,
    modifier: Modifier = Modifier
) {
    val libraryTabs = listOf("Playlists", "Albums", "Artists")
    var selectedCategory by remember {
        mutableStateOf(
            when (preferredCategory) {
                "Albums", "Artists", "Playlists" -> preferredCategory
                else -> "Playlists"
            }
        )
    }
    LaunchedEffect(preferredCategory) {
        if (preferredCategory in libraryTabs) {
            selectedCategory = preferredCategory!!
        }
    }

    val sortOptions = listOf("Recently Added", "A–Z", "Most Played")
    var sortOrder by remember { mutableStateOf("Recently Added") }
    var showAddMenuSheet by remember { mutableStateOf(false) }
    var playlistToDelete by remember { mutableStateOf<Playlist?>(null) }

    val likedTracks = remember(likedTracksOrdered, likedTrackIds, allTracks) {
        if (likedTracksOrdered.isNotEmpty() || likedTrackIds.isEmpty()) {
            likedTracksOrdered
        } else {
            val lookup = allTracks.associateBy { it.id }
            likedTrackIds.mapNotNull { lookup[it] }
        }
    }

    val recentlyPlayedIds = remember(recentlyPlayed) {
        recentlyPlayed.mapIndexed { idx, t -> t.id to idx }.toMap()
    }

    val sortedPlaylists = remember(playlists, sortOrder, recentlyPlayedIds) {
        when (sortOrder) {
            "A–Z" -> playlists.sortedBy { it.name.lowercase() }
            "Most Played" -> playlists.sortedWith(
                compareByDescending<Playlist> { pl ->
                    pl.trackIds.count { it in recentlyPlayedIds }
                }.thenByDescending { it.trackIds.size }
            )
            else -> playlists.sortedByDescending { it.createdAt }
        }
    }

    val sortedAlbums = remember(albums, sortOrder, recentlyPlayedIds) {
        when (sortOrder) {
            "A–Z" -> albums.sortedBy { it.title.lowercase() }
            "Most Played" -> albums.sortedByDescending { alb ->
                alb.tracks.count { it.id in recentlyPlayedIds }
            }
            else -> albums
        }
    }

    val sortedArtists = remember(artists, sortOrder, recentlyPlayed) {
        when (sortOrder) {
            "A–Z" -> artists.sortedBy { it.name.lowercase() }
            "Most Played" -> artists.sortedByDescending { art ->
                recentlyPlayed.count { it.artistId == art.id || it.artist.equals(art.name, ignoreCase = true) }
            }
            else -> artists
        }
    }

    if (playlistToDelete != null) {
        val target = playlistToDelete!!
        AlertDialog(
            onDismissRequest = { playlistToDelete = null },
            title = { Text("Delete Playlist?", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary) },
            text = { Text("Are you sure you want to remove '${target.name}'? This action cannot be undone.", style = FlinsTheme.typography.bodyMedium, color = FlinsTheme.colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onDeletePlaylist(target.id)
                    playlistToDelete = null
                }) {
                    Text("Delete", color = FlinsError, style = FlinsTheme.typography.button)
                }
            },
            dismissButton = {
                TextButton(onClick = { playlistToDelete = null }) {
                    Text("Cancel", color = FlinsTheme.colors.textSecondary, style = FlinsTheme.typography.button)
                }
            },
            containerColor = FlinsDarkBg,
            shape = RoundedCornerShape(24.dp)
        )
    }

    if (showAddMenuSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAddMenuSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF161616)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Add to Library",
                    style = FlinsTheme.typography.title,
                    color = FlinsTheme.colors.textPrimary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_create_playlist_option")
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF202020))
                        .clickable {
                            showAddMenuSheet = false
                            onCreatePlaylistClick()
                        }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Color(0xFFF0F0F0), modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text("Create Playlist", style = FlinsTheme.typography.bodyMedium, color = FlinsTheme.colors.textPrimary)
                        Text("Build a new playlist from scratch", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textSecondary)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_import_playlist_option")
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF202020))
                        .clickable {
                            showAddMenuSheet = false
                            onImportPlaylistClick()
                        }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Color(0xFFF0F0F0), modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text("Import Playlist", style = FlinsTheme.typography.bodyMedium, color = FlinsTheme.colors.textPrimary)
                        Text("Import from Spotify or YouTube Music", style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textSecondary)
                    }
                }
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("library_scroll_list"),
        contentPadding = PaddingValues(bottom = bottomContentPadding)
    ) {
        // Compact Spotify-inspired Header: Library Title + Search + Add (+) + Settings
        item(key = "library_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Your Library",
                    style = FlinsTheme.typography.hero,
                    color = FlinsTheme.colors.textPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconButton(
                        onClick = onOpenSearchClick,
                        size = 40.dp,
                        testTag = "library_search_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = Color(0xFFE0E0E0),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    GlassIconButton(
                        onClick = { showAddMenuSheet = true },
                        size = 40.dp,
                        testTag = "library_add_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Create or import playlist",
                            tint = Color(0xFFE0E0E0),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    GlassIconButton(
                        onClick = onOpenSettingsClick,
                        size = 40.dp,
                        testTag = "library_settings_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = Color(0xFFC0C0C0),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        // Dedicated Compact Recap Entry near the top of Library
        item(key = "library_recap_entry") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .testTag("library_open_recap_hub")
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0xFF242424), Color(0xFF181818))
                        )
                    )
                    .border(0.7.dp, Color(0xFF343434), RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenRecapHub)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF323232)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = Color(0xFFF0F0F0),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Recap",
                        style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FlinsTheme.colors.textPrimary
                    )
                    Text(
                        text = "Monthly & Yearly listening highlights",
                        style = FlinsTheme.typography.metadata,
                        color = FlinsTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "Open Recap Hub",
                    tint = FlinsTheme.colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Category Filter Chips: Playlists, Albums, Artists
        item(key = "library_category_chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(libraryTabs, key = { it }) { tab ->
                    val isSelected = tab == selectedCategory
                    Box(
                        modifier = Modifier
                            .testTag("library_tab_${tab.lowercase()}")
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(if (isSelected) Color(0xFFEAEAEA) else Color(0xFF202020))
                            .clickable { selectedCategory = tab }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = tab,
                            style = FlinsTheme.typography.label,
                            color = if (isSelected) Color(0xFF121212) else FlinsTheme.colors.textSecondary
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Compact Sort & Sync Bar
        item(key = "library_sort_and_sync") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item(key = "sort_icon") {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = "Sort",
                            tint = FlinsTheme.colors.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    items(sortOptions, key = { it }) { opt ->
                        val selected = sortOrder == opt
                        Box(
                            modifier = Modifier
                                .testTag("library_sort_${opt.lowercase().replace(" ", "_")}")
                                .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                .background(if (selected) Color(0xFF363636) else Color(0xFF1A1A1A))
                                .clickable { sortOrder = opt }
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = opt,
                                style = FlinsTheme.typography.metadata,
                                color = if (selected) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted
                            )
                        }
                    }
                }

                if (isSyncingLibrary) {
                    Spacer(modifier = Modifier.width(8.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color(0xFFE0E0E0),
                        strokeWidth = 2.dp
                    )
                } else if (isYtAuthenticated) {
                    Spacer(modifier = Modifier.width(8.dp))
                    GlassIconButton(
                        onClick = onRefreshLibrarySync,
                        size = 32.dp,
                        testTag = "library_refresh_sync_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Sync YouTube Music library",
                            tint = Color(0xFFD0D0D0),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (!syncErrorMessage.isNullOrBlank()) {
                Text(
                    text = syncErrorMessage,
                    style = FlinsTheme.typography.metadata,
                    color = FlinsError,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Collection Content
        when (selectedCategory) {
            "Playlists" -> {
                // Dedicated Liked Songs Playlist Row
                item(key = "library_liked_songs_row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("library_liked_songs_row")
                            .clickable(onClick = onOpenLikedSongs)
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(Color(0xFF525252), Color(0xFF282828))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = "Liked Songs",
                                tint = Color(0xFFF4F4F4),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Liked Songs",
                                style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FlinsTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isYtAuthenticated) {
                                    "Playlist • ${likedTracks.size} songs • YouTube Music"
                                } else {
                                    "Playlist • ${likedTracks.size} songs"
                                },
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (sortedPlaylists.isEmpty()) {
                    item(key = "playlists_empty_hint") {
                        EmptyState(
                            title = "No playlists yet",
                            subtitle = "Tap + to create a playlist or import from Spotify & YouTube Music.",
                            icon = Icons.Default.MusicNote,
                            actionButtonText = "Create Playlist",
                            onActionClick = onCreatePlaylistClick
                        )
                    }
                } else {
                    items(sortedPlaylists, key = { "lib_pl_${it.id}" }) { pl ->
                        val trackCount = maxOf(pl.trackIds.size, pl.trackCount)
                        val ownerOrSub = pl.subtitle.ifBlank { pl.ownerName }
                        val sourceLabel = when (pl.sourceType) {
                            PlaylistSourceType.IMPORTED -> "Imported"
                            PlaylistSourceType.LIKED_SONGS -> "YouTube Music"
                            PlaylistSourceType.SAVED_PUBLIC, PlaylistSourceType.PUBLIC_UNSAVED -> ownerOrSub.ifBlank { "YouTube Music" }
                            else -> ownerOrSub.ifBlank { "Playlist" }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("library_playlist_row_${pl.id}")
                                .clickable { onPlaylistClick(pl) }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF222222)),
                                contentAlignment = Alignment.Center
                            ) {
                                val artUrl = pl.artwork
                                if (artUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = artUrl,
                                        contentDescription = pl.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = FlinsTheme.colors.textMuted,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pl.name,
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "$sourceLabel • $trackCount ${if (trackCount == 1) "song" else "songs"}",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            "Albums" -> {
                if (sortedAlbums.isEmpty()) {
                    item(key = "albums_empty") {
                        EmptyState(
                            title = "No saved albums",
                            subtitle = "Save albums from Search or Home to build your album shelf.",
                            icon = Icons.Default.Album
                        )
                    }
                } else {
                    items(sortedAlbums, key = { "lib_alb_${it.id}" }) { alb ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onAlbumClick(alb) }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(10.dp))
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
                                        imageVector = Icons.Default.Album,
                                        contentDescription = null,
                                        tint = FlinsTheme.colors.textMuted,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = alb.title,
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Album • ${alb.artist}",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            "Artists" -> {
                if (sortedArtists.isEmpty()) {
                    item(key = "artists_empty") {
                        EmptyState(
                            title = "No followed artists",
                            subtitle = "Follow artists to see them listed here.",
                            icon = Icons.Default.Person
                        )
                    }
                } else {
                    items(sortedArtists, key = { "lib_art_${it.id}" }) { art ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onArtistClick(art) }
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF222222)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (art.artwork.isNotBlank()) {
                                    AsyncImage(
                                        model = art.artwork,
                                        contentDescription = art.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = FlinsTheme.colors.textMuted,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = art.name,
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Artist",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
