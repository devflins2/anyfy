/*
 * Copyright (C) 2024-2026 maxrave-dev (SimpMusic)
 * Ported to Anyfy under GNU General Public License v3.0 (GPL-3.0)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.example.service.simpmusic

/**
 * YouTube audio and video format ITAG constants matching SimpMusic.
 */
object ITAG {
    /** AAC 48 kbps, adaptive audio (Very low / ultra fallback) */
    const val AUDIO_AAC_LOW: Int = 139

    /** Opus, adaptive audio (~50 kbps, ultra fallback) */
    const val AUDIO_OPUS_LOWEST: Int = 249

    /** Opus, adaptive audio (Low quality, ~70 kbps) */
    const val AUDIO_OPUS_LOW: Int = 250

    /** Opus, adaptive audio (Medium quality, ~160 kbps) - Preferred default */
    const val AUDIO_OPUS_MEDIUM: Int = 251

    /** Opus 256 kbps, adaptive audio - YouTube Premium only */
    const val AUDIO_OPUS_HIGH: Int = 774

    /** AAC 128 kbps, adaptive audio (Medium quality) */
    const val AUDIO_AAC_MEDIUM: Int = 140

    /** AAC 256 kbps, adaptive audio (High quality fallback) */
    const val AUDIO_AAC_HIGH: Int = 141

    /** H.264 360p, adaptive video */
    const val VIDEO_360P: Int = 134

    /** H.264 720p, adaptive video */
    const val VIDEO_720P: Int = 136

    /** H.264 1080p, adaptive video */
    const val VIDEO_1080P: Int = 137

    /** H.264 360p and AAC muxed stream */
    const val MUXED_360P: Int = 18

    /** Every adaptive audio itag the player can handle */
    val AUDIO: Set<Int> = setOf(
        AUDIO_AAC_LOW,
        AUDIO_OPUS_LOWEST,
        AUDIO_OPUS_LOW,
        AUDIO_OPUS_MEDIUM,
        AUDIO_OPUS_HIGH,
        AUDIO_AAC_MEDIUM,
        AUDIO_AAC_HIGH
    )

    /** Every known video-only itag that must never be picked as audio */
    val VIDEO_ONLY_KNOWN: Set<Int> = setOf(
        133, 134, 135, 136, 137, 138, 160, 212, 264, 266, 298, 299,
        242, 243, 244, 247, 248, 271, 278, 302, 303, 308, 313, 315,
        394, 395, 396, 397, 398, 399, 400, 401, 402
    )

    /** Every adaptive video itag */
    val VIDEO: Set<Int> = setOf(VIDEO_1080P, VIDEO_720P, VIDEO_360P)

    /**
     * Preferred audio itags in priority order.
     */
    val PREFERRED_AUDIO_ITAGS: List<Int> = listOf(
        AUDIO_OPUS_MEDIUM, // 251
        AUDIO_AAC_HIGH,   // 141
        AUDIO_AAC_MEDIUM, // 140
        AUDIO_OPUS_HIGH,  // 774
        AUDIO_OPUS_LOW,   // 250
        AUDIO_OPUS_LOWEST,// 249
        AUDIO_AAC_LOW     // 139
    )

    fun isPlayableAudioItag(itag: Int): Boolean = itag in AUDIO

    fun isVideoOnlyItag(itag: Int): Boolean = itag in VIDEO || itag in VIDEO_ONLY_KNOWN
}

enum class StreamQualityPreference(
    val label: String,
    val detail: String,
    val itagPriority: List<Int>
) {
    HIGH(
        label = "High",
        detail = "Prioritizes ~160 kbps Opus / ~256 kbps AAC where provided by stream",
        itagPriority = listOf(ITAG.AUDIO_OPUS_HIGH, ITAG.AUDIO_AAC_HIGH, ITAG.AUDIO_OPUS_MEDIUM, ITAG.AUDIO_AAC_MEDIUM, ITAG.AUDIO_OPUS_LOW)
    ),
    BALANCED(
        label = "Balanced",
        detail = "~128–160 kbps Opus / AAC (recommended default)",
        itagPriority = listOf(ITAG.AUDIO_OPUS_MEDIUM, ITAG.AUDIO_AAC_MEDIUM, ITAG.AUDIO_AAC_HIGH, ITAG.AUDIO_OPUS_HIGH, ITAG.AUDIO_OPUS_LOW)
    ),
    DATA_SAVER(
        label = "Data Saver",
        detail = "~70 kbps Opus / ~128 kbps AAC low-bandwidth playback",
        itagPriority = listOf(ITAG.AUDIO_OPUS_LOW, ITAG.AUDIO_AAC_MEDIUM, ITAG.AUDIO_OPUS_MEDIUM, ITAG.AUDIO_AAC_HIGH, ITAG.AUDIO_OPUS_HIGH)
    )
}

object StreamQualityPrefs {
    private const val PREFS_NAME = "anyfy_playback_prefs"
    private const val KEY_STREAM_QUALITY = "stream_quality"

    private val _quality = kotlinx.coroutines.flow.MutableStateFlow(StreamQualityPreference.BALANCED)
    val quality: kotlinx.coroutines.flow.StateFlow<StreamQualityPreference> = _quality

    fun bindContext(context: android.content.Context) {
        val raw = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_STREAM_QUALITY, StreamQualityPreference.BALANCED.name)
        }.getOrNull()
        _quality.value = runCatching {
            StreamQualityPreference.valueOf(raw ?: StreamQualityPreference.BALANCED.name)
        }.getOrDefault(StreamQualityPreference.BALANCED)
    }

    fun setQuality(context: android.content.Context?, preference: StreamQualityPreference) {
        _quality.value = preference
        if (context == null) return
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STREAM_QUALITY, preference.name)
                .apply()
        }
    }

    fun currentPriority(): List<Int> = _quality.value.itagPriority
}

