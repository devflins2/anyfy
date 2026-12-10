package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaylistEntity
import com.example.data.local.entity.PlaylistTrackEntity
import com.example.data.repository.MusicRepository
import com.example.service.integrations.ytmusic.YtAlbum
import com.example.service.integrations.ytmusic.YtArtist
import com.example.service.integrations.ytmusic.YtHomeShelf
import com.example.service.integrations.ytmusic.YtMusicParser
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtSearchResult
import com.example.service.integrations.ytmusic.YtTrack
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase5PlaylistSyncAndReorderTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: MusicRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = MusicRepository(db.musicDao())
        repository.setCurrentUserId("u1")
    }

    @Test
    fun `playlist response parser extracts playlistSetVideoId onto YtTrack`() {
        val songObj = JSONObject()
            .put(
                "playlistItemData",
                JSONObject()
                    .put("videoId", "dQw4w9WgXcQ")
                    .put("playlistSetVideoId", "SET_VID_ABC_1")
            )
            .put(
                "flexColumns",
                JSONArray()
                    .put(
                        JSONObject().put(
                            "musicResponsiveListItemFlexColumnRenderer",
                            JSONObject().put(
                                "text",
                                JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Test Song")))
                            )
                        )
                    )
                    .put(
                        JSONObject().put(
                            "musicResponsiveListItemFlexColumnRenderer",
                            JSONObject().put(
                                "text",
                                JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Test Artist")))
                            )
                        )
                    )
            )

        val plJson = JSONObject().put(
            "contents",
            JSONObject().put(
                "twoColumnBrowseResultsRenderer",
                JSONObject().put(
                    "secondaryContents",
                    JSONObject().put(
                        "sectionListRenderer",
                        JSONObject().put(
                            "contents",
                            JSONArray().put(
                                JSONObject().put(
                                    "musicPlaylistShelfRenderer",
                                    JSONObject().put(
                                        "contents",
                                        JSONArray().put(
                                            JSONObject().put("musicResponsiveListItemRenderer", songObj)
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            )
        )

        val parsed = YtMusicParser.parsePlaylistResponse(plJson, "PLtest123")
        assertEquals(1, parsed.tracks.size)
        assertEquals("yt_dQw4w9WgXcQ", parsed.tracks[0].id)
        assertEquals("SET_VID_ABC_1", parsed.tracks[0].setVideoId)
    }

    @Test
    fun `reorderPlaylistTracks invokes remote reorderPlaylistItem with setVideoId`() = runBlocking {
        val reorderCalls = mutableListOf<Triple<String, String, String?>>()
        val fakeYt = object : YtMusicService {
            override fun isUserAuthenticated(): Boolean = true
            override suspend fun search(query: String) = Result.success(YtSearchResult())
            override suspend fun searchTracks(query: String) = Result.success(emptyList<YtTrack>())
            override suspend fun getHomeShelves() = Result.success(emptyList<YtHomeShelf>())
            override suspend fun getArtist(browseId: String) = Result.failure<YtArtist>(UnsupportedOperationException())
            override suspend fun getAlbum(browseId: String) = Result.failure<YtAlbum>(UnsupportedOperationException())
            override suspend fun getPlaylist(playlistId: String, continuationToken: String?) = Result.success(
                YtPlaylist(id = playlistId, title = "Mix")
            )
            override suspend fun getLikedSongs(continuationToken: String?) = Result.success(YtPlaylist(id = "LM", title = "Liked"))
            override suspend fun reorderPlaylistItem(playlistId: String, setVideoId: String, successorSetVideoId: String?): Result<Boolean> {
                reorderCalls.add(Triple(playlistId, setVideoId, successorSetVideoId))
                return Result.success(true)
            }
        }

        val dao = db.musicDao()
        dao.insertPlaylist(PlaylistEntity(id = "PL_REMOTE_1", userId = "u1", name = "Remote", description = "", artwork = ""))
        dao.insertPlaylistTrack(PlaylistTrackEntity("PL_REMOTE_1", "yt_t1", "u1", 0, setVideoId = "set_1"))
        dao.insertPlaylistTrack(PlaylistTrackEntity("PL_REMOTE_1", "yt_t2", "u1", 1, setVideoId = "set_2"))

        repository.reorderPlaylistTracks(
            playlistId = "PL_REMOTE_1",
            trackIds = listOf("yt_t2", "yt_t1"),
            userId = "u1",
            ytMusicService = fakeYt
        )

        val reordered = dao.getPlaylistTrackEntities("PL_REMOTE_1", "u1")
        assertEquals(listOf("yt_t2", "yt_t1"), reordered.map { it.trackId })
        assertTrue("Expected remote reorder call", reorderCalls.isNotEmpty())
        assertEquals("PL_REMOTE_1", reorderCalls[0].first)
        assertEquals("set_2", reorderCalls[0].second)
        assertEquals("set_1", reorderCalls[0].third)
    }
}
