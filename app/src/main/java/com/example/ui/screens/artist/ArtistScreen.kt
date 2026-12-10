package com.example.ui.screens.artist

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Verified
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.Track
import com.example.ui.components.AlbumCard
import com.example.ui.components.ArtistCard
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassIconButton
import com.example.ui.components.LoadingSkeleton
import com.example.ui.components.PlaylistCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongRow
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme

@Composable
fun ArtistScreen(
    artist: Artist,
    allTracks: List<Track>,
    allAlbums: List<Album>,
    allArtists: List<Artist>,
    likedTrackIds: Set<String>,
    currentPlayingTrack: Track?,
    onTrackClick: (Track, List<Track>) -> Unit,
    onLikeToggle: (String) -> Unit,
    onTrackOptionsClick: (Track) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onRelatedArtistClick: (Artist) -> Unit,
    onBack: () -> Unit,
    isLoading: Boolean = false,
    isFollowing: Boolean = false,
    onFollowToggle: () -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    onPlaylistClick: (Playlist) -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var showAllPopularSongs by remember(artist.id) { mutableStateOf(false) }
    var expandBio by remember(artist.id) { mutableStateOf(false) }

    val artistTracks = remember(artist, allTracks) {
        val raw = if (artist.tracks.isNotEmpty()) {
            artist.tracks
        } else {
            val mappedById = artist.popularTrackIds.mapNotNull { tid -> allTracks.find { it.id == tid } }
            if (mappedById.isNotEmpty()) {
                mappedById
            } else {
                val hasRealChannelId = artist.id.startsWith("UC") || artist.id.startsWith("FE")
                allTracks.filter { tr ->
                    (hasRealChannelId && tr.artistId == artist.id) ||
                        tr.artist.equals(artist.name, ignoreCase = true)
                }
            }
        }
        raw.distinctBy { it.id }
    }

    val displayedPopularTracks = remember(artistTracks, showAllPopularSongs) {
        if (showAllPopularSongs || artistTracks.size <= 5) artistTracks else artistTracks.take(5)
    }

    val artistAlbums = remember(artist, allAlbums) {
        val raw = if (artist.albums.isNotEmpty()) {
            artist.albums
        } else {
            allAlbums.filter {
                (artist.id.startsWith("UC") && it.artistId == artist.id) ||
                    it.artist.equals(artist.name, ignoreCase = true)
            }
        }
        raw.distinctBy { it.id }
    }

    val artistSingles = remember(artist) {
        artist.singles.distinctBy { it.id }
    }

    val artistFeaturedOn = remember(artist) {
        artist.featuredOn.distinctBy { it.id }
    }

    val artistVideos = remember(artist) {
        artist.videos.distinctBy { it.id }
    }

    // Never fabricate unrelated "Fans Also Like" artists when source has none
    val relatedArtists = remember(artist) {
        artist.similarArtists.filter { it.id != artist.id && it.name.isNotBlank() }.distinctBy { it.id }
    }

    val heroBackdropUrl = remember(artist) {
        artist.bannerArtwork.ifBlank { artist.artwork.ifBlank { artist.displayArtwork } }
    }
    val portraitUrl = remember(artist) {
        artist.displayArtwork.ifBlank { artist.artwork }
    }
    val hasVerifiedSignals = artist.monthlyListeners.isNotBlank() || artistTracks.isNotEmpty() || artistAlbums.isNotEmpty()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("artist_lazy_column")
            .background(FlinsDarkBg)
            .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 140.dp)
    ) {
        // Balanced Hero Header with Backdrop / Portrait & Clean Alignment
        item(key = "artist_hero_header") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(236.dp)
                    .background(Color(0xFF141414))
            ) {
                if (heroBackdropUrl.isNotBlank()) {
                    SubcomposeAsyncImage(
                        model = heroBackdropUrl,
                        contentDescription = artist.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        error = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF1A1A1A)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = Color(0xFF444444),
                                    modifier = Modifier.size(64.dp)
                                )
                            }
                        }
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(Color(0xFF282828), Color(0xFF121212))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = Color(0xFF4A4A4A),
                            modifier = Modifier.size(64.dp)
                        )
                    }
                }

                // Scrim for sharp legibility while eliminating dead vertical whitespace
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0x550E0E0E),
                                    Color(0x99101010),
                                    FlinsDarkBg
                                )
                            )
                        )
                )

                // Back Button
                GlassIconButton(
                    onClick = onBack,
                    size = 42.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp),
                    testTag = "artist_back_button"
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Bottom-aligned Artist Identity Row (Avatar + Typography + Genuine Listener Count)
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (portraitUrl.isNotBlank() && portraitUrl != heroBackdropUrl) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF222222))
                                .border(1.5.dp, Color(0x66FFFFFF), CircleShape)
                        ) {
                            SubcomposeAsyncImage(
                                model = portraitUrl,
                                contentDescription = "${artist.name} avatar",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (hasVerifiedSignals) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(Color(0x55282828))
                                    .border(0.5.dp, Color(0x44FFFFFF), RoundedCornerShape(FlinsTheme.radii.pill))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Verified,
                                    contentDescription = "Verified",
                                    tint = Color(0xFFE0E0E0),
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "ARTIST",
                                    style = FlinsTheme.typography.overline,
                                    color = Color(0xFFE0E0E0)
                                )
                            }
                        }

                        Text(
                            text = artist.name,
                            style = FlinsTheme.typography.display,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (artist.monthlyListeners.isNotBlank()) {
                            Text(
                                text = artist.monthlyListeners,
                                style = FlinsTheme.typography.bodyMedium,
                                color = Color(0xFFC8C8C8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Uniform Actions Row: Play, Shuffle, Follow
        item(key = "artist_actions_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (artistTracks.isNotEmpty()) {
                    GlassButton(
                        onClick = { onTrackClick(artistTracks.first(), artistTracks) },
                        variant = GlassButtonVariant.PRIMARY,
                        modifier = Modifier.height(44.dp),
                        testTag = "artist_play_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = FlinsDarkBg,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Play",
                            style = FlinsTheme.typography.button,
                            color = FlinsDarkBg,
                            maxLines = 1
                        )
                    }

                    GlassIconButton(
                        onClick = {
                            val shuffled = artistTracks.shuffled()
                            onTrackClick(shuffled.first(), shuffled)
                        },
                        size = 44.dp,
                        testTag = "artist_shuffle_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = "Shuffle",
                            tint = Color(0xFFD0D0D0),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                GlassButton(
                    onClick = onFollowToggle,
                    variant = if (isFollowing) GlassButtonVariant.SECONDARY else GlassButtonVariant.OUTLINE,
                    modifier = Modifier.height(44.dp),
                    testTag = "artist_follow_button"
                ) {
                    Text(
                        text = if (isFollowing) "Following" else "Follow",
                        style = FlinsTheme.typography.button,
                        color = if (isFollowing) Color(0xFFF0F0F0) else FlinsTheme.colors.textPrimary,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.weight(1f))
            }
        }

        // Bio snippet (rendered ONLY when real source bio exists)
        if (artist.bio.isNotBlank()) {
            item(key = "artist_bio_section") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x12FFFFFF))
                        .clickable { expandBio = !expandBio }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = artist.bio,
                        style = FlinsTheme.typography.bodyMedium,
                        color = FlinsTheme.colors.textSecondary,
                        maxLines = if (expandBio) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (artist.bio.length > 140) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (expandBio) "Show less" else "Read more",
                            style = FlinsTheme.typography.label,
                            color = Color(0xFFDCDCDC)
                        )
                    }
                }
            }
        }

        // Popular Songs + See All Expansion
        if (artistTracks.isNotEmpty()) {
            item(key = "header_popular_songs") {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(
                        overline = "Catalog",
                        title = "Popular Songs (${artistTracks.size})",
                        modifier = Modifier.weight(1f)
                    )
                    if (artistTracks.size > 5) {
                        Text(
                            text = if (showAllPopularSongs) "Show Less" else "See All",
                            style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xFFE0E0E0),
                            modifier = Modifier
                                .testTag("artist_popular_see_all")
                                .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                .background(Color(0xFF222222))
                                .border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(FlinsTheme.radii.pill))
                                .clickable { showAllPopularSongs = !showAllPopularSongs }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            items(displayedPopularTracks, key = { "art_trk_${it.id}" }) { track ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp)
                ) {
                    SongRow(
                        track = track,
                        onTrackClick = { onTrackClick(track, artistTracks) },
                        isCurrentPlaying = track.id == currentPlayingTrack?.id,
                        isLiked = likedTrackIds.contains(track.id),
                        onLikeToggle = { onLikeToggle(track.id) },
                        onAddToQueueClick = { onAddToQueue(track) },
                        onMoreClick = { onTrackOptionsClick(track) },
                        onArtistClick = null,
                        onAlbumClick = { albumTitle ->
                            val hasRealId = track.albumId.isNotBlank() &&
                                !track.albumId.startsWith("alb_") &&
                                !track.albumId.startsWith("VL", ignoreCase = true) &&
                                !track.albumId.startsWith("PL", ignoreCase = true) &&
                                !track.albumId.startsWith("RD", ignoreCase = true)
                            val matchedAlbum = (artistAlbums + artistSingles + allAlbums).find {
                                (hasRealId && it.id == track.albumId) ||
                                    it.title.equals(albumTitle, ignoreCase = true) ||
                                    it.title.equals(track.album, ignoreCase = true)
                            } ?: if (hasRealId || albumTitle.isNotBlank()) {
                                Album(
                                    id = if (hasRealId) track.albumId else "alb_${(albumTitle.ifBlank { track.album }).lowercase().replace(" ", "_")}",
                                    title = if (track.album.isNotBlank()) track.album else albumTitle,
                                    artist = track.artist,
                                    artistId = track.artistId,
                                    artwork = track.artwork,
                                    bannerArtwork = track.bannerArtwork
                                )
                            } else null
                            if (matchedAlbum != null) {
                                onAlbumClick(matchedAlbum)
                            }
                        }
                    )
                }
            }
        } else if (isLoading) {
            item(key = "header_popular_songs_loading") {
                Spacer(modifier = Modifier.height(10.dp))
                SectionHeader(
                    overline = "Catalog",
                    title = "Popular Songs"
                )
                LoadingSkeleton(
                    itemCount = 4,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        // Albums
        if (artistAlbums.isNotEmpty()) {
            item(key = "header_albums") {
                Spacer(modifier = Modifier.height(18.dp))
                SectionHeader(
                    overline = "Discography",
                    title = if (artistAlbums.size > 1) "Albums (${artistAlbums.size})" else "Albums"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(artistAlbums, key = { "art_alb_${it.id}" }) { album ->
                        AlbumCard(
                            album = album,
                            onClick = { onAlbumClick(album) }
                        )
                    }
                }
            }
        } else if (isLoading) {
            item(key = "header_albums_loading") {
                Spacer(modifier = Modifier.height(18.dp))
                SectionHeader(
                    overline = "Discography",
                    title = "Albums"
                )
                LoadingSkeleton(
                    itemCount = 2,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        // Singles & EPs
        if (artistSingles.isNotEmpty()) {
            item(key = "header_singles") {
                Spacer(modifier = Modifier.height(18.dp))
                SectionHeader(
                    overline = "Releases",
                    title = "Singles & EPs (${artistSingles.size})"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(artistSingles, key = { "art_sng_${it.id}" }) { single ->
                        AlbumCard(
                            album = single,
                            onClick = { onAlbumClick(single) }
                        )
                    }
                }
            }
        }

        // Featured On
        if (artistFeaturedOn.isNotEmpty()) {
            item(key = "header_featured_on") {
                Spacer(modifier = Modifier.height(18.dp))
                SectionHeader(
                    overline = "Playlists",
                    title = "Featured On (${artistFeaturedOn.size})"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(artistFeaturedOn, key = { "art_feat_${it.id}" }) { playlist ->
                        PlaylistCard(
                            playlist = playlist,
                            onClick = { onPlaylistClick(playlist) }
                        )
                    }
                }
            }
        }

        // Music Videos
        if (artistVideos.isNotEmpty()) {
            item(key = "header_videos") {
                Spacer(modifier = Modifier.height(18.dp))
                SectionHeader(
                    overline = "Visuals",
                    title = "Music Videos (${artistVideos.size})"
                )
            }
            items(artistVideos, key = { "art_vid_${it.id}" }) { videoTrack ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp)
                ) {
                    SongRow(
                        track = videoTrack,
                        onTrackClick = { onTrackClick(videoTrack, artistVideos) },
                        isCurrentPlaying = videoTrack.id == currentPlayingTrack?.id,
                        isLiked = likedTrackIds.contains(videoTrack.id),
                        onLikeToggle = { onLikeToggle(videoTrack.id) },
                        onAddToQueueClick = { onAddToQueue(videoTrack) },
                        onMoreClick = { onTrackOptionsClick(videoTrack) },
                        onArtistClick = null,
                        onAlbumClick = null
                    )
                }
            }
        }

        // Fans Also Like (only genuine related artists)
        if (relatedArtists.isNotEmpty()) {
            item(key = "header_related_artists") {
                Spacer(modifier = Modifier.height(18.dp))
                SectionHeader(
                    overline = "Resonant Creators",
                    title = "Fans Also Like"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(relatedArtists, key = { "art_rel_${it.id}" }) { related ->
                        ArtistCard(
                            artist = related,
                            onClick = { onRelatedArtistClick(related) }
                        )
                    }
                }
            }
        }
    }
}
