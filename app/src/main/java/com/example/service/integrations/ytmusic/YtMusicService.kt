/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Portions adapted from SimpMusic (commit f037043d714450bac5aaac2f9dbf77e17b019303)
 * and maxrave-dev/core (commit 7d11cf437e59ba4f348ec92f7558732ee3d34c1a).
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Modified for FlinsMusic on 2026-10-19:
 * Service facade providing public YouTube Music metadata with safe fallbacks and bounded timeouts.
 */

package com.example.service.integrations.ytmusic

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

interface YtMusicService {
    suspend fun search(query: String): Result<YtSearchResult>
    suspend fun searchTracks(query: String): Result<List<YtTrack>> = runCatching { search(query).getOrNull()?.tracks ?: emptyList() }
    suspend fun searchWithFilter(query: String, filter: com.example.model.SearchCategory): Result<YtSearchResult> =
        search(query)
    suspend fun searchContinuation(continuationToken: String): Result<YtSearchResult> =
        Result.success(YtSearchResult())
    suspend fun getHomeShelves(): Result<List<YtHomeShelf>>
    suspend fun getCharts(): Result<List<YtHomeShelf>> = Result.success(emptyList())
    suspend fun getMoodsAndGenres(): Result<List<YtMoodGenreSection>> = Result.success(emptyList())
    suspend fun getBrowseCategory(browseId: String, params: String? = null): Result<List<YtHomeShelf>> = Result.success(emptyList())
    suspend fun resolveVideoInfo(videoId: String): Result<YtTrack?> = Result.success(null)
    suspend fun getArtist(browseId: String): Result<YtArtist>
    suspend fun getArtistSummary(browseId: String): Result<YtArtist> = getArtist(browseId)
    suspend fun getAlbum(browseId: String): Result<YtAlbum>
    suspend fun getAlbum(
        browseId: String,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
        fallbackArtwork: String = ""
    ): Result<YtAlbum> = getAlbum(browseId)
    suspend fun getPlaylist(playlistId: String, continuationToken: String? = null): Result<YtPlaylist>

    suspend fun getPlaylistFresh(playlistId: String): Result<YtPlaylist> =
        getPlaylist(playlistId, continuationToken = null)

    suspend fun getPlaylistMetadataCount(playlistId: String): Result<YtPlaylist> =
        getPlaylist(playlistId, continuationToken = null)

    suspend fun getLikedSongs(continuationToken: String? = null): Result<YtPlaylist> =
        Result.success(YtPlaylist(id = "FLLM", title = "Liked Music"))

    suspend fun getUserPlaylists(continuationToken: String? = null): Result<List<YtPlaylist>> =
        Result.success(emptyList())

    suspend fun getUserSavedAlbums(continuationToken: String? = null): Result<List<YtAlbum>> =
        Result.success(emptyList())

    suspend fun getUserFollowedArtists(continuationToken: String? = null): Result<List<YtArtist>> =
        Result.success(emptyList())

    suspend fun getUserHistory(): Result<List<YtTrack>> =
        Result.success(emptyList())

    suspend fun getSearchSuggestions(query: String): Result<List<String>> =
        Result.success(emptyList())

    suspend fun getRadioTracks(videoId: String): Result<List<YtTrack>> =
        Result.success(emptyList())

    suspend fun createPlaylist(
        title: String,
        description: String = "",
        privacyStatus: String = "PRIVATE"
    ): Result<String> = Result.success("")

    suspend fun createPlaylist(
        title: String,
        description: String = "",
        privacyStatus: String = "PRIVATE",
        videoIds: List<String> = emptyList()
    ): Result<String> = createPlaylist(title, description, privacyStatus).also { res ->
        if (res.isSuccess && videoIds.isNotEmpty()) {
            addPlaylistItems(res.getOrThrow(), videoIds)
        }
    }

    suspend fun editPlaylist(playlistId: String, newTitle: String? = null, newDescription: String? = null): Result<Boolean> =
        Result.success(true)

    suspend fun addPlaylistItem(playlistId: String, videoId: String): Result<Boolean> =
        Result.success(true)

    suspend fun addPlaylistItems(playlistId: String, videoIds: List<String>): Result<Boolean> =
        Result.success(true)

