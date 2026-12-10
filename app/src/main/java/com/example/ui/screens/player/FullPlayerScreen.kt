package com.example.ui.screens.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.draw.clipToBounds
import com.example.ui.components.BackdropBlurTransformation
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.Track
import com.example.model.VisualQuality
import com.example.ui.components.EmptyState
import com.example.ui.components.FluidAudioVisualizer
import com.example.ui.components.GlassIconButton
import com.example.ui.components.VisualizerMode
import com.example.ui.glass.LiquidGlassBackground
import com.example.ui.theme.FlinsCyan
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsPink
import com.example.ui.theme.FlinsTheme
import com.example.service.PlayerStatus
import com.example.ui.theme.FlinsWarning
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.example.ui.theme.FlinsViolet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerScreen(
    track: Track,
    isPlaying: Boolean,
    playerStatus: PlayerStatus = PlayerStatus.PLAYING,
    errorMessage: String? = null,
    currentPositionMs: Long,
    durationMs: Long,
    isShuffle: Boolean,
    isRepeat: Boolean,
    repeatMode: com.example.service.RepeatMode = if (isRepeat) com.example.service.RepeatMode.ALL else com.example.service.RepeatMode.OFF,
    isLiked: Boolean,
    bassPulse: Float,
    beatDeformation: Float,
    energyLevel: Float,
    visualQuality: VisualQuality,
    isLyricsMode: Boolean,
    onToggleLyricsMode: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onRetry: () -> Unit = {},
    onSeekTo: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenTrackOptions: () -> Unit,
    onClose: () -> Unit,
    onArtistClick: ((String) -> Unit)? = null,
    albumArtworkProvider: ((String) -> String?)? = null,
    playbackSpeed: Float = 1.0f,
    sleepTimerRemainingSeconds: Int? = null,
    isSleepTimerEndOfSong: Boolean = false,
    onOpenEqualizer: (() -> Unit)? = null,
    onOpenSleepTimer: (() -> Unit)? = null,
    onOpenPlaybackSpeed: (() -> Unit)? = null,
    onOpenAudioOutput: (() -> Unit)? = null,
    onOpenComments: (() -> Unit)? = null,
    onUpdateLyrics: ((String, List<com.example.model.LyricsLine>) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)

    var isSeeking by remember(track.id) { mutableStateOf(false) }
    var seekFraction by remember(track.id) { mutableFloatStateOf(0f) }

    val knownDurationMs = if (durationMs > 0L) durationMs else (track.durationSeconds * 1000L).coerceAtLeast(0L)
    val effectiveDurationMs = knownDurationMs.coerceAtLeast(1000L)
    val actualFraction = if (knownDurationMs > 0L) (currentPositionMs.toFloat() / knownDurationMs).coerceIn(0f, 1f) else 0f
    val displayFraction = if (isSeeking) seekFraction else actualFraction

    // Helper formatter for time
    fun formatTime(ms: Long): String {
        val totalSecs = (ms / 1000).coerceAtLeast(0)
        val mins = totalSecs / 60
        val secs = totalSecs % 60
        return "%d:%02d".format(mins, secs)
    }

    val playerContext = androidx.compose.ui.platform.LocalContext.current
    val isPowerSaveMode = remember(playerContext) {
        runCatching {
            (playerContext.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager)?.isPowerSaveMode == true
        }.getOrDefault(false)
    }
    val effectiveQuality = remember(visualQuality, isPowerSaveMode) {
        when {
            visualQuality == VisualQuality.AUTO && isPowerSaveMode -> VisualQuality.BATTERY_SAVER
            visualQuality == VisualQuality.AUTO -> VisualQuality.BALANCED
            else -> visualQuality
        }
    }
    val backdropDim = when (effectiveQuality) {
        VisualQuality.HIGH -> 120
        VisualQuality.BALANCED, VisualQuality.AUTO -> 96
        VisualQuality.BATTERY_SAVER -> 64
    }
    val backdropBlurRadius = when (effectiveQuality) {
        VisualQuality.HIGH -> 18
        VisualQuality.BALANCED, VisualQuality.AUTO -> 14
        VisualQuality.BATTERY_SAVER -> 6
    }
    val backdropAlpha = when (effectiveQuality) {
        VisualQuality.HIGH -> 0.44f
        VisualQuality.BALANCED, VisualQuality.AUTO -> 0.38f
        VisualQuality.BATTERY_SAVER -> 0.24f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(FlinsDarkBg)
    ) {
        // 1. Monochrome blurred artwork backdrop with controlled crop, aspect preservation, and smooth crossfade
        val backdropCandidates = remember(track.id, track.artwork, track.bannerArtwork) {
            buildList {
                val primaryArt = track.displayArtwork.trim()
                if (primaryArt.startsWith("http", ignoreCase = true)) {
                    add(primaryArt)
                }
                track.resolveBannerHierarchy(albumArtworkProvider).forEach { candidate ->
                    if (candidate.url.startsWith("http", ignoreCase = true) && !contains(candidate.url)) {
                        add(candidate.url)
                    }
                }
            }
        }
        var activeBackdropIndex by remember(track.id) { androidx.compose.runtime.mutableIntStateOf(0) }
        val activeBackdropUrl = backdropCandidates.getOrNull(activeBackdropIndex).orEmpty()

        Crossfade(
            targetState = Triple(track.id, activeBackdropUrl, effectiveQuality),
            animationSpec = tween(durationMillis = if (effectiveQuality == VisualQuality.BATTERY_SAVER) 0 else 420),
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .testTag("player_blurred_backdrop"),
            label = "playerBackdropCrossfade"
        ) { (targetTrackId, targetUrl, targetQuality) ->
            val blurKey = "${targetTrackId}_${targetQuality.name}_$targetUrl"
            if (targetUrl.isNotBlank()) {
                androidx.compose.runtime.key(blurKey) {
                    coil.compose.SubcomposeAsyncImage(
                        model = coil.request.ImageRequest.Builder(playerContext)
                            .data(targetUrl)
                            .memoryCacheKey("bg_blur_${backdropDim}_${backdropBlurRadius}_$targetUrl")
                            .diskCacheKey("bg_blur_${backdropDim}_${backdropBlurRadius}_$targetUrl")
                            .size(backdropDim, backdropDim)
                            .transformations(
                                BackdropBlurTransformation(
                                    targetMaxDim = backdropDim,
                                    blurRadius = backdropBlurRadius,
                                    saturation = 0.20f
                                )
                            )
                            .crossfade(false)
                            .build(),
                        contentDescription = null,
                        alignment = Alignment.Center,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // Slight scale prevents blur edge vignetting while preserving aspect ratio
                                scaleX = 1.15f
                                scaleY = 1.15f
                                alpha = backdropAlpha
                            },
                        onSuccess = {
                            com.example.service.diagnostics.BannerDiagnosticLogger.logBannerLoaded(
                                trackId = targetTrackId,
                                albumId = track.albumId,
                                availableThumbnailCount = backdropCandidates.size,
                                selectedArtworkUrl = targetUrl,
                                success = true,
                                fallbackLevel = "BLURRED_MONOCHROME_BACKDROP"
                            )
                        },
                        onError = { state ->
                            com.example.service.diagnostics.BannerDiagnosticLogger.logBannerLoaded(
                                trackId = targetTrackId,
                                albumId = track.albumId,
                                availableThumbnailCount = backdropCandidates.size,
                                selectedArtworkUrl = targetUrl,
                                success = false,
                                fallbackLevel = "BLURRED_MONOCHROME_BACKDROP",
                                errorMessage = state.result.throwable.message
                            )
                            if (activeBackdropIndex < backdropCandidates.lastIndex) {
                                activeBackdropIndex++
                            }
                        }
                    )
                }
            } else {
                // Missing-artwork monochrome ambient fallback
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF232328), FlinsDarkBg)
                            )
                        )
                )
            }
        }

        // 2. Subtle Liquid Glass reactive aura synchronized with Dynamic Backdrop Quality
        LiquidGlassBackground(
            primaryColorHex = track.paletteColorHex,
            isPlaying = isPlaying,
            bassPulse = bassPulse,
            beatDeformation = beatDeformation,
            energyLevel = energyLevel,
            quality = effectiveQuality,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.45f }
        )

        // 3. Controlled dark monochrome gradient scrim ensuring uniform lighting and high UI contrast
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xB809090B),
                        0.28f to Color(0x70101014),
                        0.60f to Color(0xBA0B0B0D),
                        1.0f to Color(0xF708080A)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Bar: Back, Title, More
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    onClick = onClose,
                    size = 44.dp,
                    testTag = "full_player_collapse"
                ) {
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = "Collapse Player",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "PLAYING FROM ENVIRONMENT",
                        style = FlinsTheme.typography.overline,
                        color = FlinsTheme.colors.textMuted
                    )
                    Text(
                        text = track.album,
                        style = FlinsTheme.typography.titleMedium,
                        color = FlinsTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                GlassIconButton(
                    onClick = onOpenTrackOptions,
                    size = 44.dp,
                    testTag = "full_player_more_options"
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "More Options",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // Center Content: Artwork OR Synchronized Lyrics (Section 23)
            if (isLyricsMode) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val lyricsRepo = remember(context) { com.example.service.lyrics.LyricsRepository.getInstance(context) }
                var offsetMs by remember(track.id) { mutableLongStateOf(lyricsRepo.getLyricsOffsetMs(track.id)) }
                var isPinnedOffline by remember(track.id) { mutableStateOf(lyricsRepo.isOfflinePinned(track.id)) }
                var isShareSelecting by remember(track.id) { mutableStateOf(false) }
                val selectedShareLines = remember(track.id) { mutableStateListOf<Int>() }
                var isLrcEditorOpen by remember(track.id) { mutableStateOf(false) }

                if (isLrcEditorOpen) {
                    var editableLrc by remember(track.id) { mutableStateOf(lyricsRepo.linesToEditableLrc(track.lyrics)) }
                    AlertDialog(
                        onDismissRequest = { isLrcEditorOpen = false },
                        containerColor = Color(0xFF1A1A1A),
                        title = { Text("Edit Lyrics / LRC", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "Use [mm:ss.xx] timestamps for synced lines or plain text.",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted
                                )
                                androidx.compose.material3.OutlinedTextField(
                                    value = editableLrc,
                                    onValueChange = { editableLrc = it },
                                    modifier = Modifier.fillMaxWidth().height(220.dp),
                                    textStyle = FlinsTheme.typography.metadata.copy(color = FlinsTheme.colors.textPrimary)
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val updated = lyricsRepo.saveCustomLrc(track.id, editableLrc)
                                if (updated.isNotEmpty()) onUpdateLyrics?.invoke(track.id, updated)
                                isLrcEditorOpen = false
                            }) {
                                Text("Save", color = Color(0xFFF0F0F0), style = FlinsTheme.typography.button)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { isLrcEditorOpen = false }) {
                                Text("Cancel", color = FlinsTheme.colors.textMuted, style = FlinsTheme.typography.button)
                            }
                        }
                    )
                }

                // Synced / Enhanced Lyrics View
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 8.dp)
                ) {
                    val hasTimedLyrics = remember(track.lyrics) { track.lyrics.any { it.timeMs >= 0L } }
                    val effectivePosMs = com.example.service.lyrics.LyricsRepository.applyLyricsOffset(currentPositionMs, offsetMs)

                    // Top lyric status & share confirmation bar
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                track.lyrics.isEmpty() -> "LYRICS"
                                track.lyrics.any { it.words.isNotEmpty() } -> "WORD-SYNCED LRC"
                                hasTimedLyrics -> "SYNCED LYRICS"
                                else -> "PLAIN LYRICS (UNTIMED)"
                            },
                            style = FlinsTheme.typography.overline,
                            color = FlinsTheme.colors.textMuted
                        )
                        if (isShareSelecting && selectedShareLines.isNotEmpty()) {
                            Text(
                                text = "Export (${selectedShareLines.size}/4)",
                                style = FlinsTheme.typography.label,
                                color = Color(0xFFF0F0F0),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(Color(0xFF383838))
                                    .clickable {
                                        val picked = selectedShareLines.sorted().mapNotNull { track.lyrics.getOrNull(it)?.text }
                                        com.example.ui.screens.lyrics.LyricCardExporter.shareLyricCard(context, track, picked)
                                        isShareSelecting = false
                                        selectedShareLines.clear()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        if (track.lyrics.isEmpty()) {
                            EmptyState(
                                title = "Instrumental Frequency",
                                subtitle = "No lyrics returned from LRCLIB, SimpMusic Lyrics, or BetterLyrics.",
                                icon = Icons.Default.FormatQuote
                            )
                        } else {
                            val listState = rememberLazyListState()
                            val currentLineIndex = remember(effectivePosMs, track.lyrics, hasTimedLyrics) {
                                if (hasTimedLyrics) {
                                    val idx = track.lyrics.indexOfLast { it.timeMs in 0L..effectivePosMs }
                                    if (idx >= 0) idx else 0
                                } else -1
                            }

                            var lastUserScrollTime by remember { mutableLongStateOf(0L) }
                            if (listState.isScrollInProgress) {
                                lastUserScrollTime = System.currentTimeMillis()
                            }

                            LaunchedEffect(currentLineIndex) {
                                if (hasTimedLyrics && currentLineIndex >= 0 && !isShareSelecting) {
                                    if (System.currentTimeMillis() - lastUserScrollTime > 3000L) {
                                        listState.animateScrollToItem((currentLineIndex - 2).coerceAtLeast(0))
                                    }
                                }
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                                contentPadding = PaddingValues(vertical = 28.dp)
                            ) {
                                itemsIndexed(track.lyrics) { index, line ->
                                    val isCurrent = hasTimedLyrics && index == currentLineIndex
                                    val isPickedForShare = selectedShareLines.contains(index)
                                    val annotated = remember(line, isCurrent, effectivePosMs) {
                                        if (isCurrent && line.words.isNotEmpty()) {
                                            val activeWordIdx = com.example.service.lyrics.LyricsRepository.getActiveWordIndex(line, effectivePosMs)
                                            buildAnnotatedString {
                                                line.words.forEachIndexed { wi, w ->
                                                    val reached = wi <= activeWordIdx
                                                    withStyle(
                                                        SpanStyle(
                                                            color = if (reached) Color(0xFFF5F5F5) else Color(0xFF8C8C8C),
                                                            fontWeight = if (reached) FontWeight.Bold else FontWeight.Medium
                                                        )
                                                    ) {
                                                        append(w.text)
                                                    }
                                                    if (wi < line.words.lastIndex) append(" ")
                                                }
                                            }
                                        } else null
                                    }

                                    val lineModifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isPickedForShare) {
                                                Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color(0xFF2D2D2D))
                                            } else Modifier
                                        )
                                        .clickable {
                                            if (isShareSelecting) {
                                                if (isPickedForShare) selectedShareLines.remove(index)
                                                else if (selectedShareLines.size < 4) selectedShareLines.add(index)
                                            } else if (line.timeMs >= 0L) {
                                                onSeekTo((line.timeMs - offsetMs).coerceAtLeast(0L))
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 2.dp)

                                    val style = if (isCurrent) {
                                        FlinsTheme.typography.hero.copy(fontWeight = FontWeight.Bold)
                                    } else {
                                        FlinsTheme.typography.titleMedium
                                    }

                                    if (annotated != null) {
                                        Text(
                                            text = annotated,
                                            style = style,
                                            modifier = lineModifier,
                                            textAlign = TextAlign.Start
                                        )
                                    } else {
                                        Text(
                                            text = line.text,
                                            style = style,
                                            color = if (isCurrent || isPickedForShare) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted.copy(alpha = 0.65f),
                                            modifier = lineModifier,
                                            textAlign = TextAlign.Start
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Compact Lyrics Controls Bar (Offset, Pin Offline, Edit LRC, Share Card)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "-0.5s",
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFC0C0C0),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(Color(0xFF222222))
                                    .clickable { offsetMs = lyricsRepo.setLyricsOffsetMs(track.id, offsetMs - 500L) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                            Text(
                                text = String.format(java.util.Locale.US, "%+.1fs", offsetMs / 1000.0),
                                style = FlinsTheme.typography.metadata,
                                color = if (offsetMs != 0L) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted,
                                modifier = Modifier.clickable { offsetMs = lyricsRepo.setLyricsOffsetMs(track.id, 0L) }
                            )
                            Text(
                                text = "+0.5s",
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFC0C0C0),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(Color(0xFF222222))
                                    .clickable { offsetMs = lyricsRepo.setLyricsOffsetMs(track.id, offsetMs + 500L) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    if (isPinnedOffline) {
                                        lyricsRepo.unpinOfflineLyrics(track.id)
                                        isPinnedOffline = false
                                    } else {
                                        isPinnedOffline = lyricsRepo.pinOfflineLyrics(track.id, track.lyrics)
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPinnedOffline) Icons.Default.DownloadDone else Icons.Default.Download,
                                    contentDescription = "Pin lyrics offline",
                                    tint = if (isPinnedOffline) Color(0xFFF0F0F0) else Color(0xFF888888),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { isLrcEditorOpen = true },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Edit lyrics",
                                    tint = Color(0xFFC0C0C0),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            if (track.lyrics.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        isShareSelecting = !isShareSelecting
                                        selectedShareLines.clear()
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Share lyric card",
                                        tint = if (isShareSelecting) Color(0xFFF0F0F0) else Color(0xFFC0C0C0),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Large Artwork as Primary Visual Anchor (Section 19)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val artworkSize = minOf(300.dp, maxWidth, maxHeight).coerceAtLeast(96.dp)
                    // Pulsating Harmonic Radial Visualizer Aura
                    FluidAudioVisualizer(
                        isPlaying = isPlaying,
                        bassPulse = bassPulse,
                        beatDeformation = beatDeformation,
                        energyLevel = energyLevel,
                        primaryColorHex = track.paletteColorHex,
                        bpm = track.bpm,
                        initialMode = VisualizerMode.RADIAL_AURA,
                        modifier = Modifier.size((artworkSize + 52.dp).coerceAtMost(maxWidth))
                    )

                    val artworkShape = RoundedCornerShape(28.dp)
                    Box(
                        modifier = Modifier
                            .testTag("player_center_artwork")
                            .size(artworkSize)
                            .clip(artworkShape)
                            .background(Color(0xFF202020))
                            .border(
                                width = 1.5.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF454545),
                                        Color(0xFF282828),
                                        Color(0xFF383838)
                                    )
                                ),
                                shape = artworkShape
                            )
                    ) {
                        coil.compose.SubcomposeAsyncImage(
                            model = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                                .data(track.displayArtwork.ifBlank { track.artwork })
                                .crossfade(true)
                                .build(),
                            contentDescription = "${track.title} cover",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            error = {
                                val cleanVid = track.id.removePrefix("yt_").removePrefix("online_").removePrefix("api_").trim()
                                if (cleanVid.length == 11 && !cleanVid.startsWith("PL") && !cleanVid.startsWith("UC")) {
                                    coil.compose.SubcomposeAsyncImage(
                                        model = "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg",
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MusicNote,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.5f),
                                            modifier = Modifier.size(64.dp)
                                        )
                                    }
                                }
                            }
                        )
                        // Subtle specular internal highlight
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.12f),
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.35f)
                                        )
                                    )
                                )
                        )
                    }
                }
            }

            // Bottom Player Section (Song Info, Slider, Controls)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            ) {
                // Song Title, Artist & Like Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = FlinsTheme.typography.hero.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.5).sp
                            ),
                            color = FlinsTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = track.artist,
                            style = FlinsTheme.typography.titleMedium,
                            color = FlinsTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .testTag("full_player_artist_text")
                                .clickable(
                                    enabled = onArtistClick != null,
                                    indication = ripple(bounded = false, radius = 24.dp, color = Color(0x33FFFFFF)),
                                    interactionSource = null,
                                    onClick = { onArtistClick?.invoke(track.artist) }
                                )
                        )
                        when (playerStatus) {
                            PlayerStatus.EXTRACTING -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = Color(0xFFBDBDBD),
                                        strokeWidth = 1.5.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Extracting audio...",
                                        style = FlinsTheme.typography.caption,
                                        color = Color(0xFFBDBDBD)
                                    )
                                }
                            }
                            PlayerStatus.CONNECTING, PlayerStatus.LOADING -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = Color(0xFFBDBDBD),
                                        strokeWidth = 1.5.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Connecting stream...",
                                        style = FlinsTheme.typography.caption,
                                        color = Color(0xFFBDBDBD)
                                    )
                                }
                            }
                            PlayerStatus.BUFFERING -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = Color(0xFFBDBDBD),
                                        strokeWidth = 1.5.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Buffering audio...",
                                        style = FlinsTheme.typography.caption,
                                        color = Color(0xFFBDBDBD)
                                    )
                                }
                            }
                            PlayerStatus.PLAYING -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Playing",
                                    style = FlinsTheme.typography.caption,
                                    color = Color(0xFFBDBDBD)
                                )
                            }
                            PlayerStatus.PAUSED, PlayerStatus.READY -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Paused",
                                    style = FlinsTheme.typography.caption,
                                    color = FlinsTheme.colors.textMuted
                                )
                            }
                            PlayerStatus.RECONNECTING -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = Color(0xFFA0A0A0),
                                        strokeWidth = 1.5.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Reconnecting stream...",
                                        style = FlinsTheme.typography.caption,
                                        color = Color(0xFFA0A0A0)
                                    )
                                }
                            }
                            PlayerStatus.UNAVAILABLE, PlayerStatus.ERROR -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                        .background(Color(0xFF282828))
                                        .clickable(onClick = onRetry)
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Retry",
                                        tint = Color(0xFFD0D0D0),
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = errorMessage ?: "Temporarily unavailable • Tap to retry",
                                        style = FlinsTheme.typography.caption,
                                        color = Color(0xFFD0D0D0)
                                    )
                                }
                            }
                            else -> {}
                        }
                    }

                    // Like Button
                    IconButton(
                        onClick = onToggleLike,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("full_player_like_button")
                    ) {
                        Icon(
                            imageVector = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (isLiked) "Unlike" else "Like",
                            tint = if (isLiked) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Interactive Living Canvas Audio Visualizer (Tap to cycle: Waveform / Bars / Radial)
                FluidAudioVisualizer(
                    isPlaying = isPlaying && playerStatus == PlayerStatus.PLAYING,
                    bassPulse = if (playerStatus == PlayerStatus.PLAYING) bassPulse else 0.05f,
                    beatDeformation = if (playerStatus == PlayerStatus.PLAYING) beatDeformation else 0.02f,
                    energyLevel = if (playerStatus == PlayerStatus.PLAYING) energyLevel else 0.1f,
                    primaryColorHex = track.paletteColorHex,
                    bpm = track.bpm,
                    initialMode = VisualizerMode.WAVE_RIBBON,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .padding(horizontal = 4.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Seekbar Progress Slider (Section 19)
                Slider(
                    value = displayFraction,
                    onValueChange = {
                        isSeeking = true
                        seekFraction = it
                    },
                    onValueChangeFinished = {
                        isSeeking = false
                        onSeekTo((seekFraction * effectiveDurationMs).toLong().coerceIn(0L, effectiveDurationMs))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("player_progress_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFFBDBDBD),
                        activeTrackColor = Color(0xFFBDBDBD),
                        inactiveTrackColor = Color(0xFF383838)
                    )
                )

                // Current time & Total duration labels
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val currentTimeMs = if (isSeeking) (seekFraction * effectiveDurationMs).toLong() else currentPositionMs
                    Text(
                        text = formatTime(currentTimeMs),
                        style = FlinsTheme.typography.metadata,
                        color = FlinsTheme.colors.textSecondary
                    )
                    Text(
                        text = if (knownDurationMs > 0L) formatTime(knownDurationMs) else "--:--",
                        style = FlinsTheme.typography.metadata,
                        color = FlinsTheme.colors.textMuted
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Primary Playback Controls: Shuffle, Previous, Play/Pause (Strongest Hierarchy), Next, Repeat
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Shuffle
                    IconButton(
                        onClick = onToggleShuffle,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (isShuffle) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    // Previous
                    IconButton(
                        onClick = onPrevious,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Previous Track",
                            tint = Color(0xFFC0C0C0),
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    // Play/Pause (STRONGEST HIERARCHY - Section 19)
                    Box(
                        modifier = Modifier
                            .testTag("full_player_play_pause_button")
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFFF0F0F0), Color(0xFFD0D0D0))
                                )
                            )
                            .border(
                                width = 1.5.dp,
                                color = Color(0xFF454545),
                                shape = CircleShape
                            )
                            .clickable(onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center
                    ) {
                        if (playerStatus == PlayerStatus.EXTRACTING ||
                            playerStatus == PlayerStatus.CONNECTING ||
                            playerStatus == PlayerStatus.BUFFERING ||
                            playerStatus == PlayerStatus.LOADING
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                color = Color(0xFF101010),
                                strokeWidth = 3.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying && playerStatus == PlayerStatus.PLAYING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying && playerStatus == PlayerStatus.PLAYING) "Pause" else "Play",
                                tint = Color(0xFF101010),
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }

                    // Next
                    IconButton(
                        onClick = onNext,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Next Track",
                            tint = Color(0xFFC0C0C0),
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    // Repeat (3-state: OFF, ALL, ONE)
                    IconButton(
                        onClick = onToggleRepeat,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = if (repeatMode == com.example.service.RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            contentDescription = "Repeat",
                            tint = if (repeatMode != com.example.service.RepeatMode.OFF) Color(0xFFF0F0F0) else FlinsTheme.colors.textMuted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Bottom Utilities: Lyrics Toggle, Quick DSP/Timer Controls, and Queue
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Lyrics Toggle (Section 23)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(if (isLyricsMode) Color(0xFF454545) else Color(0xFF202020))
                            .border(1.dp, if (isLyricsMode) Color(0xFFBDBDBD) else Color(0xFF383838), RoundedCornerShape(FlinsTheme.radii.pill))
                            .clickable(onClick = onToggleLyricsMode)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.FormatQuote,
                                contentDescription = "Lyrics",
                                tint = if (isLyricsMode) Color(0xFFF0F0F0) else FlinsTheme.colors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Lyrics",
                                style = FlinsTheme.typography.label,
                                color = if (isLyricsMode) Color(0xFFF0F0F0) else FlinsTheme.colors.textPrimary
                            )
                        }
                    }

                    // Center mini utility strip: Speed, Sleep Timer, EQ, Output
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onOpenPlaybackSpeed != null) {
                            Box(
                                modifier = Modifier
                                    .testTag("full_player_speed_button")
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(if (kotlin.math.abs(playbackSpeed - 1.0f) > 0.01f) Color(0xFF383838) else Color(0xFF1A1A1A))
                                    .clickable(onClick = onOpenPlaybackSpeed)
                                    .padding(horizontal = 9.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (kotlin.math.abs(playbackSpeed - 1.0f) > 0.01f) "%.2gx".format(playbackSpeed) else "1x",
                                    style = FlinsTheme.typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (kotlin.math.abs(playbackSpeed - 1.0f) > 0.01f) Color(0xFFF0F0F0) else FlinsTheme.colors.textSecondary
                                )
                            }
                        }
                        if (onOpenSleepTimer != null) {
                            val hasTimer = sleepTimerRemainingSeconds != null || isSleepTimerEndOfSong
                            Box(
                                modifier = Modifier
                                    .testTag("full_player_sleep_timer_button")
                                    .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                    .background(if (hasTimer) Color(0xFF383838) else Color(0xFF1A1A1A))
                                    .clickable(onClick = onOpenSleepTimer)
                                    .padding(horizontal = 8.dp, vertical = 7.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.NightsStay,
                                        contentDescription = "Sleep Timer",
                                        tint = if (hasTimer) Color(0xFFF0F0F0) else FlinsTheme.colors.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    if (hasTimer) {
                                        Spacer(modifier = Modifier.width(3.dp))
                                        val txt = if (isSleepTimerEndOfSong) "End" else "${((sleepTimerRemainingSeconds ?: 0) + 59) / 60}m"
                                        Text(txt, style = FlinsTheme.typography.caption, color = Color(0xFFF0F0F0))
                                    }
                                }
                            }
                        }
                        if (onOpenEqualizer != null) {
                            IconButton(
                                onClick = onOpenEqualizer,
                                modifier = Modifier.size(34.dp).testTag("full_player_eq_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = "Equalizer",
                                    tint = Color(0xFFC0C0C0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (onOpenAudioOutput != null) {
                            IconButton(
                                onClick = onOpenAudioOutput,
                                modifier = Modifier.size(34.dp).testTag("full_player_output_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SpeakerGroup,
                                    contentDescription = "Audio Output",
                                    tint = Color(0xFFC0C0C0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Queue Button (Section 21)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(Color(0xFF202020))
                            .border(1.dp, Color(0xFF383838), RoundedCornerShape(FlinsTheme.radii.pill))
                            .clickable(onClick = onOpenQueue)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = "Queue",
                                tint = Color(0xFFC0C0C0),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Queue",
                                style = FlinsTheme.typography.label,
                                color = FlinsTheme.colors.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}
