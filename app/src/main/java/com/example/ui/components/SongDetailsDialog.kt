package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.model.Track
import com.example.ui.theme.FlinsCyan
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsError
import com.example.ui.theme.FlinsTheme

@Composable
fun SongDetailsDialog(
    track: Track,
    onDismiss: () -> Unit
) {
    val isAvailable = !track.audioUrl.isNullOrBlank() || !track.id.startsWith("unavail")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(FlinsTheme.radii.sm))
                        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(FlinsTheme.radii.sm))
                ) {
                    AsyncImage(
                        model = track.artwork,
                        contentDescription = track.title,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        contentScale = ContentScale.Crop
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Song Details",
                        style = FlinsTheme.typography.overline,
                        color = Color(0xFFF0F0F0)
                    )
                    Text(
                        text = track.title,
                        style = FlinsTheme.typography.titleMedium,
                        color = FlinsTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DetailRow(label = "Artist", value = track.artist)
                DetailRow(label = "Album", value = track.album)
                DetailRow(label = "Duration", value = track.durationFormatted)
                DetailRow(label = "Genre", value = track.genre)
                if (track.bpm > 0) {
                    DetailRow(label = "BPM", value = "${track.bpm} BPM")
                }
                if (track.energy > 0f) {
                    DetailRow(label = "Energy", value = "${(track.energy * 100).toInt()}%")
                }
                if (track.mood.isNotBlank()) {
                    DetailRow(label = "Mood", value = track.mood)
                }

                // Live Return YouTube Dislike Stats (non-blocking background lookup)
                val rydVotesState = androidx.compose.runtime.remember(track.id) {
                    androidx.compose.runtime.mutableStateOf<com.example.service.sponsorblock.VideoVotes?>(null)
                }
                val rydLoadedState = androidx.compose.runtime.remember(track.id) {
                    androidx.compose.runtime.mutableStateOf(false)
                }
                androidx.compose.runtime.LaunchedEffect(track.id) {
                    if (track.id.startsWith("yt_")) {
                        rydVotesState.value = com.example.service.sponsorblock.ReturnYouTubeDislikeRepository
                            .getInstance()
                            .getVotes(track.id)
                    }
                    rydLoadedState.value = true
                }
                val rydVotes = rydVotesState.value
                if (rydVotes != null) {
                    DetailRow(label = "YouTube Likes", value = formatCount(rydVotes.likes.toLong()))
                    DetailRow(label = "Dislikes (RYD)", value = formatCount(rydVotes.dislikes.toLong()))
                    if (rydVotes.viewCount > 0L) {
                        DetailRow(label = "Views", value = formatCount(rydVotes.viewCount))
                    }
                } else if (rydLoadedState.value && track.id.startsWith("yt_")) {
                    DetailRow(label = "RYD Community", value = "Stats unavailable", valueColor = Color(0xFF888888))
                }

                DetailRow(
                    label = "Status",
                    value = if (isAvailable) "Available for playback" else "Currently unavailable",
                    valueColor = if (isAvailable) Color(0xFFBDBDBD) else Color(0xFF707070)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color(0xFFF0F0F0), style = FlinsTheme.typography.button)
            }
        },
        dismissButton = {
            val context = androidx.compose.ui.platform.LocalContext.current
            TextButton(
                onClick = {
                    com.example.service.diagnostics.PlaybackDiagnosticLogger.exportDiagnostics(context)
                }
            ) {
                Text("Share Diagnostics", color = Color(0xFFBDBDBD), style = FlinsTheme.typography.button)
            }
        },
        containerColor = FlinsDarkBg,
        shape = RoundedCornerShape(24.dp)
    )
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    valueColor: Color = FlinsTheme.colors.textPrimary
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = FlinsTheme.typography.metadata,
            color = FlinsTheme.colors.textMuted
        )
        Text(
            text = value,
            style = FlinsTheme.typography.bodyMedium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatCount(n: Long): String {
    return when {
        n >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.1fB", n / 1_000_000_000.0)
        n >= 1_000_000L -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
        n >= 1_000L -> String.format(java.util.Locale.US, "%.1fK", n / 1_000.0)
        else -> n.toString()
    }
}
