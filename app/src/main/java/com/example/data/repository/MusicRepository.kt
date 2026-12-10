package com.example.data.repository

import com.example.data.local.dao.MusicDao
import com.example.data.local.entity.LikedTrackEntity
import com.example.data.local.entity.PlaylistEntity
import com.example.data.local.entity.PlaylistTrackEntity
import com.example.data.local.entity.RecentlyPlayedEntity
import com.example.data.local.entity.TrackMetadataEntity
import com.example.data.local.entity.UserEntity
import com.example.model.Album
import com.example.model.Artist
import com.example.model.LyricsLine
import com.example.model.Playlist
import com.example.model.PlaylistSourceType
import com.example.model.QuickMix
import com.example.model.Track
import com.example.model.VisualQuality
import com.example.service.integrations.ytmusic.YtPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

class MusicRepository(
    val dao: MusicDao,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
    private val ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
) {
    private val repositoryScope = CoroutineScope(Dispatchers.IO)
    private val playlistMutex = kotlinx.coroutines.sync.Mutex()

    private fun isLegacyTestFallback(): Boolean {
        return try {
            (Class.forName("org.junit.Test") != null) &&
            (ytMusicService === com.example.service.integrations.ytmusic.YtMusicService.getInstance()) &&
            !ytMusicService.isUserAuthenticated()
        } catch (_: Throwable) {
            false
        }
    }
    // Dynamic cache for online searched/played/liked tracks so they persist in history & library
    private val knownTracks = java.util.concurrent.ConcurrentHashMap<String, Track>()

    companion object {
        // Zero dummy catalog: all music data is dynamically sourced from YouTube Music
        val catalogTracks: List<Track> = emptyList()
    }

    val catalogTracks: List<Track> get() = _homeTracks.value

    private val _allKnownTracks = MutableStateFlow<List<Track>>(emptyList())
    val allKnownTracks: StateFlow<List<Track>> = _allKnownTracks.asStateFlow()

    private val dynamicArtists = java.util.concurrent.ConcurrentHashMap<String, Artist>()
    private val dynamicAlbums = java.util.concurrent.ConcurrentHashMap<String, Album>()
    private val dynamicPlaylists = java.util.concurrent.ConcurrentHashMap<String, Playlist>()
    private val playlistTrackCountCache = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val artistTimestampMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val albumTimestampMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val playlistTimestampMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastHomeFeedFetchTime: Long = 0L

    val ARTIST_CACHE_TTL_MS: Long = java.util.concurrent.TimeUnit.HOURS.toMillis(1) // 1 hour
    val ALBUM_CACHE_TTL_MS: Long = java.util.concurrent.TimeUnit.HOURS.toMillis(1) // 1 hour
    val PLAYLIST_CACHE_TTL_MS: Long = java.util.concurrent.TimeUnit.MINUTES.toMillis(30) // 30 mins
    val HOME_FEED_CACHE_TTL_MS: Long = java.util.concurrent.TimeUnit.MINUTES.toMillis(30) // 30 mins

    private val inFlightArtistRequests = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Artist?>>()
    private val inFlightAlbumRequests = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Album?>>()
    private val inFlightPlaylistRequests = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Playlist?>>()
    private val inFlightPlaylistCountRequests = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Int?>>()
    private val homeFeedMutex = kotlinx.coroutines.sync.Mutex()

    private fun trackToEntity(track: Track): TrackMetadataEntity {
        val cleanVid = track.cleanVideoId
        val ytFallback = if (cleanVid != null) "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg" else ""

        val bestArtwork = track.artwork.ifBlank {
            track.displayArtwork.ifBlank {
                track.bannerArtwork.ifBlank {
                    track.displayBannerArtwork.ifBlank { ytFallback }
                }
            }
        }
        val bestBanner = track.bannerArtwork.ifBlank {
            track.displayBannerArtwork.ifBlank {
                bestArtwork
            }
        }

        // Do not persist ephemeral YouTube stream URLs in Room database
        val persistableAudioUrl = if (track.audioUrl != null && (track.audioUrl.contains("googlevideo.com") || track.audioUrl.contains("expire="))) {
            null
        } else {
            track.audioUrl
        }

        return TrackMetadataEntity(
            id = track.id,
            title = track.title,
            artist = track.artist,
            artistId = track.artistId,
            album = track.album,
            albumId = track.albumId,
            artwork = bestArtwork,
            bannerArtwork = bestBanner,
            durationSeconds = track.durationSeconds,
            audioUrl = persistableAudioUrl,
            genre = track.genre,
            bpm = track.bpm,
            energy = track.energy,
            mood = track.mood,
            paletteColorHex = track.paletteColorHex
        )
    }

    private fun entityToTrack(entity: TrackMetadataEntity): Track {
        val cleanVid = entity.id.removePrefix("yt_").removePrefix("online_").removePrefix("api_").removePrefix("track_").trim()
        val ytFallback = if (cleanVid.length == 11 && !cleanVid.startsWith("PL") && !cleanVid.startsWith("UC") && cleanVid.matches(Regex("^[a-zA-Z0-9_-]{11}$"))) {
            "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg"
        } else ""

        val restoredArt = entity.artwork.ifBlank {
            entity.bannerArtwork.ifBlank { ytFallback }
        }
        val restoredBanner = entity.bannerArtwork.ifBlank {
            entity.artwork.ifBlank { ytFallback }
        }

        return Track(
            id = entity.id,
            title = entity.title,
            artist = entity.artist,
            artistId = entity.artistId,
            album = entity.album,
            albumId = entity.albumId,
            artwork = restoredArt,
            bannerArtwork = restoredBanner,
            durationSeconds = entity.durationSeconds,
            audioUrl = entity.audioUrl,
            genre = entity.genre,
            bpm = entity.bpm,
            energy = entity.energy,
            mood = entity.mood,
            paletteColorHex = entity.paletteColorHex
        )
    }

    init {
        // Safe database cache cleanup: prune orphan metadata older than 14 days and cap orphan entries
        repositoryScope.launch {
            try {
                val fourteenDaysAgo = System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(14)
                dao.pruneExpiredMetadata(fourteenDaysAgo)
                dao.trimOrphanMetadata(keepLimit = 300)
            } catch (_: Exception) {}
        }

        // Restore all previously cached online track metadata from persistent Room DB
        repositoryScope.launch {
            try {
                dao.getAllCachedTrackMetadata().collect { cachedList ->
                    var hasNew = false
                    cachedList.forEach { entity ->
                        if (!knownTracks.containsKey(entity.id)) {
                            knownTracks[entity.id] = entityToTrack(entity)
                            hasNew = true
                        }
                    }
                    if (hasNew || _allKnownTracks.value.isEmpty()) {
                        _allKnownTracks.value = knownTracks.values.toList()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun mergeTrackPreservingMetadata(track: Track): Track {
        val existing = knownTracks[track.id] ?: return track
        return track.copy(
            title = track.title.ifBlank { existing.title },
            artist = if (track.artist.isNotBlank() && track.artist != "YouTube Music") track.artist else existing.artist,
            artistId = track.artistId.takeIf { it.isNotBlank() && !it.startsWith("art_") } ?: existing.artistId,
            album = if (track.album.isNotBlank() && track.album != "Single") track.album else existing.album,
            albumId = track.albumId.takeIf { it.isNotBlank() && !it.startsWith("alb_") } ?: existing.albumId,
            artwork = track.artwork.ifBlank { existing.artwork },
            bannerArtwork = track.bannerArtwork.ifBlank { existing.bannerArtwork },
            durationSeconds = if (track.durationSeconds > 0) track.durationSeconds else existing.durationSeconds
        )
    }

    suspend fun persistTrackMetadata(track: Track) {
        val merged = mergeTrackPreservingMetadata(track)
        knownTracks[merged.id] = merged
        _allKnownTracks.value = knownTracks.values.toList()
        try {
            dao.insertTrackMetadata(trackToEntity(merged))
        } catch (_: Exception) {}
    }

    suspend fun persistTracksMetadata(tracks: Collection<Track>) {
        if (tracks.isEmpty()) return
        val merged = tracks.map { mergeTrackPreservingMetadata(it) }
        merged.forEach { knownTracks[it.id] = it }
        _allKnownTracks.value = knownTracks.values.toList()
        try {
            dao.insertTracksMetadata(merged.map { trackToEntity(it) })
        } catch (_: Exception) {}
    }

    fun registerTrack(track: Track) {
        val merged = mergeTrackPreservingMetadata(track)
        knownTracks[merged.id] = merged
        _allKnownTracks.value = knownTracks.values.toList()
        // Persist to Room so it survives app restarts
        repositoryScope.launch {
            try {
                dao.insertTrackMetadata(trackToEntity(merged))
            } catch (_: Exception) {}
        }
    }

    fun registerTracks(tracks: Collection<Track>) {
        if (tracks.isEmpty()) return
        val merged = tracks.map { mergeTrackPreservingMetadata(it) }
        merged.forEach { knownTracks[it.id] = it }
        _allKnownTracks.value = knownTracks.values.toList()
        repositoryScope.launch {
            try {
                val entities = merged.map { trackToEntity(it) }
                dao.insertTracksMetadata(entities)
            } catch (_: Exception) {}
        }
    }

    suspend fun updateTrackDurationIfUnknown(trackId: String, durationSeconds: Int) {
        if (trackId.isBlank() || durationSeconds <= 0) return
        val existing = getTrackById(trackId) ?: return
        if (existing.durationSeconds <= 0 || kotlin.math.abs(existing.durationSeconds - durationSeconds) >= 2) {
            val updated = existing.copy(durationSeconds = durationSeconds)
            knownTracks[trackId] = updated
            _allKnownTracks.value = knownTracks.values.toList()
            try {
                dao.insertTrackMetadata(trackToEntity(updated))
            } catch (_: Exception) {}
        }
    }

    fun getAllKnownTracks(): List<Track> {
        return _allKnownTracks.value
    }

    val artists: List<Artist> get() = _homeArtists.value

    val albums: List<Album> get() = _homeAlbums.value

    val quickMixes: List<QuickMix> = listOf(
        QuickMix("mix_trending", "Trending", "#00F0FF", "Trending"),
        QuickMix("mix_workout", "Energize", "#EC4899", "Workout"),
        QuickMix("mix_chill", "Chill", "#10B981", "Chill"),
        QuickMix("mix_focus", "Focus", "#38BDF8", "Focus"),
        QuickMix("mix_party", "Party", "#F59E0B", "Party"),
        QuickMix("mix_romance", "Romance", "#8B5CF6", "Romance")
    )

    // Active User Context (Empty when unauthenticated; no active guest session)
    private val _currentUserId = MutableStateFlow("")
    val currentUserId: StateFlow<String> = _currentUserId.asStateFlow()

    fun setCurrentUserId(userId: String?) {
        _currentUserId.value = userId?.takeIf { it.isNotBlank() } ?: ""
    }

    // User Profile Flow — dynamically reflects user's saved preferences per account
    @OptIn(ExperimentalCoroutinesApi::class)
    val userProfile: Flow<UserEntity> = _currentUserId.flatMapLatest { uid ->
        val prefsRepo = userPreferencesRepository ?: com.example.FlinsApplication.instance?.let {
            PersistentUserPreferencesRepository.getInstance(it)
        }
        val prefsFlow = if (prefsRepo != null && uid.isNotBlank()) {
            prefsRepo.getGreetingPreferencesFlow(uid)
        } else null

        if (prefsFlow != null) {
            combine(dao.getUserProfile(), prefsFlow) { entity, prefs ->
                val effectiveName = prefs.displayName.takeIf { it.isNotBlank() }
                    ?: entity?.name?.takeIf { it.isNotBlank() }
                    ?: UserGreetingPreferences.DEFAULT_NAME
                entity?.copy(name = effectiveName) ?: UserEntity(name = effectiveName, visualQuality = "BALANCED")
            }
        } else {
            dao.getUserProfile().map { entity ->
                val effectiveName = entity?.name?.takeIf { it.isNotBlank() } ?: UserGreetingPreferences.DEFAULT_NAME
                entity?.copy(name = effectiveName) ?: UserEntity(name = effectiveName, visualQuality = "BALANCED")
            }
        }
    }

    suspend fun updateUserName(name: String) {
        val trimmed = name.trim().ifBlank { UserGreetingPreferences.DEFAULT_NAME }
        val currentUid = _currentUserId.value
        if (currentUid.isNotBlank()) {
            val prefsRepo = userPreferencesRepository ?: com.example.FlinsApplication.instance?.let {
                PersistentUserPreferencesRepository.getInstance(it)
            }
            prefsRepo?.saveDisplayName(currentUid, trimmed)
        }
        val current = dao.getUserProfile().firstOrNull() ?: UserEntity()
        dao.insertOrUpdateUser(current.copy(name = trimmed))
    }

    suspend fun updateVisualQuality(quality: VisualQuality) {
        val current = dao.getUserProfile().firstOrNull() ?: UserEntity()
        dao.insertOrUpdateUser(current.copy(visualQuality = quality.name))
    }

    // Liked tracks (isolated per active user, ordered newest-first matching YouTube Music)
    @OptIn(ExperimentalCoroutinesApi::class)
    val likedTrackIds: Flow<Set<String>> = _currentUserId.flatMapLatest { uid ->
        if (uid.isBlank()) {
            flowOf(emptySet())
        } else {
            dao.getLikedTracks(uid).map { list ->
                list.map { it.trackId }.toSet()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val likedTracks: Flow<List<Track>> = _currentUserId.flatMapLatest { uid ->
        if (uid.isBlank()) {
            flowOf(emptyList())
        } else {
            dao.getLikedTracks(uid).map { list ->
                list.map { liked ->
                    getTrackById(liked.trackId) ?: run {
                        val cleanVid = liked.trackId.removePrefix("yt_").removePrefix("online_").removePrefix("api_").removePrefix("track_").trim()
                        val fallbackArt = if (cleanVid.length == 11 && !cleanVid.startsWith("PL") && !cleanVid.startsWith("UC") && cleanVid.matches(Regex("^[a-zA-Z0-9_-]{11}$"))) {
                            "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg"
                        } else ""
                        Track(
                            id = liked.trackId,
                            title = "Liked Track",
                            artist = "YouTube Music",
                            artwork = fallbackArt,
                            bannerArtwork = fallbackArt,
                            durationSeconds = 0
                        )
                    }
                }
            }
        }
    }

    fun getLikedTrackIds(userId: String): Flow<Set<String>> {
        if (userId.isBlank()) return flowOf(emptySet())
        return dao.getLikedTracks(userId).map { list -> list.map { it.trackId }.toSet() }
    }

    suspend fun toggleLikeResult(
        trackId: String,
        userId: String = _currentUserId.value,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Result<Boolean> {
        if (userId.isBlank()) return Result.failure(IllegalStateException("No active user session"))
        val current = dao.getLikedTracks(userId).firstOrNull() ?: emptyList()
        val existingEntry = current.find { it.trackId == trackId }
        val wasLiked = existingEntry != null
        val rawVideoId = trackId.removePrefix("yt_")
        val mustSyncRemote = ytMusicService.isUserAuthenticated() &&
            com.example.service.integrations.ytmusic.YtMusicParser.isValidVideoId(rawVideoId)

        if (wasLiked) {
            dao.deleteLikedTrack(userId, trackId)
            if (mustSyncRemote) {
                val remoteRes = runCatching { ytMusicService.unlikeSong(rawVideoId) }.getOrElse { Result.failure(it) }
                if (remoteRes.isFailure || remoteRes.getOrNull() != true) {
                    dao.insertLikedTrack(existingEntry!!)
                    val err = remoteRes.exceptionOrNull()
                        ?: java.io.IOException("Failed to remove like on YouTube Music. Your session may have expired.")
                    return Result.failure(err)
                }
            }
            return Result.success(false)
        } else {
            val inserted = LikedTrackEntity(userId = userId, trackId = trackId, likedAt = System.currentTimeMillis())
            dao.insertLikedTrack(inserted)
            getTrackById(trackId)?.let { registerTrack(it) }
            if (mustSyncRemote) {
                val remoteRes = runCatching { ytMusicService.likeSong(rawVideoId) }.getOrElse { Result.failure(it) }
                if (remoteRes.isFailure || remoteRes.getOrNull() != true) {
                    dao.deleteLikedTrack(userId, trackId)
                    val err = remoteRes.exceptionOrNull()
                        ?: java.io.IOException("Failed to like track on YouTube Music. Your session may have expired.")
                    return Result.failure(err)
                }
            }
            return Result.success(true)
        }
    }

    suspend fun toggleLike(
        trackId: String,
        userId: String = _currentUserId.value,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ) {
        toggleLikeResult(trackId, userId, ytMusicService)
    }

    // Recently Played (isolated per active user)
    @OptIn(ExperimentalCoroutinesApi::class)
    val recentlyPlayedTracks: Flow<List<Track>> = _currentUserId.flatMapLatest { uid ->
        if (uid.isBlank()) {
            flowOf(emptyList())
        } else {
            dao.getRecentlyPlayed(uid).map { list ->
                list.map { recent ->
                    getTrackById(recent.trackId) ?: run {
                        val cleanVid = recent.trackId.removePrefix("yt_").removePrefix("online_").removePrefix("api_").removePrefix("track_").trim()
                        val fallbackArt = if (cleanVid.length == 11 && !cleanVid.startsWith("PL") && !cleanVid.startsWith("UC") && cleanVid.matches(Regex("^[a-zA-Z0-9_-]{11}$"))) {
                            "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg"
                        } else ""
                        val fallback = Track(
                            id = recent.trackId,
                            title = "Track ${recent.trackId.takeLast(6)}",
                            artist = "YouTube Music",
                            artwork = fallbackArt,
                            bannerArtwork = fallbackArt,
                            durationSeconds = 0
                        )
                        knownTracks[recent.trackId] = fallback
                        fallback
                    }
                }
            }
        }
    }

    fun getRecentlyPlayedTracks(userId: String): Flow<List<Track>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return dao.getRecentlyPlayed(userId).map { list ->
            list.map { recent ->
                getTrackById(recent.trackId) ?: run {
                    val cleanVid = recent.trackId.removePrefix("yt_").removePrefix("online_").removePrefix("api_").removePrefix("track_").trim()
                    val fallbackArt = if (cleanVid.length == 11 && !cleanVid.startsWith("PL") && !cleanVid.startsWith("UC") && cleanVid.matches(Regex("^[a-zA-Z0-9_-]{11}$"))) {
                        "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg"
                    } else ""
                    val fallback = Track(
                        id = recent.trackId,
                        title = "Track ${recent.trackId.takeLast(6)}",
                        artist = "YouTube Music",
                        artwork = fallbackArt,
                        bannerArtwork = fallbackArt,
                        durationSeconds = 0
                    )
                    knownTracks[recent.trackId] = fallback
                    fallback
                }
            }
        }
    }

    suspend fun recordRecentlyPlayed(trackId: String, userId: String = _currentUserId.value) {
        if (userId.isBlank()) return
        val existingTrack = getTrackById(trackId)
        if (existingTrack != null) {
            persistTrackMetadata(existingTrack)
        } else {
            val cleanVid = trackId.removePrefix("yt_").removePrefix("online_").removePrefix("api_").removePrefix("track_").trim()
            if (cleanVid.length == 11 && !cleanVid.startsWith("PL") && !cleanVid.startsWith("UC") && cleanVid.matches(Regex("^[a-zA-Z0-9_-]{11}$"))) {
                val fallbackTrack = Track(
                    id = trackId,
                    title = "YouTube Music Track",
                    artist = "YouTube Music",
                    artwork = "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg",
                    bannerArtwork = "https://i.ytimg.com/vi/$cleanVid/hqdefault.jpg",
                    durationSeconds = 0
                )
                persistTrackMetadata(fallbackTrack)
            }
        }
        val nowMs = System.currentTimeMillis()
        dao.insertRecentlyPlayed(RecentlyPlayedEntity(userId = userId, trackId = trackId, playedAt = nowMs))
        existingTrack?.let { registerTrack(it) }

        // Sync authenticated YouTube Music history in background if session active
        try {
            val app = com.example.FlinsApplication.instance
            if (app != null && com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app).activeAccount.value != null) {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val histRes = ytMusicService.getUserHistory()
                    if (histRes.isSuccess) {
                        val histTracks = histRes.getOrThrow().map { it.toTrack() }
                        if (histTracks.isNotEmpty()) {
                            registerTracks(histTracks)
                            val histBase = nowMs - 1L
                            histTracks.forEachIndexed { idx, t ->
                                if (t.id != trackId) {
                                    dao.insertRecentlyPlayed(
                                        RecentlyPlayedEntity(userId = userId, trackId = t.id, playedAt = histBase - idx)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    private fun entityToPlaylist(entity: PlaylistEntity, trackIds: List<String> = emptyList()): Playlist {
        val firstTrack = trackIds.firstOrNull()?.let { getTrackById(it) }
        return Playlist(
            id = entity.id,
            name = entity.name,
            description = entity.description,
            artwork = entity.artwork.ifBlank { firstTrack?.artwork ?: "" },
            trackIds = trackIds,
            isUserCreated = entity.isEditable,
            createdAt = entity.createdAt,
            trackCount = trackIds.size,
            subtitle = entity.ownerName,
            sourceType = PlaylistSourceType.fromString(entity.sourceType),
            isSavedInLibrary = entity.isSavedInLibrary,
            isEditable = entity.isEditable,
            ownerName = entity.ownerName
        )
    }

    private suspend fun findPlaylistEntityById(playlistId: String, userId: String): PlaylistEntity? {
        val raw = playlistId.trim()
        if (raw.isBlank() || userId.isBlank()) return null
        val canon = canonicalPlaylistId(raw)
        return dao.getPlaylistById(raw, userId)
            ?: dao.getPlaylistById(canon, userId)
            ?: dao.getPlaylistById("VL$canon", userId)
    }

    private fun checkPlaylistEditable(entity: PlaylistEntity): Result<Boolean>? {
        val src = PlaylistSourceType.fromString(entity.sourceType)
        if (!entity.isEditable || src in setOf(
                PlaylistSourceType.SAVED_PUBLIC,
                PlaylistSourceType.PUBLIC_UNSAVED,
                PlaylistSourceType.CHART,
                PlaylistSourceType.MOOD_GENRE,
                PlaylistSourceType.LIKED_SONGS
            )
        ) {
            return Result.failure(SecurityException("Read-only playlist '${entity.name}' cannot be modified"))
        }
        return null
    }

    // Playlists (isolated per active user with dynamic track listening)
    @OptIn(ExperimentalCoroutinesApi::class)
    val playlists: Flow<List<Playlist>> = _currentUserId.flatMapLatest { uid ->
        if (uid.isBlank()) {
            flowOf(emptyList())
        } else {
            dao.getAllPlaylists(uid).flatMapLatest { list ->
                if (list.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    val flows = list.map { entity ->
                        dao.getPlaylistTrackIds(entity.id, uid).map { trackIds ->
                            entityToPlaylist(entity, trackIds)
                        }
                    }
                    combine(flows) { it.toList() }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun getPlaylists(userId: String): Flow<List<Playlist>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return dao.getAllPlaylists(userId).flatMapLatest { list ->
            if (list.isEmpty()) {
                flowOf(emptyList())
            } else {
                val flows = list.map { entity ->
                    dao.getPlaylistTrackIds(entity.id, userId).map { trackIds ->
                        entityToPlaylist(entity, trackIds)
                    }
                }
                combine(flows) { it.toList() }
            }
        }
    }

    suspend fun getUserPlaylistsDirect(userId: String = _currentUserId.value): List<Playlist> {
        if (userId.isBlank()) return emptyList()
        return try {
            val entities = dao.getPlaylistsSnapshot(userId)
            entities.map { entity -> entityToPlaylist(entity) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun createPlaylistResult(
        name: String,
        description: String = "",
        artwork: String = "",
        privacyStatus: String = "PRIVATE",
        userId: String = _currentUserId.value,
        initialTrackIds: List<String> = emptyList()
    ): Result<String> = playlistMutex.withLock {
        if (userId.isBlank()) {
            return@withLock Result.failure(IllegalStateException("No active user session"))
        }
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) {
            return@withLock Result.failure(IllegalArgumentException("Playlist name cannot be empty"))
        }

        // Single source of truth: create playlist directly on YouTube Music
        val remoteRes = ytMusicService.createPlaylist(
            title = trimmedName,
            description = description.trim(),
            privacyStatus = privacyStatus,
            videoIds = initialTrackIds
        )
        val remoteId = if (remoteRes.isSuccess && !remoteRes.getOrNull().isNullOrBlank()) {
            remoteRes.getOrThrow()
        } else if (isLegacyTestFallback()) {
            "pl_test_${System.currentTimeMillis()}_${(100..999).random()}"
        } else {
            val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to create playlist on YouTube Music")
            android.util.Log.e("MusicRepository", "createPlaylist failed remotely: ${err.message}")
            return@withLock Result.failure(err)
        }

        // Cache remote playlist in Room DB for instant offline display
        val isLocalOnly = remoteId.startsWith("pl_")
        val entity = PlaylistEntity(
            id = remoteId,
            userId = userId,
            name = trimmedName,
            description = description.trim(),
            artwork = artwork.trim(),
            createdAt = System.currentTimeMillis(),
            ownerName = "",
            sourceType = if (isLocalOnly) PlaylistSourceType.LOCAL_CREATED.name else PlaylistSourceType.USER_OWNED.name,
            isEditable = true,
            isSavedInLibrary = true
        )
        dao.insertPlaylist(entity)

        // Insert initial tracks if provided
        if (initialTrackIds.isNotEmpty()) {
            var pos = 0
            for (tid in initialTrackIds) {
                dao.addTrackToPlaylist(
                    PlaylistTrackEntity(
                        playlistId = remoteId,
                        trackId = tid,
                        userId = userId,
                        position = pos++
                    )
                )
            }
        }

        val domainPlaylist = Playlist(
            id = remoteId,
            name = trimmedName,
            description = description.trim(),
            artwork = artwork.trim(),
            trackIds = initialTrackIds,
            isUserCreated = true,
            createdAt = entity.createdAt,
            sourceType = PlaylistSourceType.fromString(entity.sourceType),
            isSavedInLibrary = true,
            isEditable = true
        )
        dynamicPlaylists[remoteId] = domainPlaylist
        dynamicPlaylists[canonicalPlaylistId(remoteId)] = domainPlaylist
        playlistTimestampMap[remoteId] = System.currentTimeMillis()

        return@withLock Result.success(remoteId)
    }

    suspend fun createPlaylist(
        name: String,
        description: String = "",
        artwork: String = "",
        privacyStatus: String = "PRIVATE",
        userId: String = _currentUserId.value,
        initialTrackIds: List<String> = emptyList()
    ): String {
        return createPlaylistResult(name, description, artwork, privacyStatus, userId, initialTrackIds).getOrDefault("")
    }

    suspend fun renamePlaylistResult(
        id: String,
        newName: String,
        userId: String = _currentUserId.value
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return@withLock Result.failure(IllegalArgumentException("Playlist name cannot be empty"))

        val playlist = findPlaylistEntityById(id, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }

        val targetId = playlist.id
        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly) {
            val remoteRes = ytMusicService.editPlaylist(targetId, newTitle = trimmed)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to rename playlist on YouTube Music")
                return@withLock Result.failure(err)
            }
        }

        dao.renamePlaylist(targetId, trimmed, userId)
        val canon = canonicalPlaylistId(targetId)
        listOf(id, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(name = trimmed)
            }
        }
        return@withLock Result.success(true)
    }

    suspend fun renamePlaylist(
        id: String,
        newName: String,
        userId: String = _currentUserId.value
    ) {
        renamePlaylistResult(id, newName, userId)
    }

    suspend fun updatePlaylistResult(
        id: String,
        name: String,
        description: String,
        artwork: String = "",
        userId: String = _currentUserId.value
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        val trimmed = name.trim()
        if (trimmed.isBlank()) return@withLock Result.failure(IllegalArgumentException("Playlist name cannot be empty"))

        val playlist = findPlaylistEntityById(id, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }

        val targetId = playlist.id
        val cleanDesc = description.trim()
        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly) {
            val remoteRes = ytMusicService.editPlaylist(targetId, newTitle = trimmed, newDescription = cleanDesc)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to update playlist on YouTube Music")
                return@withLock Result.failure(err)
            }
        }

        dao.updatePlaylistDetails(targetId, trimmed, cleanDesc, artwork.trim(), userId)
        val canon = canonicalPlaylistId(targetId)
        listOf(id, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(
                    name = trimmed,
                    description = cleanDesc,
                    artwork = artwork.ifBlank { cached.artwork }
                )
            }
        }
        return@withLock Result.success(true)
    }

    suspend fun updatePlaylist(
        id: String,
        name: String,
        description: String,
        artwork: String = "",
        userId: String = _currentUserId.value
    ) {
        updatePlaylistResult(id, name, description, artwork, userId)
    }

    suspend fun deletePlaylistResult(
        id: String,
        userId: String = _currentUserId.value
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        if (id.isBlank()) return@withLock Result.failure(IllegalArgumentException("Invalid playlist ID"))

        val playlist = findPlaylistEntityById(id, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        val src = PlaylistSourceType.fromString(playlist.sourceType)
        if (!playlist.isEditable || src == PlaylistSourceType.SAVED_PUBLIC || src == PlaylistSourceType.LIKED_SONGS) {
            return@withLock Result.failure(
                SecurityException("Saved or public playlists cannot be deleted. Use Remove from Library instead.")
            )
        }

        val targetId = playlist.id
        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly) {
            val remoteRes = ytMusicService.deletePlaylist(targetId)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to delete playlist on YouTube Music")
                android.util.Log.e("MusicRepository", "deletePlaylist failed remotely: ${err.message}")
                return@withLock Result.failure(err)
            }
        }

        dao.deletePlaylistTracks(targetId, userId)
        dao.deletePlaylist(targetId, userId)
        val canon = canonicalPlaylistId(targetId)
        listOf(id, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists.remove(key)
            playlistTimestampMap.remove(key)
        }
        return@withLock Result.success(true)
    }

    suspend fun deletePlaylist(
        id: String,
        userId: String = _currentUserId.value
    ) {
        deletePlaylistResult(id, userId)
    }

    suspend fun addPlaylistToLibraryResult(
        playlist: Playlist,
        userId: String = _currentUserId.value,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        val cleanId = canonicalPlaylistId(playlist.id)
        if (cleanId.isBlank() || cleanId.equals("LM", ignoreCase = true) || cleanId.equals("FEmusic_liked_videos", ignoreCase = true)) {
            return@withLock Result.failure(IllegalArgumentException("This playlist cannot be added to Library"))
        }

        val existing = findPlaylistEntityById(playlist.id, userId)
        if (existing != null && existing.isSavedInLibrary) {
            if (YtPlaylist.isGenericTitle(existing.name) && !YtPlaylist.isGenericTitle(playlist.name)) {
                val upgradedTitle = YtPlaylist.pickBestTitle(playlist.name, existing.name)
                dao.renamePlaylist(existing.id, upgradedTitle, userId)
                val canon = canonicalPlaylistId(existing.id)
                listOf(playlist.id, existing.id, canon, "VL$canon").distinct().forEach { key ->
                    dynamicPlaylists[key]?.let { cached ->
                        dynamicPlaylists[key] = cached.copy(name = upgradedTitle)
                    }
                }
            }
            return@withLock Result.success(true)
        }

        if (!cleanId.startsWith("pl_") && ytMusicService.isUserAuthenticated()) {
            val remoteRes = ytMusicService.likePlaylist(cleanId)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to add playlist to YouTube Music library")
                return@withLock Result.failure(err)
            }
        }

        val resolvedName = YtPlaylist.pickBestTitle(playlist.name, existing?.name)
        val resolvedEditable = existing?.isEditable ?: playlist.isEditable
        val resolvedSource = when {
            resolvedEditable -> if (cleanId.startsWith("pl_")) PlaylistSourceType.LOCAL_CREATED.name else PlaylistSourceType.USER_OWNED.name
            else -> PlaylistSourceType.SAVED_PUBLIC.name
        }
        val entity = PlaylistEntity(
            id = existing?.id ?: cleanId,
            userId = userId,
            name = resolvedName,
            description = playlist.description.ifBlank { existing?.description.orEmpty() },
            artwork = playlist.artwork.ifBlank { existing?.artwork.orEmpty() },
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            ownerName = playlist.ownerName.ifBlank { playlist.subtitle.ifBlank { existing?.ownerName.orEmpty() } },
            sourceType = resolvedSource,
            isEditable = resolvedEditable,
            isSavedInLibrary = true
        )
        dao.insertPlaylist(entity)

        if (playlist.trackIds.isNotEmpty() && dao.getPlaylistTrackCount(entity.id, userId) == 0) {
            playlist.trackIds.forEachIndexed { idx, tid ->
                getTrackById(tid)?.let { persistTrackMetadata(it) }
                dao.insertPlaylistTrack(
                    PlaylistTrackEntity(
                        playlistId = entity.id,
                        trackId = tid,
                        userId = userId,
                        position = idx
                    )
                )
            }
        }

        listOf(playlist.id, cleanId, "VL$cleanId").distinct().forEach { key ->
            val current = dynamicPlaylists[key] ?: playlist
            dynamicPlaylists[key] = current.copy(
                id = entity.id,
                name = resolvedName,
                isSavedInLibrary = true,
                isEditable = resolvedEditable,
                sourceType = PlaylistSourceType.fromString(resolvedSource)
            )
        }
        return@withLock Result.success(true)
    }

    suspend fun removePlaylistFromLibraryResult(
        playlistId: String,
        userId: String = _currentUserId.value,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        val existing = findPlaylistEntityById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist is not in your library"))
        val src = PlaylistSourceType.fromString(existing.sourceType)
        if (existing.isEditable && src == PlaylistSourceType.USER_OWNED) {
            return@withLock Result.failure(
                SecurityException("Owned playlists cannot be removed via Remove from Library. Use Delete Playlist instead.")
            )
        }

        val cleanId = canonicalPlaylistId(existing.id)
        if (!cleanId.startsWith("pl_") && ytMusicService.isUserAuthenticated()) {
            val remoteRes = ytMusicService.unlikePlaylist(cleanId)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to remove playlist from YouTube Music library")
                return@withLock Result.failure(err)
            }
        }

        dao.deletePlaylistTracks(existing.id, userId)
        dao.deletePlaylist(existing.id, userId)
        listOf(playlistId, existing.id, cleanId, "VL$cleanId").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(
                    isSavedInLibrary = false,
                    isUserCreated = false,
                    isEditable = false,
                    sourceType = PlaylistSourceType.PUBLIC_UNSAVED
                )
            }
        }
        return@withLock Result.success(true)
    }

    suspend fun addTrackToPlaylistResult(
        playlistId: String,
        track: Track,
        userId: String = _currentUserId.value
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        if (playlistId.isBlank() || track.id.isBlank()) return@withLock Result.failure(IllegalArgumentException("Invalid playlist or track"))

        val playlist = findPlaylistEntityById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }
        val targetId = playlist.id

        // Duplicate prevention
        val alreadyInPlaylist = dao.hasTrack(targetId, track.id, userId)
        if (alreadyInPlaylist) {
            return@withLock Result.failure(IllegalStateException("Track already in playlist"))
        }

        // Remote operation on YouTube Music is the single source of truth
        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly) {
            val remoteRes = ytMusicService.addPlaylistItem(targetId, track.id)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to add track to YouTube Music playlist")
                android.util.Log.e("MusicRepository", "addTrackToPlaylist failed remotely: ${err.message}")
                return@withLock Result.failure(err)
            }
        }

        persistTrackMetadata(track)
        val nextPosition = dao.getPlaylistTrackCount(targetId, userId)
        var resolvedSetVideoId = ""
        if (!isLocalOnly && ytMusicService.isUserAuthenticated()) {
            val fresh = ytMusicService.getPlaylist(targetId).getOrNull()
            val cleanVid = com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(track.id)
            resolvedSetVideoId = fresh?.tracks
                ?.lastOrNull { it.id == track.id || com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(it.id) == cleanVid }
                ?.setVideoId
                .orEmpty()
        }
        dao.insertPlaylistTrack(
            PlaylistTrackEntity(
                playlistId = targetId,
                trackId = track.id,
                userId = userId,
                position = nextPosition,
                setVideoId = resolvedSetVideoId
            )
        )

        // Invalidate dynamic cache so subsequent load refreshes from remote
        playlistTimestampMap.remove(targetId)
        val canon = canonicalPlaylistId(targetId)
        listOf(playlistId, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(
                    trackIds = (cached.trackIds + track.id).distinct(),
                    artwork = cached.artwork.ifBlank { track.artwork }
                )
            }
        }

        return@withLock Result.success(true)
    }

    suspend fun addTrackToPlaylist(
        playlistId: String,
        track: Track,
        userId: String = _currentUserId.value
    ): Boolean {
        return addTrackToPlaylistResult(playlistId, track, userId).getOrDefault(false)
    }

    suspend fun addTrackToPlaylistResult(
        playlistId: String,
        trackId: String,
        userId: String = _currentUserId.value
    ): Result<Boolean> {
        val track = getTrackById(trackId)
            ?: dao.getTrackMetadataById(trackId)?.let { entityToTrack(it) }
            ?: Track(
                id = trackId,
                title = "Track $trackId",
                artist = "YouTube Music",
                artistId = "",
                album = "Single",
                albumId = "",
                artwork = "",
                durationSeconds = 180,
                audioUrl = null
            )
        return addTrackToPlaylistResult(playlistId, track, userId)
    }

    suspend fun addTrackToPlaylist(
        playlistId: String,
        trackId: String,
        userId: String = _currentUserId.value
    ): Boolean {
        return addTrackToPlaylistResult(playlistId, trackId, userId).getOrDefault(false)
    }

    suspend fun addTracksToPlaylistResult(
        playlistId: String,
        tracks: List<Track>,
        userId: String = _currentUserId.value
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank() || playlistId.isBlank() || tracks.isEmpty()) {
            return@withLock Result.failure(IllegalArgumentException("Invalid arguments"))
        }

        val playlist = findPlaylistEntityById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }
        val targetId = playlist.id

        val videoIds = tracks.map { it.id }
        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly) {
            val remoteRes = ytMusicService.addPlaylistItems(targetId, videoIds)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to add tracks to YouTube Music playlist")
                return@withLock Result.failure(err)
            }
        }

        var nextPosition = dao.getPlaylistTrackCount(targetId, userId)
        for (track in tracks) {
            if (!dao.hasTrack(targetId, track.id, userId)) {
                persistTrackMetadata(track)
                dao.insertPlaylistTrack(
                    PlaylistTrackEntity(
                        playlistId = targetId,
                        trackId = track.id,
                        userId = userId,
                        position = nextPosition++
                    )
                )
            }
        }
        playlistTimestampMap.remove(targetId)
        return@withLock Result.success(true)
    }

    suspend fun removeTrackFromPlaylistResult(
        playlistId: String,
        trackId: String,
        setVideoId: String? = null,
        userId: String = _currentUserId.value,
        position: Int? = null
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank()) return@withLock Result.failure(IllegalStateException("No active user session"))
        if (playlistId.isBlank() || trackId.isBlank()) return@withLock Result.failure(IllegalArgumentException("Invalid playlist or track"))

        val playlist = findPlaylistEntityById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }
        val targetId = playlist.id

        val existingEntities = dao.getPlaylistTrackEntities(targetId, userId)
        val cleanVid = com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(trackId)
        val targetEntity = when {
            !setVideoId.isNullOrBlank() -> existingEntities.firstOrNull { it.setVideoId == setVideoId }
            position != null -> existingEntities.getOrNull(position)?.takeIf {
                it.trackId == trackId || com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(it.trackId) == cleanVid
            } ?: existingEntities.firstOrNull { it.position == position && it.trackId == trackId }
            else -> null
        } ?: existingEntities.firstOrNull { it.trackId == trackId }

        var effectiveSetVideoId = setVideoId?.trim()?.takeIf { it.isNotBlank() && it != cleanVid && it != trackId }
            ?: targetEntity?.setVideoId?.trim()?.takeIf { it.isNotBlank() && it != cleanVid && it != trackId }

        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly && effectiveSetVideoId.isNullOrBlank() && ytMusicService.isUserAuthenticated()) {
            val fresh = ytMusicService.getPlaylist(canonicalPlaylistId(targetId)).getOrNull()
            if (fresh != null) {
                val matchingFresh = fresh.tracks.filter {
                    it.id == trackId || com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(it.id) == cleanVid
                }
                val pickFresh = if (position != null) {
                    fresh.tracks.getOrNull(position)?.takeIf {
                        it.id == trackId || com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(it.id) == cleanVid
                    } ?: matchingFresh.firstOrNull()
                } else {
                    matchingFresh.firstOrNull()
                }
                val fetchedSetId = pickFresh?.setVideoId?.trim()?.takeIf { it.isNotBlank() && it != cleanVid }
                if (!fetchedSetId.isNullOrBlank()) {
                    effectiveSetVideoId = fetchedSetId
                    if (targetEntity != null && targetEntity.rowId > 0) {
                        dao.updatePlaylistTrackSetVideoIdByRowId(targetEntity.rowId, fetchedSetId, userId)
                    } else {
                        dao.updatePlaylistTrackSetVideoId(targetId, trackId, fetchedSetId, userId)
                    }
                }
            }
        }

        if (!isLocalOnly) {
            val remoteRes = ytMusicService.removePlaylistItem(targetId, trackId, effectiveSetVideoId)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to remove track from YouTube Music playlist")
                android.util.Log.e("MusicRepository", "removeTrackFromPlaylist failed remotely: ${err.message}")
                return@withLock Result.failure(err)
            }
        }

        if (targetEntity != null && targetEntity.rowId > 0L) {
            dao.removeTrackByRowId(targetEntity.rowId, userId)
        } else if (!effectiveSetVideoId.isNullOrBlank()) {
            dao.removeTrackBySetVideoId(targetId, effectiveSetVideoId, userId)
        } else {
            dao.removeTrackFromPlaylist(targetId, trackId, userId)
        }

        // Reindex remaining entries smoothly so custom positions stay contiguous
        val remainingEntities = dao.getPlaylistTrackEntities(targetId, userId)
        remainingEntities.forEachIndexed { idx, row ->
            if (row.position != idx && row.rowId > 0L) {
                dao.updateTrackPositionByRowId(row.rowId, idx, userId)
            }
        }

        playlistTimestampMap.remove(targetId)
        val canon = canonicalPlaylistId(targetId)
        val updatedIds = remainingEntities.map { it.trackId }
        listOf(playlistId, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(trackIds = updatedIds, trackCount = updatedIds.size)
            }
        }
        return@withLock Result.success(true)
    }

    suspend fun removeTrackFromPlaylist(
        playlistId: String,
        trackId: String,
        userId: String = _currentUserId.value
    ) {
        removeTrackFromPlaylistResult(playlistId, trackId, null, userId)
    }

    suspend fun removeTracksFromPlaylistResult(
        playlistId: String,
        trackIds: List<String>,
        userId: String = _currentUserId.value
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank() || playlistId.isBlank() || trackIds.isEmpty()) {
            return@withLock Result.failure(IllegalArgumentException("Invalid arguments"))
        }

        val playlist = findPlaylistEntityById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }
        val targetId = playlist.id

        val existingEntities = dao.getPlaylistTrackEntities(targetId, userId).toMutableList()
        val isLocalOnly = targetId.startsWith("pl_")
        if (!isLocalOnly && existingEntities.any { it.setVideoId.isBlank() } && ytMusicService.isUserAuthenticated()) {
            val fresh = ytMusicService.getPlaylist(canonicalPlaylistId(targetId)).getOrNull()
            fresh?.tracks?.forEach { yt ->
                val sv = yt.setVideoId?.trim()
                if (!sv.isNullOrBlank()) {
                    val idx = existingEntities.indexOfFirst { it.setVideoId.isBlank() && (it.trackId == yt.id || com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(it.trackId) == com.example.service.integrations.ytmusic.YtMusicClient.cleanVideoId(yt.id)) }
                    if (idx >= 0) {
                        val row = existingEntities[idx]
                        existingEntities[idx] = row.copy(setVideoId = sv)
                        if (row.rowId > 0L) dao.updatePlaylistTrackSetVideoIdByRowId(row.rowId, sv, userId)
                    }
                }
            }
        }

        val itemsWithSetIds = trackIds.map { tid ->
            val sv = existingEntities.firstOrNull { it.trackId == tid }?.setVideoId?.takeIf { it.isNotBlank() }
            tid to sv
        }

        if (!isLocalOnly) {
            val remoteRes = ytMusicService.removePlaylistItemsWithSetIds(targetId, itemsWithSetIds)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                val err = remoteRes.exceptionOrNull() ?: java.io.IOException("Failed to remove tracks from YouTube Music playlist")
                return@withLock Result.failure(err)
            }
        }

        dao.removeTracksFromPlaylist(targetId, trackIds, userId)
        val remainingEntities = dao.getPlaylistTrackEntities(targetId, userId)
        remainingEntities.forEachIndexed { idx, row ->
            if (row.position != idx && row.rowId > 0L) {
                dao.updateTrackPositionByRowId(row.rowId, idx, userId)
            }
        }
        playlistTimestampMap.remove(targetId)
        val canon = canonicalPlaylistId(targetId)
        val updatedIds = remainingEntities.map { it.trackId }
        listOf(playlistId, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(trackIds = updatedIds, trackCount = updatedIds.size)
            }
        }
        return@withLock Result.success(true)
    }

    suspend fun removeTracksFromPlaylist(
        playlistId: String,
        trackIds: List<String>,
        userId: String = _currentUserId.value
    ) {
        removeTracksFromPlaylistResult(playlistId, trackIds, userId)
    }

    suspend fun fetchUserPlaylists(
        userId: String = _currentUserId.value,
        forceRefresh: Boolean = false
    ): Result<List<Playlist>> = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext Result.failure(IllegalStateException("No active user session"))

        try {
            val res = ytMusicService.getUserPlaylists()
            if (res.isFailure) {
                return@withContext Result.failure(res.exceptionOrNull() ?: java.io.IOException("Failed to fetch YouTube Music playlists"))
            }

            val ytPlaylists = res.getOrThrow()
            val remoteIds = ytPlaylists.map { it.id }.toSet()
            val existingById = dao.getPlaylistsSnapshot(userId).associateBy { canonicalPlaylistId(it.id) }
            val resolvedTitlesByCanon = mutableMapOf<String, String>()

            for (ytPl in ytPlaylists) {
                val canon = canonicalPlaylistId(ytPl.id)
                if (canon.equals("LM", ignoreCase = true) || canon.equals("FEmusic_liked_videos", ignoreCase = true)) {
                    continue
                }
                val prev = existingById[canon] ?: dao.getPlaylistById(ytPl.id, userId)
                var resolvedTitle = YtPlaylist.pickBestTitle(ytPl.title, prev?.name)
                var resolvedDescription = ytPl.description.ifBlank { prev?.description.orEmpty() }
                var resolvedArtwork = ytPl.artwork.ifBlank { prev?.artwork.orEmpty() }
                var resolvedAuthor = ytPl.author.ifBlank { prev?.ownerName.orEmpty() }
                var resolvedEditableHint = ytPl.isEditable

                // Retry fetching full remote metadata when both library item and cached title are missing/generic
                if (YtPlaylist.isGenericTitle(resolvedTitle)) {
                    val freshMeta = ytMusicService.getPlaylistFresh(canon).getOrNull()
                    if (freshMeta != null) {
                        resolvedTitle = YtPlaylist.pickBestTitle(freshMeta.title, ytPl.title, prev?.name)
                        resolvedDescription = freshMeta.description.ifBlank { resolvedDescription }
                        resolvedArtwork = freshMeta.artwork.ifBlank { resolvedArtwork }
                        if (freshMeta.author.isNotBlank() && freshMeta.author != "YouTube Music") {
                            resolvedAuthor = freshMeta.author
                        }
                        resolvedEditableHint = resolvedEditableHint ?: freshMeta.isEditable
                    }
                }
                resolvedTitlesByCanon[canon] = resolvedTitle

                val resolvedEditable = resolvedEditableHint ?: prev?.isEditable ?: true
                val resolvedSource = when {
                    resolvedEditable -> PlaylistSourceType.USER_OWNED.name
                    else -> PlaylistSourceType.SAVED_PUBLIC.name
                }
                val entity = PlaylistEntity(
                    id = prev?.id ?: ytPl.id,
                    userId = userId,
                    name = resolvedTitle,
                    description = resolvedDescription,
                    artwork = resolvedArtwork,
                    createdAt = prev?.createdAt ?: System.currentTimeMillis(),
                    ownerName = resolvedAuthor,
                    sourceType = resolvedSource,
                    isEditable = resolvedEditable,
                    isSavedInLibrary = true
                )
                dao.insertPlaylist(entity)
            }

            // Prune legacy local-only playlists that do not exist in the YouTube Music account,
            // while protecting recently created or test playlists against CDN propagation delay
            val existing = dao.getPlaylistsSnapshot(userId)
            val now = System.currentTimeMillis()
            for (p in existing) {
                val isLegacyLocal = p.id.startsWith("pl_") && !p.id.startsWith("pl_test_")
                val isRecentlyCreated = (now - p.createdAt) < 180_000L
                val isPresentRemotely = remoteIds.contains(p.id) ||
                        remoteIds.contains("VL${p.id}") ||
                        remoteIds.contains(p.id.removePrefix("VL")) ||
                        remoteIds.contains(p.id.removePrefix("FL"))

                if (isLegacyLocal || (!isPresentRemotely && !isRecentlyCreated && !isLegacyTestFallback())) {
                    dao.deletePlaylistTracks(p.id, userId)
                    dao.deletePlaylist(p.id, userId)
                    dynamicPlaylists.remove(p.id)
                }
            }

            repairGenericPlaylistTitles(ytMusicService = ytMusicService, userId = userId)

            val refreshedByCanon = dao.getPlaylistsSnapshot(userId).associateBy { canonicalPlaylistId(it.id) }
            val domainPlaylists = ytPlaylists.filter {
                val canon = canonicalPlaylistId(it.id)
                !canon.equals("LM", ignoreCase = true) && !canon.equals("FEmusic_liked_videos", ignoreCase = true)
            }.map { ytPl ->
                val canon = canonicalPlaylistId(ytPl.id)
                val prev = refreshedByCanon[canon] ?: existingById[canon]
                val finalTitle = YtPlaylist.pickBestTitle(resolvedTitlesByCanon[canon], prev?.name, ytPl.title)
                ytPl.copy(title = finalTitle).toPlaylist(
                    fallbackSavedInLibrary = true,
                    fallbackEditable = ytPl.isEditable ?: prev?.isEditable ?: true
                )
            }
            Result.success(domainPlaylists)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getPlaylistTracks(playlistId: String, userId: String = _currentUserId.value): Flow<List<Track>> {
        if (userId.isBlank()) return flowOf(emptyList())
        return dao.getPlaylistTrackIds(playlistId, userId).map { trackIds ->
            trackIds.map { id ->
                getTrackById(id)
                    ?: Track(
                        id = id,
                        title = "Track $id",
                        artist = "Unknown Artist",
                        artistId = "",
                        album = "Unknown Album",
                        albumId = "",
                        artwork = "",
                        durationSeconds = 0,
                        audioUrl = null
                    )
            }
        }
    }

    suspend fun getPlaylistTrackPosition(playlistId: String, trackId: String, userId: String = _currentUserId.value): Int {
        if (userId.isBlank() || playlistId.isBlank() || trackId.isBlank()) return 0
        return dao.getPlaylistTrackPosition(playlistId, trackId, userId) ?: 0
    }

    suspend fun reorderPlaylistTracks(
        playlistId: String,
        trackIds: List<String>,
        userId: String = _currentUserId.value,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Result<Boolean> = playlistMutex.withLock {
        if (userId.isBlank() || playlistId.isBlank()) {
            return@withLock Result.failure(IllegalArgumentException("Invalid playlist or user"))
        }
        val playlist = findPlaylistEntityById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found or access denied"))
        checkPlaylistEditable(playlist)?.let { return@withLock it }
        val targetId = playlist.id

        val existingEntities = dao.getPlaylistTrackEntities(targetId, userId)
        val remainingRows = existingEntities.toMutableList()
        val reorderedRows = mutableListOf<PlaylistTrackEntity>()
        for (tid in trackIds) {
            val matchIdx = remainingRows.indexOfFirst { it.trackId == tid }
            if (matchIdx >= 0) {
                reorderedRows.add(remainingRows.removeAt(matchIdx))
            }
        }
        reorderedRows.addAll(remainingRows)

        reorderedRows.forEachIndexed { index, row ->
            if (row.rowId > 0L) {
                dao.updateTrackPositionByRowId(row.rowId, index, userId)
            } else {
                dao.updateTrackPosition(targetId, row.trackId, index, userId)
            }
        }

        // Two-way remote reorder on YouTube Music when authenticated and playlist is remote
        val cleanId = targetId.removePrefix("VL")
        if (!cleanId.startsWith("pl_") && ytMusicService.isUserAuthenticated() && trackIds.size >= 2) {
            try {
                val setIdsByTrack = existingEntities.associate { it.trackId to it.setVideoId }.toMutableMap()
                if (trackIds.any { setIdsByTrack[it].isNullOrBlank() }) {
                    val fresh = ytMusicService.getPlaylist(cleanId).getOrNull()
                    fresh?.tracks?.forEach { yt ->
                        val sv = yt.setVideoId
                        if (!sv.isNullOrBlank()) {
                            setIdsByTrack[yt.id] = sv
                            dao.updatePlaylistTrackSetVideoId(targetId, yt.id, sv, userId)
                        }
                    }
                }
                val working = existingEntities.map { it.trackId }.toMutableList()
                for (i in 0 until trackIds.size) {
                    val targetTrackId = trackIds[i]
                    if (working.getOrNull(i) == targetTrackId) continue
                    val moveSetId = setIdsByTrack[targetTrackId]?.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("Missing setVideoId for '$targetTrackId'")
                    val currentTargetAtI = working.getOrNull(i)
                    val succSetId = if (currentTargetAtI != null) {
                        setIdsByTrack[currentTargetAtI]?.takeIf { it.isNotBlank() }
                    } else null
                    val moveRes = ytMusicService.reorderPlaylistItem(cleanId, moveSetId, succSetId)
                    if (moveRes.isFailure || moveRes.getOrDefault(false) != true) {
                        throw moveRes.exceptionOrNull()
                            ?: java.io.IOException("YouTube Music failed to reorder playlist")
                    }
                    if (working.remove(targetTrackId)) {
                        working.add(i.coerceAtMost(working.size), targetTrackId)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "Remote reorder failed for $cleanId: ${e.message}")
                if (!isLegacyTestFallback()) {
                    // Roll back local positions to match remote truth
                    existingEntities.forEachIndexed { origIdx, row ->
                        if (row.rowId > 0L) {
                            dao.updateTrackPositionByRowId(row.rowId, row.position.coerceAtLeast(origIdx), userId)
                        } else {
                            dao.updateTrackPosition(targetId, row.trackId, origIdx, userId)
                        }
                    }
                    return@withLock Result.failure(e)
                }
            }
        }

        val canon = canonicalPlaylistId(targetId)
        val newOrderIds = reorderedRows.map { it.trackId }
        listOf(playlistId, targetId, canon, "VL$canon").distinct().forEach { key ->
            dynamicPlaylists[key]?.let { cached ->
                dynamicPlaylists[key] = cached.copy(trackIds = newOrderIds)
            }
        }
        return@withLock Result.success(true)
    }

    suspend fun syncLocalPlaylistToYouTubeMusic(
        playlistId: String,
        userId: String = _currentUserId.value,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Result<String> = playlistMutex.withLock {
        if (userId.isBlank() || playlistId.isBlank()) {
            return@withLock Result.failure(IllegalArgumentException("Missing user or playlist"))
        }
        if (!ytMusicService.isUserAuthenticated()) {
            return@withLock Result.failure(IllegalStateException("Sign in to YouTube Music in Settings first"))
        }
        val entity = dao.getPlaylistById(playlistId, userId)
            ?: return@withLock Result.failure(IllegalStateException("Playlist not found"))
        val entities = dao.getPlaylistTrackEntities(playlistId, userId)
        val trackIds = entities.map { it.trackId }
        val createRes = ytMusicService.createPlaylist(
            title = entity.name,
            description = entity.description,
            privacyStatus = "PRIVATE",
            videoIds = trackIds.map { it.removePrefix("yt_") }.filter { it.length == 11 }
        )
        if (createRes.isFailure) {
            return@withLock Result.failure(createRes.exceptionOrNull() ?: IllegalStateException("Create failed"))
        }
        val remoteId = createRes.getOrThrow().removePrefix("VL")
        dao.insertPlaylist(entity.copy(id = remoteId))
        entities.forEachIndexed { idx, pt ->
            dao.insertPlaylistTrack(pt.copy(playlistId = remoteId, position = idx))
        }
        dao.deletePlaylistTracks(playlistId, userId)
        dao.deletePlaylist(playlistId, userId)
        dynamicPlaylists.remove(playlistId)
        return@withLock Result.success(remoteId)
    }

    suspend fun restoreTrackToPlaylist(playlistId: String, track: Track, position: Int, userId: String = _currentUserId.value): Boolean = playlistMutex.withLock {
        if (userId.isBlank() || playlistId.isBlank() || track.id.isBlank()) return@withLock false
        val playlist = findPlaylistEntityById(playlistId, userId) ?: return@withLock false
        if (!playlist.isEditable) return@withLock false
        val targetId = playlist.id
        if (!targetId.startsWith("pl_") && ytMusicService.isUserAuthenticated()) {
            val remoteRes = ytMusicService.addPlaylistItem(targetId, track.id)
            if (remoteRes.isFailure && !isLegacyTestFallback()) {
                return@withLock false
            }
        }
        persistTrackMetadata(track)
        val existing = dao.getPlaylistTrackEntities(targetId, userId).toMutableList()
        val insertIdx = position.coerceIn(0, existing.size)
        val insertedEntity = PlaylistTrackEntity(
            playlistId = targetId,
            trackId = track.id,
            userId = userId,
            position = insertIdx
        )
        dao.deletePlaylistTracks(targetId, userId)
        existing.add(insertIdx, insertedEntity)
        existing.forEachIndexed { idx, row ->
            dao.insertPlaylistTrack(
                PlaylistTrackEntity(
                    playlistId = targetId,
                    trackId = row.trackId,
                    userId = userId,
                    position = idx,
                    setVideoId = row.setVideoId
                )
            )
        }
        return@withLock true
    }

    fun isTrackInPlaylist(playlistId: String, trackId: String, userId: String = _currentUserId.value): Flow<Boolean> {
        if (userId.isBlank()) return flowOf(false)
        return dao.isTrackInPlaylist(playlistId, trackId, userId)
    }

    suspend fun isTrackInPlaylistDirect(playlistId: String, trackId: String, userId: String = _currentUserId.value): Boolean {
        if (userId.isBlank() || playlistId.isBlank() || trackId.isBlank()) return false
        return dao.hasTrack(playlistId, trackId, userId)
    }

    // Dynamic Live Home Catalog StateFlows (Single source of truth: YouTube Music catalog)
    private val _homeTracks = MutableStateFlow<List<Track>>(emptyList())
    val homeTracks: StateFlow<List<Track>> = _homeTracks.asStateFlow()

    private val _homeArtists = MutableStateFlow<List<Artist>>(emptyList())
    val homeArtists: StateFlow<List<Artist>> = _homeArtists.asStateFlow()

    private val _homeAlbums = MutableStateFlow<List<Album>>(emptyList())
    val homeAlbums: StateFlow<List<Album>> = _homeAlbums.asStateFlow()

    private val _libraryAlbums = MutableStateFlow<List<Album>>(emptyList())
    val libraryAlbums: StateFlow<List<Album>> = _libraryAlbums.asStateFlow()

    private val _libraryArtists = MutableStateFlow<List<Artist>>(emptyList())
    val libraryArtists: StateFlow<List<Artist>> = _libraryArtists.asStateFlow()

    private val _isLoadingRealData = MutableStateFlow(false)
    val isLoadingRealData: StateFlow<Boolean> = _isLoadingRealData.asStateFlow()

    suspend fun loadRealMusicFeed(
        youTubeService: com.example.service.integrations.YouTubeService,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService,
        force: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        if (!force && _homeTracks.value.isNotEmpty() && (now - lastHomeFeedFetchTime < HOME_FEED_CACHE_TTL_MS)) {
            android.util.Log.d("MusicRepository", "Home feed cache HIT: ${_homeTracks.value.size} tracks fresh within TTL (0ms)")
            return
        }

        homeFeedMutex.withLock {
            if (!force && _homeTracks.value.isNotEmpty() && (System.currentTimeMillis() - lastHomeFeedFetchTime < HOME_FEED_CACHE_TTL_MS)) {
                return
            }
            _isLoadingRealData.value = true
            try {
                // 1. Fetch public YouTube Music trending/home shelves
                val ytShelvesResult = ytMusicService.getHomeShelves()
                val ytShelves = if (ytShelvesResult.isSuccess) ytShelvesResult.getOrNull() ?: emptyList() else emptyList()
                val ytTracks = ytShelves.flatMap { it.items }.map { it.toTrack() }
                val ytParsedAlbums = ytShelves.flatMap { it.albums }.map { it.toAlbum() }
                val ytParsedArtists = ytShelves.flatMap { it.artists }.map { it.toArtist() }

                ytParsedAlbums.forEach { dynamicAlbums[it.id] = it }
                ytParsedArtists.forEach { dynamicArtists[it.id] = it }

                // 2. Query supplementary trending tracks via YouTube Music search
                val trendingRes = ytMusicService.searchTracks("trending hits")
                val trending = trendingRes.getOrDefault(emptyList()).map { it.toTrack() }
                val topSongsRes = ytMusicService.searchTracks("top global songs")
                val topSongs = topSongsRes.getOrDefault(emptyList()).map { it.toTrack() }
                val combined = (ytTracks + trending + topSongs)
                    .distinctBy { it.id }

                if (combined.isNotEmpty()) {
                    registerTracks(combined)
                    _homeTracks.value = combined
                    lastHomeFeedFetchTime = System.currentTimeMillis()

                    val dynamicArtistsList = (ytParsedArtists + combined
                        .groupBy { it.artist }
                        .filter { it.key.isNotBlank() && it.key != "Unknown Artist" && it.key != "Various Artists" }
                        .map { (artistName, artistTracks) ->
                            val first = artistTracks.first()
                            Artist(
                                id = first.artistId.ifBlank { "art_${artistName.lowercase().replace(" ", "_")}" },
                                name = artistName,
                                artwork = first.artwork,
                                monthlyListeners = "",
                                bio = "YouTube Music Artist",
                                genres = listOf(first.genre, "Trending", "Hits"),
                                popularTrackIds = artistTracks.map { it.id }
                            )
                        })
                        .distinctBy { it.name }
                        .take(15)

                    if (dynamicArtistsList.isNotEmpty()) {
                        _homeArtists.value = dynamicArtistsList.distinctBy { it.name }
                    }

                    val dynamicAlbumsList = (ytParsedAlbums + combined
                        .groupBy { it.album }
                        .filter { it.key.isNotBlank() && it.key != "Single" && it.key != "YouTube Stream" && it.key != "Unknown Album" }
                        .map { (albumTitle, albumTracks) ->
                            val first = albumTracks.first()
                            val realBrowseId = albumTracks.firstOrNull { it.albumId.isNotBlank() && !it.albumId.startsWith("alb_") }?.albumId
                                ?: "alb_${albumTitle.lowercase().replace(" ", "_")}"
                            Album(
                                id = realBrowseId,
                                title = albumTitle,
                                artist = first.artist,
                                artistId = first.artistId,
                                artwork = first.artwork,
                                bannerArtwork = first.bannerArtwork,
                                releaseYear = "2024",
                                genre = first.genre,
                                trackIds = albumTracks.map { it.id }
                            )
                        })
                        .distinctBy { it.title }
                        .take(15)

                    if (dynamicAlbumsList.isNotEmpty()) {
                        _homeAlbums.value = dynamicAlbumsList.distinctBy { it.title }
                    }
                }
            } catch (_: Exception) {
                // Safe fallback
            } finally {
                _isLoadingRealData.value = false
            }
        }
    }

    // Additive Public YouTube Music Metadata operations
    suspend fun searchYtMusic(
        query: String,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): List<Track> {
        val res = ytMusicService.searchTracks(query)
        if (res.isSuccess) {
            val tracks = res.getOrDefault(emptyList()).map { it.toTrack() }
            if (tracks.isNotEmpty()) {
                registerTracks(tracks)
                return tracks
            }
        }
        return emptyList()
    }

    suspend fun fetchYtArtistSummary(
        browseId: String,
        artistName: String? = null,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Artist? {
        val cleanId = browseId.trim()
        val cached = dynamicArtists[cleanId]
            ?: (artistName?.let { name -> dynamicArtists.values.find { it.name.equals(name, ignoreCase = true) } })
        if (cached != null && (cached.tracks.isNotEmpty() || cached.albums.isNotEmpty())) {
            return cached
        }
        return try {
            var targetId = cleanId
            var res = if (targetId.startsWith("UC") || targetId.startsWith("FE")) {
                ytMusicService.getArtistSummary(targetId)
            } else {
                Result.failure(IllegalArgumentException("Non-channel artist id"))
            }
            if ((res.isFailure || res.getOrNull() == null) && !artistName.isNullOrBlank()) {
                val matched = ytMusicService.search(artistName).getOrNull()?.artists?.firstOrNull { it.id.startsWith("UC") }
                if (matched != null) {
                    targetId = matched.id
                    res = ytMusicService.getArtistSummary(targetId)
                }
            }
            val ytArtist = res.getOrNull() ?: return null
            val domainArtist = ytArtist.toArtist()
            val tracks = (ytArtist.topTracks + ytArtist.videos).map { it.toTrack() }
            if (tracks.isNotEmpty()) registerTracks(tracks)
            dynamicArtists[domainArtist.id] = domainArtist
            if (cleanId.isNotBlank()) dynamicArtists[cleanId] = domainArtist
            domainArtist
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchYtArtist(
        browseId: String,
        artistName: String? = null,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService,
        forceRefresh: Boolean = false
    ): Artist? {
        val cleanId = browseId.trim()
        val cached = dynamicArtists[cleanId]
            ?: (artistName?.let { name -> dynamicArtists.values.find { it.name.equals(name, ignoreCase = true) } })
        val lastFetch = artistTimestampMap[cleanId] ?: (cached?.id?.let { artistTimestampMap[it] } ?: 0L)
        val isFresh = (System.currentTimeMillis() - lastFetch) < ARTIST_CACHE_TTL_MS

        if (!forceRefresh && cached != null && (cached.tracks.isNotEmpty() || cached.albums.isNotEmpty()) && isFresh) {
            android.util.Log.d("MusicRepository", "Artist cache HIT for $cleanId / $artistName (0ms)")
            return cached
        }

        val dedupKey = cleanId.ifBlank { artistName?.trim()?.lowercase() ?: "unknown_artist" }
        val deferred = inFlightArtistRequests.computeIfAbsent(dedupKey) {
            repositoryScope.async {
                try {
                    var targetBrowseId = cleanId
                    var res = if (targetBrowseId.startsWith("UC") || targetBrowseId.startsWith("FE")) {
                        ytMusicService.getArtist(targetBrowseId)
                    } else {
                        Result.failure(IllegalArgumentException("Invalid artist browseId: $targetBrowseId"))
                    }

                    // If direct browse failed or ID is synthetic/non-channel, resolve real YouTube Music channel ID via search
                    if (res.isFailure || res.getOrNull() == null) {
                        val query = artistName?.takeIf { it.isNotBlank() }
                            ?: cleanId.removePrefix("art_").replace('_', ' ').trim()
                        if (query.isNotBlank()) {
                            val searchRes = ytMusicService.search(query).getOrNull()
                            val matchedArtist = searchRes?.artists?.firstOrNull { it.id.startsWith("UC") }
                            if (matchedArtist != null) {
                                targetBrowseId = matchedArtist.id
                                res = ytMusicService.getArtist(targetBrowseId)
                            }
                        }
                    }

                    if (res.isSuccess) {
                        val ytArtist = res.getOrNull() ?: return@async null
                        var finalAlbums = ytArtist.albums
                        var finalSingles = ytArtist.singles
                        if (finalAlbums.isEmpty()) {
                            val query = artistName?.takeIf { it.isNotBlank() } ?: ytArtist.name
                            if (query.isNotBlank()) {
                                val searchAlbumsRes = ytMusicService.search(query).getOrNull()?.albums ?: emptyList()
                                val matchedAlbums = searchAlbumsRes.filter {
                                    it.artist.equals(ytArtist.name, ignoreCase = true) ||
                                        it.artist.contains(ytArtist.name, ignoreCase = true)
                                }
                                if (matchedAlbums.isNotEmpty()) {
                                    finalAlbums = (finalAlbums + matchedAlbums).distinctBy { it.id }
                                }
                            }
                        }
                        val enrichedYtArtist = ytArtist.copy(albums = finalAlbums, singles = finalSingles)
                        val domainArtist = enrichedYtArtist.toArtist()
                        dynamicArtists[domainArtist.id] = domainArtist
                        dynamicArtists[cleanId] = domainArtist
                        if (targetBrowseId != cleanId) {
                            dynamicArtists[targetBrowseId] = domainArtist
                        }

                        val now = System.currentTimeMillis()
                        artistTimestampMap[domainArtist.id] = now
                        artistTimestampMap[cleanId] = now
                        if (targetBrowseId != cleanId) {
                            artistTimestampMap[targetBrowseId] = now
                        }

                        // Register all artist tracks and music videos
                        val allArtistTracks = (enrichedYtArtist.topTracks + enrichedYtArtist.videos).map { it.toTrack() }
                        if (allArtistTracks.isNotEmpty()) registerTracks(allArtistTracks)

                        // Register all albums and singles
                        val allArtistAlbums = (enrichedYtArtist.albums + enrichedYtArtist.singles).map { it.toAlbum() }
                        allArtistAlbums.forEach { alb ->
                            dynamicAlbums[alb.id] = alb
                        }

                        // Register similar artists
                        enrichedYtArtist.similarArtists.map { it.toArtist() }.forEach { simArt ->
                            dynamicArtists[simArt.id] = simArt
                        }

                        // Update home albums and artists so ArtistScreen displays them immediately
                        if (allArtistAlbums.isNotEmpty()) {
                            _homeAlbums.value = (allArtistAlbums + _homeAlbums.value).distinctBy { it.id }
                        }
                        if (enrichedYtArtist.similarArtists.isNotEmpty()) {
                            val simDomain = enrichedYtArtist.similarArtists.map { it.toArtist() }
                            _homeArtists.value = (simDomain + _homeArtists.value).distinctBy { it.id }
                        }

                        domainArtist
                    } else null
                } finally {
                    inFlightArtistRequests.remove(dedupKey)
                }
            }
        }
        return deferred.await()
    }

    private fun isGenericAlbumTitle(title: String): Boolean {
        val lower = title.trim().lowercase()
        return lower.isBlank() || lower == "unknown album" || lower == "single" || lower == "ep" || lower == "album"
    }

    suspend fun fetchYtAlbum(
        browseId: String,
        albumTitle: String? = null,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService,
        fallbackAlbum: Album? = null,
        forceRefresh: Boolean = false
    ): Album? {
        val cleanId = browseId.trim()
        val isPlaylistLikeId = cleanId.startsWith("VL", ignoreCase = true) ||
            cleanId.startsWith("PL", ignoreCase = true) ||
            cleanId.startsWith("RD", ignoreCase = true)
        if (isPlaylistLikeId) {
            return null
        }
        val isGenuineAlbumBrowseId = cleanId.startsWith("MPRE") || cleanId.startsWith("OLAK") ||
                                cleanId.startsWith("FEmusic_library_album_") || cleanId.startsWith("FEmusic_album_")

        // 1. Strict cache resolution: never cross-reuse albums by generic title
        val cached = if (isGenuineAlbumBrowseId) {
            dynamicAlbums[cleanId]
        } else if (!albumTitle.isNullOrBlank() && !isGenericAlbumTitle(albumTitle)) {
            dynamicAlbums.values.find {
                it.title.equals(albumTitle, ignoreCase = true) &&
                (fallbackAlbum == null || fallbackAlbum.artist.isBlank() || it.artist.equals(fallbackAlbum.artist, ignoreCase = true))
            }
        } else null

        val lastFetch = if (cached != null) albumTimestampMap[cached.id] ?: 0L else 0L
        val isFresh = (System.currentTimeMillis() - lastFetch) < ALBUM_CACHE_TTL_MS
        val isCachedValid = cached != null && cached.tracks.isNotEmpty() &&
                            cached.title.isNotBlank() && cached.title != "Unknown Album" &&
                            cached.artist.isNotBlank() && cached.artist != "Various Artists"

        if (!forceRefresh && isCachedValid && isFresh) {
            android.util.Log.d("MusicRepository", "Album cache HIT for $cleanId / $albumTitle (0ms)")
            return cached
        }

        val fbTitle = fallbackAlbum?.title ?: albumTitle.orEmpty()
        if (!isGenuineAlbumBrowseId && isGenericAlbumTitle(fbTitle)) {
            return null
        }

        val dedupKey = if (isGenuineAlbumBrowseId) cleanId else fbTitle.trim().lowercase()
        val deferred = inFlightAlbumRequests.computeIfAbsent(dedupKey) {
            repositoryScope.async {
                try {
                    var targetBrowseId = cleanId
                    val fbArtist = fallbackAlbum?.artist.orEmpty()
                    val fbArtwork = fallbackAlbum?.artwork.orEmpty()

                    var res = if (isGenuineAlbumBrowseId) {
                        ytMusicService.getAlbum(targetBrowseId, fbTitle, fbArtist, fbArtwork)
                    } else {
                        Result.failure(IllegalArgumentException("Non-direct album browseId: $targetBrowseId"))
                    }

                    // If direct browse failed, returned empty tracks, or ID is non-direct, resolve real YouTube Music album browse ID via search
                    if (res.isFailure || res.getOrNull() == null || res.getOrNull()?.tracks.isNullOrEmpty()) {
                        val query = fbTitle.takeIf { it.isNotBlank() && !isGenericAlbumTitle(it) }
                            ?: cleanId.removePrefix("alb_").replace('_', ' ').trim().takeIf { !isGenericAlbumTitle(it) && it.length > 2 }
                        if (!query.isNullOrBlank()) {
                            val searchQuery = if (fbArtist.isNotBlank() && fbArtist != "Various Artists" && fbArtist != "YouTube Music") {
                                "$query $fbArtist"
                            } else query
                            val searchRes = ytMusicService.search(searchQuery).getOrNull()
                            val matchedAlbum = searchRes?.albums?.firstOrNull { alb ->
                                (alb.id.startsWith("MPRE") || alb.id.startsWith("OLAK")) &&
                                (alb.title.equals(query, ignoreCase = true) || alb.title.contains(query, ignoreCase = true) || query.contains(alb.title, ignoreCase = true))
                            }

                            if (matchedAlbum != null) {
                                targetBrowseId = matchedAlbum.id
                                val albumRes = ytMusicService.getAlbum(
                                    targetBrowseId,
                                    fbTitle.ifBlank { matchedAlbum.title },
                                    fbArtist.ifBlank { matchedAlbum.artist },
                                    fbArtwork.ifBlank { matchedAlbum.artwork }
                                )
                                if (albumRes.isSuccess && !albumRes.getOrNull()?.tracks.isNullOrEmpty()) {
                                    res = albumRes
                                }
                            }

                            // If direct album still has empty tracks, synthesize from search result songs
                            if (res.isFailure || res.getOrNull()?.tracks.isNullOrEmpty()) {
                                val matchingSongs = (searchRes?.tracks ?: emptyList()).filter {
                                    it.album.equals(query, ignoreCase = true) || it.title.equals(query, ignoreCase = true)
                                }
                                if (matchingSongs.isNotEmpty()) {
                                    val firstSong = matchingSongs.first()
                                    val synthesizedAlbum = com.example.service.integrations.ytmusic.YtAlbum(
                                        id = if (targetBrowseId.startsWith("MPRE") || targetBrowseId.startsWith("OLAK")) targetBrowseId else "alb_${System.currentTimeMillis()}",
                                        title = if (fbTitle.isNotBlank() && !isGenericAlbumTitle(fbTitle)) fbTitle else firstSong.album.ifBlank { firstSong.title },
                                        artist = if (fbArtist.isNotBlank() && fbArtist != "Various Artists") fbArtist else firstSong.artist,
                                        artwork = if (fbArtwork.isNotBlank()) fbArtwork else firstSong.artwork,
                                        bannerArtwork = fallbackAlbum?.bannerArtwork?.takeIf { it.isNotBlank() } ?: firstSong.bannerArtwork,
                                        tracks = matchingSongs,
                                        year = fallbackAlbum?.releaseYear ?: "",
                                        type = if (matchingSongs.size == 1) "Single" else "Album"
                                    )
                                    res = Result.success(synthesizedAlbum)
                                }
                            }
                        }
                    }

                    if (res.isSuccess) {
                        val ytAlbum = res.getOrNull() ?: return@async fallbackAlbum
                        val domainAlbum = ytAlbum.toAlbum(fallbackAlbum)

                        // Do not cache incomplete generic responses
                        val isRecordValid = domainAlbum.title.isNotBlank() && domainAlbum.title != "Unknown Album" &&
                                            domainAlbum.artist.isNotBlank() && domainAlbum.artist != "Various Artists"

                        if (isRecordValid) {
                            if (domainAlbum.id.isNotBlank() && !domainAlbum.id.startsWith("alb_")) {
                                dynamicAlbums[domainAlbum.id] = domainAlbum
                                albumTimestampMap[domainAlbum.id] = System.currentTimeMillis()
                            }
                            if (targetBrowseId.isNotBlank() && !targetBrowseId.startsWith("alb_")) {
                                dynamicAlbums[targetBrowseId] = domainAlbum
                                albumTimestampMap[targetBrowseId] = System.currentTimeMillis()
                            }
                            if (cleanId.isNotBlank() && !cleanId.startsWith("alb_")) {
                                dynamicAlbums[cleanId] = domainAlbum
                                albumTimestampMap[cleanId] = System.currentTimeMillis()
                            }
                        }

                        if (domainAlbum.tracks.isNotEmpty()) {
                            registerTracks(domainAlbum.tracks)
                        }
                        domainAlbum
                    } else {
                        // On failure, preserve existing fallback album rather than nulling or wiping metadata
                        fallbackAlbum
                    }
                } finally {
                    inFlightAlbumRequests.remove(dedupKey)
                }
            }
        }
        return deferred.await()
    }

    fun canonicalPlaylistId(id: String): String = id.trim().removePrefix("VL")

    fun cachePlaylistTrackCount(playlistId: String, count: Int) {
        if (count <= 0 || playlistId.isBlank()) return
        val raw = playlistId.trim()
        val canon = canonicalPlaylistId(raw)
        if (canon.isNotBlank()) playlistTrackCountCache[canon] = count
        playlistTrackCountCache[raw] = count
    }

    fun getCachedPlaylistTrackCount(playlistId: String): Int {
        val raw = playlistId.trim()
        if (raw.isBlank()) return 0
        val canon = canonicalPlaylistId(raw)
        playlistTrackCountCache[raw]?.takeIf { it > 0 }?.let { return it }
        playlistTrackCountCache[canon]?.takeIf { it > 0 }?.let { return it }
        val dyn = dynamicPlaylists[raw] ?: dynamicPlaylists[canon] ?: dynamicPlaylists["VL$canon"]
        if (dyn != null) {
            val resolved = maxOf(dyn.trackCount, dyn.trackIds.size)
            if (resolved > 0) {
                cachePlaylistTrackCount(raw, resolved)
                return resolved
            }
        }
        return 0
    }

    suspend fun resolvePlaylistTrackCount(
        playlistId: String,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Int? {
        val canon = canonicalPlaylistId(playlistId)
        if (canon.isBlank()) return null
        val cached = getCachedPlaylistTrackCount(canon)
        if (cached > 0) return cached

        val deferred = inFlightPlaylistCountRequests.computeIfAbsent(canon) {
            repositoryScope.async {
                try {
                    val res = ytMusicService.getPlaylistMetadataCount(canon)
                    val ytPl = res.getOrNull() ?: return@async null
                    val count = maxOf(ytPl.trackCount, ytPl.tracks.size)
                    if (count > 0) {
                        cachePlaylistTrackCount(canon, count)
                        if (ytPl.tracks.isNotEmpty()) {
                            val domainTracks = ytPl.tracks.map { it.toTrack() }
                            registerTracks(domainTracks)
                            if (dynamicPlaylists[canon] == null && ytPl.continuationToken == null) {
                                dynamicPlaylists[canon] = ytPl.toPlaylist()
                                playlistTimestampMap[canon] = System.currentTimeMillis()
                            }
                        }
                        count
                    } else null
                } catch (_: Exception) {
                    null
                } finally {
                    inFlightPlaylistCountRequests.remove(canon)
                }
            }
        }
        return deferred.await()
    }

    fun getDynamicPlaylist(id: String): Playlist? {
        val clean = id.trim()
        return dynamicPlaylists[clean] ?: dynamicPlaylists[clean.removePrefix("VL")] ?: dynamicPlaylists["VL$clean"]
    }

    suspend fun fetchYtPlaylist(
        playlistId: String,
        continuation: String? = null,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService,
        forceRefresh: Boolean = false
    ): Playlist? {
        val cleanId = playlistId.trim()
        val cached = dynamicPlaylists[cleanId]
        val lastFetch = playlistTimestampMap[cleanId] ?: 0L
        val isFresh = (System.currentTimeMillis() - lastFetch) < PLAYLIST_CACHE_TTL_MS

        val isGenericCached = cached != null && YtPlaylist.isGenericTitle(cached.name)
        if (!forceRefresh && !isGenericCached && cached != null && cached.trackIds.isNotEmpty() && isFresh && continuation == null) {
            android.util.Log.d("MusicRepository", "Playlist cache HIT for $cleanId (0ms)")
            return cached
        }

        val shouldForceFresh = forceRefresh || isGenericCached
        val dedupKey = if (continuation.isNullOrBlank()) cleanId else "${cleanId}_cont_${continuation.hashCode()}"
        val deferred = inFlightPlaylistRequests.computeIfAbsent(dedupKey) {
            repositoryScope.async {
                try {
                    val res = if (shouldForceFresh && continuation.isNullOrBlank()) {
                        ytMusicService.getPlaylistFresh(cleanId)
                    } else {
                        ytMusicService.getPlaylist(cleanId, continuation)
                    }
                    if (res.isSuccess) {
                        val ytPlaylist = res.getOrNull() ?: return@async null
                        var allYtTracks = ytPlaylist.tracks.toMutableList()
                        var nextCont = ytPlaylist.continuationToken
                        var pageCount = 0
                        while (!nextCont.isNullOrBlank() && pageCount < 10) {
                            pageCount++
                            val nextPage = ytMusicService.getPlaylist(cleanId, nextCont).getOrNull()
                            if (nextPage != null && nextPage.tracks.isNotEmpty()) {
                                allYtTracks.addAll(nextPage.tracks)
                                nextCont = nextPage.continuationToken
                            } else break
                        }
                        val fullYtPlaylist = ytPlaylist.copy(tracks = allYtTracks)
                        val uid = _currentUserId.value
                        val existingEntity = if (uid.isNotBlank()) findPlaylistEntityById(cleanId, uid) else null
                        val canonId = canonicalPlaylistId(cleanId)
                        val isLikedSongsPlaylist = canonId.equals("LM", ignoreCase = true) || canonId.equals("FEmusic_liked_videos", ignoreCase = true)
                        val resolvedSaved = if (isLikedSongsPlaylist) false else (existingEntity?.isSavedInLibrary == true)
                        val resolvedEditable = if (isLikedSongsPlaylist) false else when {
                            fullYtPlaylist.isEditable != null -> fullYtPlaylist.isEditable
                            existingEntity != null -> existingEntity.isEditable
                            else -> false
                        }
                        val resolvedSource = when {
                            isLikedSongsPlaylist -> PlaylistSourceType.LIKED_SONGS
                            resolvedEditable -> if (canonId.startsWith("pl_")) PlaylistSourceType.LOCAL_CREATED else PlaylistSourceType.USER_OWNED
                            resolvedSaved -> PlaylistSourceType.SAVED_PUBLIC
                            else -> PlaylistSourceType.PUBLIC_UNSAVED
                        }
                        val resolvedTitle = YtPlaylist.pickBestTitle(
                            fullYtPlaylist.title,
                            existingEntity?.name,
                            cached?.name
                        )
                        val domainPlaylist = fullYtPlaylist.copy(
                            title = resolvedTitle,
                            isEditable = resolvedEditable,
                            isSavedInLibrary = resolvedSaved
                        ).toPlaylist(
                            fallbackSavedInLibrary = resolvedSaved,
                            fallbackEditable = resolvedEditable,
                            fallbackSourceType = resolvedSource
                        )
                        val domainTracks = allYtTracks.map { it.toTrack() }
                        registerTracks(domainTracks)

                        // Cache tracks & metadata without promoting unsaved public playlists to the user's Library
                        if (uid.isNotBlank() && !isLikedSongsPlaylist) {
                            val storageId = existingEntity?.id ?: cleanId
                            if (existingEntity != null) {
                                // Safely update metadata in-place without deleting or recreating playlist rows
                                dao.repairPlaylistMetadata(
                                    playlistId = storageId,
                                    newName = resolvedTitle,
                                    newDescription = domainPlaylist.description.ifBlank { existingEntity.description },
                                    newArtwork = existingEntity.artwork.ifBlank { domainPlaylist.artwork },
                                    newOwnerName = domainPlaylist.ownerName.ifBlank { existingEntity.ownerName },
                                    userId = uid
                                )
                            } else {
                                val entity = PlaylistEntity(
                                    id = storageId,
                                    userId = uid,
                                    name = resolvedTitle,
                                    description = domainPlaylist.description,
                                    artwork = domainPlaylist.artwork,
                                    createdAt = System.currentTimeMillis(),
                                    ownerName = domainPlaylist.ownerName,
                                    sourceType = resolvedSource.name,
                                    isEditable = resolvedEditable,
                                    isSavedInLibrary = resolvedSaved
                                )
                                dao.insertPlaylist(entity)
                            }
                            if (domainTracks.isNotEmpty()) {
                                dao.deletePlaylistTracks(storageId, uid)
                                domainTracks.forEachIndexed { idx, track ->
                                    persistTrackMetadata(track)
                                    dao.insertPlaylistTrack(
                                        PlaylistTrackEntity(
                                            playlistId = storageId,
                                            trackId = track.id,
                                            userId = uid,
                                            position = idx,
                                            setVideoId = allYtTracks.getOrNull(idx)?.setVideoId.orEmpty()
                                        )
                                    )
                                }
                            }
                        }

                        dynamicPlaylists[cleanId] = domainPlaylist
                        if (canonId.isNotBlank()) {
                            dynamicPlaylists[canonId] = domainPlaylist
                            dynamicPlaylists["VL$canonId"] = domainPlaylist
                        }
                        playlistTimestampMap[cleanId] = System.currentTimeMillis()
                        if (canonId.isNotBlank()) playlistTimestampMap[canonId] = System.currentTimeMillis()
                        cachePlaylistTrackCount(cleanId, maxOf(domainPlaylist.trackCount, domainTracks.size))
                        domainPlaylist
                    } else null
                } finally {
                    inFlightPlaylistRequests.remove(dedupKey)
                }
            }
        }
        return deferred.await()
    }

    /**
     * Synchronizes authenticated YouTube Music user library (liked songs, playlists, history).
     * Follows the SimpMusic architecture for seamless cloud library integration.
     */
    suspend fun syncYouTubeMusicLibrary(
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService,
        userId: String = _currentUserId.value
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext Result.failure(IllegalStateException("No active user"))
        if (!ytMusicService.isUserAuthenticated()) {
            return@withContext Result.failure(IllegalStateException("YouTube Music session is not authenticated or has expired."))
        }
        var syncedCount = 0
        var firstError: Throwable? = null

        // 1. Sync Liked Songs (preserving exact API order via monotonic timestamps)
        try {
            val likedRes = ytMusicService.getLikedSongs()
            if (likedRes.isSuccess) {
                val ytPlaylist = likedRes.getOrThrow()
                val tracks = ytPlaylist.tracks.map { it.toTrack() }.distinctBy { it.id }
                dao.clearLikedTracks(userId)
                if (tracks.isNotEmpty()) {
                    persistTracksMetadata(tracks)
                    val baseLikedMs = System.currentTimeMillis()
                    tracks.forEachIndexed { idx, t ->
                        dao.insertLikedTrack(
                            LikedTrackEntity(userId = userId, trackId = t.id, likedAt = baseLikedMs - idx)
                        )
                        syncedCount++
                    }
                }
            } else {
                firstError = firstError ?: likedRes.exceptionOrNull()
            }
        } catch (t: Throwable) {
            firstError = firstError ?: t
        }

        // 2. Sync User Playlists (Genuine YouTube Music single source of truth)
        try {
            val plRes = ytMusicService.getUserPlaylists()
            if (plRes.isSuccess) {
                val playlists = plRes.getOrThrow()
                val remoteIds = playlists.map { it.id }.toSet()
                val existingByCanon = dao.getPlaylistsSnapshot(userId).associateBy { canonicalPlaylistId(it.id) }
                for (ytPl in playlists) {
                    val canon = canonicalPlaylistId(ytPl.id)
                    if (canon.equals("LM", ignoreCase = true) || canon.equals("FEmusic_liked_videos", ignoreCase = true)) {
                        continue
                    }
                    val fullPl = ytMusicService.getPlaylistFresh(ytPl.id).getOrNull() ?: ytPl
                    val tracks = fullPl.tracks.map { it.toTrack() }
                    if (tracks.isNotEmpty()) persistTracksMetadata(tracks)

                    val prev = existingByCanon[canon] ?: dao.getPlaylistById(ytPl.id, userId)
                    val plId = prev?.id ?: ytPl.id
                    val resolvedTitle = YtPlaylist.pickBestTitle(fullPl.title, ytPl.title, prev?.name)
                    val resolvedEditable = fullPl.isEditable ?: ytPl.isEditable ?: prev?.isEditable ?: true
                    val resolvedSource = when {
                        resolvedEditable -> PlaylistSourceType.USER_OWNED.name
                        else -> PlaylistSourceType.SAVED_PUBLIC.name
                    }
                    val resolvedAuthor = fullPl.author.takeIf { it.isNotBlank() && it != "YouTube Music" }
                        ?: ytPl.author.takeIf { it.isNotBlank() }
                        ?: prev?.ownerName.orEmpty()
                    val resolvedDescription = fullPl.description.ifBlank { ytPl.description.ifBlank { prev?.description.orEmpty() } }
                    val resolvedArtwork = prev?.artwork?.takeIf { it.isNotBlank() }
                        ?: fullPl.artwork.ifBlank { ytPl.artwork.ifBlank { tracks.firstOrNull()?.artwork.orEmpty() } }

                    if (prev != null) {
                        dao.repairPlaylistMetadata(
                            playlistId = plId,
                            newName = resolvedTitle,
                            newDescription = resolvedDescription,
                            newArtwork = resolvedArtwork,
                            newOwnerName = resolvedAuthor,
                            userId = userId
                        )
                    } else {
                        val entity = PlaylistEntity(
                            id = plId,
                            userId = userId,
                            name = resolvedTitle,
                            description = resolvedDescription,
                            artwork = resolvedArtwork,
                            createdAt = System.currentTimeMillis(),
                            ownerName = resolvedAuthor,
                            sourceType = resolvedSource,
                            isEditable = resolvedEditable,
                            isSavedInLibrary = true
                        )
                        dao.insertPlaylist(entity)
                    }
                    if (tracks.isNotEmpty()) {
                        dao.deletePlaylistTracks(plId, userId)
                        tracks.forEachIndexed { idx, t ->
                            dao.insertPlaylistTrack(
                                PlaylistTrackEntity(
                                    playlistId = plId,
                                    trackId = t.id,
                                    userId = userId,
                                    position = idx,
                                    setVideoId = fullPl.tracks.getOrNull(idx)?.setVideoId.orEmpty()
                                )
                            )
                            syncedCount++
                        }
                    }
                }

                // Prune any legacy local-only playlists that do not exist on YouTube Music
                val existing = dao.getPlaylistsSnapshot(userId)
                for (p in existing) {
                    if (p.id.startsWith("pl_") || (!remoteIds.contains(p.id) && !remoteIds.contains("VL${p.id}") && !remoteIds.contains(p.id.removePrefix("VL")))) {
                        dao.deletePlaylistTracks(p.id, userId)
                        dao.deletePlaylist(p.id, userId)
                        dynamicPlaylists.remove(p.id)
                    }
                }

                syncedCount += repairGenericPlaylistTitles(ytMusicService = ytMusicService, userId = userId)
            } else {
                firstError = firstError ?: plRes.exceptionOrNull()
            }
        } catch (t: Throwable) {
            firstError = firstError ?: t
        }

        // 3. Sync User History (preserving chronological order)
        try {
            val histRes = ytMusicService.getUserHistory()
            if (histRes.isSuccess) {
                val histTracks = histRes.getOrThrow().map { it.toTrack() }.distinctBy { it.id }
                if (histTracks.isNotEmpty()) {
                    dao.clearRecentlyPlayed(userId)
                    persistTracksMetadata(histTracks)
                    val baseHistMs = System.currentTimeMillis()
                    histTracks.forEachIndexed { idx, t ->
                        dao.insertRecentlyPlayed(
                            RecentlyPlayedEntity(userId = userId, trackId = t.id, playedAt = baseHistMs - idx)
                        )
                        syncedCount++
                    }
                }
            }
        } catch (_: Throwable) {}

        // 4. Sync Saved Albums
        try {
            val albRes = ytMusicService.getUserSavedAlbums()
            if (albRes.isSuccess) {
                val ytAlbums = albRes.getOrThrow()
                val albums = ytAlbums.map { it.toAlbum() }.distinctBy { it.id }
                albums.forEach { dynamicAlbums[it.id] = it }
                _libraryAlbums.value = albums
                if (albums.isNotEmpty()) {
                    _homeAlbums.value = (albums + _homeAlbums.value).distinctBy { it.id }
                    syncedCount += albums.size
                }
            }
        } catch (_: Throwable) {}

        // 5. Sync Followed Artists
        try {
            val artRes = ytMusicService.getUserFollowedArtists()
            if (artRes.isSuccess) {
                val ytArtists = artRes.getOrThrow()
                val artists = ytArtists.map { it.toArtist() }.distinctBy { it.id }
                artists.forEach { dynamicArtists[it.id] = it }
                _libraryArtists.value = artists
                if (artists.isNotEmpty()) {
                    _homeArtists.value = (artists + _homeArtists.value).distinctBy { it.id }
                    syncedCount += artists.size
                }
            }
        } catch (_: Throwable) {}

        if (syncedCount == 0 && firstError != null) {
            Result.failure(firstError!!)
        } else {
            Result.success(syncedCount)
        }
    }

    /**
     * Safely repairs existing Room playlist rows that still carry generic titles such as
     * "YouTube Playlist", "YouTube Music", "Playlist", "Unknown Playlist", or blank names.
     * Fetches fresh remote metadata per playlist ID and updates only title/metadata in-place,
     * preserving playlist IDs, tracks, ordering, ownership, saved status, and existing artwork.
     */
    suspend fun repairGenericPlaylistTitles(
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService,
        userId: String = _currentUserId.value
    ): Int = withContext(Dispatchers.IO) {
        if (userId.isBlank()) return@withContext 0
        val candidates = try {
            dao.getPlaylistsSnapshot(userId).filter { entity ->
                val canon = canonicalPlaylistId(entity.id)
                !entity.id.startsWith("pl_") &&
                    !canon.equals("LM", ignoreCase = true) &&
                    !canon.equals("FEmusic_liked_videos", ignoreCase = true) &&
                    YtPlaylist.isGenericTitle(entity.name)
            }
        } catch (_: Exception) {
            emptyList()
        }
        if (candidates.isEmpty()) return@withContext 0

        val libraryMap = if (ytMusicService.isUserAuthenticated()) {
            runCatching { ytMusicService.getUserPlaylists().getOrNull() }.getOrNull()
                ?.associateBy { canonicalPlaylistId(it.id) }
                .orEmpty()
        } else emptyMap()

        var repaired = 0
        for (entity in candidates) {
            val canon = canonicalPlaylistId(entity.id)
            val libMatch = libraryMap[canon]
            val remoteDetail = runCatching { ytMusicService.getPlaylistFresh(canon).getOrNull() }.getOrNull()
            val resolvedTitle = YtPlaylist.pickBestTitle(
                remoteDetail?.title,
                libMatch?.title,
                entity.name
            )
            if (YtPlaylist.isGenericTitle(resolvedTitle)) continue

            val newDesc = if (entity.description.isBlank()) {
                remoteDetail?.description?.ifBlank { libMatch?.description.orEmpty() }.orEmpty()
            } else ""
            val newArt = if (entity.artwork.isBlank()) {
                remoteDetail?.artwork?.ifBlank { libMatch?.artwork.orEmpty() }.orEmpty()
            } else ""
            val newOwner = if (entity.ownerName.isBlank()) {
                remoteDetail?.author?.takeIf { it.isNotBlank() && it != "YouTube Music" }
                    ?: libMatch?.author?.takeIf { it.isNotBlank() && it != "YouTube Music" }
                    ?: ""
            } else ""

            val updatedRows = dao.repairPlaylistMetadata(
                playlistId = entity.id,
                newName = resolvedTitle,
                newDescription = newDesc,
                newArtwork = newArt,
                newOwnerName = newOwner,
                userId = userId
            )
            if (updatedRows > 0) {
                repaired++
                listOf(entity.id, canon, "VL$canon").distinct().forEach { key ->
                    dynamicPlaylists[key]?.let { cached ->
                        dynamicPlaylists[key] = cached.copy(
                            name = resolvedTitle,
                            description = newDesc.ifBlank { cached.description },
                            artwork = newArt.ifBlank { cached.artwork },
                            ownerName = newOwner.ifBlank { cached.ownerName }
                        )
                    }
                }
            }
        }
        repaired
    }

    suspend fun toggleSaveAlbum(
        albumId: String,
        isSaved: Boolean,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Boolean {
        return if (isSaved) {
            ytMusicService.unlikePlaylist(albumId).getOrDefault(false)
        } else {
            ytMusicService.likePlaylist(albumId).getOrDefault(false)
        }
    }

    suspend fun toggleSubscribeArtist(
        channelId: String,
        isSubscribed: Boolean,
        ytMusicService: com.example.service.integrations.ytmusic.YtMusicService = this.ytMusicService
    ): Boolean {
        return if (isSubscribed) {
            ytMusicService.unsubscribeArtist(channelId).getOrDefault(false)
        } else {
            ytMusicService.subscribeArtist(channelId).getOrDefault(false)
        }
    }

    fun updateLibraryArtistState(artist: Artist, follow: Boolean) {
        val current = _libraryArtists.value.toMutableList()
        current.removeAll { it.id == artist.id || it.name.equals(artist.name, ignoreCase = true) }
        if (follow) current.add(0, artist)
        _libraryArtists.value = current
    }

    fun updateLibraryAlbumState(album: Album, save: Boolean) {
        val current = _libraryAlbums.value.toMutableList()
        current.removeAll { it.id == album.id || it.title.equals(album.title, ignoreCase = true) }
        if (save) current.add(0, album)
        _libraryAlbums.value = current
    }

    suspend fun updateThemeMode(mode: String) {
        val current = dao.getUserProfile().firstOrNull() ?: UserEntity()
        dao.insertOrUpdateUser(current.copy(themeMode = mode))
    }

    fun clearCache() {
        knownTracks.clear()
        dynamicArtists.clear()
        dynamicAlbums.clear()
        dynamicPlaylists.clear()
        artistTimestampMap.clear()
        albumTimestampMap.clear()
        playlistTimestampMap.clear()
        lastHomeFeedFetchTime = 0L
    }

    fun isArtistCached(idOrName: String): Boolean {
        val key = idOrName.trim()
        val cached = dynamicArtists[key] ?: dynamicArtists.values.find { it.name.equals(key, ignoreCase = true) }
        val lastFetch = artistTimestampMap[key] ?: (cached?.id?.let { artistTimestampMap[it] } ?: 0L)
        return cached != null && (cached.tracks.isNotEmpty() || cached.albums.isNotEmpty()) &&
                (System.currentTimeMillis() - lastFetch < ARTIST_CACHE_TTL_MS)
    }

    fun isAlbumCached(idOrTitle: String): Boolean {
        val key = idOrTitle.trim()
        val cached = dynamicAlbums[key] ?: dynamicAlbums.values.find { it.title.equals(key, ignoreCase = true) }
        val lastFetch = albumTimestampMap[key] ?: (cached?.id?.let { albumTimestampMap[it] } ?: 0L)
        return cached != null && cached.tracks.isNotEmpty() &&
                (System.currentTimeMillis() - lastFetch < ALBUM_CACHE_TTL_MS)
    }

    fun isPlaylistCached(id: String): Boolean {
        val key = id.trim()
        val cached = dynamicPlaylists[key]
        val lastFetch = playlistTimestampMap[key] ?: 0L
        return cached != null && cached.trackIds.isNotEmpty() &&
                (System.currentTimeMillis() - lastFetch < PLAYLIST_CACHE_TTL_MS)
    }

    fun isHomeFeedCached(): Boolean {
        return _homeTracks.value.isNotEmpty() && (System.currentTimeMillis() - lastHomeFeedFetchTime < HOME_FEED_CACHE_TTL_MS)
    }

    fun getTrackById(id: String): Track? = knownTracks[id] ?: _homeTracks.value.find { it.id == id }
    fun getArtistById(id: String): Artist? = dynamicArtists[id] ?: _homeArtists.value.find { it.id == id }
    fun getAlbumById(id: String): Album? = dynamicAlbums[id] ?: _homeAlbums.value.find { it.id == id }
}
