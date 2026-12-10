/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Replay Mix generation from real listening history adapted from SimpMusic v2.7.0
 * (LibraryDynamicPlaylistViewModel.kt) for Anyfy.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.service.mix

import com.example.data.local.entity.PlaybackEventEntity
import com.example.model.Track
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.radio.RadioBuilderEngine
import kotlinx.coroutines.withTimeoutOrNull

enum class ReplayMixVariant(val label: String, val subtitle: String) {
    HEAVY_ROTATION("Replay Mix", "Built from your most played songs and listening time"),
    RECENT_FAVORITES("Recent Wave", "Weighted toward tracks you played recently and liked"),
    REDISCOVER("Rediscover", "Loved & played tracks you haven't spun lately")
}

data class ReplayMixResult(
    val variant: ReplayMixVariant,
    val tracks: List<Track>,
    val basedOnEventsCount: Int,
    val topArtistsSummary: List<String> = emptyList(),
    val hasGenuineHistory: Boolean = tracks.isNotEmpty()
)

object ReplayMixEngine {

    fun generateFromHistory(
        events: List<PlaybackEventEntity>,
        recentlyPlayed: List<Track>,
        likedTracks: List<Track>,
        knownTracksById: Map<String, Track>,
        variant: ReplayMixVariant,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 30
    ): ReplayMixResult {
        if (events.isEmpty() && recentlyPlayed.isEmpty() && likedTracks.isEmpty()) {
            return ReplayMixResult(
                variant = variant,
                tracks = emptyList(),
                basedOnEventsCount = 0,
                hasGenuineHistory = false
            )
        }

        val likedIds = likedTracks.map { it.id }.toSet()
        val recentIndexById = recentlyPlayed.mapIndexed { idx, t -> t.id to idx }.toMap()
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L

        data class ScoredCandidate(val track: Track, val score: Double, val artist: String)

        val grouped = events.groupBy { it.videoId }
        val candidates = mutableListOf<ScoredCandidate>()

        for ((vid, evs) in grouped) {
            val baseTrack = knownTracksById[vid] ?: evs.first().let {
                Track(
                    id = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    artistId = it.artistId,
                    album = it.album,
                    albumId = it.albumId,
                    artwork = it.artwork,
                    durationSeconds = (evs.maxOfOrNull { e -> e.listenedMs }?.div(1000L)?.toInt() ?: 180).coerceAtLeast(30)
                )
            }
            val plays = evs.size.toDouble()
            val minutes = evs.sumOf { it.listenedMs }.toDouble() / 60_000.0
            val lastPlayedAt = evs.maxOfOrNull { it.startedAtMs } ?: 0L
            val ageMs = (nowMs - lastPlayedAt).coerceAtLeast(0L)
            val likeBonus = if (likedIds.contains(vid)) 2.5 else 0.0

            val score = when (variant) {
                ReplayMixVariant.HEAVY_ROTATION -> plays * 3.0 + minutes * 0.5 + likeBonus
                ReplayMixVariant.RECENT_FAVORITES -> {
                    val recencyBoost = if (ageMs <= sevenDaysMs) 6.0 * (1.0 - ageMs.toDouble() / sevenDaysMs) else 0.5
                    plays * 1.5 + recencyBoost + likeBonus
                }
                ReplayMixVariant.REDISCOVER -> {
                    val stalenessBoost = (ageMs.toDouble() / sevenDaysMs).coerceIn(0.0, 5.0)
                    (plays * 1.5 + likeBonus) * (0.4 + stalenessBoost)
                }
            }
            candidates.add(ScoredCandidate(baseTrack, score, baseTrack.artist))
        }

        // Blend in genuine recently played & liked tracks when PlaybackEventEntity count is still small
        val seenIds = candidates.map { it.track.id }.toMutableSet()
        for (t in recentlyPlayed) {
            if (seenIds.add(t.id)) {
                val rIdx = recentIndexById[t.id] ?: 50
                val rScore = (30 - rIdx).coerceAtLeast(1) * 0.25 + if (likedIds.contains(t.id)) 2.0 else 0.0
                candidates.add(ScoredCandidate(t, rScore, t.artist))
            }
        }
        if (variant != ReplayMixVariant.RECENT_FAVORITES) {
            for (t in likedTracks) {
                if (seenIds.add(t.id)) {
                    candidates.add(ScoredCandidate(t, 2.2, t.artist))
                }
            }
        }

        val sorted = candidates
            .sortedByDescending { it.score }
            .map { it.track }

        val deduped = RadioBuilderEngine.deduplicateTracks(sorted).take(limit.coerceIn(5, 50))
        val topArtists = deduped
            .map { it.artist.trim() }
            .filter { it.isNotBlank() && !it.equals("YouTube Music", ignoreCase = true) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }

        return ReplayMixResult(
            variant = variant,
            tracks = deduped,
            basedOnEventsCount = events.size,
            topArtistsSummary = topArtists,
            hasGenuineHistory = deduped.isNotEmpty()
        )
    }

    suspend fun enrichWithRelatedTracks(
        baseResult: ReplayMixResult,
        ytMusicService: YtMusicService,
        targetSize: Int = 25
    ): ReplayMixResult {
        if (baseResult.tracks.isEmpty()) return baseResult
        val seedTrack = baseResult.tracks.first()
        val related = withTimeoutOrNull(7000L) {
            ytMusicService.getRadioTracks(seedTrack.id).getOrNull()?.map { it.toTrack() }
        } ?: emptyList()
        val merged = RadioBuilderEngine.deduplicateTracks(baseResult.tracks + related)
            .take(targetSize.coerceIn(5, 50))
        return baseResult.copy(tracks = merged)
    }
}
