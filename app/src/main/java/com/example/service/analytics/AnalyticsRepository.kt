package com.example.service.analytics

import com.example.data.local.dao.MusicDao
import com.example.data.local.entity.PlaybackEventEntity
import com.example.model.Track
import kotlinx.coroutines.flow.Flow

class AnalyticsRepository(private val dao: MusicDao) {

    fun observeAllEvents(userId: String): Flow<List<PlaybackEventEntity>> =
        dao.getAllPlaybackEventsFlow(userId)

    suspend fun getAllEvents(userId: String): List<PlaybackEventEntity> {
        if (userId.isBlank()) return emptyList()
        return dao.getAllPlaybackEvents(userId)
    }

    suspend fun recordListeningSession(
        userId: String,
        track: Track,
        startedAtMs: Long,
        listenedMs: Long
    ): Boolean {
        if (userId.isBlank() || track.id.isBlank() || listenedMs < 10_000L) return false
        val durationMs = track.durationSeconds * 1000L
        val completed = durationMs > 0L && listenedMs >= (durationMs * 0.70f)
        val existing = dao.getPlaybackEventBySession(userId, track.id, startedAtMs)
        if (existing != null) {
            val mergedMs = maxOf(existing.listenedMs, listenedMs)
            val mergedCompleted = existing.completed || completed
            return dao.updatePlaybackEventProgress(existing.id, mergedMs, mergedCompleted) > 0
        }
        val event = PlaybackEventEntity(
            videoId = track.id,
            title = track.title,
            artist = track.artist,
            artistId = track.artistId,
            album = track.album,
            albumId = track.albumId,
            artwork = track.displayArtwork,
            releaseYear = "",
            startedAtMs = startedAtMs,
            listenedMs = listenedMs,
            completed = completed,
            userId = userId
        )
        return dao.insertPlaybackEvent(event) > 0L
    }

    suspend fun pruneOlderThanDays(userId: String, days: Int, nowMs: Long = System.currentTimeMillis()): Int {
        if (userId.isBlank() || days <= 0) return 0
        val cutoff = nowMs - days * 24L * 60L * 60L * 1000L
        return dao.deletePlaybackEventsBefore(userId, cutoff)
    }

    suspend fun clearAllHistory(userId: String): Int {
        if (userId.isBlank()) return 0
        return dao.deletePlaybackEventsBefore(userId, Long.MAX_VALUE)
    }
}
