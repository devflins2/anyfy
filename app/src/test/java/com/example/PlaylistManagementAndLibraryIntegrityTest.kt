package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.LikedTrackEntity
import com.example.data.local.entity.PlaylistEntity
import com.example.data.local.entity.PlaylistTrackEntity
import com.example.data.repository.MusicRepository
import com.example.model.Playlist
import com.example.model.PlaylistSourceType
import com.example.model.Track
import com.example.service.integrations.ytmusic.YtAlbum
import com.example.service.integrations.ytmusic.YtArtist
import com.example.service.integrations.ytmusic.YtHomeShelf
import com.example.service.integrations.ytmusic.YtMusicClient
import com.example.service.integrations.ytmusic.YtMusicParser
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtSearchResult
import com.example.service.integrations.ytmusic.YtTrack
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistManagementAndLibraryIntegrityTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: MusicRepository
    private lateinit var fakeYt: RecordingYtMusicService
    private val userId = "usr_playlist_qa"

    private val track1 = Track(
        id = "yt_VidOne00001",
        title = "Midnight Skyline",
        artist = "Kairo",
        artwork = "https://i.ytimg.com/vi/VidOne00001/hqdefault.jpg",
        durationSeconds = 205
    )

    private val track2 = Track(
        id = "yt_VidTwo00002",
        title = "Glass Horizon",
        artist = "Luma",
        artwork = "https://i.ytimg.com/vi/VidTwo00002/hqdefault.jpg",
        durationSeconds = 190
    )

    private val track3 = Track(
        id = "yt_VidThr00003",
        title = "Silver Rain",
        artist = "Nyx",
        artwork = "https://i.ytimg.com/vi/VidThr00003/hqdefault.jpg",
        durationSeconds = 215
    )

    private class RecordingYtMusicService : YtMusicService {
        var authenticated = true
        var shouldFailEdit = false
        var shouldFailDelete = false
        var shouldFailRemove = false
        var shouldFailReorder = false
        var shouldFailLike = false
        var shouldFailUnlike = false

        val remotePlaylists = mutableMapOf<String, YtPlaylist>()
        val editCalls = mutableListOf<Triple<String, String?, String?>>()
        val deleteCalls = mutableListOf<String>()
        val removeItemCalls = mutableListOf<Triple<String, String, String?>>()
        val removeBatchCalls = mutableListOf<Pair<String, List<Pair<String, String?>>>>()
        val reorderCalls = mutableListOf<Triple<String, String, String?>>()
        val likeCalls = mutableListOf<String>()
        val unlikeCalls = mutableListOf<String>()

        override fun isUserAuthenticated(): Boolean = authenticated
        override suspend fun search(query: String) = Result.success(YtSearchResult())
        override suspend fun searchTracks(query: String) = Result.success(emptyList<YtTrack>())
        override suspend fun getHomeShelves() = Result.success(emptyList<YtHomeShelf>())
        override suspend fun getArtist(browseId: String) = Result.failure<YtArtist>(UnsupportedOperationException())
        override suspend fun getAlbum(browseId: String) = Result.failure<YtAlbum>(UnsupportedOperationException())

        override suspend fun getUserPlaylists(continuationToken: String?): Result<List<YtPlaylist>> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            return Result.success(remotePlaylists.values.toList())
        }

        override suspend fun getLikedSongs(continuationToken: String?): Result<YtPlaylist> {
            return Result.success(YtPlaylist(id = "VLLM", title = "Liked Music"))
        }

        override suspend fun getPlaylist(playlistId: String, continuationToken: String?): Result<YtPlaylist> {
            val clean = playlistId.removePrefix("VL")
            val pl = remotePlaylists[playlistId] ?: remotePlaylists[clean] ?: remotePlaylists["VL$clean"]
            return if (pl != null) Result.success(pl) else Result.failure(IOException("Playlist not found: $playlistId"))
        }

        override suspend fun editPlaylist(playlistId: String, newTitle: String?, newDescription: String?): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailEdit) return Result.failure(IOException("Edit failed"))
            editCalls.add(Triple(playlistId, newTitle, newDescription))
            val pl = remotePlaylists[playlistId] ?: return Result.failure(IOException("Not found"))
            remotePlaylists[playlistId] = pl.copy(
                title = newTitle ?: pl.title,
                description = newDescription ?: pl.description
            )
            return Result.success(true)
        }

        override suspend fun deletePlaylist(playlistId: String): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailDelete) return Result.failure(IOException("Delete rejected by YouTube Music"))
            deleteCalls.add(playlistId)
            remotePlaylists.remove(playlistId)
            return Result.success(true)
        }

        override suspend fun removePlaylistItem(playlistId: String, videoId: String, setVideoId: String?): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailRemove) return Result.failure(IOException("Remove rejected"))
            removeItemCalls.add(Triple(playlistId, videoId, setVideoId))
            val pl = remotePlaylists[playlistId] ?: return Result.failure(IOException("Not found"))
            val updated = if (!setVideoId.isNullOrBlank()) {
                pl.tracks.filterNot { it.setVideoId == setVideoId }
            } else {
                pl.tracks.filterNot { it.id == videoId.removePrefix("yt_") }
            }
            remotePlaylists[playlistId] = pl.copy(tracks = updated)
            return Result.success(true)
        }

        override suspend fun removePlaylistItems(playlistId: String, videoIds: List<String>): Result<Boolean> {
            return removePlaylistItemsWithSetIds(playlistId, videoIds.map { it to null })
        }

        override suspend fun removePlaylistItemsWithSetIds(playlistId: String, items: List<Pair<String, String?>>): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailRemove) return Result.failure(IOException("Batch remove rejected"))
            removeBatchCalls.add(playlistId to items)
            return Result.success(true)
        }

        override suspend fun reorderPlaylistItem(playlistId: String, setVideoId: String, successorSetVideoId: String?): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailReorder) return Result.failure(IOException("Reorder rejected by YouTube Music"))
            reorderCalls.add(Triple(playlistId, setVideoId, successorSetVideoId))
            return Result.success(true)
        }

        override suspend fun likePlaylist(playlistId: String): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailLike) return Result.failure(IOException("Like playlist rejected"))
            likeCalls.add(playlistId)
            return Result.success(true)
        }

        override suspend fun unlikePlaylist(playlistId: String): Result<Boolean> {
            if (!authenticated) return Result.failure(IllegalStateException("Auth required"))
            if (shouldFailUnlike) return Result.failure(IOException("Unlike playlist rejected"))
            unlikeCalls.add(playlistId)
            return Result.success(true)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fakeYt = RecordingYtMusicService()
        repository = MusicRepository(db.musicDao(), ytMusicService = fakeYt)
        repository.setCurrentUserId(userId)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun seedOwnedPlaylist(
        id: String = "PL_OWNED_1",
        name: String = "Late Night Coding",
        description: String = "Focus instrumentals",
        includeDuplicate: Boolean = false
    ) {
        val ytTracks = mutableListOf(
            YtTrack("VidOne00001", track1.title, track1.artist, setVideoId = "SET_1"),
            YtTrack("VidTwo00002", track2.title, track2.artist, setVideoId = "SET_2"),
            YtTrack("VidThr00003", track3.title, track3.artist, setVideoId = "SET_3")
        )
        if (includeDuplicate) {
            ytTracks.add(YtTrack("VidOne00001", track1.title, track1.artist, setVideoId = "SET_1_DUP"))
        }
        fakeYt.remotePlaylists[id] = YtPlaylist(
            id = id,
            title = name,
            author = "Tester",
            description = description,
            tracks = ytTracks,
            isEditable = true,
            isSavedInLibrary = true
        )
        val dao = db.musicDao()
        dao.insertPlaylist(
            PlaylistEntity(
                id = id,
                userId = userId,
                name = name,
                description = description,
                ownerName = "Tester",
                sourceType = PlaylistSourceType.USER_OWNED.name,
                isEditable = true,
                isSavedInLibrary = true
            )
        )
        repository.persistTracksMetadata(listOf(track1, track2, track3))
        dao.insertPlaylistTrack(PlaylistTrackEntity(id, track1.id, userId, 0, "SET_1"))
        dao.insertPlaylistTrack(PlaylistTrackEntity(id, track2.id, userId, 1, "SET_2"))
        dao.insertPlaylistTrack(PlaylistTrackEntity(id, track3.id, userId, 2, "SET_3"))
        if (includeDuplicate) {
            dao.insertPlaylistTrack(PlaylistTrackEntity(id, track1.id, userId, 3, "SET_1_DUP"))
        }
    }

    @Test
    fun `test01_renameOwnedPlaylist_syncsToYouTubeMusicAndUpdatesRoom`() = runTest {
        seedOwnedPlaylist()
        val res = repository.renamePlaylistResult("PL_OWNED_1", "Deep Work Mix", userId)
        assertTrue(res.isSuccess)
        assertEquals(Triple("PL_OWNED_1", "Deep Work Mix", null), fakeYt.editCalls.single())
        assertEquals("Deep Work Mix", db.musicDao().getPlaylistById("PL_OWNED_1", userId)?.name)
        assertEquals("Deep Work Mix", repository.playlists.first().single().name)
    }

    @Test
    fun `test02_editPlaylistDescription_updatesRemoteAndLocalMetadata`() = runTest {
        seedOwnedPlaylist()
        val res = repository.updatePlaylistResult("PL_OWNED_1", "Late Night Coding v2", "Ambient focus beats", "", userId)
        assertTrue(res.isSuccess)
        assertEquals("Ambient focus beats", fakeYt.remotePlaylists["PL_OWNED_1"]?.description)
        val updated = db.musicDao().getPlaylistById("PL_OWNED_1", userId)
        assertEquals("Late Night Coding v2", updated?.name)
        assertEquals("Ambient focus beats", updated?.description)
    }

    @Test
    fun `test03_deleteOwnedPlaylist_deletesRemotelyAndRemovesFromLibrary`() = runTest {
        seedOwnedPlaylist()
        val res = repository.deletePlaylistResult("PL_OWNED_1", userId)
        assertTrue(res.isSuccess)
        assertEquals(listOf("PL_OWNED_1"), fakeYt.deleteCalls)
        assertNull(db.musicDao().getPlaylistById("PL_OWNED_1", userId))
        assertTrue(repository.playlists.first().isEmpty())
    }

    @Test
    fun `test04_failedRemoteDelete_preservesPlaylistLocally`() = runTest {
        seedOwnedPlaylist()
        fakeYt.shouldFailDelete = true
        val res = repository.deletePlaylistResult("PL_OWNED_1", userId)
        assertTrue(res.isFailure)
        assertNotNull(db.musicDao().getPlaylistById("PL_OWNED_1", userId))
        assertEquals(1, repository.playlists.first().size)
    }

    @Test
    fun `test05_removeSingleSong_usesTrueSetVideoIdAndPreservesOtherCopy`() = runTest {
        seedOwnedPlaylist(includeDuplicate = true)
        // Remove duplicate copy at index 3
        val res = repository.removeTrackFromPlaylistResult("PL_OWNED_1", track1.id, userId = userId, position = 3)
        assertTrue(res.isSuccess)
        val call = fakeYt.removeItemCalls.single()
        assertEquals("SET_1_DUP", call.third)
        assertFalse("setVideoId must never equal videoId", call.third == track1.id || call.third == "VidOne00001")

        val remaining = db.musicDao().getPlaylistTrackEntities("PL_OWNED_1", userId)
        assertEquals(listOf("SET_1", "SET_2", "SET_3"), remaining.map { it.setVideoId })
    }

    @Test
    fun `test06_removeSongFromPlaylist_doesNotAffectLikedSongsOrOtherPlaylists`() = runTest {
        seedOwnedPlaylist()
        val dao = db.musicDao()
        dao.insertLikedTrack(LikedTrackEntity(userId, track1.id, 1000L))
        dao.insertPlaylist(PlaylistEntity("PL_OWNED_2", userId, "Gym Mix", sourceType = PlaylistSourceType.USER_OWNED.name, isEditable = true, isSavedInLibrary = true))
        dao.insertPlaylistTrack(PlaylistTrackEntity("PL_OWNED_2", track1.id, userId, 0, "SET_OTHER_1"))
        fakeYt.remotePlaylists["PL_OWNED_2"] = YtPlaylist("PL_OWNED_2", "Gym Mix", tracks = listOf(YtTrack("VidOne00001", track1.title, track1.artist, setVideoId = "SET_OTHER_1")))

        val res = repository.removeTrackFromPlaylistResult("PL_OWNED_1", track1.id, userId = userId, position = 0)
        assertTrue(res.isSuccess)
        assertTrue("Track must remain in liked songs", dao.getLikedTracks(userId).first().any { it.trackId == track1.id })
        assertEquals(listOf(track1.id), dao.getPlaylistTrackIds("PL_OWNED_2", userId).first())
    }

    @Test
    fun `test07_reorderPlaylistTracks_sendsRemoteReorderAndUpdatesOrder`() = runTest {
        seedOwnedPlaylist()
        val newOrder = listOf(track3.id, track1.id, track2.id)
        val res = repository.reorderPlaylistTracks("PL_OWNED_1", newOrder, userId, fakeYt)
        assertTrue(res.isSuccess)
        assertTrue(fakeYt.reorderCalls.isNotEmpty())
        assertEquals("SET_3", fakeYt.reorderCalls.first().second)
        assertEquals("SET_1", fakeYt.reorderCalls.first().third)
        val storedOrder = db.musicDao().getPlaylistTrackIds("PL_OWNED_1", userId).first()
        assertEquals(newOrder, storedOrder)
    }

    @Test
    fun `test08_failedRemoteReorder_rollsBackRoomOrder`() = runTest {
        seedOwnedPlaylist()
        fakeYt.shouldFailReorder = true
        val res = repository.reorderPlaylistTracks("PL_OWNED_1", listOf(track3.id, track1.id, track2.id), userId, fakeYt)
        assertTrue(res.isFailure)
        val storedOrder = db.musicDao().getPlaylistTrackIds("PL_OWNED_1", userId).first()
        assertEquals(listOf(track1.id, track2.id, track3.id), storedOrder)
    }

    @Test
    fun `test09_parsePlaylistResponse_extractsExactTitleFromTwoColumnAndEditableHeaders`() {
        val headerObj = JSONObject().put(
            "musicEditablePlaylistDetailHeaderRenderer",
            JSONObject().put(
                "header",
                JSONObject().put(
                    "musicResponsiveHeaderRenderer",
                    JSONObject()
                        .put("title", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Acoustic Sunset 2026"))))
                        .put("straplineTextOne", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Alice"))))
                        .put("secondSubtitle", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "24 songs"))))
                )
            )
        )
        val modernJson = JSONObject().put(
            "contents",
            JSONObject().put(
                "twoColumnBrowseResultsRenderer",
                JSONObject().put(
                    "tabs",
                    JSONArray().put(
                        JSONObject().put(
                            "tabRenderer",
                            JSONObject().put(
                                "content",
                                JSONObject().put(
                                    "sectionListRenderer",
                                    JSONObject().put("contents", JSONArray().put(headerObj))
                                )
                            )
                        )
                    )
                )
            )
        )

        val parsed = YtMusicParser.parsePlaylistResponse(modernJson, "VLPL_MOD_99")
        assertEquals("Acoustic Sunset 2026", parsed.title)
        assertEquals("Alice", parsed.author)
        assertEquals(24, parsed.trackCount)
        assertEquals(true, parsed.isEditable)
    }

    @Test
    fun `test10_syncAndFetch_neverOverwriteRealTitleWithGenericFallback`() = runTest {
        seedOwnedPlaylist(id = "PL_REAL_NAME", name = "My Real Indie Favorites")
        fakeYt.remotePlaylists["PL_REAL_NAME"] = YtPlaylist(
            id = "PL_REAL_NAME",
            title = "YouTube Playlist",
            author = "Tester",
            tracks = listOf(YtTrack("VidOne00001", track1.title, track1.artist, setVideoId = "SET_1"))
        )

        val syncRes = repository.syncYouTubeMusicLibrary(fakeYt, userId)
        assertTrue(syncRes.isSuccess)
        assertEquals("My Real Indie Favorites", db.musicDao().getPlaylistById("PL_REAL_NAME", userId)?.name)
    }

    @Test
    fun `test11_likedSongsEndpointId_isExcludedFromEditableLibraryPlaylists`() = runTest {
        fakeYt.remotePlaylists["VLLM"] = YtPlaylist("VLLM", "Liked Music", tracks = listOf(YtTrack("VidOne00001", track1.title, track1.artist)))
        fakeYt.remotePlaylists["PL_OWNED"] = YtPlaylist("PL_OWNED", "Gym Beats", isEditable = true)

        val fetched = repository.fetchUserPlaylists(userId).getOrThrow()
        assertEquals(listOf("PL_OWNED"), fetched.map { it.id })
        assertNull(db.musicDao().getPlaylistById("VLLM", userId))
    }

    @Test
    fun `test12_openingAndPlayingPublicPlaylist_doesNotAddItToLibrary`() = runTest {
        fakeYt.remotePlaylists["RDCLAK5uy_chart"] = YtPlaylist(
            id = "RDCLAK5uy_chart",
            title = "Global Top Charts",
            author = "YouTube Music",
            tracks = listOf(YtTrack("VidOne00001", track1.title, track1.artist)),
            isEditable = false,
            isSavedInLibrary = false
        )

        val fetched = repository.fetchYtPlaylist("RDCLAK5uy_chart", ytMusicService = fakeYt)
        assertNotNull(fetched)
        assertEquals("Global Top Charts", fetched?.name)
        assertFalse(fetched!!.isSavedInLibrary)
        assertFalse(fetched.isEditable)
        assertTrue("Public playlist must NOT appear in Library flow", repository.playlists.first().isEmpty())
    }

    @Test
    fun `test13_mainViewModelSelectedPlaylist_exposesUnsavedPublicPlaylistTracksWithoutLibrarySave`() = runTest(testDispatcher) {
        fakeYt.remotePlaylists["PL_PUBLIC_OPEN"] = YtPlaylist(
            id = "PL_PUBLIC_OPEN",
            title = "Weekend Pop Hits",
            author = "Curator",
            tracks = listOf(YtTrack("VidOne00001", track1.title, track1.artist)),
            isEditable = false,
            isSavedInLibrary = false
        )

        val initialPublic = repository.fetchYtPlaylist("PL_PUBLIC_OPEN", ytMusicService = fakeYt)!!
        assertFalse(initialPublic.isSavedInLibrary)
        assertEquals(listOf(track1.id), initialPublic.trackIds)
        assertTrue(db.musicDao().getPlaylistsSnapshot(userId).isEmpty())

        val vm = MainViewModel(repository = repository)
        vm.navigateToPlaylist(initialPublic)
        advanceUntilIdle()
        val resolved = vm.selectedPlaylist.first { it != null }
        assertEquals("Weekend Pop Hits", resolved?.name)
        assertEquals(listOf(track1.id), resolved?.trackIds)
        assertFalse(resolved?.isSavedInLibrary ?: true)
        assertTrue(db.musicDao().getPlaylistsSnapshot(userId).isEmpty())
    }

    @Test
    fun `test14_addPlaylistToLibrary_callsLikePlaylistAndSavesAsReadOnlyPublic`() = runTest {
        val publicPl = Playlist(
            id = "VLPL_PUB_55",
            name = "Lo-Fi Study Beats",
            trackIds = listOf(track1.id),
            isUserCreated = false,
            sourceType = PlaylistSourceType.PUBLIC_UNSAVED,
            isSavedInLibrary = false,
            isEditable = false,
            ownerName = "Lofi Girl"
        )
        repository.registerTrack(track1)
        val res = repository.addPlaylistToLibraryResult(publicPl, userId, fakeYt)
        assertTrue(res.isSuccess)
        assertEquals(listOf("PL_PUB_55"), fakeYt.likeCalls)

        val saved = repository.playlists.first()
        assertEquals(1, saved.size)
        assertEquals("Lo-Fi Study Beats", saved[0].name)
        assertFalse("Saved public playlist must stay non-editable", saved[0].isEditable)
        assertEquals(PlaylistSourceType.SAVED_PUBLIC, saved[0].sourceType)
    }

    @Test
    fun `test15_removePlaylistFromLibrary_callsUnlikePlaylistAndRemovesFromLibrary`() = runTest {
        val publicPl = Playlist(
            id = "PL_PUB_55",
            name = "Lo-Fi Study Beats",
            trackIds = listOf(track1.id),
            sourceType = PlaylistSourceType.PUBLIC_UNSAVED,
            isSavedInLibrary = false,
            isEditable = false,
            ownerName = "Lofi Girl"
        )
        repository.registerTrack(track1)
        repository.addPlaylistToLibraryResult(publicPl, userId, fakeYt)
        assertEquals(1, repository.playlists.first().size)

        val removeRes = repository.removePlaylistFromLibraryResult("PL_PUB_55", userId, fakeYt)
        assertTrue(removeRes.isSuccess)
        assertEquals(listOf("PL_PUB_55"), fakeYt.unlikeCalls)
        assertTrue(repository.playlists.first().isEmpty())
    }

    @Test
    fun `test16_permissionsGuard_blocksMutationsOnSavedOrPublicPlaylists`() = runTest {
        db.musicDao().insertPlaylist(
            PlaylistEntity(
                id = "PL_SAVED_PUB",
                userId = userId,
                name = "Editorial Hits",
                ownerName = "YouTube Music",
                sourceType = PlaylistSourceType.SAVED_PUBLIC.name,
                isEditable = false,
                isSavedInLibrary = true
            )
        )
        assertTrue(repository.renamePlaylistResult("PL_SAVED_PUB", "Hacked", userId).isFailure)
        assertTrue(repository.deletePlaylistResult("PL_SAVED_PUB", userId).isFailure)
        assertTrue(repository.addTrackToPlaylistResult("PL_SAVED_PUB", track1, userId).isFailure)
        assertTrue(repository.removeTrackFromPlaylistResult("PL_SAVED_PUB", track1.id, userId = userId).isFailure)
        assertTrue(repository.reorderPlaylistTracks("PL_SAVED_PUB", listOf(track1.id), userId, fakeYt).isFailure)
    }

    @Test
    fun `test17_ytMusicClient_rejectsRemovePlaylistItemWithoutValidSetVideoId`() = runBlocking {
        val client = YtMusicClient(authHeaderProvider = { mapOf("Cookie" to "SAPISID=abc") })
        assertFalse(client.removePlaylistItem("PL_1", "VidOne00001", null))
        assertFalse(client.removePlaylistItem("PL_1", "VidOne00001", ""))
        assertFalse(client.removePlaylistItem("PL_1", "VidOne00001", "VidOne00001"))
    }

    @Test
    fun `test18_batchRemovePlaylistTracks_passesSetVideoIdsAndReindexesPositions`() = runTest {
        seedOwnedPlaylist()
        val res = repository.removeTracksFromPlaylistResult("PL_OWNED_1", listOf(track1.id, track3.id), userId)
        assertTrue(res.isSuccess)
        val batch = fakeYt.removeBatchCalls.single()
        assertEquals(listOf(track1.id to "SET_1", track3.id to "SET_3"), batch.second)
        val remaining = db.musicDao().getPlaylistTrackEntities("PL_OWNED_1", userId)
        assertEquals(listOf(track2.id), remaining.map { it.trackId })
        assertEquals(listOf(0), remaining.map { it.position })
    }
}
