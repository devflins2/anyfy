/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Bezier EQ Curve and Preset UI adapted from SimpMusic v2.7.0 (EqualizerSection.kt)
 * in Anyfy monochrome grey design system.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.audio.AudioEffectsManager
import com.example.service.audio.AutoEqProfile
import com.example.service.audio.AutoEqRepository
import com.example.service.audio.EQUALIZER_BAND_LABELS
import com.example.service.audio.EQUALIZER_PRESETS
import com.example.service.audio.ReverbEffectPreset
import com.example.service.audio.equalizerPresetFor
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val BAND_RANGE_DB = 12f
private const val PREAMP_MIN_DB = -30f

private val BAND_FREQUENCY_DISPLAY: List<Pair<String, String>> = listOf(
    "31" to "Hz",
    "62" to "Hz",
    "125" to "Hz",
    "250" to "Hz",
    "500" to "Hz",
    "1" to "kHz",
    "2" to "kHz",
    "4" to "kHz",
    "8" to "kHz",
    "16" to "kHz"
)

private fun formatPresetDisplayName(rawName: String): String = when (rawName) {
    "Bass booster" -> "Bass Boost"
    "Bass reducer" -> "Bass Reducer"
    "Vocal booster" -> "Vocal"
    "Treble booster" -> "Treble Boost"
    "Treble reducer" -> "Treble Reducer"
    else -> rawName
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerScreen(
    onOpenSystemEqualizer: () -> Unit,
    onBack: () -> Unit,
    showFirstTimeGuideTip: Boolean = false,
    onDismissGuideTip: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val effectsManager = remember { AudioEffectsManager.getInstance(context) }
    val fxState by effectsManager.state.collectAsState()
    val autoEqRepo = remember { AutoEqRepository(context) }
    val scope = rememberCoroutineScope()

    var presetMenuOpen by remember { mutableStateOf(false) }
    var showAutoEqDialog by remember { mutableStateOf(false) }
    var draftPreamp by remember(fxState.preampDb) { mutableStateOf<Float?>(null) }
    val activePreset = remember(fxState.bandsDb) { equalizerPresetFor(fxState.bandsDb) }
    val hasActiveSession = fxState.audioSessionId > 0
    val eqInteractive = !hasActiveSession || fxState.isHardwareSupported

    if (showAutoEqDialog) {
        AutoEqPickerDialog(
            repository = autoEqRepo,
            selectedLabel = fxState.activeAutoEqLabel,
            onSelectProfile = { profile ->
                scope.launch {
                    val resolved = autoEqRepo.loadCurve(profile)
                    if (resolved != null) {
                        effectsManager.applyAutoEqProfile(resolved)
                        showAutoEqDialog = false
                    }
                }
            },
            onDismiss = { showAutoEqDialog = false }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("equalizer_lazy_column")
            .background(FlinsDarkBg)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    GlassIconButton(onClick = onBack, size = 42.dp, testTag = "equalizer_back_button") {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = FlinsTheme.colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(
                            text = "AUDIO ENGINE & DSP",
                            style = FlinsTheme.typography.overline,
                            color = FlinsTheme.colors.textMuted
                        )
                        Text(
                            text = "Equalizer & Effects",
                            style = FlinsTheme.typography.title.copy(fontWeight = FontWeight.Bold),
                            color = FlinsTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                GlassIconButton(onClick = onOpenSystemEqualizer, size = 42.dp, testTag = "equalizer_system_button") {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "System Equalizer",
                        tint = Color(0xFFD4D4D4),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        // Master Equalizer Enable + Session Status Card
        if (showFirstTimeGuideTip) {
            item {
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = "equalizer_fx",
                    title = "Equalizer & DSP Studio",
                    explanation = "Adjust 10 frequency bands (31 Hz-16 kHz), apply AutoEQ headphone curves, or tune Bass Boost, Virtualizer, Loudness, Reverb, and Crossfade without interrupting playback.",
                    visible = true,
                    onDismiss = onDismissGuideTip
                )
            }
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF282828)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = Color(0xFFE0E0E0),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "10-Band Equalizer",
                                style = FlinsTheme.typography.titleMedium,
                                color = FlinsTheme.colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val sessionSubtitle = when {
                                hasActiveSession && fxState.isHardwareSupported ->
                                    "${fxState.activeBackendLabel} • Session #${fxState.audioSessionId}"
                                hasActiveSession && !fxState.isHardwareSupported ->
                                    "AudioFX unavailable: ${fxState.hardwareStatusMessage ?: "unsupported device"}"
                                else ->
                                    "Standby • Play a track to attach Media3 Audio Session"
                            }
                            Text(
                                text = sessionSubtitle,
                                style = FlinsTheme.typography.metadata,
                                color = if (hasActiveSession && !fxState.isHardwareSupported) Color(0xFFE57373) else FlinsTheme.colors.textMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Switch(
                        checked = fxState.isEqEnabled && eqInteractive,
                        enabled = eqInteractive,
                        onCheckedChange = { effectsManager.setEqEnabled(it) },
                        modifier = Modifier.testTag("equalizer_master_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF101010),
                            checkedTrackColor = Color(0xFFE0E0E0),
                            uncheckedThumbColor = Color(0xFF9E9E9E),
                            uncheckedTrackColor = Color(0xFF282828)
                        )
                    )
                }
            }
        }

        // Presets, AutoEQ, Preamp & 10-Band EQ Graph Card
        item {
            GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Preset Selector Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Presets",
                            style = FlinsTheme.typography.label,
                            color = FlinsTheme.colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(72.dp)
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .testTag("equalizer_preset_selector")
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF181818))
                                    .border(1.dp, Color(0xFF343434), RoundedCornerShape(12.dp))
                                    .clickable { presetMenuOpen = true }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = activePreset?.let { formatPresetDisplayName(it.name) } ?: "Custom",
                                    style = FlinsTheme.typography.label,
                                    color = FlinsTheme.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Choose Preset",
                                    tint = Color(0xFFBDBDBD),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = presetMenuOpen,
                                onDismissRequest = { presetMenuOpen = false },
                                modifier = Modifier.background(Color(0xFF1C1C1C))
                            ) {
                                EQUALIZER_PRESETS.forEach { preset ->
                                    val display = formatPresetDisplayName(preset.name)
                                    DropdownMenuItem(
                                        text = { Text(display, color = Color(0xFFF0F0F0)) },
                                        onClick = {
                                            effectsManager.applyPreset(preset)
                                            presetMenuOpen = false
                                        },
                                        leadingIcon = {
                                            if (preset.name == activePreset?.name) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = Color(0xFFE0E0E0),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // AutoEQ Headphone Selector Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "AutoEQ",
                            style = FlinsTheme.typography.label,
                            color = FlinsTheme.colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(72.dp)
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .testTag("equalizer_autoeq_selector")
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF181818))
                                .border(1.dp, Color(0xFF343434), RoundedCornerShape(12.dp))
                                .clickable { showAutoEqDialog = true }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Headphones,
                                    contentDescription = null,
                                    tint = Color(0xFFBDBDBD),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = fxState.activeAutoEqLabel ?: "Select Headphone Profile...",
                                    style = FlinsTheme.typography.label,
                                    color = if (fxState.activeAutoEqLabel != null) Color(0xFFF5F5F5) else FlinsTheme.colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Open AutoEQ Selector",
                                tint = Color(0xFFBDBDBD),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Compact Preamp Gain Row
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF171717))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Preamp Gain",
                                style = FlinsTheme.typography.label,
                                color = FlinsTheme.colors.textSecondary
                            )
                            Text(
                                text = "${(draftPreamp ?: fxState.preampDb).roundToInt()} dB",
                                style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFFF0F0F0)
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Slider(
                                value = draftPreamp ?: fxState.preampDb,
                                onValueChange = { draftPreamp = it.roundToInt().toFloat() },
                                onValueChangeFinished = { draftPreamp?.let { effectsManager.setPreamp(it) } },
                                valueRange = PREAMP_MIN_DB..0f,
                                enabled = eqInteractive,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFE0E0E0),
                                    activeTrackColor = Color(0xFFBDBDBD),
                                    inactiveTrackColor = Color(0xFF343434)
                                )
                            )
                        }
                    }

                    // 10-Band EQ Graph with Synchronized dB Rail + Equal-Width Frequency Columns
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF151515))
                            .border(1.dp, Color(0xFF2B2B2B), RoundedCornerShape(14.dp))
                            .padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 10.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(216.dp)
                                    .padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.End
                            ) {
                                Text("+12 dB", style = FlinsTheme.typography.caption.copy(fontSize = 10.sp), color = FlinsTheme.colors.textMuted)
                                Text("0 dB", style = FlinsTheme.typography.caption.copy(fontSize = 10.sp), color = FlinsTheme.colors.textMuted)
                                Text("-12 dB", style = FlinsTheme.typography.caption.copy(fontSize = 10.sp), color = FlinsTheme.colors.textMuted)
                            }
                            EqualizerCurveCanvas(
                                bands = fxState.bandsDb,
                                enabled = eqInteractive,
                                onBandsChange = {
                                    effectsManager.setEqEnabled(true)
                                    effectsManager.setBands(it)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(216.dp)
                                    .padding(start = 6.dp, top = 8.dp, bottom = 8.dp)
                                    .testTag("equalizer_bezier_canvas")
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Frequency labels aligned identically 1-to-1 with each of the 10 graph columns
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 48.dp)
                        ) {
                            BAND_FREQUENCY_DISPLAY.forEach { (freqNum, unit) ->
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = freqNum,
                                        style = FlinsTheme.typography.caption.copy(
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = Color(0xFFD0D0D0),
                                        maxLines = 1,
                                        softWrap = false,
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = unit,
                                        style = FlinsTheme.typography.caption.copy(fontSize = 9.sp),
                                        color = FlinsTheme.colors.textMuted,
                                        maxLines = 1,
                                        softWrap = false,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    // Aligned Reset Flat Action Footer
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (eqInteractive) "Drag graph nodes to shape frequency curve" else "Equalizer controls disabled on device",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        OutlinedButton(
                            onClick = { effectsManager.resetEqualizer() },
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("equalizer_reset_flat"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = Color(0xFFE0E0E0)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Reset Flat",
                                style = FlinsTheme.typography.label,
                                color = Color(0xFFE0E0E0),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // Spatial & Dynamics Section Header (properly separated from card!)
        item {
            Text(
                text = "SPATIAL & DYNAMICS",
                style = FlinsTheme.typography.overline,
                color = FlinsTheme.colors.textMuted,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Bass Boost
                    val bassSupported = !hasActiveSession || fxState.isBassBoostSupported
                    EffectToggleSliderRow(
                        title = "Bass Boost",
                        checked = fxState.isBassBoostEnabled && bassSupported,
                        effectAvailable = bassSupported,
                        value = fxState.bassBoostStrength.toFloat(),
                        valueRange = 0f..1000f,
                        valueLabel = "${fxState.bassBoostStrength / 10}%",
                        switchTag = "equalizer_bass_switch",
                        onToggle = { effectsManager.setBassBoost(it) },
                        onValueCommit = { effectsManager.setBassBoost(fxState.isBassBoostEnabled || it > 0f, it.roundToInt()) }
                    )

                    // Soundstage Virtualizer
                    val virtSupported = !hasActiveSession || fxState.isVirtualizerSupported
                    EffectToggleSliderRow(
                        title = "Soundstage Virtualizer",
                        checked = fxState.isVirtualizerEnabled && virtSupported,
                        effectAvailable = virtSupported,
                        value = fxState.virtualizerStrength.toFloat(),
                        valueRange = 0f..1000f,
                        valueLabel = "${fxState.virtualizerStrength / 10}%",
                        switchTag = "equalizer_virtualizer_switch",
                        onToggle = { effectsManager.setVirtualizer(it) },
                        onValueCommit = { effectsManager.setVirtualizer(fxState.isVirtualizerEnabled || it > 0f, it.roundToInt()) }
                    )

                    // Loudness Enhancer
                    val loudnessSupported = !hasActiveSession || fxState.isLoudnessSupported
                    val dbText = "+${((fxState.loudnessGainMb / 100f) * 10f).roundToInt() / 10f} dB"
                    EffectToggleSliderRow(
                        title = "Loudness Enhancer",
                        checked = fxState.isLoudnessEnabled && loudnessSupported,
                        effectAvailable = loudnessSupported,
                        value = fxState.loudnessGainMb.toFloat(),
                        valueRange = 0f..1000f,
                        valueLabel = dbText,
                        switchTag = "equalizer_loudness_switch",
                        onToggle = { effectsManager.setLoudnessEnhancer(it) },
                        onValueCommit = { effectsManager.setLoudnessEnhancer(fxState.isLoudnessEnabled || it > 0f, it.roundToInt()) }
                    )

                    // Acoustic Reverb (Wrapping Chips)
                    val reverbSupported = !hasActiveSession || fxState.isReverbSupported
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Acoustic Reverb",
                                style = FlinsTheme.typography.label,
                                color = FlinsTheme.colors.textPrimary
                            )
                            Text(
                                text = if (reverbSupported) fxState.reverbPreset.label else "Unavailable",
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textMuted
                            )
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReverbEffectPreset.entries.forEach { preset ->
                                val selected = fxState.reverbPreset == preset && reverbSupported
                                Box(
                                    modifier = Modifier
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                                        .background(if (selected) Color(0xFF454545) else Color(0xFF181818))
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) Color(0xFFBDBDBD) else Color(0xFF303030),
                                            shape = RoundedCornerShape(FlinsTheme.radii.pill)
                                        )
                                        .then(
                                            if (reverbSupported) {
                                                Modifier.clickable { effectsManager.setReverbPreset(preset) }
                                            } else Modifier
                                        )
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = FlinsTheme.typography.caption,
                                        color = if (reverbSupported) Color(0xFFF0F0F0) else Color(0xFF666666),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    // Track Crossfade
                    EffectToggleSliderRow(
                        title = "Track Crossfade",
                        checked = fxState.crossfadeEnabled,
                        effectAvailable = true,
                        value = fxState.crossfadeDurationSec.toFloat(),
                        valueRange = 1f..12f,
                        valueLabel = "${fxState.crossfadeDurationSec}s",
                        switchTag = "equalizer_crossfade_switch",
                        onToggle = { effectsManager.setCrossfade(it) },
                        onValueCommit = { effectsManager.setCrossfade(true, it.roundToInt()) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EffectToggleSliderRow(
    title: String,
    checked: Boolean,
    effectAvailable: Boolean,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    switchTag: String,
    onToggle: (Boolean) -> Unit,
    onValueCommit: (Float) -> Unit
) {
    var draft by remember(value) { mutableStateOf<Float?>(null) }
    val shown = draft ?: value
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF171717))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = title,
                    style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                    color = if (effectAvailable) FlinsTheme.colors.textPrimary else Color(0xFF7A7A7A),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        !effectAvailable -> "Unavailable on device AudioFX"
                        checked -> "Active • $valueLabel"
                        else -> "Off • $valueLabel"
                    },
                    style = FlinsTheme.typography.metadata,
                    color = if (checked && effectAvailable) Color(0xFFD0D0D0) else FlinsTheme.colors.textMuted
                )
            }
            Switch(
                checked = checked,
                enabled = effectAvailable,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag(switchTag),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF101010),
                    checkedTrackColor = Color(0xFFE0E0E0),
                    uncheckedThumbColor = Color(0xFF9E9E9E),
                    uncheckedTrackColor = Color(0xFF282828)
                )
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .padding(horizontal = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Slider(
                value = shown,
                onValueChange = { draft = it },
                onValueChangeFinished = { draft?.let(onValueCommit) },
                valueRange = valueRange,
                enabled = effectAvailable && checked,
                colors = SliderDefaults.colors(
                    thumbColor = if (checked && effectAvailable) Color(0xFFE0E0E0) else Color(0xFF666666),
                    activeTrackColor = if (checked && effectAvailable) Color(0xFFBDBDBD) else Color(0xFF3E3E3E),
                    inactiveTrackColor = Color(0xFF282828)
                )
            )
        }
    }
}

@Composable
private fun AutoEqPickerDialog(
    repository: AutoEqRepository,
    selectedLabel: String?,
    onSelectProfile: (AutoEqProfile) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AutoEqProfile>>(AutoEqRepository.BUILTIN_PROFILES) }
    var isRefreshing by remember { mutableStateOf(true) }
    var refreshError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val refreshed = runCatching { repository.refreshIndex(force = false) }
        isRefreshing = false
        if (refreshed.isFailure) {
            refreshError = "Offline mode — showing verified built-in headphone targets."
        }
        results = repository.search(query)
    }

    LaunchedEffect(query) {
        delay(200L)
        results = repository.search(query)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FlinsDarkBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "AutoEQ Headphone Profiles",
                    style = FlinsTheme.typography.title,
                    color = FlinsTheme.colors.textPrimary
                )
                if (isRefreshing) {
                    Text(
                        text = "Syncing community index...",
                        style = FlinsTheme.typography.caption,
                        color = FlinsTheme.colors.textMuted
                    )
                } else if (refreshError != null) {
                    Text(
                        text = refreshError!!,
                        style = FlinsTheme.typography.caption,
                        color = FlinsTheme.colors.textMuted
                    )
                } else if (!selectedLabel.isNullOrBlank()) {
                    Text(
                        text = "Active: $selectedLabel",
                        style = FlinsTheme.typography.caption,
                        color = Color(0xFFD0D0D0),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF888888)) },
                    placeholder = { Text("Search headphones (e.g. AirPods, Sony, HD600)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFBDBDBD),
                        unfocusedBorderColor = Color(0xFF383838),
                        focusedTextColor = Color(0xFFF0F0F0),
                        unfocusedTextColor = Color(0xFFF0F0F0)
                    )
                )
                if (results.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No matching headphone profile found",
                            style = FlinsTheme.typography.bodyMedium,
                            color = FlinsTheme.colors.textMuted
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(results, key = { it.id }) { profile ->
                            val isSelected = selectedLabel == profile.displayLabel
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) Color(0xFF2D2D30) else Color(0xFF1C1C1E))
                                    .clickable { onSelectProfile(profile) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Headphones, contentDescription = null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = profile.name,
                                        style = FlinsTheme.typography.label,
                                        color = Color(0xFFF0F0F0),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(profile.source, style = FlinsTheme.typography.caption, color = FlinsTheme.colors.textMuted)
                                }
                                if (isSelected) {
                                    Icon(Icons.Default.Check, contentDescription = "Selected", tint = Color(0xFFF0F0F0), modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color(0xFFE0E0E0))
            }
        }
    )
}