    suspend fun removePlaylistItem(playlistId: String, videoId: String, setVideoId: String? = null): Result<Boolean> =
        Result.success(true)

    suspend fun removePlaylistItems(playlistId: String, videoIds: List<String>): Result<Boolean> =
        Result.success(true)

    suspend fun removePlaylistItemsWithSetIds(playlistId: String, items: List<Pair<String, String?>>): Result<Boolean> =
        removePlaylistItems(playlistId, items.map { it.first })

    suspend fun reorderPlaylistItem(playlistId: String, setVideoId: String, successorSetVideoId: String? = null): Result<Boolean> =
        Result.success(true)

    suspend fun deletePlaylist(playlistId: String): Result<Boolean> =
        Result.success(true)

    fun invalidatePlaylistCache(playlistId: String? = null) {}
    fun isUserAuthenticated(): Boolean = false

    suspend fun likeSong(videoId: String): Result<Boolean> = Result.success(true)
    suspend fun unlikeSong(videoId: String): Result<Boolean> = Result.success(true)
    suspend fun likePlaylist(playlistId: String): Result<Boolean> = Result.success(true)
    suspend fun unlikePlaylist(playlistId: String): Result<Boolean> = Result.success(true)
    suspend fun subscribeArtist(channelId: String): Result<Boolean> = Result.success(true)
    suspend fun unsubscribeArtist(channelId: String): Result<Boolean> = Result.success(true)

    suspend fun reportPlaybackStart(videoId: String, cpn: String): Result<Boolean> = Result.success(true)
    suspend fun reportPlaybackProgress(videoId: String, cpn: String, currentMediaTimeSec: Float, state: String = "playing"): Result<Boolean> = Result.success(true)
    suspend fun reportPlaybackCompletion(videoId: String, cpn: String, durationSec: Float): Result<Boolean> = Result.success(true)

    companion object {
        @Volatile
        private var instance: YtMusicService? = null

        fun getInstance(client: YtMusicClient? = null): YtMusicService {
            return instance ?: synchronized(this) {
                instance ?: DefaultYtMusicService(client ?: createDefaultClient()).also { instance = it }
            }
        }

        private fun createDefaultClient(): YtMusicClient {
            return YtMusicClient(authHeaderProvider = {
                com.example.FlinsApplication.instance?.let {
                    YtAccountManager.getInstance(it).getAuthHeaders()
                } ?: emptyMap()
            })
        }
    }
}

