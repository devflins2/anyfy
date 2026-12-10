package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.unit.sp
import com.example.service.audio.AudioOutputDevice
import com.example.service.audio.AudioOutputRouteCategory
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsError
import com.example.ui.theme.FlinsTheme
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepTimerBottomSheet(
    remainingSeconds: Int?,
    isEndOfSong: Boolean,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfSong: () -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val presets = listOf(5, 10, 15, 30, 45, 60)
    var customMinutes by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = FlinsDarkBg.copy(alpha = 0.97f),
        contentColor = FlinsTheme.colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.NightsStay,
                    contentDescription = null,
                    tint = Color(0xFFBDBDBD),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text("SLEEP TIMER", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                    Text("Auto-Pause Playback", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
                }
            }

            if (remainingSeconds != null || isEndOfSong) {
                val label = if (isEndOfSong) {
                    "Active: Stopping at end of current track"
                } else {
                    val m = (remainingSeconds ?: 0) / 60
                    val s = (remainingSeconds ?: 0) % 60
                    "Active: %d:%02d remaining (with 10s smooth fade-out)".format(m, s)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF282828))
                        .border(1.dp, Color(0xFF484848), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(label, style = FlinsTheme.typography.caption, color = Color(0xFFF0F0F0), modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        onCancelTimer()
                        onDismiss()
                    }) {
                        Text("Turn Off", color = FlinsError, style = FlinsTheme.typography.button)
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                presets.forEach { mins ->
                    Box(
                        modifier = Modifier
                            .testTag("sleep_preset_$mins")
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(Color(0xFF202020))
                            .border(1.dp, Color(0xFF383838), RoundedCornerShape(FlinsTheme.radii.pill))
                            .clickable {
                                onSelectMinutes(mins)
                                onDismiss()
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text("$mins min", style = FlinsTheme.typography.label, color = Color(0xFFF0F0F0))
                    }
                }
                Box(
                    modifier = Modifier
                        .testTag("sleep_preset_end_of_song")
                        .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                        .background(if (isEndOfSong) Color(0xFF454545) else Color(0xFF202020))
                        .border(1.dp, if (isEndOfSong) Color(0xFFBDBDBD) else Color(0xFF383838), RoundedCornerShape(FlinsTheme.radii.pill))
                        .clickable {
                            onSelectEndOfSong()
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("End of track", style = FlinsTheme.typography.label, color = Color(0xFFF0F0F0))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = customMinutes,
                    onValueChange = { input -> customMinutes = input.filter { it.isDigit() }.take(3) },
                    label = { Text("Custom minutes") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFBDBDBD),
                        unfocusedBorderColor = Color(0xFF383838),
                        focusedTextColor = Color(0xFFF0F0F0),
                        unfocusedTextColor = Color(0xFFF0F0F0),
                        focusedLabelColor = Color(0xFFBDBDBD),
                        unfocusedLabelColor = Color(0xFF808080)
                    )
                )
                GlassButton(
                    onClick = {
                        val parsed = customMinutes.toIntOrNull()
                        if (parsed != null && parsed in 1..480) {
                            onSelectMinutes(parsed)
                            onDismiss()
                        }
                    },
                    variant = GlassButtonVariant.PRIMARY
                ) {
                    Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Set")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaybackSpeedBottomSheet(
    currentSpeed: Float,
    onSpeedChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sliderSpeed by remember(currentSpeed) { mutableFloatStateOf(currentSpeed) }
    val presets = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = FlinsDarkBg.copy(alpha = 0.97f),
        contentColor = FlinsTheme.colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("TEMPO CONTROL", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                        Text("Playback Speed", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
                    }
                }
                Text(
                    text = "%.2fx".format(sliderSpeed),
                    style = FlinsTheme.typography.title,
                    color = Color(0xFFF0F0F0),
                    fontWeight = FontWeight.Bold
                )
            }

            Slider(
                value = sliderSpeed,
                onValueChange = {
                    val snapped = ((it * 20f).roundToInt() / 20f).coerceIn(0.25f, 3.0f)
                    sliderSpeed = snapped
                },
                onValueChangeFinished = { onSpeedChange(sliderSpeed) },
                valueRange = 0.25f..3.0f,
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFE0E0E0),
                    activeTrackColor = Color(0xFFBDBDBD),
                    inactiveTrackColor = Color(0xFF383838)
                )
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { preset ->
                    val isSelected = kotlin.math.abs(sliderSpeed - preset) < 0.03f
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                            .background(if (isSelected) Color(0xFF454545) else Color(0xFF202020))
                            .border(1.dp, if (isSelected) Color(0xFFBDBDBD) else Color(0xFF383838), RoundedCornerShape(FlinsTheme.radii.pill))
                            .clickable {
                                sliderSpeed = preset
                                onSpeedChange(preset)
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("${preset}x", style = FlinsTheme.typography.label, color = Color(0xFFF0F0F0))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioOutputBottomSheet(
    devices: List<AudioOutputDevice>,
    volumeFraction: Float,
    onVolumeChange: (Float) -> Unit,
    onOpenEqualizer: () -> Unit,
    onDismiss: () -> Unit,
    onSelectDevice: (AudioOutputDevice) -> Unit = {},
    routeStatusMessage: String? = null,
    onOpenSystemOutputPicker: (() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var localVol by remember(volumeFraction) { mutableFloatStateOf(volumeFraction) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = FlinsDarkBg.copy(alpha = 0.97f),
        contentColor = FlinsTheme.colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp)
                ) {
                    Text("PLAYBACK OUTPUT", style = FlinsTheme.typography.overline, color = FlinsTheme.colors.textMuted)
                    Text(
                        text = "Audio Devices & Volume",
                        style = FlinsTheme.typography.title,
                        color = FlinsTheme.colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .testTag("compact_eq_dsp_button")
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF222222))
                        .border(1.dp, Color(0xFF3E3E3E), RoundedCornerShape(12.dp))
                        .clickable {
                            onDismiss()
                            onOpenEqualizer()
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = Color(0xFFE0E0E0)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "EQ / DSP",
                            style = FlinsTheme.typography.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = Color(0xFFF0F0F0),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Device Media Volume",
                    style = FlinsTheme.typography.caption,
                    color = FlinsTheme.colors.textMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(20.dp))
                    Slider(
                        value = localVol,
                        onValueChange = {
                            localVol = it
                            onVolumeChange(it)
                        },
                        valueRange = 0f..1f,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("audio_output_volume_slider"),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFE0E0E0),
                            activeTrackColor = Color(0xFFBDBDBD),
                            inactiveTrackColor = Color(0xFF383838)
                        )
                    )
                    Text("${(localVol * 100).roundToInt()}%", style = FlinsTheme.typography.metadata, color = Color(0xFFBDBDBD))
                }
            }

            if (!routeStatusMessage.isNullOrBlank()) {
                Text(
                    text = routeStatusMessage,
                    style = FlinsTheme.typography.caption,
                    color = Color(0xFFD0D0D0)
                )
            }

            if (devices.isEmpty()) {
                Text("Using default system audio route", style = FlinsTheme.typography.bodyMedium, color = FlinsTheme.colors.textSecondary)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    devices.forEach { dev ->
                        val icon = when (dev.routeCategory) {
                            AudioOutputRouteCategory.BLUETOOTH -> Icons.Default.BluetoothAudio
                            AudioOutputRouteCategory.WIRED_HEADSET,
                            AudioOutputRouteCategory.USB_AUDIO -> Icons.Default.Headphones
                            AudioOutputRouteCategory.PHONE_SPEAKER,
                            AudioOutputRouteCategory.HDMI_OR_EXTERNAL -> Icons.Default.Speaker
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("audio_device_row_${dev.id}")
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (dev.isActive) Color(0xFF282828) else Color(0xFF181818))
                                .border(1.dp, if (dev.isActive) Color(0xFFBDBDBD) else Color(0xFF303030), RoundedCornerShape(14.dp))
                                .clickable { onSelectDevice(dev) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(icon, contentDescription = null, tint = if (dev.isActive) Color(0xFFF0F0F0) else Color(0xFF808080), modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dev.name, style = FlinsTheme.typography.label, color = Color(0xFFF0F0F0))
                                Text(dev.typeLabel, style = FlinsTheme.typography.caption, color = FlinsTheme.colors.textMuted)
                            }
                            if (dev.isActive) {
                                Icon(Icons.Default.Check, contentDescription = "Active", tint = Color(0xFFF0F0F0), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            if (onOpenSystemOutputPicker != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Box(
                        modifier = Modifier
                            .testTag("system_output_picker_button")
                            .defaultMinSize(minHeight = 34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF1D1D1D))
                            .border(1.dp, Color(0xFF333333), RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenSystemOutputPicker)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color(0xFFBDBDBD))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "System Output",
                                style = FlinsTheme.typography.caption,
                                color = Color(0xFFD0D0D0),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SaveQueueAsPlaylistDialog(
    trackCount: Int,
    onConfirmSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("Queue Mix") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FlinsDarkBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text("Save Queue as Playlist", style = FlinsTheme.typography.title, color = FlinsTheme.colors.textPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Save all $trackCount songs from the current queue into a playlist.",
                    style = FlinsTheme.typography.bodyMedium,
                    color = FlinsTheme.colors.textSecondary
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFBDBDBD),
                        unfocusedBorderColor = Color(0xFF383838),
                        focusedTextColor = Color(0xFFF0F0F0),
                        unfocusedTextColor = Color(0xFFF0F0F0)
                    )
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clean = name.trim()
                    if (clean.isNotBlank()) {
                        onConfirmSave(clean)
                        onDismiss()
                    }
                }
            ) {
                Text("Save", color = Color(0xFFF0F0F0), style = FlinsTheme.typography.button)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = FlinsTheme.colors.textSecondary, style = FlinsTheme.typography.button)
            }
        }
    )
}
