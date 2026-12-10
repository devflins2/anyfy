package com.example

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.room.Room as AndroidRoom
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.UserEntity
import com.example.data.repository.MusicRepository
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.Track
import com.example.model.VisualQuality
import com.example.service.audio.AudioEffectsManager
import com.example.service.audio.EQUALIZER_PRESETS
import com.example.service.integrations.ytmusic.YtBrowseCategory
import com.example.service.integrations.ytmusic.YtMoodGenreSection
import com.example.service.integrations.ytmusic.YtMusicParser
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtTrack
import com.example.service.simpmusic.ITAG
import com.example.service.simpmusic.StreamQualityPreference
import com.example.service.simpmusic.StreamQualityPrefs
import com.example.service.sponsorblock.SponsorBlockRepository
import com.example.ui.screens.artist.ArtistScreen
import com.example.ui.screens.browse.BrowseScreen
import com.example.ui.screens.browse.BrowseShelfUiModel
import com.example.ui.screens.settings.EqualizerScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.FlinsMusicTheme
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FourScreensPolishRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("anyfy_audio_effects", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("anyfy_playback_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("anyfy_sponsorblock_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = AndroidRoom.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `artist screen avoids fake listener counts or unrelated artists and supports see all and actions`() {
        val artist = Artist(
            id = "UC_artist_real",
            name = "Real Creator",
            artwork = "",
            tracks = List(7) { idx ->
                Track(
                    id = "yt_track_$idx",
                    title = "Track $idx With Descriptive Full Title",
                    artist = "Real Creator",
                    artistId = "UC_artist_real",
                    album = "Album One",
                    artwork = "",
                    durationSeconds = 180 + idx
                )
            },
            albums = listOf(Album(id = "MPREb_1", title = "Album One", artist = "Real Creator", artwork = "")),
            singles = listOf(Album(id = "MPREb_2", title = "Single Drop", artist = "Real Creator", artwork = "")),
            featuredOn = listOf(Playlist(id = "PL_feat_1", name = "Indie Focus", artwork = "", trackCount = 25)),
            similarArtists = emptyList()
        )
        val unrelatedOtherArtist = Artist(id = "UC_unrelated", name = "Unrelated Artist", artwork = "")

        var queuedTrackId: String? = null
        var followedClicked = false
        var radioClicked = false
        var clickedPlaylistId: String? = null

        composeRule.setContent {
            FlinsMusicTheme {
                ArtistScreen(
                    artist = artist,
                    allTracks = emptyList(),
                    allAlbums = emptyList(),
                    allArtists = listOf(unrelatedOtherArtist),
                    likedTrackIds = emptySet(),
                    currentPlayingTrack = null,
                    onTrackClick = { _, _ -> },
                    onLikeToggle = {},
                    onTrackOptionsClick = {},
                    onAlbumClick = {},
                    onRelatedArtistClick = {},
                    onBack = {},
                    onFollowToggle = { followedClicked = true },
                    onAddToQueue = { queuedTrackId = it.id },
                    onPlaylistClick = { clickedPlaylistId = it.id }
                )
            }
        }

        // Never fabricate fake listener count or generic bio when source data is empty
        assertEquals(0, composeRule.onAllNodesWithText("2.4M", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("cinematic soundscapes", substring = true).fetchSemanticsNodes().size)
        // Must NOT inject unrelated artist into Fans Also Like
        assertEquals(0, composeRule.onAllNodesWithText("Unrelated Artist").fetchSemanticsNodes().size)

        // Play, Shuffle, Follow buttons rendered without overlap
        val playBounds = composeRule.onNodeWithTag("artist_play_button").getUnclippedBoundsInRoot()
        val shuffleBounds = composeRule.onNodeWithTag("artist_shuffle_button").getUnclippedBoundsInRoot()
        val followBounds = composeRule.onNodeWithTag("artist_follow_button").getUnclippedBoundsInRoot()
        assertTrue(playBounds.right <= shuffleBounds.left)
        assertTrue(shuffleBounds.right <= followBounds.left)

        composeRule.onNodeWithTag("artist_follow_button").performClick()
        composeRule.onNodeWithTag("artist_radio_button").assertDoesNotExist()
        assertTrue(followedClicked)

        // Initially shows 5 songs + See All toggle reveals all 7
        composeRule.onNodeWithTag("artist_lazy_column").performScrollToNode(hasText("Popular Songs (7)"))
        composeRule.onNodeWithText("Popular Songs (7)").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Track 6", substring = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("artist_lazy_column").performScrollToNode(hasTestTag("artist_popular_see_all"))
        composeRule.onNodeWithTag("artist_popular_see_all").performClick()
        composeRule.onNodeWithTag("artist_lazy_column").performScrollToNode(hasText("Track 6 With Descriptive Full Title"))
        composeRule.onNodeWithText("Track 6 With Descriptive Full Title").assertIsDisplayed()

        // Queue quick button works
        composeRule.onNodeWithTag("artist_lazy_column").performScrollToNode(hasTestTag("queue_button_yt_track_0"))
        composeRule.onNodeWithTag("queue_button_yt_track_0").performClick()
        assertEquals("yt_track_0", queuedTrackId)
    }

    @Test
    fun `settings screen renders responsive backdrop selector without clipping, honest stream quality, and working SponsorBlock chips`() {
        var selectedQuality = VisualQuality.BALANCED
        var adminOpened = false
        var eqOpened = false
        var sponsorEnabled = true

        composeRule.setContent {
            FlinsMusicTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    SettingsScreen(
                        userProfile = UserEntity(name = "Gaurav", visualQuality = selectedQuality.name),
                        isAdmin = true,
                        onBack = {},
                        onEditNameClick = {},
                        onVisualQualityChange = { selectedQuality = it },
                        onThemeModeChange = {},
                        onClearCacheClick = {},
                        onSignOutClick = {},
                        onOpenAdminDashboard = { adminOpened = true },
                        isSponsorBlockEnabled = sponsorEnabled,
                        onToggleSponsorBlock = { sponsorEnabled = it },
                        onOpenEqualizer = { eqOpened = true }
                    )
                }
            }
        }

        // Must never claim 320 kbps
        assertEquals(0, composeRule.onAllNodesWithText("320 kbps", substring = true).fetchSemanticsNodes().size)
        // Admin console button works
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("settings_admin_dashboard_button"))
        composeRule.onNodeWithTag("settings_admin_dashboard_button").performClick()
        assertTrue(adminOpened)

        // All 4 backdrop quality options fit neatly within 360dp width without overflow
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("quality_option_battery_saver"))
        val batteryBounds = composeRule.onNodeWithTag("quality_option_battery_saver").getUnclippedBoundsInRoot()
        assertTrue("Battery Saver segment must not overflow 360dp width", batteryBounds.right <= 360.dp)
        composeRule.onNodeWithTag("quality_option_battery_saver").performClick()
        assertEquals(VisualQuality.BATTERY_SAVER, selectedQuality)

        // Stream quality selection updates persistent store
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("stream_quality_data_saver"))
        composeRule.onNodeWithTag("stream_quality_data_saver").performClick()
        assertEquals(StreamQualityPreference.DATA_SAVER, StreamQualityPrefs.quality.value)
        assertEquals(ITAG.AUDIO_OPUS_LOW, StreamQualityPrefs.currentPriority().first())

        // Equalizer entry triggers navigation
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("settings_equalizer_card"))
        composeRule.onNodeWithTag("settings_equalizer_card").performClick()
        assertTrue(eqOpened)

        // SponsorBlock category chip toggles persist
        val sbRepo = SponsorBlockRepository.getInstance().also { it.bindContext(context) }
        assertTrue(sbRepo.isCategoryEnabled("sponsor"))
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("sponsorblock_chip_sponsor"))
        composeRule.onNodeWithTag("sponsorblock_chip_sponsor").performClick()
        assertFalse(sbRepo.isCategoryEnabled("sponsor"))
    }

    @Test
    fun `equalizer screen aligns labels without overlap and updates presets, loudness enhancer, and reset`() {
        val manager = AudioEffectsManager.getInstance(context)
        manager.resetEqualizer()

        composeRule.setContent {
            FlinsMusicTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    EqualizerScreen(
                        onOpenSystemEqualizer = {},
                        onBack = {}
                    )
                }
            }
        }

        // Core header & controls fit cleanly without overlapping or exceeding viewport width
        composeRule.onNodeWithTag("equalizer_lazy_column").performScrollToNode(hasTestTag("equalizer_preset_selector"))
        val presetsBounds = composeRule.onNodeWithTag("equalizer_preset_selector").getUnclippedBoundsInRoot()
        val autoEqBounds = composeRule.onNodeWithTag("equalizer_autoeq_selector").getUnclippedBoundsInRoot()
        assertTrue(presetsBounds.bottom <= autoEqBounds.top)
        assertTrue(presetsBounds.right <= 360.dp)
        assertTrue(autoEqBounds.right <= 360.dp)

        // 10-band curve and reference labels displayed cleanly
        composeRule.onNodeWithTag("equalizer_lazy_column").performScrollToNode(hasTestTag("equalizer_bezier_canvas"))
        composeRule.onNodeWithTag("equalizer_bezier_canvas").assertHeightIsAtLeast(180.dp)
        composeRule.onNodeWithText("+12 dB").assertIsDisplayed()
        composeRule.onAllNodesWithText("0 dB").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("-12 dB").assertIsDisplayed()
        composeRule.onNodeWithTag("equalizer_lazy_column").performScrollToNode(hasText("31"))
        val freq31Bounds = composeRule.onNodeWithText("31").getUnclippedBoundsInRoot()
        val freq16Bounds = composeRule.onNodeWithText("16").getUnclippedBoundsInRoot()
        composeRule.onNodeWithText("31").assertIsDisplayed()
        composeRule.onNodeWithText("16").assertIsDisplayed()
        assertTrue(freq31Bounds.right <= freq16Bounds.left)
        assertTrue(freq16Bounds.right <= 360.dp)

        // Preset dropdown opens and updates AudioEffectsManager
        composeRule.onNodeWithTag("equalizer_lazy_column").performScrollToNode(hasTestTag("equalizer_preset_selector"))
        composeRule.onNodeWithTag("equalizer_preset_selector").performClick()
        composeRule.onNodeWithText("Bass Boost").performClick()
        val bassPreset = EQUALIZER_PRESETS.first { it.name == "Bass booster" }
        assertEquals(bassPreset.bandsDb, manager.state.value.bandsDb)

        // Loudness enhancer toggle + persistence works
        composeRule.onNodeWithTag("equalizer_lazy_column").performScrollToNode(hasTestTag("equalizer_loudness_switch"))
        composeRule.onNodeWithTag("equalizer_loudness_switch").performClick()
        assertTrue(manager.state.value.isLoudnessEnabled)
        manager.setLoudnessEnhancer(true, 450)
        assertEquals(450, manager.state.value.loudnessGainMb)

        // Reset flat clears band gain
        composeRule.onNodeWithTag("equalizer_lazy_column").performScrollToNode(hasTestTag("equalizer_reset_flat"))
        composeRule.onNodeWithTag("equalizer_reset_flat").performClick()
        assertEquals(List(10) { 0f }, manager.state.value.bandsDb)
    }

    @Test
    fun `charts and moods fix zero-track bug with robust parsing, cache resolution, and clean card display`() = runBlocking {
        // 1. Parser extracts genuine counts while never misreading chart titles like "Trending 20 India"
        assertEquals(0, YtMusicParser.extractPlaylistTrackCountFromText("Trending 20 India • YouTube Music"))
        assertEquals(50, YtMusicParser.extractPlaylistTrackCountFromText("YouTube Music • 50 songs"))
        assertEquals(100, YtMusicParser.extractPlaylistTrackCountFromText("100 tracks"))

        val headerOnlyPlaylistJson = JSONObject().apply {
            put("header", JSONObject().apply {
                put("musicDetailHeaderRenderer", JSONObject().apply {
                    put("title", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Daily Top 100 Videos"))))
                    put("subtitle", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "YouTube Music"))))
                    put("secondSubtitle", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "100 songs"))))
                })
            })
        }
        val parsedPlaylist = YtMusicParser.parsePlaylistResponse(headerOnlyPlaylistJson, "VLPL_TOP100")
        assertEquals(100, parsedPlaylist.trackCount)

        // 2. Repository resolves and caches canonical playlist track count for charts missing inline count
        val fakeYtService = object : YtMusicService {
            override suspend fun search(query: String) = throw UnsupportedOperationException()
            override suspend fun getHomeShelves() = Result.success(emptyList<com.example.service.integrations.ytmusic.YtHomeShelf>())
            override suspend fun getArtist(browseId: String) = throw UnsupportedOperationException()
            override suspend fun getAlbum(browseId: String) = throw UnsupportedOperationException()
            override suspend fun getPlaylist(playlistId: String, continuationToken: String?): Result<YtPlaylist> {
                return Result.success(
                    YtPlaylist(
                        id = playlistId,
                        title = "Trending 20 India",
                        trackCount = 20,
                        tracks = List(20) { i -> YtTrack(id = "vid_$i", title = "Song $i", artist = "Artist $i") }
                    )
                )
            }
        }
        val repo = MusicRepository(db.musicDao(), ytMusicService = fakeYtService)
        val count = repo.resolvePlaylistTrackCount("VLPL_TREND20")
        assertEquals(20, count)
        assertEquals(20, repo.getCachedPlaylistTrackCount("PL_TREND20"))

        // 3. BrowseScreen never shows "0 tracks" when unknown and renders resolved counts & tabs properly
        var clickedPlId: String? = null
        var clickedCategory: YtBrowseCategory? = null
        val shelves = listOf(
            BrowseShelfUiModel(
                title = "Top Charts",
                playlists = listOf(
                    Playlist(id = "PL_TREND20", name = "Trending 20 India", trackCount = 20, subtitle = "India Charts"),
                    Playlist(id = "PL_UNKNOWN", name = "Daily Discovery Mix", trackCount = 0, subtitle = "YouTube Music")
                )
            )
        )
        val moods = listOf(
            YtMoodGenreSection(
                title = "Moods & Moments",
                categories = listOf(
                    YtBrowseCategory(title = "Workout", browseId = "FEmusic_moods_and_genres_category", params = "p1")
                )
            )
        )

        composeRule.setContent {
            FlinsMusicTheme {
                BrowseScreen(
                    charts = shelves,
                    moodSections = moods,
                    selectedCategory = null,
                    categoryShelves = emptyList(),
                    isLoading = false,
                    currentPlayingTrack = null,
                    likedTrackIds = emptySet(),
                    onTrackClick = { _, _ -> },
                    onLikeToggle = {},
                    onTrackOptionsClick = {},
                    onAlbumClick = {},
                    onArtistClick = {},
                    onPlaylistClick = { clickedPlId = it.id },
                    onSelectCategory = { clickedCategory = it },
                    onClearCategory = {},
                    onRefresh = {},
                    onBack = {}
                )
            }
        }

        // Must never display exact "0 tracks"
        assertEquals(0, composeRule.onAllNodesWithText("0 tracks", substring = false).fetchSemanticsNodes().size)
        composeRule.onNodeWithText("20 tracks").assertIsDisplayed()
        composeRule.onNodeWithTag("playlist_card_PL_TREND20").performClick()
        assertEquals("PL_TREND20", clickedPlId)

        // Moods & Genres tab works and opens exact category
        composeRule.onNodeWithTag("browse_tab_Moods & Genres").performClick()
        composeRule.onNodeWithText("Workout").performScrollTo().performClick()
        assertEquals("Workout", clickedCategory?.title)
    }
}
