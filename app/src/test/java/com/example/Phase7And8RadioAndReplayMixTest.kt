package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaybackEventEntity
import com.example.data.repository.MusicRepository
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import com.example.service.integrations.ytmusic.YtAlbum
import com.example.service.integrations.ytmusic.YtArtist
import com.example.service.integrations.ytmusic.YtHomeShelf
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtSearchResult
import com.example.service.integrations.ytmusic.YtTrack
import com.example.service.mix.ReplayMixEngine
import com.example.service.mix.ReplayMixVariant
import com.example.service.radio.RadioBuilderEngine
import com.example.service.radio.RadioMixMode
import com.example.service.radio.RadioSeedSelection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase7And8RadioAndReplayMixTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: MusicRepository

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = MusicRepository(db.musicDao())
    }

    private fun ytTrack(id: String, title: String = "Song $id", artist: String = "Artist $id") =
        YtTrack(id = id, title = title, artist = artist, artwork = "")

    private fun domainTrack(id: String, title: String = "Song $id", artist: String = "Artist $id") =
        Track(id = id, title = title, artist = artist, artwork = "", durationSeconds = 180)

    @Test
    fun `radio builder rejects empty seed selection without fake fallback`() = runBlocking {
        val fakeYt = object : YtMusicService {
            override suspend fun search(query: String) = Result.success(YtSearchResult())
            override suspend fun searchTracks(query: String) = Result.success(emptyList<YtTrack>())
            override suspend fun getHomeShelves() = Result.success(emptyList<YtHomeShelf>())
            override suspend fun getArtist(browseId: String) = Result.failure<YtArtist>(UnsupportedOperationException())
            override suspend fun getAlbum(browseId: String) = Result.failure<YtAlbum>(UnsupportedOperationException())
            override suspend fun getPlaylist(playlistId: String, continuationToken: String?) = Result.failure<YtPlaylist>(UnsupportedOperationException())
            override suspend fun getLikedSongs(continuationToken: String?) = Result.failure<YtPlaylist>(UnsupportedOperationException())
        }
        val engine = RadioBuilderEngine(fakeYt, repository)
        val res = engine.buildRadioQueue(RadioSeedSelection())
        assertTrue(res.queue.isEmpty())
        assertNotNull(res.errorMessage)
    }

    @Test
    fun `radio builder mixes multi-seed tracks artists albums genres and deduplicates`() = runBlocking {
        val fakeYt = object : YtMusicService {
            override suspend fun search(query: String) = Result.success(YtSearchResult())
            override suspend fun searchTracks(query: String) = Result.success(
                listOf(ytTrack("yt_g1", "Chill Wave", "Synth"), ytTrack("yt_s1", "Seed One", "Artist 1"))
            )
            override suspend fun getHomeShelves() = Result.success(emptyList<YtHomeShelf>())
            override suspend fun getArtist(browseId: String) = Result.success(
                YtArtist(id = browseId, name = "Star", topTracks = listOf(ytTrack("yt_a1", "Hit A1", "Star")))
            )
            override suspend fun getAlbum(browseId: String) = Result.success(
                YtAlbum(id = browseId, title = "LP", artist = "Band", tracks = listOf(ytTrack("yt_alb1", "Track LP", "Band")))
            )
            override suspend fun getPlaylist(playlistId: String, continuationToken: String?) = Result.failure<YtPlaylist>(UnsupportedOperationException())
            override suspend fun getLikedSongs(continuationToken: String?) = Result.failure<YtPlaylist>(UnsupportedOperationException())
            override suspend fun getRadioTracks(videoId: String) = Result.success(
                listOf(
                    ytTrack("yt_rel_${videoId}", "Related $videoId", "Related Artist"),
                    ytTrack("yt_s1", "Seed One", "Artist 1") // intentional duplicate
                )
            )
        }

        val engine = RadioBuilderEngine(fakeYt, repository)
        val selection = RadioSeedSelection(
            seedTracks = listOf(domainTrack("yt_s1", "Seed One", "Artist 1")),
            seedArtists = listOf(Artist(id = "UC1234567890", name = "Star", artwork = "")),
            seedAlbums = listOf(Album(id = "MPREb_12345", title = "LP", artist = "Band", artwork = "")),
            seedGenres = listOf("Chill"),
            mode = RadioMixMode.BALANCED,
            targetCount = 20
        )

        val result = engine.buildRadioQueue(selection)
        assertTrue(result.queue.isNotEmpty())
        assertEquals(result.queue.size, result.queue.distinctBy { it.id }.size)
        assertTrue(result.queue.any { it.id == "yt_a1" })
        assertTrue(result.queue.any { it.id == "yt_alb1" })
        assertTrue(result.queue.any { it.id == "yt_g1" })
        assertTrue(result.queue.any { it.id.startsWith("yt_rel_") })
    }

    @Test
    fun `replay mix handles empty history honestly and ranks genuine history variants`() = runBlocking {
        val emptyMix = ReplayMixEngine.generateFromHistory(
            events = emptyList(),
            recentlyPlayed = emptyList(),
            likedTracks = emptyList(),
            knownTracksById = emptyMap(),
            variant = ReplayMixVariant.HEAVY_ROTATION
        )
        assertFalse(emptyMix.hasGenuineHistory)
        assertTrue(emptyMix.tracks.isEmpty())

        val now = 1_780_000_000_000L
        val oldMs = now - 25L * 24L * 60L * 60L * 1000L
        val events = listOf(
            // Heavy play song (played 4x long ago)
            PlaybackEventEntity(videoId = "yt_old_fav", title = "Classic Spin", artist = "A", startedAtMs = oldMs, listenedMs = 200_000L, completed = true, userId = "u1"),
            PlaybackEventEntity(videoId = "yt_old_fav", title = "Classic Spin", artist = "A", startedAtMs = oldMs + 1000, listenedMs = 200_000L, completed = true, userId = "u1"),
            PlaybackEventEntity(videoId = "yt_old_fav", title = "Classic Spin", artist = "A", startedAtMs = oldMs + 2000, listenedMs = 200_000L, completed = true, userId = "u1"),
            PlaybackEventEntity(videoId = "yt_old_fav", title = "Classic Spin", artist = "A", startedAtMs = oldMs + 3000, listenedMs = 200_000L, completed = true, userId = "u1"),
            // Fresh play song
            PlaybackEventEntity(videoId = "yt_fresh", title = "Fresh Jam", artist = "B", startedAtMs = now - 60_000L, listenedMs = 150_000L, completed = true, userId = "u1")
        )

        val heavy = ReplayMixEngine.generateFromHistory(events, emptyList(), emptyList(), emptyMap(), ReplayMixVariant.HEAVY_ROTATION, now)
        assertTrue(heavy.hasGenuineHistory)
        assertEquals("yt_old_fav", heavy.tracks.first().id)

        val rediscover = ReplayMixEngine.generateFromHistory(events, emptyList(), emptyList(), emptyMap(), ReplayMixVariant.REDISCOVER, now)
        assertEquals("yt_old_fav", rediscover.tracks.first().id)
    }
}
