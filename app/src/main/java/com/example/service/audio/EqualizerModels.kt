/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Presets and AutoEQ curve mapping adapted from SimpMusic v2.7.0 (EqualizerPresets.kt) for Anyfy.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.service.audio

import kotlin.math.abs

val EQUALIZER_BAND_FREQUENCIES_HZ: List<Float> = listOf(
    31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
)

val EQUALIZER_BAND_LABELS: List<String> = listOf(
    "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
)

data class EqualizerPreset(
    val name: String,
    val bandsDb: List<Float>,
) {
    val preampDb: Float
        get() {
            val loudest = bandsDb.maxOrNull() ?: 0f
            return if (loudest > 0f) -loudest else 0f
        }
}

enum class ReverbEffectPreset(
    val label: String,
    val description: String,
    val androidPreset: Short
) {
    NONE("Off", "Dry direct playback", 0),
    ROOM("Small Room", "Warm intimate reflections", 1),
    MEDIUM_ROOM("Studio Room", "Tight acoustic space", 2),
    HALL("Concert Hall", "Wide spacious ambience", 5),
    PLATE("Plate", "Smooth shimmering studio plate", 6)
}

data class AutoEqProfile(
    val id: String,
    val name: String,
    val source: String,
    val path: String = "",
    val preampDb: Float = 0f,
    val bandsDb: List<Float> = emptyList()
) {
    val displayLabel: String get() = "$name · $source"
}

enum class AudioOutputRouteCategory {
    PHONE_SPEAKER,
    WIRED_HEADSET,
    USB_AUDIO,
    BLUETOOTH,
    HDMI_OR_EXTERNAL
}

data class AudioOutputDevice(
    val id: Int,
    val name: String,
    val typeLabel: String,
    val isWireless: Boolean,
    val isActive: Boolean,
    val routeCategory: AudioOutputRouteCategory = if (isWireless) AudioOutputRouteCategory.BLUETOOTH else AudioOutputRouteCategory.PHONE_SPEAKER,
    val hardwareAddress: String = "",
    val routeId: String = "",
    val alternateDeviceIds: List<Int> = emptyList(),
    val deviceType: Int = 0,
    val supportsMediaRouting: Boolean = true
) {
    /** Stable physical identity key so duplicate API entries merge without collapsing distinct headsets. */
    val stableRouteKey: String
        get() {
            val cleanAddr = hardwareAddress.trim().uppercase()
            val hasValidAddr = cleanAddr.isNotBlank() &&
                cleanAddr != "00:00:00:00:00:00" &&
                cleanAddr != "02:00:00:00:00:00"
            return when (routeCategory) {
                AudioOutputRouteCategory.PHONE_SPEAKER -> "speaker:builtin"
                AudioOutputRouteCategory.BLUETOOTH -> when {
                    hasValidAddr -> "bt_addr:$cleanAddr"
                    routeId.isNotBlank() -> "bt_route:$routeId"
                    else -> "bt_name:${name.trim().lowercase()}_${id}"
                }
                AudioOutputRouteCategory.WIRED_HEADSET -> "wired:${cleanAddr.ifBlank { name.trim().lowercase() }}_$deviceType"
                AudioOutputRouteCategory.USB_AUDIO -> "usb:${cleanAddr.ifBlank { name.trim().lowercase() }}_$deviceType"
                AudioOutputRouteCategory.HDMI_OR_EXTERNAL -> "ext:${cleanAddr.ifBlank { name.trim().lowercase() }}_${deviceType}_$id"
            }
        }
}

data class AudioEffectsState(
    val isEqEnabled: Boolean = false,
    val bandsDb: List<Float> = List(10) { 0f },
    val preampDb: Float = 0f,
    val activeAutoEqLabel: String? = null,
    val isBassBoostEnabled: Boolean = false,
    val bassBoostStrength: Int = 0, // 0..1000
    val isVirtualizerEnabled: Boolean = false,
    val virtualizerStrength: Int = 0, // 0..1000
    val reverbPreset: ReverbEffectPreset = ReverbEffectPreset.NONE,
    val isLoudnessEnabled: Boolean = false,
    val loudnessGainMb: Int = 0, // 0..1000 mB (0..+10 dB)
    val crossfadeEnabled: Boolean = false,
    val crossfadeDurationSec: Int = 5,
    val audioSessionId: Int = 0,
    val activeBackendLabel: String = "Standby",
    val isHardwareSupported: Boolean = true,
    val isBassBoostSupported: Boolean = true,
    val isVirtualizerSupported: Boolean = true,
    val isLoudnessSupported: Boolean = true,
    val isReverbSupported: Boolean = true,
    val hardwareStatusMessage: String? = null
)