@Composable
private fun EqualizerCurveCanvas(
    bands: List<Float>,
    enabled: Boolean,
    onBandsChange: (List<Float>) -> Unit,
    modifier: Modifier = Modifier
) {
    val count = EQUALIZER_BAND_LABELS.size
    var draft by remember { mutableStateOf<List<Float>?>(null) }
    val shown = draft ?: bands
    val currentBands by rememberUpdatedState(bands)
    val commit by rememberUpdatedState(onBandsChange)
    LaunchedEffect(bands) { draft = null }

    val curveColor = if (enabled) Color(0xFFE8E8E8) else Color(0xFF6A6A6A)
    val gridColor = Color(0xFF2E2E2E)

    Box(
        modifier = modifier
            .then(
                if (enabled) {
                    Modifier.pointerInput(count) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var working = withBandAt(currentBands, down.position, size.width, size.height, count)
                            draft = working
                            down.consume()
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) break
                                working = withBandAt(working, change.position, size.width, size.height, count)
                                draft = working
                                change.consume()
                            }
                            commit(working)
                        }
                    }
                } else Modifier
            )
            .drawBehind {
                val colW = size.width / count
                val midY = size.height / 2f
                drawLine(gridColor, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f)
                drawLine(Color(0xFF3E3E3E), Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.2f)
                drawLine(gridColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)

                val points = List(count) { i ->
                    val x = colW * (i + 0.5f)
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    Offset(x, gainToY(shown.getOrElse(i) { 0f }, size.height))
                }
                val line = smoothEqPath(points)
                val area = Path().apply {
                    addPath(line)
                    lineTo(points.last().x, size.height)
                    lineTo(points.first().x, size.height)
                    close()
                }
                drawPath(
                    area,
                    Brush.verticalGradient(listOf(curveColor.copy(alpha = 0.25f), curveColor.copy(alpha = 0.02f)))
                )
                drawPath(line, curveColor, style = Stroke(width = 3f, cap = StrokeCap.Round))
                points.forEach { pt ->
                    drawCircle(Color(0xFF151515), radius = 9f, center = pt)
                    drawCircle(curveColor, radius = 6.5f, center = pt)
                }
            }
    )
}

