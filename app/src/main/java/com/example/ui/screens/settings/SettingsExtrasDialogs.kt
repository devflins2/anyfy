package com.example.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.service.diagnostics.PlaybackDiagnosticLogger
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme

@Composable
fun AppLogsViewerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val logsText = remember {
        PlaybackDiagnosticLogger.init(context)
        PlaybackDiagnosticLogger.getExportableLogText()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FlinsDarkBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text("Playback Logs & Diagnostics", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = logsText.ifBlank { "No playback logs captured yet." },
                    style = FlinsTheme.typography.metadata.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = FlinsTheme.colors.textSecondary
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cb?.setPrimaryClip(ClipData.newPlainText("Anyfy Logs", logsText))
                    Toast.makeText(context, "Copied logs", Toast.LENGTH_SHORT).show()
                }) {
                    Text("Copy", color = Color(0xFFBDBDBD), style = FlinsTheme.typography.button)
                }
                TextButton(onClick = {
                    PlaybackDiagnosticLogger.exportDiagnostics(context)
                }) {
                    Text("Share", color = Color(0xFFF0F0F0), style = FlinsTheme.typography.button)
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = FlinsTheme.colors.textMuted, style = FlinsTheme.typography.button)
                }
            }
        }
    )
}

@Composable
fun WhatsNewDialog(onDismiss: () -> Unit) {
    val highlights = remember {
        listOf(
            "10-Band Equalizer & AutoEQ" to "Hardware DynamicsProcessing DSP, 22 presets, AutoEQ headphone curves, Bass Boost, Virtualizer, Reverb & Crossfade.",
            "Analytics, Recap & Wrapped" to "Real playback telemetry, 24h Listening Clock, 5-axis Fingerprint Radar, Monthly Recap, Yearly Wrapped & PNG Receipts.",
            "Replay Mix" to "Authentic history-driven mixes built from your Heavy Rotation, Forgotten Gems, and Deep Cuts.",
            "Enhanced Lyrics & Search" to "Word-synced LRC highlighting, timing offset, offline pinning, Lyric Share Cards, Music Video search & direct YouTube links.",
            "Two-Way Playlist Sync & Utilities" to "Remote playlist item reordering, Return YouTube Dislike stats, SponsorBlock category toggles & cache cleanup."
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FlinsDarkBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text("What's New in v${BuildConfig.VERSION_NAME}", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                highlights.forEach { (title, desc) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFFF0F0F0))
                        Text(desc, style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textSecondary)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it", color = Color(0xFFF0F0F0), style = FlinsTheme.typography.button)
            }
        }
    )
}

@Composable
fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    val entries = remember {
        listOf(
            "SimpMusic v2.7.0 (maxrave-dev)" to "GNU GPL v3.0 — Adapted modules: YouTube Music InnerTube integration, Lyrics, SponsorBlock, RYD, Equalizer presets, Analytics & Wrapped concepts.",
            "NewPipeExtractor / PipePipeExtractor" to "GNU GPL v3.0 — On-device stream extraction & cipher helpers.",
            "youtubedl-android / yt-dlp & QuickJS" to "Unlicense / MIT — On-device audio stream extraction.",
            "LRCLIB & BetterLyrics" to "Public crowdsourced synchronized lyrics APIs.",
            "SponsorBlock & Return YouTube Dislike" to "Crowdsourced segment skipping (GPL/CC) and public vote counts.",
            "AutoEQ (jaakkopasanen)" to "MIT — Reference headphone EQ compensation index.",
            "AndroidX Media3, Room, Compose, Coil & Socket.IO" to "Apache 2.0 / MIT — Media playback, local storage & real-time rooms."
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FlinsDarkBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text("Open Source Licenses & Attributions", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                entries.forEach { (name, license) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFFF0F0F0))
                        Text(license, style = FlinsTheme.typography.metadata, color = FlinsTheme.colors.textSecondary)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color(0xFFF0F0F0), style = FlinsTheme.typography.button)
            }
        }
    )
}