val EQUALIZER_PRESETS: List<EqualizerPreset> = listOf(
    preset("Flat", 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    preset("Acoustic", 4f, 4f, 3f, 1f, 1.5f, 1.5f, 3f, 3.5f, 3f, 1.5f),
    preset("Bass booster", 6f, 5.5f, 4.5f, 2.5f, 0.5f, 0f, 0f, 0f, 0f, 0f),
    preset("Bass reducer", -6f, -5.5f, -4.5f, -2.5f, -0.5f, 0f, 0f, 0f, 0f, 0f),
    preset("Classical", 4.5f, 3.5f, 3f, 2.5f, -1.5f, -1.5f, 0f, 2f, 3f, 3.5f),
    preset("Dance", 5f, 6f, 3.5f, 0f, 2f, 3f, 4f, 4f, 3f, 0f),
    preset("Deep", 6f, 5f, 3f, 1.5f, 3f, 2f, 0.5f, -2.5f, -4f, -5f),
    preset("Electronic", 5f, 4.5f, 1.5f, 0f, -1.5f, 2f, 1f, 1.5f, 4.5f, 5f),
    preset("HipHop", 6f, 5f, 1.5f, 3f, -1f, -1f, 1.5f, -1f, 2f, 3f),
    preset("Jazz", 4f, 3f, 1.5f, 2f, -1.5f, -1.5f, 0f, 1.5f, 3f, 4f),
    preset("Latin", 5f, 3f, 0f, 0f, -1.5f, -1.5f, -1.5f, 0f, 3f, 5f),
    preset("Loudness", 6f, 5f, 0f, 0f, -2f, 0f, -1f, -5f, 5f, 1f),
    preset("Lounge", -3f, -1.5f, -0.5f, 1.5f, 4f, 2.5f, 0f, -1.5f, 2f, 1f),
    preset("Piano", 3f, 2f, 0f, 2.5f, 3f, 1f, 2f, 4f, 3f, 3f),
    preset("Pop", -1.5f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f, -1.5f),
    preset("RnB", 5.5f, 6f, 4.5f, 1f, -2.5f, -1f, 2.5f, 3f, 3.5f, 4f),
    preset("Rock", 5f, 4f, 3f, 1.5f, -0.5f, -1f, 0.5f, 3f, 4f, 4.5f),
    preset("Small speakers", 6f, 5f, 3.5f, 2f, 0f, -0.5f, 0f, 1.5f, 2.5f, 2f),
    preset("Spoken word", -4f, -3.5f, -2f, 0f, 3f, 4.5f, 5f, 4f, 2f, -1f),
    preset("Treble booster", 0f, 0f, 0f, 0f, 0f, 0f, 2.5f, 4.5f, 5.5f, 6f),
    preset("Treble reducer", 0f, 0f, 0f, 0f, 0f, 0f, -2.5f, -4.5f, -5.5f, -6f),
    preset("Vocal booster", -2.5f, -3f, -2.5f, 1.5f, 4f, 4f, 3.5f, 2f, 0f, -1.5f),
)

private fun preset(name: String, vararg bandsDb: Float): EqualizerPreset =
    EqualizerPreset(name, bandsDb.toList())

fun equalizerPresetFor(bandsDb: List<Float>): EqualizerPreset? =
    EQUALIZER_PRESETS.firstOrNull { preset ->
        preset.bandsDb.indices.all { i -> abs(preset.bandsDb[i] - bandsDb.getOrElse(i) { 0f }) < 0.05f }
    }

fun autoEqLabelFor(storedLabel: String?, bandsDb: List<Float>, storedProfileBands: List<Float>?): String? {
    if (storedLabel.isNullOrBlank() || storedProfileBands.isNullOrEmpty()) return null
    val matches = bandsDb.indices.all { i ->
        abs(storedProfileBands.getOrElse(i) { 0f } - bandsDb.getOrElse(i) { 0f }) < 0.05f
    }
    return storedLabel.takeIf { matches }
}
