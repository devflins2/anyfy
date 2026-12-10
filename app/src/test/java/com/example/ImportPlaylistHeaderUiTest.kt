package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.MusicRepository
import com.example.model.Participant
import com.example.model.Room as PartyRoom
import com.example.model.Track
import com.example.service.importer.PlaylistImportService
import com.example.service.importer.extractor.PlaylistExtractor
import com.example.service.importer.matcher.SongMatchingEngine
import com.example.service.importer.model.ImportTrackItem
import com.example.service.importer.model.PlatformType
import com.example.service.importer.model.PlaylistImportData
import com.example.service.integrations.ytmusic.YtAlbum
import com.example.service.integrations.ytmusic.YtArtist
import com.example.service.integrations.ytmusic.YtHomeShelf
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtSearchResult
import com.example.service.integrations.ytmusic.YtTrack
import com.example.ui.navigation.GlassTabBar
import com.example.ui.screens.importer.ImportPlaylistScreen
import com.example.ui.screens.player.MiniPlayer
import com.example.ui.screens.together.TogetherMiniSessionBar
import com.example.ui.theme.FlinsMusicTheme
import com.example.viewmodel.ImportStep
import com.example.viewmodel.MainTab
import com.example.viewmodel.PlaylistImportViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-420dpi")
class ImportPlaylistHeaderUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var fakeYt: ControlledYtMusicService
    private lateinit var repository: MusicRepository

    private class ControlledYtMusicService : YtMusicService {
        var createCount = 0
        var createGate: CompletableDeferred<String>? = null
        var shouldFailCreate = false

        override fun isUserAuthenticated(): Boolean = true
        override suspend fun search(query: String) = Result.success(YtSearchResult())
        override suspend fun searchTracks(query: String) = Result.success(emptyList<YtTrack>())
        override suspend fun getHomeShelves() = Result.success(emptyList<YtHomeShelf>())
        override suspend fun getArtist(browseId: String) = Result.failure<YtArtist>(UnsupportedOperationException())
        override suspend fun getAlbum(browseId: String) = Result.failure<YtAlbum>(UnsupportedOperationException())
        override suspend fun getPlaylist(playlistId: String, continuationToken: String?) =
            Result.failure<YtPlaylist>(UnsupportedOperationException())

        override suspend fun createPlaylist(
            title: String,
            description: String,
            privacyStatus: String,
            videoIds: List<String>
        ): Result<String> {
            createCount++
            createGate?.let { gate ->
                val id = gate.await()
                return Result.success(id)
            }
            return if (shouldFailCreate) {
                Result.failure(IOException("YouTube Music quota exceeded"))
            } else {
                Result.success("PL_CREATED_99")
            }
        }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fakeYt = ControlledYtMusicService()
        repository = MusicRepository(dao = db.musicDao(), ytMusicService = fakeYt)
        repository.setCurrentUserId("yt_import_ui_tester")
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun buildImportViewModel(shouldFailCreate: Boolean = false, gate: CompletableDeferred<String>? = null): PlaylistImportViewModel {
        fakeYt.shouldFailCreate = shouldFailCreate
        fakeYt.createGate = gate

        val t1 = Track("yt_VidOne00001", "Starlight Drive", "Kairo", artwork = "https://art/1.jpg", durationSeconds = 195)
        val t2 = Track("yt_VidTwo00002", "Midnight Echo", "Luma", artwork = "https://art/2.jpg", durationSeconds = 210)
        val t2Alt = Track("yt_VidTwoAlt3", "Midnight Echo", "Luma", artwork = "https://art/3.jpg", durationSeconds = 211)
        val tLast = Track("yt_VidLas00008", "Neon Finale", "Vesper", artwork = "https://art/8.jpg", durationSeconds = 200)
        repository.registerTracks(listOf(t1, t2, t2Alt, tLast))

        val fakeExtractor = object : PlaylistExtractor {
            override suspend fun extractPlaylist(
                playlistId: String,
                onProgress: ((loaded: Int, total: Int) -> Unit)?
            ): Result<PlaylistImportData> {
                val items = listOf(
                    ImportTrackItem("s1", "Starlight Drive", listOf("Kairo"), durationMs = 195_000L, position = 0),
                    ImportTrackItem("s2", "Midnight Echo", listOf("Luma"), durationMs = 210_000L, position = 1),
                    ImportTrackItem("s3", "Track Three", listOf("Artist 3"), durationMs = 180_000L, position = 2),
                    ImportTrackItem("s4", "Track Four", listOf("Artist 4"), durationMs = 180_000L, position = 3),
                    ImportTrackItem("s5", "Track Five", listOf("Artist 5"), durationMs = 180_000L, position = 4),
                    ImportTrackItem("s6", "Track Six", listOf("Artist 6"), durationMs = 180_000L, position = 5),
                    ImportTrackItem("s7", "Neon Finale", listOf("Vesper"), durationMs = 200_000L, position = 6)
                )
                items.drop(2).dropLast(1).forEachIndexed { idx, it ->
                    repository.registerTrack(Track("yt_DummyTrack_$idx", it.title, it.primaryArtist, artwork = "https://art/d.jpg", durationSeconds = 180))
                }
                return Result.success(
                    PlaylistImportData(
                        source = PlatformType.YOUTUBE_MUSIC,
                        sourcePlaylistId = playlistId,
                        playlistName = "Night Synth Mix",
                        playlistDescription = "Curated",
                        artwork = "https://art/1.jpg",
                        totalTracks = items.size,
                        tracks = items
                    )
                )
            }
        }

        val service = PlaylistImportService(
            musicRepository = repository,
            spotifyExtractor = fakeExtractor,
            ytMusicExtractor = fakeExtractor,
            matchingEngine = SongMatchingEngine(repository, fakeYt)
        )
        return PlaylistImportViewModel(repository, service)
    }

    private fun awaitStep(vm: PlaylistImportViewModel, expected: ImportStep, timeoutMs: Long = 5_000L) {
        composeRule.waitUntil(timeoutMs) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val current = vm.step.value
            if (expected != ImportStep.ERROR && current == ImportStep.ERROR) {
                throw AssertionError("Unexpected ERROR step while waiting for $expected: ${vm.errorMessage.value}")
            }
            current == expected
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `header01_compactImportButtonPositionedTopRightAndBottomButtonRemoved`() {
        val vm = buildImportViewModel()
        composeRule.setContent {
            FlinsMusicTheme {
                ImportPlaylistScreen(
                    viewModel = vm,
                    userId = "yt_import_ui_tester",
                    onBack = {},
                    onNavigateToPlaylist = {}
                )
            }
        }

        // Initially in INPUT with blank URL: header Import icon visible & disabled
        val backBounds = composeRule.onNodeWithTag("import_screen_back_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val importBtn = composeRule.onNodeWithTag("commit_import_button").assertIsDisplayed()
        importBtn.assertIsNotEnabled()
        composeRule.onNodeWithText("PLAYLIST IMPORTER").assertIsDisplayed()
        composeRule.onNodeWithText("Import Playlist").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Import Playlist").assertIsDisplayed()

        val btnBounds = importBtn.getUnclippedBoundsInRoot()
        assertTrue("Top-right Import button (${btnBounds.left}) must sit right of Back (${backBounds.right})", btnBounds.left > backBounds.right)
        assertTrue("Compact button height should stay <= 48dp (was ${btnBounds.height})", btnBounds.height <= 48.dp)
        assertTrue("Compact button width should stay <= 48dp (was ${btnBounds.width})", btnBounds.width <= 48.dp)
        assertTrue("Header button top (${btnBounds.top}) should align near Back button top (${backBounds.top})", kotlin.math.abs((btnBounds.top - backBounds.top).value) <= 6f)

        // Move to REVIEW step
        vm.onUrlChanged("https://music.youtube.com/playlist?list=PLSYNTHMIX12345678")
        composeRule.waitForIdle()
        importBtn.assertIsEnabled()

        vm.fetchPlaylist()
        awaitStep(vm, ImportStep.REVIEW)
        composeRule.waitForIdle()

        // Top-right button enabled in REVIEW, large bottom bar removed
        importBtn.assertIsEnabled()
        composeRule.onAllNodesWithText("Matched").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Multiple Matches").assertIsDisplayed()
        composeRule.onNodeWithTag("import_review_list").performScrollToNode(hasContentDescription("Swap candidate"))
        composeRule.onNodeWithContentDescription("Swap candidate").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Select Anyfy Match").assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        composeRule.onNodeWithText("Import 7 Songs").assertDoesNotExist()
    }

    @Test
    fun `behavior02_topRightImportTriggersCommitShowsLoadingAndPreventsDuplicateRequests`() {
        val gate = CompletableDeferred<String>()
        val vm = buildImportViewModel(gate = gate)

        composeRule.setContent {
            FlinsMusicTheme {
                ImportPlaylistScreen(
                    viewModel = vm,
                    userId = "yt_import_ui_tester",
                    onBack = {},
                    onNavigateToPlaylist = {}
                )
            }
        }

        vm.onUrlChanged("https://music.youtube.com/playlist?list=PLDUPTEST123456789")
        vm.fetchPlaylist()
        awaitStep(vm, ImportStep.REVIEW)
        composeRule.waitForIdle()

        // Tap top-right Import button -> enters IMPORTING, shows header spinner, blocks duplicate taps
        composeRule.onNodeWithTag("commit_import_button").performClick()
        awaitStep(vm, ImportStep.IMPORTING)
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("import_header_loading").assertIsDisplayed()
        composeRule.onNodeWithTag("commit_import_button").assertIsNotEnabled()
        // Calling commitImport again while IMPORTING must be ignored cleanly
        vm.commitImport("yt_import_ui_tester")
        assertEquals(1, fakeYt.createCount)

        // Release gate -> SUCCESS feedback shown
        gate.complete("PL_CREATED_99")
        awaitStep(vm, ImportStep.SUCCESS)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Import Complete!").assertIsDisplayed()
        assertEquals(1, fakeYt.createCount)
    }

    @Test
    fun `behavior03_errorFeedbackDisplayedWhenCommitFails`() {
        val vm = buildImportViewModel(shouldFailCreate = true)

        composeRule.setContent {
            FlinsMusicTheme {
                ImportPlaylistScreen(
                    viewModel = vm,
                    userId = "yt_import_ui_tester",
                    onBack = {},
                    onNavigateToPlaylist = {}
                )
            }
        }

        vm.onUrlChanged("https://music.youtube.com/playlist?list=PLERRTEST123456789")
        vm.fetchPlaylist()
        awaitStep(vm, ImportStep.REVIEW)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("commit_import_button").performClick()
        awaitStep(vm, ImportStep.ERROR)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Import Failed").assertIsDisplayed()
        composeRule.onNodeWithText("YouTube Music quota exceeded").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h568dp-mdpi")
    fun `layout04_smallScreenReviewScrollsCleanlyWithTogetherBannerAndMiniPlayer`() {
        val vm = buildImportViewModel()
        val room = PartyRoom(
            id = "room_imp",
            name = "Party Overlay Test",
            code = "FM-1234",
            hostId = "h1",
            hostName = "Gaurav",
            participants = listOf(Participant(id = "h1", name = "Gaurav", isHost = true))
        )
        val miniTrack = Track("yt_mini", "Now Playing", "Artist", artwork = "", durationSeconds = 180)

        composeRule.setContent {
            FlinsMusicTheme {
                var overlayPx by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current
                val bottomPadding = if (overlayPx > 0) (with(density) { overlayPx.toDp() } + 16.dp).coerceAtLeast(228.dp) else 228.dp

                Box(modifier = Modifier.fillMaxSize()) {
                    ImportPlaylistScreen(
                        viewModel = vm,
                        userId = "yt_import_ui_tester",
                        onBack = {},
                        onNavigateToPlaylist = {},
                        bottomBarHeight = bottomPadding
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .onSizeChanged { overlayPx = it.height },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TogetherMiniSessionBar(room = room, onReturnToRoom = {}, onLeaveRoom = {})
                        MiniPlayer(
                            currentTrack = miniTrack,
                            isPlaying = true,
                            currentPositionMs = 5_000L,
                            durationMs = 180_000L,
                            onExpandFullPlayer = {},
                            onTogglePlayPause = {},
                            onNext = {}
                        )
                        GlassTabBar(selectedTab = MainTab.LIBRARY, onTabSelected = {})
                    }
                }
            }
        }

        vm.onUrlChanged("https://music.youtube.com/playlist?list=PLSCROLL1234567890")
        vm.fetchPlaylist()
        awaitStep(vm, ImportStep.REVIEW)
        composeRule.waitForIdle()

        // Top-right button stays compact without clipping on 320dp small screen
        composeRule.onNodeWithTag("commit_import_button").assertIsDisplayed().assertIsEnabled()

        // Scrollable list reaches the 7th item even with Together Banner + MiniPlayer + GlassTabBar visible
        composeRule.onNodeWithTag("import_review_list").performScrollToNode(hasText("7. Neon Finale"))
        composeRule.onNodeWithText("7. Neon Finale").assertIsDisplayed()
    }
}
