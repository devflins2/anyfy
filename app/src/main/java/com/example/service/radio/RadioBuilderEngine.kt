/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Multi-seed Radio Builder architecture adapted from SimpMusic v2.7.0 (RadioBuilderViewModel.kt)
 * using Anyfy's genuine YouTube Music InnerTube pipeline.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.service.radio

import com.example.data.repository.MusicRepository
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import com.example.service.integrations.ytmusic.YtMusicService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

enum class RadioMixMode(val label: String, val description: String) {
    BALANCED("Balanced", "Mixes seed tracks with related YouTube Music picks"),
    DISCOVERY("Discovery", "Prioritizes unfamiliar related tracks over seed repeats"),
    FAMILIAR("Familiar", "Leans closer to your selected artists & albums")
}

data class RadioSeedSelection(
    val seedTracks: List<Track> = emptyList(),
    val seedArtists: List<Artist> = emptyList(),
    val seedAlbums: List<Album> = emptyList(),
    val seedGenres: List<String> = emptyList(),
    val mode: RadioMixMode = RadioMixMode.BALANCED,
    val targetCount: Int = 25
) {
    val hasAnySeed: Boolean
        get() = seedTracks.isNotEmpty() || seedArtists.isNotEmpty() || seedAlbums.isNotEmpty() || seedGenres.isNotEmpty()
}

data class RadioBuildResult(
    val queue: List<Track>,
    val successfulSeedCount: Int,
    val failedSeedCount: Int,
    val errorMessage: String? = null
)

class RadioBuilderEngine(
    private val ytMusicService: YtMusicService,
    private val repository: MusicRepository
) {
    suspend fun buildRadioQueue(selection: RadioSeedSelection): RadioBuildResult = coroutineScope {
        if (!selection.hasAnySeed) {
            return@coroutineScope RadioBuildResult(
                queue = emptyList(),
                successfulSeedCount = 0,
                failedSeedCount = 0,
                errorMessage = "Select at least one song, artist, album, or genre seed."
            )
        }

        val resolvedSeeds = mutableListOf<Track>()
        var failures = 0
        var successes = 0

        // 1. Direct track seeds
        resolvedSeeds.addAll(selection.seedTracks)
        if (selection.seedTracks.isNotEmpty()) successes += selection.seedTracks.size

        // 2. Resolve artist top tracks (in parallel)
        val artistDeferreds = selection.seedArtists.take(4).map { artist ->
            async {
                val localTrack = artist.tracks.firstOrNull()
                    ?: repository.getAllKnownTracks().firstOrNull {
                        it.artistId == artist.id || it.artist.equals(artist.name, ignoreCase = true)
                    }
                val fetched = withTimeoutOrNull(7000L) {
                    ytMusicService.getArtist(artist.id).getOrNull()?.topTracks?.map { it.toTrack() }
                        ?: ytMusicService.searchTracks("${artist.name} top songs").getOrNull()?.map { it.toTrack() }
                }?.take(4) ?: listOfNotNull(localTrack)
                fetched
            }
        }

        // 3. Resolve album tracks
        val albumDeferreds = selection.seedAlbums.take(4).map { album ->
            async {
                val localAlbumTracks = album.tracks.takeIf { it.isNotEmpty() }
                    ?: repository.getAllKnownTracks().filter {
                        it.albumId == album.id || (album.title.isNotBlank() && it.album.equals(album.title, ignoreCase = true))
                    }
                val fetched = withTimeoutOrNull(7000L) {
                    ytMusicService.getAlbum(album.id).getOrNull()?.tracks?.map { it.toTrack() }
                }?.take(5) ?: localAlbumTracks.take(5)
                fetched
            }
        }

        // 4. Resolve genre/mood tracks via real YTM search
        val genreDeferreds = selection.seedGenres.take(4).map { genre ->
            async {
                withTimeoutOrNull(7000L) {
                    ytMusicService.searchTracks("$genre music mix").getOrNull()?.map { it.toTrack() }?.take(6)
                } ?: emptyList()
            }
        }

        val artistLists = artistDeferreds.awaitAll()
        val albumLists = albumDeferreds.awaitAll()
        val genreLists = genreDeferreds.awaitAll()

        artistLists.forEach { if (it.isEmpty()) failures++ else { successes++; resolvedSeeds.addAll(it) } }
        albumLists.forEach { if (it.isEmpty()) failures++ else { successes++; resolvedSeeds.addAll(it) } }
        genreLists.forEach { if (it.isEmpty()) failures++ else { successes++; resolvedSeeds.addAll(it) } }

        // 5. Expand up to 5 distinct seed IDs through YTM genuine /next radio continuation
        val radioAnchorIds = resolvedSeeds
            .distinctBy { it.id }
            .take(5)
            .map { it.id }

        val relatedLists = radioAnchorIds.map { vid ->
            async {
                withTimeoutOrNull(7000L) {
                    ytMusicService.getRadioTracks(vid).getOrNull()?.map { it.toTrack() }
                } ?: emptyList()
            }
        }.awaitAll()

        val allRelated = interleaveLists(relatedLists)
        val combined = when (selection.mode) {
            RadioMixMode.FAMILIAR -> interleaveLists(listOf(resolvedSeeds, allRelated))
            RadioMixMode.DISCOVERY -> interleaveLists(listOf(allRelated, resolvedSeeds.take(3)))
            RadioMixMode.BALANCED -> interleaveLists(listOf(resolvedSeeds.take(4), allRelated))
        }

        val deduped = deduplicateTracks(combined).take(selection.targetCount.coerceIn(5, 60))
        if (deduped.isEmpty()) {
            return@coroutineScope RadioBuildResult(
                queue = emptyList(),
                successfulSeedCount = successes,
                failedSeedCount = failures.coerceAtLeast(1),
                errorMessage = "Could not load radio tracks from YouTube Music. Check your connection and try again."
            )
        }

        repository.registerTracks(deduped)
        RadioBuildResult(
            queue = deduped,
            successfulSeedCount = successes.coerceAtLeast(1),
            failedSeedCount = failures
        )
    }

    companion object {
        fun deduplicateTracks(tracks: List<Track>): List<Track> {
            val seenIds = mutableSetOf<String>()
            val seenKeys = mutableSetOf<String>()
            val out = mutableListOf<Track>()
            for (t in tracks) {
                if (t.id.isBlank()) continue
                val normKey = "${t.title.trim().lowercase()}|${t.artist.trim().lowercase()}"
                if (seenIds.add(t.id) && seenKeys.add(normKey)) {
                    out.add(t)
                }
            }
            return out
        }

        fun <T> interleaveLists(lists: List<List<T>>): List<T> {
            val maxLen = lists.maxOfOrNull { it.size } ?: 0
            if (maxLen == 0) return emptyList()
            val out = mutableListOf<T>()
            for (i in 0 until maxLen) {
                for (l in lists) {
                    if (i < l.size) out.add(l[i])
                }
            }
            return out
        }
    }
}
