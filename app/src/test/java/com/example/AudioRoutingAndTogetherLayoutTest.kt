package com.example

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Participant
import com.example.model.Room
import com.example.model.Track
import com.example.model.VisualQuality
import com.example.service.PlaybackService
import com.example.service.PlayerStatus
import com.example.service.audio.AudioEffectsManager
import com.example.service.audio.AudioEffectsManager.Companion.RawAudioOutputDescriptor
import com.example.service.audio.AudioOutputDevice
import com.example.service.audio.AudioOutputRouteCategory
import com.example.service.integrations.YouTubeService
import com.example.ui.components.AudioOutputBottomSheet
import com.example.ui.navigation.GlassTabBar
import com.example.viewmodel.MainTab
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.player.MiniPlayer
import com.example.ui.screens.together.TogetherMiniSessionBar
import com.example.ui.theme.FlinsMusicTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-420dpi")
class AudioRoutingAndTogetherLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("anyfy_audio_effects", Context.MODE_PRIVATE).edit().clear().commit()
    }

    // =========================================================================
    // AUDIO OUTPUT ROUTING TESTS (1 - 10)
    // =========================================================================

    @Test
    fun `routing01_and_02_duplicateBluetoothAndMultiApiRoutesMergeIntoSingleDevice`() {
        val raw = listOf(
            RawAudioOutputDescriptor(id = 1, deviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, productName = "CPH2495"),
            // Same physical headset reported as SCO, A2DP, and MediaRouter2 route
            RawAudioOutputDescriptor(id = 11, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_SCO, productName = "Rockerz 650 Pro", address = "AA:BB:CC:11:22:33"),
            RawAudioOutputDescriptor(id = 12, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = "AA:BB:CC:11:22:33"),
            RawAudioOutputDescriptor(id = -99, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = "", routeId = "mr2_rockerz", isMediaRouterRoute = true, isActiveFromSystem = true)
        )

        val merged = AudioEffectsManager.deduplicateAndBuildOutputDevices(
            rawDescriptors = raw,
            deviceModelName = "CPH2495"
        )

        assertEquals(2, merged.size)
        val speaker = merged[0]
        assertEquals("Phone Speaker", speaker.name)
        assertEquals("CPH2495", speaker.typeLabel)
        assertEquals(AudioOutputRouteCategory.PHONE_SPEAKER, speaker.routeCategory)

        val bt = merged[1]
        assertEquals("Rockerz 650 Pro", bt.name)
        assertEquals("Bluetooth Headset", bt.typeLabel)
        assertEquals(AudioOutputRouteCategory.BLUETOOTH, bt.routeCategory)
        // Media playback route must prefer A2DP AudioDeviceInfo.id (12), while tracking SCO id (11) as alternate
        assertEquals(12, bt.id)
        assertTrue(bt.alternateDeviceIds.containsAll(listOf(11, 12)))
    }

    @Test
    fun `routing03_differentPhysicalHeadsetsWithIdenticalDisplayNameStaySeparate`() {
        // Case A: Distinct MAC addresses
        val distinctByAddr = AudioEffectsManager.deduplicateAndBuildOutputDevices(
            rawDescriptors = listOf(
                RawAudioOutputDescriptor(id = 1, deviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, productName = "CPH2495"),
                RawAudioOutputDescriptor(id = 21, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = "AA:11:22:33:44:55"),
                RawAudioOutputDescriptor(id = 22, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = "BB:66:77:88:99:00")
            ),
            deviceModelName = "CPH2495"
        )
        assertEquals(3, distinctByAddr.size)
        assertEquals(2, distinctByAddr.count { it.name == "Rockerz 650 Pro" })
        assertNotEquals(distinctByAddr[1].stableRouteKey, distinctByAddr[2].stableRouteKey)

        // Case B: Hidden addresses, same A2DP profile type on two distinct AudioDeviceInfo IDs
        val distinctWithoutAddr = AudioEffectsManager.deduplicateAndBuildOutputDevices(
            rawDescriptors = listOf(
                RawAudioOutputDescriptor(id = 1, deviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, productName = "CPH2495"),
                RawAudioOutputDescriptor(id = 31, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = ""),
                RawAudioOutputDescriptor(id = 32, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = "")
            ),
            deviceModelName = "CPH2495"
        )
        assertEquals(3, distinctWithoutAddr.size)
    }

    @Test
    fun `routing04_to_08_switchingPersistenceDisconnectionAndAutomaticFallback`() {
        val speakerRaw = RawAudioOutputDescriptor(id = 1, deviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, productName = "CPH2495")
        val btA2dpRaw = RawAudioOutputDescriptor(id = 42, deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, productName = "Rockerz 650 Pro", address = "11:22:33:44:55:66")

        // Step 1: Select Phone Speaker explicitly even while Bluetooth is connected
        val withSpeakerSelected = AudioEffectsManager.deduplicateAndBuildOutputDevices(
            rawDescriptors = listOf(speakerRaw, btA2dpRaw),
            preferredRouteKey = "speaker:builtin",
            deviceModelName = "CPH2495"
        )
        assertTrue(withSpeakerSelected.first { it.routeCategory == AudioOutputRouteCategory.PHONE_SPEAKER }.isActive)
        assertFalse(withSpeakerSelected.first { it.routeCategory == AudioOutputRouteCategory.BLUETOOTH }.isActive)

        // Step 2: Select Bluetooth Headset explicitly & verify persistence across restart
        val fxMgr = AudioEffectsManager.getInstance(context)
        val btModel = withSpeakerSelected.first { it.routeCategory == AudioOutputRouteCategory.BLUETOOTH }
        fxMgr.persistSelectedOutputRoute(btModel)

        val savedKey = context.getSharedPreferences("anyfy_audio_effects", Context.MODE_PRIVATE)
            .getString("preferred_audio_route_key", null)
        assertEquals(btModel.stableRouteKey, savedKey)

        val restoredDevices = AudioEffectsManager.deduplicateAndBuildOutputDevices(
            rawDescriptors = listOf(speakerRaw, btA2dpRaw),
            preferredRouteKey = savedKey,
            deviceModelName = "CPH2495"
        )
        assertTrue(restoredDevices.first { it.routeCategory == AudioOutputRouteCategory.BLUETOOTH }.isActive)

        // Step 3: Simulate Bluetooth disconnection -> automatic fallback to Phone Speaker (and disconnected BT removed)
        val afterDisconnect = AudioEffectsManager.deduplicateAndBuildOutputDevices(
            rawDescriptors = listOf(speakerRaw),
            preferredRouteKey = savedKey,
            deviceModelName = "CPH2495"
        )
        assertEquals(1, afterDisconnect.size)
        assertEquals(AudioOutputRouteCategory.PHONE_SPEAKER, afterDisconnect[0].routeCategory)
        assertTrue(afterDisconnect[0].isActive)
    }

    @Test
    fun `routing09_and_10_playbackContinuityDuringRouteChangesAndSystemVolumeControl`() = runBlocking {
        val stubYt = object : YouTubeService {
            override suspend fun resolveStreamUrl(videoId: String, forceRefresh: Boolean) =
                Result.success("https://rr1.googlevideo.com/videoplayback?expire=9999999999&itag=251")
            override suspend fun searchTracks(query: String) = emptyList<Track>()
        }
        val service = PlaybackService(context = null, youTubeService = stubYt)
        val t1 = Track(id = "yt_VidOne00001", title = "Continuous Beat", artist = "Artist", artwork = "", durationSeconds = 200)
        service.playTrack(t1, listOf(t1))
        delay(120L)
        service.seekTo(32_000L)

        val speaker = AudioOutputDevice(1, "Phone Speaker", "CPH2495", isWireless = false, isActive = false, routeCategory = AudioOutputRouteCategory.PHONE_SPEAKER)
        val bt = AudioOutputDevice(12, "Rockerz 650 Pro", "Bluetooth Headset", isWireless = true, isActive = false, routeCategory = AudioOutputRouteCategory.BLUETOOTH, hardwareAddress = "AA:BB:CC:11:22:33")

        assertTrue(service.selectAudioOutputDevice(speaker))
        assertEquals("yt_VidOne00001", service.uiState.value.currentTrack?.id)
        assertEquals(32_000L, service.uiState.value.currentPositionMs)
        assertEquals(PlayerStatus.PLAYING, service.uiState.value.status)

        assertTrue(service.selectAudioOutputDevice(bt))
        assertEquals("yt_VidOne00001", service.uiState.value.currentTrack?.id)
        assertTrue(service.uiState.value.isPlaying)

        // Verify Android STREAM_MUSIC hardware volume API updates cleanly
        val fxMgr = AudioEffectsManager.getInstance(context)
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fxMgr.setMusicStreamVolumeFraction(0.6f)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val expectedVol = (0.6f * max).toInt().coerceIn(0, max)
        assertEquals(expectedVol, am.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    // =========================================================================
    // UI & TOGETHER OVERLAY SCROLL LAYOUT TESTS (1 - 10)
    // =========================================================================

    @Test
    fun `layout01_and_02_compactEqDspButtonFitsCleanlyAndTriggersEqualizerNavigation`() {
        var openedEq = false
        var selectedDeviceName = ""
        val devices = listOf(
            AudioOutputDevice(1, "Phone Speaker", "CPH2495", isWireless = false, isActive = false, routeCategory = AudioOutputRouteCategory.PHONE_SPEAKER),
            AudioOutputDevice(12, "Rockerz 650 Pro", "Bluetooth Headset", isWireless = true, isActive = true, routeCategory = AudioOutputRouteCategory.BLUETOOTH, hardwareAddress = "AA:BB:CC:11:22:33")
        )

        composeRule.setContent {
            FlinsMusicTheme {
                AudioOutputBottomSheet(
                    devices = devices,
                    volumeFraction = 0.7f,
                    onVolumeChange = {},
                    onOpenEqualizer = { openedEq = true },
                    onDismiss = {},
                    onSelectDevice = { selectedDeviceName = it.name }
                )
            }
        }

        val eqNode = composeRule.onNodeWithTag("compact_eq_dsp_button")
        eqNode.assertIsDisplayed()
        composeRule.onNodeWithText("EQ / DSP").assertIsDisplayed()

        val bounds = eqNode.getUnclippedBoundsInRoot()
        assertTrue("Expected compact EQ button height <= 46dp (was ${bounds.height})", bounds.height <= 46.dp)
        assertTrue("Expected compact EQ button width <= 128dp (was ${bounds.width})", bounds.width <= 128.dp)

        // Tap Phone Speaker row
        composeRule.onNodeWithTag("audio_device_row_1").performClick()
        assertEquals("Phone Speaker", selectedDeviceName)

        // Tap compact EQ/DSP button
        eqNode.performClick()
        assertTrue(openedEq)
    }

    private fun renderLayeredHomeWithOverlays(
        showTogetherBanner: Boolean,
        showMiniPlayer: Boolean,
        fontScale: Float = 1.0f,
        onArtistClicked: (String) -> Unit = {},
        onTabClicked: (MainTab) -> Unit = {},
        onOpenPartyClicked: () -> Unit = {}
    ) {
        val sampleTracks = (1..10).map { i ->
            Track(id = "yt_track_$i", title = "Song $i", artist = "Artist $i", artwork = "https://art/$i.jpg", durationSeconds = 180)
        }
        val sampleAlbums = (1..4).map { i ->
            Album(id = "alb_$i", title = "Album Collection $i", artist = "Artist $i", artwork = "https://art/alb_$i.jpg")
        }
        val sampleArtists = (1..4).map { i ->
            Artist(id = "art_$i", name = if (i == 1) "Bottom Star Artist" else "Popular Artist $i", artwork = "https://art/art_$i.jpg")
        }
        val room = Room(
            id = "room_7788",
            name = "Late Night Party",
            code = "FM-7788",
            hostId = "h1",
            hostName = "Gaurav",
            participants = listOf(Participant(id = "h1", name = "Gaurav", isHost = true))
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = fontScale)) {
                FlinsMusicTheme {
                    var floatingHeightPx by remember { mutableIntStateOf(0) }
                    val togetherVisible = remember { mutableStateOf(showTogetherBanner) }
                    val density = LocalDensity.current
                    val baseline = when {
                        togetherVisible.value && showMiniPlayer -> 228.dp
                        togetherVisible.value || showMiniPlayer -> 156.dp
                        else -> 96.dp
                    }
                    val bottomPadding = if (floatingHeightPx > 0) {
                        (with(density) { floatingHeightPx.toDp() } + 16.dp).coerceAtLeast(baseline)
                    } else baseline

                    Box(modifier = Modifier.fillMaxSize()) {
                        HomeScreen(
                            userName = "Gaurav",
                            visualQuality = VisualQuality.BALANCED,
                            tracks = sampleTracks,
                            artists = sampleArtists,
                            albums = sampleAlbums,
                            quickMixes = emptyList(),
                            selectedQuickMix = null,
                            likedTrackIds = emptySet(),
                            currentPlayingTrack = sampleTracks.first(),
                            isPlaying = true,
                            onTrackClick = { _, _ -> },
                            onLikeToggle = {},
                            onTrackOptionsClick = {},
                            onArtistClick = { onArtistClicked(it.name) },
                            onAlbumClick = {},
                            onEditNameClick = {},
                            onQuickMixToggle = {},
                            onCycleVisualQuality = {},
                            bottomContentPadding = bottomPadding
                        )

                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .onSizeChanged { floatingHeightPx = it.height },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AnimatedVisibility(
                                visible = togetherVisible.value,
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically()
                            ) {
                                TogetherMiniSessionBar(
                                    room = room,
                                    onReturnToRoom = onOpenPartyClicked,
                                    onLeaveRoom = { togetherVisible.value = false }
                                )
                            }
                            if (showMiniPlayer) {
                                MiniPlayer(
                                    currentTrack = sampleTracks.first(),
                                    isPlaying = true,
                                    currentPositionMs = 10_000L,
                                    durationMs = 180_000L,
                                    onExpandFullPlayer = {},
                                    onTogglePlayPause = {},
                                    onNext = {}
                                )
                            }
                            GlassTabBar(
                                selectedTab = MainTab.HOME,
                                onTabSelected = onTabClicked
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `layout03_to_09_togetherBannerAndMiniPlayerNeverBlockHomeScrollingOrBottomNav`() {
        var clickedArtist = ""
        var selectedTab: MainTab? = null
        var openedParty = false

        renderLayeredHomeWithOverlays(
            showTogetherBanner = true,
            showMiniPlayer = true,
            onArtistClicked = { clickedArtist = it },
            onTabClicked = { selectedTab = it },
            onOpenPartyClicked = { openedParty = true }
        )

        // Both floating overlays + nav must be visible
        composeRule.onNodeWithTag("together_mini_session_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_player").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_library").assertIsDisplayed()

        // Scroll HomeScreen all the way to Popular Artists at the bottom and verify artist card is reachable & clickable above overlays
        composeRule.onNodeWithTag("home_scroll_list").performScrollToNode(hasText("Popular Artists"))
        composeRule.onNodeWithText("Albums & EPs").assertIsDisplayed()
        composeRule.onNodeWithText("Popular Artists").assertIsDisplayed()
        composeRule.onNodeWithText("Bottom Star Artist").assertIsDisplayed().performClick()
        assertEquals("Bottom Star Artist", clickedArtist)

        // Open Party and Bottom Nav tabs remain interactive
        composeRule.onNodeWithTag("together_mini_open_party").performClick()
        assertTrue(openedParty)
        composeRule.onNodeWithTag("tab_library").performClick()
        assertEquals(MainTab.LIBRARY, selectedTab)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h568dp-mdpi")
    fun `layout10_smallScreenAndLargeFontScale_preserveScrollReachabilityAndLeaveAction`() {
        var clickedArtist = ""
        renderLayeredHomeWithOverlays(
            showTogetherBanner = true,
            showMiniPlayer = true,
            fontScale = 1.3f,
            onArtistClicked = { clickedArtist = it }
        )

        composeRule.onNodeWithTag("together_mini_session_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("home_scroll_list").performScrollToNode(androidx.compose.ui.test.hasTestTag("home_bottom_anchor"))
        composeRule.onNodeWithTag("home_scroll_list").performTouchInput {
            repeat(3) {
                swipe(
                    start = androidx.compose.ui.geometry.Offset(centerX, visibleSize.height * 0.40f),
                    end = androidx.compose.ui.geometry.Offset(centerX, 10f),
                    durationMillis = 150L
                )
            }
        }
        composeRule.waitForIdle()
        val artistBounds = composeRule.onNodeWithText("Bottom Star Artist").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bannerBounds = composeRule.onNodeWithTag("together_mini_session_bar").getUnclippedBoundsInRoot()
        assertTrue("Bottom artist (${artistBounds.bottom}) must scroll above Together banner (${bannerBounds.top})", artistBounds.bottom <= bannerBounds.top + 4.dp)
        composeRule.onNodeWithText("Bottom Star Artist").performClick()
        assertEquals("Bottom Star Artist", clickedArtist)

        // Leaving removes banner cleanly
        composeRule.onNodeWithTag("together_mini_leave_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("together_mini_session_bar").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w600dp-h960dp-xhdpi")
    fun `layout04_and_06_largeScreenTogetherHidden_homeScrollsWithMiniPlayerOnly`() {
        var clickedArtist = ""
        renderLayeredHomeWithOverlays(
            showTogetherBanner = false,
            showMiniPlayer = true,
            onArtistClicked = { clickedArtist = it }
        )

        composeRule.onNodeWithTag("together_mini_session_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("mini_player").assertIsDisplayed()
        composeRule.onNodeWithTag("home_scroll_list").performScrollToNode(hasText("Popular Artists"))
        composeRule.onNodeWithText("Bottom Star Artist").assertIsDisplayed().performClick()
        assertEquals("Bottom Star Artist", clickedArtist)
    }
}
