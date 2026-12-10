package com.example.service.radio

import com.example.data.repository.MusicRepository
import com.example.model.Track
import com.example.service.analytics.AnalyticsRepository
import com.example.service.integrations.ytmusic.YtMusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext

/**
 * Generates personalized continuous queue / Up Next recommendations backed strictly
 * by genuine YouTube Music radio endpoints and user listening history / likes.
 */
class PersonalizedAutoplayEngine(
    private val repository: MusicRepository,
    private val analyticsRepository: AnalyticsRepository,
    private val ytMusicService: YtMusicService = YtMusicService.getInstance()
) {
    suspend fun recommendNextTracks(
        seedTrack: Track,
        existingQueueIds: Set<String>,
        limit: Int = 15
    ): List<Track> = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<Track>()
        val cleanVid = seedTrack.cleanVideoId
            ?: seedTrack.id.removePrefix("yt_").trim().takeIf { it.length == 11 }
            ?: return@withContext emptyList()

        // 1. Primary: YouTube Music Radio (/next RDAMVM<vid>)
        val radioRes = runCatching { ytMusicService.getRadioTracks(cleanVid) }.getOrNull()
        val radioTracks = radioRes?.getOrNull()?.map { it.toTrack() } ?: emptyList()
        candidates.addAll(radioTracks)

        // 2. Secondary: Personalized artist / history seed radio if primary radio is sparse
        val userId = repository.currentUserId.value
        val events = if (userId.isNotBlank()) {
            runCatching { analyticsRepository.getAllEvents(userId) }.getOrElse { emptyList() }
        } else emptyList()
        val recentTracks = if (userId.isNotBlank()) {
            runCatching { repository.getRecentlyPlayedTracks(userId).firstOrNull() ?: emptyList() }.getOrElse { emptyList() }
        } else emptyList()
        val likedIds = if (userId.isNotBlank()) {
            runCatching { repository.getLikedTrackIds(userId).firstOrNull() ?: emptySet() }.getOrElse { emptySet() }
        } else emptySet()

        if (candidates.count { it.id !in existingQueueIds } < 5 && seedTrack.artist.isNotBlank() && seedTrack.artist != "YouTube Music") {
            val searchTracks = runCatching {
                ytMusicService.searchTracks("${seedTrack.artist} official audio").getOrNull()?.map { it.toTrack() } ?: emptyList()
            }.getOrElse { emptyList() }
            candidates.addAll(searchTracks)
        }

        // 3. Tertiary: Use recent user listening history tracks as an additional radio seed when needed
        if (candidates.count { it.id !in existingQueueIds } < 4) {
            val historySeedVid = recentTracks
                .firstOrNull { it.id != seedTrack.id && it.id !in existingQueueIds }
                ?.cleanVideoId
            if (!historySeedVid.isNullOrBlank()) {
                val extraRadio = runCatching { ytMusicService.getRadioTracks(historySeedVid).getOrNull()?.map { it.toTrack() } ?: emptyList() }
                    .getOrElse { emptyList() }
                candidates.addAll(extraRadio)
            }
        }

        if (candidates.isEmpty()) return@withContext emptyList()

        // 4. Filter out duplicates & already queued items, persist metadata for valid duration/artwork display
        val uniqueCandidates = candidates
            .filter { it.id.isNotBlank() && it.id != seedTrack.id && it.id !in existingQueueIds }
            .distinctBy { it.id }

        if (uniqueCandidates.isEmpty()) return@withContext emptyList()

        // 5. Personalized ranking from real user behavior
        val artistPlayFrequency = mutableMapOf<String, Int>()
        events.forEach { ev ->
            val key = ev.artist.trim().lowercase()
            if (key.isNotBlank()) artistPlayFrequency[key] = (artistPlayFrequency[key] ?: 0) + 1
        }
        recentTracks.forEach { tr ->
            val key = tr.artist.trim().lowercase()
            if (key.isNotBlank()) artistPlayFrequency[key] = (artistPlayFrequency[key] ?: 0) + 1
        }
        val veryRecentIds = recentTracks.take(4).map { it.id }.toSet()

        val scored = uniqueCandidates.sortedByDescending { candidate ->
            var score = 0.0
            val candArtist = candidate.artist.trim().lowercase()
            val seedArtist = seedTrack.artist.trim().lowercase()
            if (seedArtist.isNotBlank() && seedArtist != "youtube music" &&
                (candArtist.contains(seedArtist) || seedArtist.contains(candArtist))
            ) {
                score += 3.5
            }
            if (candidate.genre.isNotBlank() && candidate.genre.equals(seedTrack.genre, ignoreCase = true)) {
                score += 1.0
            }
            val artistAffinity = artistPlayFrequency[candArtist] ?: 0
            if (artistAffinity > 0) {
                score += (artistAffinity.coerceAtMost(10)) * 0.4
            }
            if (candidate.id in likedIds) {
                score += 1.8
            }
            if (candidate.durationSeconds > 30) {
                score += 0.5
            }
            if (candidate.id in veryRecentIds) {
                score -= 1.2
            }
            score
        }.take(limit)

        if (scored.isNotEmpty()) {
            repository.persistTracksMetadata(scored)
        }
        scored
    }
}
