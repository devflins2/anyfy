package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaylistEntity
import com.example.data.local.entity.PlaylistTrackEntity
import com.example.data.repository.MusicRepository
import com.example.model.Playlist
import com.example.model.PlaylistSourceType
import com.example.model.Track
import com.example.service.integrations.ytmusic.YtAlbum
import com.example.service.integrations.ytmusic.YtArtist
import com.example.service.integrations.ytmusic.YtHomeShelf
import com.example.service.integrations.ytmusic.YtMusicParser
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtSearchResult
import com.example.service.integrations.ytmusic.YtTrack
import com.example.ui.screens.library.LibraryScreen
import com.example.ui.theme.FlinsMusicTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-420dpi")
class RealPlaylistNamesRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: MusicRepository
    private lateinit var fakeYt: StubYtMusicService
    private val userId = "yt_real_names_user"

    private class StubYtMusicService : YtMusicService {
        var authenticated = true
        var offline = false
        val remotePlaylists = linkedMapOf<String, YtPlaylist>()
        val libraryListing = mutableListOf<YtPlaylist>()

        override fun isUserAuthenticated(): Boolean = authenticated
        override suspend fun search(query: String) = Result.success(YtSearchResult())
        override suspend fun searchTracks(query: String) = Result.success(emptyList<YtTrack>())
        override suspend fun getHomeShelves() = Result.success(emptyList<YtHomeShelf>())
        override suspend fun getArtist(browseId: String) = Result.failure<YtArtist>(UnsupportedOperationException())
        override suspend fun getAlbum(browseId: String) = Result.failure<YtAlbum>(UnsupportedOperationException())

        override suspend fun getUserPlaylists(continuationToken: String?): Result<List<YtPlaylist>> {
            if (offline) return Result.failure(IOException("Network unavailable"))
            if (!authenticated) return Result.failure(IllegalStateException("Unauthenticated"))
            return Result.success(if (libraryListing.isNotEmpty()) libraryListing.toList() else remotePlaylists.values.toList())
        }

        override suspend fun getPlaylist(playlistId: String, continuationToken: String?): Result<YtPlaylist> {
            if (offline) return Result.failure(IOException("Network unavailable"))
            val clean = playlistId.removePrefix("VL")
            val pl = remotePlaylists[playlistId] ?: remotePlaylists[clean] ?: remotePlaylists["VL$clean"]
            return if (pl != null) Result.success(pl) else Result.failure(IOException("Not found: $playlistId"))
        }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fakeYt = StubYtMusicService()
        repository = MusicRepository(dao = db.musicDao(), ytMusicService = fakeYt)
        repository.setCurrentUserId(userId)
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `test01_userPlaylistWithActualTitle_parsedFromLibraryAndEditableHeader`() {
        val libJson = JSONObject(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "gridRenderer": {
                              "items": [{
                                "musicTwoRowItemRenderer": {
                                  "title": { "runs": [{ "text": "Late Night Lo-Fi" }] },
                                  "subtitle": { "runs": [{ "text": "Playlist • 100 songs" }] },
                                  "navigationEndpoint": { "browseEndpoint": { "browseId": "VLPL_LOFI_100" } },
                                  "thumbnailRenderer": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": { "thumbnails": [{ "url": "https://yt3.ggpht.com/lofi.jpg", "width": 576, "height": 576 }] }
                                    }
                                  },
                                  "menu": { "menuRenderer": { "items": [{ "menuNavigationItemRenderer": { "text": { "runs": [{ "text": "Delete playlist" }] } } }] } }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        val libraryList = YtMusicParser.parseLibraryPlaylists(libJson)
        assertEquals(1, libraryList.size)
        assertEquals("VLPL_LOFI_100", libraryList[0].id)
        assertEquals("Late Night Lo-Fi", libraryList[0].title)
        assertEquals(100, libraryList[0].trackCount)
        assertEquals(true, libraryList[0].isEditable)
    }

    @Test
    fun `test02_publicPlaylistWithActualTitle_parsedFromCapturedTwoColumnAndPageHeaderFixtures`() {
        // Fixture matching real live WEB_REMIX response (root header empty, title in tabs[0] musicResponsiveHeaderRenderer, owner in facepile)
        val liveWebRemixJson = JSONObject(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicResponsiveHeaderRenderer": {
                              "title": { "runs": [{ "text": "Top Songs 2026 - Top Hits & Music" }] },
                              "subtitle": { "runs": [{ "text": "Playlist" }, { "text": " • " }, { "text": "2026" }] },
                              "secondSubtitle": { "runs": [{ "text": "100 tracks" }] },
                              "facepile": {
                                "avatarStackViewModel": {
                                  "text": { "content": "Chillax" }
                                }
                              }
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        val parsedRemix = YtMusicParser.parsePlaylistResponse(liveWebRemixJson, "PLDIoUOhQQPlXr63I")
        assertEquals("Top Songs 2026 - Top Hits & Music", parsedRemix.title)
        assertEquals("Chillax", parsedRemix.author)
        assertEquals(100, parsedRemix.trackCount)

        // Fixture matching WEB pageHeaderRenderer -> pageHeaderViewModel -> title -> dynamicTextViewModel
        val pageHeaderJson = JSONObject(
            """
            {
              "header": {
                "pageHeaderRenderer": {
                  "pageTitle": "YouTube Music",
                  "content": {
                    "pageHeaderViewModel": {
                      "title": {
                        "dynamicTextViewModel": {
                          "text": { "content": "Workout Anthem Classics" }
                        }
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val parsedPage = YtMusicParser.parsePlaylistResponse(pageHeaderJson, "PL_PAGE_HDR")
        assertEquals("Workout Anthem Classics", parsedPage.title)
    }

    @Test
    fun `test03_missingTitleInInitialResponse_fallsBackToMicroformatOrSidebarWhileIgnoringGenericLabels`() {
        val noHeaderRealMicroformat = JSONObject(
            """
            {
              "microformat": {
                "microformatDataRenderer": {
                  "title": "Bollywood Unplugged Essentials - YouTube Music"
                }
              }
            }
            """.trimIndent()
        )
        assertEquals(
            "Bollywood Unplugged Essentials",
            YtMusicParser.parsePlaylistResponse(noHeaderRealMicroformat, "PL_MF_1").title
        )

        // Private playlist often emits generic "YouTube Music" in microformat while real title sits in sidebar
        val genericMicroformatRealSidebar = JSONObject(
            """
            {
              "microformat": {
                "microformatDataRenderer": { "title": "YouTube Music" }
              },
              "sidebar": {
                "playlistSidebarRenderer": {
                  "items": [{
                    "playlistSidebarPrimaryInfoRenderer": {
                      "title": { "runs": [{ "text": "My Secret Drive Mix" }] }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        assertEquals(
            "My Secret Drive Mix",
            YtMusicParser.parsePlaylistResponse(genericMicroformatRealSidebar, "PL_PRIV_1").title
        )
    }

    @Test
    fun `test04_titleInNestedRenderersAndLockupViewModel_extractedAccurately`() {
        val nestedItemSectionJson = JSONObject(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "itemSectionRenderer": {
                              "contents": [{
                                "musicResponsiveHeaderRenderer": {
                                  "title": { "runs": [{ "text": "Nested Acoustic Sessions" }] }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        assertEquals(
            "Nested Acoustic Sessions",
            YtMusicParser.parsePlaylistResponse(nestedItemSectionJson, "PL_NESTED_1").title
        )

        val lockupLibraryJson = JSONObject(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "itemSectionRenderer": {
                              "contents": [{
                                "gridRenderer": {
                                  "items": [{
                                    "lockupViewModel": {
                                      "contentId": "VLPL_LOCKUP_9",
                                      "metadata": {
                                        "lockupMetadataViewModel": {
                                          "title": { "content": "Modern Lockup Favorites" }
                                        }
                                      },
                                      "rendererContext": {
                                        "commandContext": {
                                          "onTap": {
                                            "innertubeCommand": {
                                              "browseEndpoint": { "browseId": "VLPL_LOCKUP_9" }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  }]
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        val lockupParsed = YtMusicParser.parseLibraryPlaylists(lockupLibraryJson)
        assertEquals(1, lockupParsed.size)
        assertEquals("VLPL_LOCKUP_9", lockupParsed[0].id)
        assertEquals("Modern Lockup Favorites", lockupParsed[0].title)
    }

    @Test
    fun `test05_editablePlaylistHeaderTitleInsideEditHeader_extractedAccurately`() {
        val editHeaderOnlyJson = JSONObject(
            """
            {
              "header": {
                "musicEditablePlaylistDetailHeaderRenderer": {
                  "header": {
                    "musicDetailHeaderRenderer": {
                      "title": { "runs": [{ "text": "" }] }
                    }
                  },
                  "editHeader": {
                    "musicPlaylistEditHeaderRenderer": {
                      "title": { "runs": [{ "text": "Edited Personal Favorites" }] }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val parsed = YtMusicParser.parsePlaylistResponse(editHeaderOnlyJson, "PL_EDIT_HDR")
        assertEquals("Edited Personal Favorites", parsed.title)
        assertEquals(true, parsed.isEditable)
    }

    @Test
    fun `test06_genericFallbacksNeverOverwriteExistingValidTitle`() = runBlocking {
        val genericCandidates = listOf(
            "YouTube Playlist",
            "YouTube Music",
            "Playlist",
            "Unknown Playlist",
            "",
            "   "
        )
        assertTrue(genericCandidates.all { YtPlaylist.isGenericTitle(it) })
        assertEquals("Indie Gems", YtPlaylist.pickBestTitle("YouTube Music", "Indie Gems"))
        assertEquals("Indie Gems", YtPlaylist.pickBestTitle("Playlist", "Indie Gems"))
        assertEquals("Indie Gems", YtPlaylist.pickBestTitle("Unknown Playlist", "Indie Gems"))
        assertEquals("Indie Gems", YtPlaylist.pickBestTitle("", "Indie Gems"))

        db.musicDao().insertPlaylist(
            PlaylistEntity(
                id = "PL_GUARD_1",
                userId = userId,
                name = "Indie Gems 2026",
                artwork = "https://art.jpg",
                sourceType = PlaylistSourceType.USER_OWNED.name,
                isEditable = true,
                isSavedInLibrary = true
            )
        )

        for (badTitle in genericCandidates) {
            fakeYt.remotePlaylists["PL_GUARD_1"] = YtPlaylist(
                id = "PL_GUARD_1",
                title = badTitle,
                author = "Owner",
                isEditable = true,
                isSavedInLibrary = true
            )
            repository.syncYouTubeMusicLibrary(fakeYt, userId)
            assertEquals("Indie Gems 2026", db.musicDao().getPlaylistById("PL_GUARD_1", userId)?.name)

            repository.fetchYtPlaylist("PL_GUARD_1", ytMusicService = fakeYt, forceRefresh = true)
            assertEquals("Indie Gems 2026", db.musicDao().getPlaylistById("PL_GUARD_1", userId)?.name)
        }
    }

    @Test
    fun `test07_existingGenericRoomRecordRepairedInPlacePreservingTracksOrderAndMetadata`() = runBlocking {
        // Seed old broken Room record ("YouTube Playlist") with 2 tracks, custom artwork, setVideoIds, and timestamps
        val originalCreatedAt = 1_700_000_000_000L
        db.musicDao().insertPlaylist(
            PlaylistEntity(
                id = "VLPL_REPAIR_100",
                userId = userId,
                name = "YouTube Playlist",
                description = "",
                artwork = "https://existing.art/cover.jpg",
                createdAt = originalCreatedAt,
                ownerName = "",
                sourceType = PlaylistSourceType.USER_OWNED.name,
                isEditable = true,
                isSavedInLibrary = true
            )
        )
        db.musicDao().insertPlaylistTrack(
            PlaylistTrackEntity(playlistId = "VLPL_REPAIR_100", trackId = "yt_T1", userId = userId, position = 0, setVideoId = "SET_A")
        )
        db.musicDao().insertPlaylistTrack(
            PlaylistTrackEntity(playlistId = "VLPL_REPAIR_100", trackId = "yt_T2", userId = userId, position = 1, setVideoId = "SET_B")
        )

        fakeYt.remotePlaylists["PL_REPAIR_100"] = YtPlaylist(
            id = "PL_REPAIR_100",
            title = "Midnight Synthwave Drive",
            author = "Alex",
            description = "Curated synth",
            artwork = "https://remote.art/other.jpg",
            isEditable = true,
            isSavedInLibrary = true
        )

        val repairedCount = repository.repairGenericPlaylistTitles(fakeYt, userId)
        assertEquals(1, repairedCount)

        val repairedEntity = db.musicDao().getPlaylistById("VLPL_REPAIR_100", userId)!!
        assertEquals("Midnight Synthwave Drive", repairedEntity.name)
        assertEquals("VLPL_REPAIR_100", repairedEntity.id)
        assertEquals(originalCreatedAt, repairedEntity.createdAt)
        assertEquals(true, repairedEntity.isEditable)
        assertEquals(true, repairedEntity.isSavedInLibrary)
        // Existing valid artwork preserved rather than wiped or replaced unnecessarily
        assertEquals("https://existing.art/cover.jpg", repairedEntity.artwork)
        assertEquals("Alex", repairedEntity.ownerName)

        // Tracks, order, and setVideoIds preserved cleanly without delete+recreate
        val rows = db.musicDao().getPlaylistTrackEntities("VLPL_REPAIR_100", userId)
        assertEquals(listOf("yt_T1", "yt_T2"), rows.map { it.trackId })
        assertEquals(listOf(0, 1), rows.map { it.position })
        assertEquals(listOf("SET_A", "SET_B"), rows.map { it.setVideoId })
    }

    @Test
    fun `test08_and_test09_twoDifferentPlaylistsAndIdenticalTitlesWithDifferentIdsStaySeparate`() = runBlocking {
        // Test 8: Two different playlists with 100 tracks and identical artwork keep separate distinct names
        val hundredTracks = (1..100).map { i ->
            YtTrack(id = "yt_trk_$i", title = "Song $i", artist = "Artist", artwork = "https://shared.art/cover.jpg")
        }
        fakeYt.remotePlaylists["PL_ALPHA"] = YtPlaylist(
            id = "PL_ALPHA",
            title = "Late Night Lo-Fi",
            author = "Alice",
            artwork = "https://shared.art/cover.jpg",
            tracks = hundredTracks,
            isEditable = true
        )
        fakeYt.remotePlaylists["PL_BETA"] = YtPlaylist(
            id = "PL_BETA",
            title = "Gym Phonk Mix",
            author = "Bob",
            artwork = "https://shared.art/cover.jpg",
            tracks = hundredTracks,
            isEditable = false
        )

        val syncRes = repository.syncYouTubeMusicLibrary(fakeYt, userId)
        assertTrue(syncRes.isSuccess)
        assertEquals("Late Night Lo-Fi", db.musicDao().getPlaylistById("PL_ALPHA", userId)?.name)
        assertEquals("Gym Phonk Mix", db.musicDao().getPlaylistById("PL_BETA", userId)?.name)
        assertEquals(100, db.musicDao().getPlaylistTrackCount("PL_ALPHA", userId))
        assertEquals(100, db.musicDao().getPlaylistTrackCount("PL_BETA", userId))

        // Test 9: Two genuinely separate playlists sharing an identical title ("Favorites") never merge
        fakeYt.remotePlaylists.clear()
        fakeYt.remotePlaylists["PL_FAV_1"] = YtPlaylist(id = "PL_FAV_1", title = "Favorites", author = "Personal")
        fakeYt.remotePlaylists["PL_FAV_2"] = YtPlaylist(id = "PL_FAV_2", title = "Favorites", author = "Work")
        repository.syncYouTubeMusicLibrary(fakeYt, userId)
        val snapshot = db.musicDao().getPlaylistsSnapshot(userId)
        assertEquals(setOf("PL_FAV_1", "PL_FAV_2"), snapshot.map { it.id }.toSet())
        assertTrue(snapshot.all { it.name == "Favorites" })
    }

    @Test
    fun `test10_libraryScreenRecomposesWithActualPlaylistTitlesAndCorrectCards`() {
        val initialDbPlaylists = listOf(
            Playlist(
                id = "PL_CARD_1",
                name = "YouTube Playlist",
                artwork = "https://art1.jpg",
                trackIds = (1..100).map { "yt_$it" },
                trackCount = 100,
                subtitle = "YouTube Music",
                sourceType = PlaylistSourceType.USER_OWNED,
                isEditable = true,
                isSavedInLibrary = true
            ),
            Playlist(
                id = "PL_CARD_2",
                name = "YouTube Playlist",
                artwork = "https://art2.jpg",
                trackIds = (1..100).map { "yt_$it" },
                trackCount = 100,
                subtitle = "YouTube Music",
                sourceType = PlaylistSourceType.SAVED_PUBLIC,
                isEditable = false,
                isSavedInLibrary = true
            )
        )
        val state = androidx.compose.runtime.mutableStateOf(initialDbPlaylists)

        composeRule.setContent {
            FlinsMusicTheme {
                LibraryScreen(
                    likedTrackIds = emptySet(),
                    allTracks = emptyList(),
                    playlists = state.value,
                    albums = emptyList(),
                    artists = emptyList(),
                    recentlyPlayed = emptyList(),
                    currentPlayingTrack = null,
                    preferredCategory = "Playlists",
                    onTrackClick = { _, _ -> },
                    onLikeToggle = {},
                    onTrackOptionsClick = {},
                    onArtistClick = {},
                    onAlbumClick = {},
                    onPlaylistClick = {},
                    onCreatePlaylistClick = {},
                    onDeletePlaylist = {}
                )
            }
        }

        // Simulate Room Flow emitting the repaired real titles
        composeRule.runOnUiThread {
            state.value = listOf(
                initialDbPlaylists[0].copy(name = "90s Rock Revival", subtitle = "Gaurav"),
                initialDbPlaylists[1].copy(name = "Late Night Lo-Fi", subtitle = "Chillax")
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("90s Rock Revival").assertIsDisplayed()
        composeRule.onNodeWithText("Late Night Lo-Fi").assertIsDisplayed()
        composeRule.onNodeWithText("Gaurav", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Chillax", substring = true).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("YouTube Playlist").fetchSemanticsNodes().size)
    }

    @Test
    fun `test11_and_test12_restartAndOfflineModePreserveRepairedRealTitles`() = runBlocking {
        val dbName = "test_restart_preserve_titles_${System.currentTimeMillis()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        try {
            val persistentDb1 = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
                .allowMainThreadQueries()
                .build()
            val repo1 = MusicRepository(dao = persistentDb1.musicDao(), ytMusicService = fakeYt)
            repo1.setCurrentUserId(userId)

            // Seed old generic record & repair it cleanly
            persistentDb1.musicDao().insertPlaylist(
                PlaylistEntity(
                    id = "PL_PERSIST_1",
                    userId = userId,
                    name = "YouTube Playlist",
                    artwork = "https://art.jpg",
                    isEditable = true,
                    isSavedInLibrary = true
                )
            )
            fakeYt.remotePlaylists["PL_PERSIST_1"] = YtPlaylist(
                id = "PL_PERSIST_1",
                title = "Sunday Morning Acoustics",
                author = "Gaurav",
                isEditable = true
            )
            assertEquals(1, repo1.repairGenericPlaylistTitles(fakeYt, userId))
            persistentDb1.close()

            // Simulate app restart with offline network
            fakeYt.offline = true
            val persistentDb2 = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
                .allowMainThreadQueries()
                .build()
            val repo2 = MusicRepository(dao = persistentDb2.musicDao(), ytMusicService = fakeYt)
            repo2.setCurrentUserId(userId)

            val playlistsAfterRestart = repo2.playlists.first()
            assertEquals(1, playlistsAfterRestart.size)
            assertEquals("Sunday Morning Acoustics", playlistsAfterRestart[0].name)

            // Offline sync failure must NOT corrupt or wipe the preserved valid title
            val offlineSync = repo2.syncYouTubeMusicLibrary(fakeYt, userId)
            assertTrue(offlineSync.isFailure)
            assertEquals("Sunday Morning Acoustics", persistentDb2.musicDao().getPlaylistById("PL_PERSIST_1", userId)?.name)
            persistentDb2.close()
        } finally {
            context.deleteDatabase(dbName)
        }
    }
}