class DefaultYtMusicService(
    private val client: YtMusicClient = YtMusicClient(authHeaderProvider = {
        com.example.FlinsApplication.instance?.let {
            YtAccountManager.getInstance(it).getAuthHeaders()
        } ?: emptyMap()
    })
) : YtMusicService {

    override suspend fun search(query: String): Result<YtSearchResult> = runCatching {
        if (query.isBlank()) return@runCatching YtSearchResult()
        val json = client.search(query)
        val initialResult = YtMusicParser.parseSearchResponse(json)

        // Consume continuation token to fetch up to 3 additional pages (~75-100 tracks/items)
        var continuation = initialResult.continuationToken
        val accumulatedTracks = initialResult.tracks.toMutableList()
        val accumulatedAlbums = initialResult.albums.toMutableList()
        val accumulatedArtists = initialResult.artists.toMutableList()
        val accumulatedPlaylists = initialResult.playlists.toMutableList()
        val seenTrackIds = accumulatedTracks.map { it.id }.toMutableSet()
        val seenAlbumIds = accumulatedAlbums.map { it.id }.toMutableSet()
        val seenArtistIds = accumulatedArtists.map { it.id }.toMutableSet()
        val seenPlaylistIds = accumulatedPlaylists.map { it.id }.toMutableSet()

        var page = 0
        while (!continuation.isNullOrBlank() && page < 3) {
            page++
            try {
                val contJson = client.continueSearch(continuation)
                val contResult = YtMusicContinuationParser.parseSearchContinuation(contJson)
                for (t in contResult.tracks) {
                    if (seenTrackIds.add(t.id)) accumulatedTracks.add(t)
                }
                for (a in contResult.albums) {
                    if (seenAlbumIds.add(a.id)) accumulatedAlbums.add(a)
                }
                for (ar in contResult.artists) {
                    if (seenArtistIds.add(ar.id)) accumulatedArtists.add(ar)
                }
                for (p in contResult.playlists) {
                    if (seenPlaylistIds.add(p.id)) accumulatedPlaylists.add(p)
                }
                continuation = contResult.continuationToken
            } catch (_: Exception) {
                break
            }
        }

        initialResult.copy(
            tracks = accumulatedTracks,
            albums = accumulatedAlbums,
            artists = accumulatedArtists,
            playlists = accumulatedPlaylists,
            continuationToken = continuation
        )
    }

    override suspend fun searchTracks(query: String): Result<List<YtTrack>> = runCatching {
        if (query.isBlank()) return@runCatching emptyList()
        val json = client.search(query, YtMusicClient.FILTER_SONGS)
        val initialResult = YtMusicParser.parseSearchResponse(json)

        val accumulatedTracks = initialResult.tracks.toMutableList()
        val seenTrackIds = accumulatedTracks.map { it.id }.toMutableSet()
        var continuation = initialResult.continuationToken

        var page = 0
        while (!continuation.isNullOrBlank() && page < 3) {
            page++
            try {
                val contJson = client.continueSearch(continuation)
                val contResult = YtMusicContinuationParser.parseSearchContinuation(contJson)
                val newTracks = contResult.tracks
                if (newTracks.isEmpty()) break
                for (t in newTracks) {
                    if (seenTrackIds.add(t.id)) accumulatedTracks.add(t)
                }
                continuation = contResult.continuationToken
            } catch (_: Exception) {
                break
            }
        }

        accumulatedTracks
    }

    override suspend fun searchWithFilter(query: String, filter: com.example.model.SearchCategory): Result<YtSearchResult> = runCatching {
        if (query.isBlank()) return@runCatching YtSearchResult()
        val filterParam = when (filter) {
            com.example.model.SearchCategory.ALL -> null
            com.example.model.SearchCategory.SONGS -> YtMusicClient.FILTER_SONGS
            com.example.model.SearchCategory.VIDEOS -> YtMusicClient.FILTER_VIDEOS
            com.example.model.SearchCategory.ALBUMS -> YtMusicClient.FILTER_ALBUMS
            com.example.model.SearchCategory.ARTISTS -> YtMusicClient.FILTER_ARTISTS
            com.example.model.SearchCategory.PLAYLISTS -> YtMusicClient.FILTER_PLAYLISTS
        }
        val json = client.search(query, filterParam)
        YtMusicParser.parseSearchResponse(json)
    }

    override suspend fun searchContinuation(continuationToken: String): Result<YtSearchResult> = runCatching {
        if (continuationToken.isBlank()) return@runCatching YtSearchResult()
        val contJson = client.continueSearch(continuationToken)
        YtMusicContinuationParser.parseSearchContinuation(contJson)
    }

    override suspend fun getHomeShelves(): Result<List<YtHomeShelf>> = runCatching {
        // Query public explore / home browse
        val json = client.browse("FEmusic_home")
        var shelves = YtMusicParser.parseHomeResponse(json)
        if (shelves.isEmpty()) {
            val exploreJson = client.browse("FEmusic_explore")
            shelves = YtMusicParser.parseHomeResponse(exploreJson)
        }
        shelves
    }

    override suspend fun getCharts(): Result<List<YtHomeShelf>> = runCatching {
        val json = client.browse("FEmusic_charts")
        val charts = YtMusicParser.parseHomeResponse(json)
        if (charts.isNotEmpty()) charts else YtMusicParser.parseHomeResponse(client.browse("FEmusic_explore"))
    }

    override suspend fun getMoodsAndGenres(): Result<List<YtMoodGenreSection>> = runCatching {
        val json = client.browse("FEmusic_moods_and_genres")
        YtMusicParser.parseMoodsAndGenresResponse(json)
    }

    override suspend fun getBrowseCategory(browseId: String, params: String?): Result<List<YtHomeShelf>> = runCatching {
        if (browseId.isBlank()) return@runCatching emptyList()
        val json = client.browse(browseId, params)
        YtMusicParser.parseHomeResponse(json)
    }

    override suspend fun resolveVideoInfo(videoId: String): Result<YtTrack?> = runCatching {
        val clean = videoId.removePrefix("yt_").trim()
        if (!YtMusicParser.isValidVideoId(clean)) return@runCatching null
        val json = client.next(clean)
        YtMusicParser.parseNextTrackMetadata(json, clean)
    }

    override suspend fun getArtistSummary(browseId: String): Result<YtArtist> = runCatching {
        val cleanId = browseId.trim()
        val json = client.browse(cleanId)
        YtMusicParser.parseArtistResponse(json, cleanId)
    }

    override suspend fun getArtist(browseId: String): Result<YtArtist> = runCatching {
        val cleanId = browseId.trim()
        val json = client.browse(cleanId)
        val initialArtist = YtMusicParser.parseArtistResponse(json, cleanId)

        // Fetch full songs, albums, and singles concurrently instead of sequentially!
        coroutineScope {
            val tracksDeferred = async {
                if (initialArtist.songsBrowseEndpoint != null) {
                    val (epBrowseId, epParams) = initialArtist.songsBrowseEndpoint
                    val fetchedTracks = fetchCompleteTracks(epBrowseId, epParams)
                    if (fetchedTracks.isNotEmpty()) fetchedTracks else initialArtist.topTracks
                } else {
                    initialArtist.topTracks
                }
            }
            val albumsDeferred = async {
                if (initialArtist.albumsBrowseEndpoint != null) {
                    val (epBrowseId, epParams) = initialArtist.albumsBrowseEndpoint
                    fetchCompleteDiscography(epBrowseId, epParams, initialArtist.name, isSingle = false)
                } else {
                    initialArtist.albums
                }
            }
            val singlesDeferred = async {
                if (initialArtist.singlesBrowseEndpoint != null) {
                    val (epBrowseId, epParams) = initialArtist.singlesBrowseEndpoint
                    fetchCompleteDiscography(epBrowseId, epParams, initialArtist.name, isSingle = true)
                } else {
                    initialArtist.singles
                }
            }

            val allTracks = tracksDeferred.await()
            val allAlbums = albumsDeferred.await()
            val allSingles = singlesDeferred.await()

            val mergedAlbums = mergeAlbums(initialArtist.albums, allAlbums)
            val mergedSingles = mergeAlbums(initialArtist.singles, allSingles)
            val mergedTracks = (initialArtist.topTracks + allTracks).distinctBy { it.id }

            initialArtist.copy(
                topTracks = mergedTracks,
                albums = mergedAlbums,
                singles = mergedSingles
            )
        }
    }

    override suspend fun getAlbum(browseId: String): Result<YtAlbum> =
        getAlbum(browseId, "", "", "")

    override suspend fun getAlbum(
        browseId: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackArtwork: String
    ): Result<YtAlbum> = runCatching {
        val cleanId = browseId.trim()
        val json = client.browse(cleanId)
        var album = YtMusicParser.parseAlbumResponse(json, cleanId, fallbackTitle, fallbackArtist, fallbackArtwork)
        // If album has pagination continuation token for tracklist, fetch remaining tracks
        val contToken = YtMusicParser.extractAlbumContinuationToken(json)
        if (!contToken.isNullOrBlank()) {
            try {
                val contJson = client.continueBrowse(contToken)
                val (pagedTracks, _) = YtMusicParser.parseContinuationTracks(contJson)
                if (pagedTracks.isNotEmpty()) {
                    val combinedTracks = (album.tracks + pagedTracks).distinctBy { it.id }
                    album = album.copy(
                        tracks = combinedTracks,
                        trackCount = combinedTracks.size
                    )
                }
            } catch (_: Exception) {}
        }
        album
    }

    private suspend fun fetchCompleteDiscography(
        browseId: String,
        params: String?,
        artistName: String,
        isSingle: Boolean
    ): List<YtAlbum> {
        val resultAlbums = mutableListOf<YtAlbum>()
        val seenIds = mutableSetOf<String>()

        try {
            val pageJson = client.browse(browseId, params)
            var (pageAlbums, nextCont) = YtMusicParser.parseDiscographyPage(pageJson, artistName, isSingle)

            for (alb in pageAlbums) {
                val key = alb.id.ifBlank { "${alb.title}_${alb.year}" }
                if (seenIds.add(key)) {
                    resultAlbums.add(alb)
                }
            }

            var maxPages = 10 // safe bound to prevent infinite pagination loops
            while (!nextCont.isNullOrBlank() && maxPages > 0) {
                maxPages--
                val contJson = client.continueBrowse(nextCont)
                val (nextAlbums, cont) = YtMusicParser.parseDiscographyPage(contJson, artistName, isSingle)
                if (nextAlbums.isEmpty() && cont == null) break
                for (alb in nextAlbums) {
                    val key = alb.id.ifBlank { "${alb.title}_${alb.year}" }
                    if (seenIds.add(key)) {
                        resultAlbums.add(alb)
                    }
                }
                nextCont = cont
            }
        } catch (_: Exception) {}

        return resultAlbums
    }

    private suspend fun fetchCompleteTracks(
        browseId: String,
        params: String?
    ): List<YtTrack> {
        val resultTracks = mutableListOf<YtTrack>()
        val seenIds = mutableSetOf<String>()

        try {
            val pageJson = client.browse(browseId, params)
            var (pageTracks, nextCont) = YtMusicContinuationParser.parseTracksPage(pageJson)

            for (track in pageTracks) {
                if (seenIds.add(track.id)) {
                    resultTracks.add(track)
                }
            }

            var maxPages = 5 // fetch up to ~150 tracks
            while (!nextCont.isNullOrBlank() && maxPages > 0) {
                maxPages--
                val contJson = client.continueBrowse(nextCont)
                val (nextTracks, cont) = YtMusicContinuationParser.parseTracksPage(contJson)
                if (nextTracks.isEmpty() && cont == null) break
                for (track in nextTracks) {
                    if (seenIds.add(track.id)) {
                        resultTracks.add(track)
                    }
                }
                nextCont = cont
            }
        } catch (_: Exception) {}

        return resultTracks
    }

    private fun mergeAlbums(existing: List<YtAlbum>, fetched: List<YtAlbum>): List<YtAlbum> {
        if (fetched.isEmpty()) return existing
        val map = LinkedHashMap<String, YtAlbum>()
        for (alb in existing) {
            val key = alb.id.ifBlank { "${alb.title}_${alb.year}" }
            map[key] = alb
        }
        for (alb in fetched) {
            val key = alb.id.ifBlank { "${alb.title}_${alb.year}" }
            map[key] = alb
        }
        return map.values.toList()
    }

    override suspend fun getPlaylist(playlistId: String, continuationToken: String?): Result<YtPlaylist> =
        fetchPlaylistInternal(playlistId, continuationToken, forceRefresh = false)

    override suspend fun getPlaylistFresh(playlistId: String): Result<YtPlaylist> =
        fetchPlaylistInternal(playlistId, continuationToken = null, forceRefresh = true)

    private suspend fun fetchPlaylistInternal(
        playlistId: String,
        continuationToken: String?,
        forceRefresh: Boolean
    ): Result<YtPlaylist> = runCatching {
        val cleanId = playlistId.trim()
        if (!continuationToken.isNullOrBlank()) {
            val contJson = client.continueBrowse(continuationToken)
            val (pagedTracks, nextCont) = YtMusicParser.parseContinuationTracks(contJson)
            return@runCatching YtPlaylist(
                id = cleanId,
                title = "Playlist",
                tracks = pagedTracks,
                continuationToken = nextCont
            )
        }

        if (forceRefresh) {
            client.invalidatePlaylistCache(cleanId)
        }

        val browseId = when {
            cleanId.startsWith("VL") || cleanId.startsWith("FL") || cleanId.startsWith("FE") -> cleanId
            else -> "VL$cleanId"
        }
        val json = client.browse(browseId, forceRefresh = forceRefresh)
        var parsed = YtMusicParser.parsePlaylistResponse(json, cleanId)

        // Retry alternate browse ID (without VL prefix) if title was missing in first response
        if (YtPlaylist.isGenericTitle(parsed.title) && browseId != cleanId && !cleanId.startsWith("FE")) {
            val altParsed = runCatching {
                YtMusicParser.parsePlaylistResponse(client.browse(cleanId, forceRefresh = forceRefresh), cleanId)
            }.getOrNull()
            if (altParsed != null) {
                val betterTitle = YtPlaylist.pickBestTitle(parsed.title, altParsed.title)
                parsed = parsed.copy(
                    title = if (YtPlaylist.isGenericTitle(betterTitle)) parsed.title else betterTitle,
                    description = parsed.description.ifBlank { altParsed.description },
                    artwork = parsed.artwork.ifBlank { altParsed.artwork },
                    author = if (parsed.author == "YouTube Music" && altParsed.author.isNotBlank()) altParsed.author else parsed.author
                )
            }
        }

        // Fallback to library playlists listing if header title was still omitted by browse
        if (YtPlaylist.isGenericTitle(parsed.title) && client.isAuthenticated()) {
            val canon = cleanId.removePrefix("VL")
            val libMatch = runCatching { getUserPlaylists().getOrNull() }.getOrNull()
                ?.firstOrNull { it.id.removePrefix("VL").equals(canon, ignoreCase = true) }
            if (libMatch != null && !YtPlaylist.isGenericTitle(libMatch.title)) {
                parsed = parsed.copy(
                    title = libMatch.title,
                    artwork = parsed.artwork.ifBlank { libMatch.artwork },
                    author = if (parsed.author == "YouTube Music" && libMatch.author.isNotBlank()) libMatch.author else parsed.author,
                    isEditable = parsed.isEditable ?: libMatch.isEditable,
                    isSavedInLibrary = parsed.isSavedInLibrary ?: true
                )
            }
        }

        parsed
    }

    override suspend fun getLikedSongs(continuationToken: String?): Result<YtPlaylist> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music sign-in required to load Liked Songs.")
        }
        if (!continuationToken.isNullOrBlank()) {
            return@runCatching getPlaylist("VLLM", continuationToken).getOrThrow()
        }
        val candidates = listOf("VLLM", "FLLM", "LM", "FEmusic_liked_videos")
        var base: YtPlaylist? = null
        for (browseId in candidates) {
            val pl = getPlaylist(browseId, null).getOrNull()
            if (pl != null && pl.tracks.isNotEmpty()) {
                base = pl
                break
            } else if (base == null && pl != null) {
                base = pl
            }
        }
        val rootPlaylist = base ?: throw java.io.IOException("Unable to load Liked Songs from YouTube Music.")
        val allTracks = rootPlaylist.tracks.toMutableList()
        val seenIds = allTracks.map { it.id }.toMutableSet()
        var nextCont = rootPlaylist.continuationToken
        var pages = 0
        while (!nextCont.isNullOrBlank() && pages < 8) {
            pages++
            val paged = getPlaylist("VLLM", nextCont).getOrNull() ?: break
            var added = 0
            for (tr in paged.tracks) {
                if (seenIds.add(tr.id)) {
                    allTracks.add(tr)
                    added++
                }
            }
            if (added == 0 || paged.continuationToken == nextCont) break
            nextCont = paged.continuationToken
        }
        rootPlaylist.copy(
            id = "VLLM",
            title = rootPlaylist.title.ifBlank { "Liked Music" },
            trackCount = maxOf(rootPlaylist.trackCount, allTracks.size),
            tracks = allTracks,
            continuationToken = nextCont
        )
    }

    override suspend fun getUserPlaylists(continuationToken: String?): Result<List<YtPlaylist>> = runCatching {
        if (!continuationToken.isNullOrBlank()) {
            val contJson = client.continueBrowse(continuationToken)
            return@runCatching YtMusicParser.parseLibraryPlaylists(contJson)
        }

        val collected = mutableListOf<YtPlaylist>()

        suspend fun collectEndpoint(browseId: String) {
            val firstJson = client.browse(browseId, forceRefresh = true)
            collected.addAll(YtMusicParser.parseLibraryPlaylists(firstJson))
            var nextTok = YtMusicParser.extractLibraryPlaylistsContinuationToken(firstJson)
            var pages = 0
            while (!nextTok.isNullOrBlank() && pages < 5) {
                pages++
                val pageJson = runCatching { client.continueBrowse(nextTok) }.getOrNull() ?: break
                val pageItems = YtMusicParser.parseLibraryPlaylists(pageJson)
                if (pageItems.isEmpty()) break
                collected.addAll(pageItems)
                val candTok = YtMusicParser.extractLibraryPlaylistsContinuationToken(pageJson)
                if (candTok == nextTok) break
                nextTok = candTok
            }
        }

        collectEndpoint("FEmusic_liked_playlists")
        runCatching { collectEndpoint("FEmusic_library_corpus_playlists") }

        val merged = linkedMapOf<String, YtPlaylist>()
        for (pl in collected) {
            val canon = pl.id.removePrefix("VL").trim()
            if (canon.isBlank()) continue
            val existing = merged[canon]
            if (existing == null) {
                merged[canon] = pl
            } else {
                val betterTitle = YtPlaylist.pickBestTitle(existing.title, pl.title)
                merged[canon] = existing.copy(
                    title = if (YtPlaylist.isGenericTitle(existing.title) && !YtPlaylist.isGenericTitle(betterTitle)) betterTitle else existing.title,
                    artwork = existing.artwork.ifBlank { pl.artwork },
                    trackCount = maxOf(existing.trackCount, pl.trackCount),
                    isEditable = existing.isEditable ?: pl.isEditable
                )
            }
        }
        merged.values.toList()
    }

    override suspend fun getUserSavedAlbums(continuationToken: String?): Result<List<YtAlbum>> = runCatching {
        var json = client.browse("FEmusic_library_corpus_albums")
        var albums = YtMusicParser.parseLibraryAlbums(json)
        if (albums.isEmpty()) {
            json = client.browse("FEmusic_library_albums")
            albums = YtMusicParser.parseLibraryAlbums(json)
        }
        albums
    }

    override suspend fun getUserFollowedArtists(continuationToken: String?): Result<List<YtArtist>> = runCatching {
        var json = client.browse("FEmusic_library_corpus_track_artists")
        var artists = YtMusicParser.parseLibraryArtists(json)
        if (artists.isEmpty()) {
            json = client.browse("FEmusic_library_artists")
            artists = YtMusicParser.parseLibraryArtists(json)
        }
        artists
    }

    override suspend fun getUserHistory(): Result<List<YtTrack>> = runCatching {
        val json = client.browse("FEmusic_history")
        val tracks = YtMusicParser.parseHistoryResponse(json)
        if (tracks.isEmpty()) {
            val playlist = YtMusicParser.parsePlaylistResponse(json, "history")
            playlist.tracks
        } else {
            tracks
        }
    }

    override suspend fun getSearchSuggestions(query: String): Result<List<String>> = runCatching {
        if (query.isBlank()) return@runCatching emptyList()
        val json = client.getSearchSuggestions(query)
        YtMusicParser.parseSearchSuggestions(json)
    }

    override suspend fun getRadioTracks(videoId: String): Result<List<YtTrack>> = runCatching {
        val cleanVid = videoId.removePrefix("yt_").trim()
        if (cleanVid.isBlank()) return@runCatching emptyList()
        val radioJson = client.next(cleanVid, playlistId = "RDAMVM$cleanVid")
        val radioTracks = YtMusicParser.parseRadioTracks(radioJson)
            .filter { it.id != "yt_$cleanVid" }
            .distinctBy { it.id }
        if (radioTracks.isNotEmpty()) {
            radioTracks
        } else {
            val fallbackJson = client.next(cleanVid)
            YtMusicParser.parseRadioTracks(fallbackJson)
                .filter { it.id != "yt_$cleanVid" }
                .distinctBy { it.id }
        }
    }

    override suspend fun createPlaylist(title: String, description: String, privacyStatus: String): Result<String> =
        createPlaylist(title, description, privacyStatus, emptyList())

    override suspend fun createPlaylist(
        title: String,
        description: String,
        privacyStatus: String,
        videoIds: List<String>
    ): Result<String> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required. Please sign in via Settings.")
        }
        val id = client.createPlaylist(title, description, privacyStatus, videoIds.ifEmpty { null })
        if (id.isBlank()) {
            throw java.io.IOException("YouTube Music failed to create playlist '$title'")
        }
        id
    }

    override suspend fun editPlaylist(playlistId: String, newTitle: String?, newDescription: String?): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.editPlaylist(playlistId, newTitle, newDescription)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to update playlist")
        }
        true
    }

    override suspend fun addPlaylistItem(playlistId: String, videoId: String): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.addPlaylistItem(playlistId, videoId)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to add song to playlist")
        }
        true
    }

    override suspend fun addPlaylistItems(playlistId: String, videoIds: List<String>): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.addPlaylistItems(playlistId, videoIds)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to add songs to playlist")
        }
        true
    }

    override suspend fun removePlaylistItem(playlistId: String, videoId: String, setVideoId: String?): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.removePlaylistItem(playlistId, videoId, setVideoId)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to remove song from playlist")
        }
        true
    }

    override suspend fun removePlaylistItems(playlistId: String, videoIds: List<String>): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.removePlaylistItems(playlistId, videoIds)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to remove songs from playlist")
        }
        true
    }

    override suspend fun removePlaylistItemsWithSetIds(playlistId: String, items: List<Pair<String, String?>>): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.removePlaylistItemsWithSetIds(playlistId, items)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to remove songs from playlist")
        }
        true
    }

    override suspend fun reorderPlaylistItem(playlistId: String, setVideoId: String, successorSetVideoId: String?): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        if (setVideoId.isBlank()) {
            throw IllegalArgumentException("Missing playlist item identifier (setVideoId)")
        }
        val ok = client.reorderPlaylistItem(playlistId, setVideoId, successorSetVideoId)
        if (!ok) {
            throw java.io.IOException("YouTube Music rejected playlist reorder request")
        }
        true
    }

    override suspend fun deletePlaylist(playlistId: String): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required")
        }
        val ok = client.deletePlaylist(playlistId)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to delete playlist")
        }
        true
    }

    override fun invalidatePlaylistCache(playlistId: String?) {
        client.invalidatePlaylistCache(playlistId)
    }

    override fun isUserAuthenticated(): Boolean = client.isAuthenticated()

    override suspend fun likeSong(videoId: String): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required.")
        }
        val ok = client.likeSong(videoId)
        if (!ok) {
            throw java.io.IOException("YouTube Music rejected like request.")
        }
        true
    }

    override suspend fun unlikeSong(videoId: String): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required.")
        }
        val ok = client.unlikeSong(videoId)
        if (!ok) {
            throw java.io.IOException("YouTube Music rejected unlike request.")
        }
        true
    }

    override suspend fun likePlaylist(playlistId: String): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required.")
        }
        val ok = client.likePlaylist(playlistId)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to add playlist to library.")
        }
        true
    }

    override suspend fun unlikePlaylist(playlistId: String): Result<Boolean> = runCatching {
        if (!client.isAuthenticated()) {
            throw IllegalStateException("YouTube Music account authentication required.")
        }
        val ok = client.unlikePlaylist(playlistId)
        if (!ok) {
            throw java.io.IOException("YouTube Music failed to remove playlist from library.")
        }
        true
    }

    override suspend fun subscribeArtist(channelId: String): Result<Boolean> = runCatching {
        client.subscribeArtist(channelId)
    }

    override suspend fun unsubscribeArtist(channelId: String): Result<Boolean> = runCatching {
        client.unsubscribeArtist(channelId)
    }

    private val playbackReporter by lazy {
        YtPlaybackReporter(client, authHeaderProvider = {
            com.example.FlinsApplication.instance?.let {
                YtAccountManager.getInstance(it).getAuthHeaders()
            } ?: emptyMap()
        })
    }

    override suspend fun reportPlaybackStart(videoId: String, cpn: String): Result<Boolean> =
        playbackReporter.reportPlaybackStart(videoId, cpn)

    override suspend fun reportPlaybackProgress(
        videoId: String,
        cpn: String,
        currentMediaTimeSec: Float,
        state: String
    ): Result<Boolean> =
        playbackReporter.reportPlaybackProgress(videoId, cpn, currentMediaTimeSec, state)

    override suspend fun reportPlaybackCompletion(
        videoId: String,
        cpn: String,
        durationSec: Float
    ): Result<Boolean> =
        playbackReporter.reportPlaybackCompletion(videoId, cpn, durationSec)
}