private fun gainToY(gainDb: Float, height: Float): Float =
    height / 2f - (gainDb / BAND_RANGE_DB) * (height / 2f)

private fun yToGain(y: Float, height: Float): Float =
    (((height / 2f - y) / (height / 2f)) * BAND_RANGE_DB).roundToInt().toFloat().coerceIn(-BAND_RANGE_DB, BAND_RANGE_DB)

private fun withBandAt(bands: List<Float>, position: Offset, width: Int, height: Int, count: Int): List<Float> {
    if (width <= 0 || height <= 0) return bands
    val colW = width.toFloat() / count
    val index = (position.x / colW).toInt().coerceIn(0, count - 1)
    val gain = yToGain(position.y, height.toFloat())
    return List(count) { i -> if (i == index) gain else bands.getOrElse(i) { 0f } }
}

private fun smoothEqPath(points: List<Offset>): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points.first().x, points.first().y)
    for (i in 0 until points.size - 1) {
        val p0 = points[(i - 1).coerceAtLeast(0)]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = points[(i + 2).coerceAtMost(points.size - 1)]
        val lo = minOf(p1.y, p2.y)
        val hi = maxOf(p1.y, p2.y)
        cubicTo(
            p1.x + (p2.x - p0.x) / 6f,
            (p1.y + (p2.y - p0.y) / 6f).coerceIn(lo, hi),
            p2.x - (p3.x - p1.x) / 6f,
            (p2.y - (p3.y - p1.y) / 6f).coerceIn(lo, hi),
            p2.x,
            p2.y
        )
    }
}
