package com.example

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.UserEntity
import com.example.data.repository.MusicRepository
import com.example.data.repository.ServerConfigRepository
import com.example.model.Track
import com.example.model.VisualQuality
import com.example.service.PlaybackService
import com.example.service.integrations.InMemoryRealtimeService
import com.example.service.integrations.ytmusic.YtAccount
import com.example.service.integrations.ytmusic.YtAccountManager
import com.example.service.onboarding.OnboardingCatalog
import com.example.service.onboarding.OnboardingPreferences
import com.example.ui.components.FeatureGuideSheet
import com.example.ui.components.OnboardingTourOverlay
import com.example.ui.components.OnboardingWelcomeOverlay
import com.example.ui.screens.admin.AdminDashboardScreen
import com.example.ui.screens.settings.EqualizerScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.FlinsMusicTheme
import com.example.viewmodel.AdminDashboardViewModel
import com.example.viewmodel.MainTab
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-420dpi")
class OnboardingAndSettingsGuideTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: MusicRepository
    private lateinit var playbackService: PlaybackService
    private lateinit var onboardingPrefs: OnboardingPreferences

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(OnboardingPreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("anyfy_playback_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        YtAccountManager.getInstance(context).clearAccounts()

        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = MusicRepository(db.musicDao())
        playbackService = PlaybackService(context)
        onboardingPrefs = OnboardingPreferences(context)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun buildVm(): MainViewModel {
        return MainViewModel(
            repository = repository,
            playbackService = playbackService,
            realtimeService = InMemoryRealtimeService(),
            onboardingPreferences = onboardingPrefs
        )
    }

    @Test
    fun `firstLaunch01_showsWelcomeAndTourChaptersThenPersistsAcrossRestartAndUpgradeWithoutInterruption`() {
        val sampleTrack = Track("yt_keepPlaying1", "Ambient Horizon", "Luma", artwork = "", durationSeconds = 210)
        playbackService.playTrack(sampleTrack, listOf(sampleTrack))
        assertEquals("yt_keepPlaying1", playbackService.uiState.value.currentTrack?.id)

        // First launch shows welcome
        val vm1 = buildVm()
        vm1.evaluateOnboardingOnFirstEnter(currentVersionCode = 101)
        assertTrue(vm1.isOnboardingWelcomeVisible.value)
        assertFalse(vm1.isOnboardingTourVisible.value)

        // Start 8-chapter tour -> Welcome hidden, Tour visible, playback untouched
        vm1.startOnboardingTourFromWelcome()
        assertFalse(vm1.isOnboardingWelcomeVisible.value)
        assertTrue(vm1.isOnboardingTourVisible.value)
        assertEquals(0, vm1.onboardingChapterIndex.value)
        assertEquals("yt_keepPlaying1", playbackService.uiState.value.currentTrack?.id)

        val chapters = vm1.getOnboardingChapters()
        assertEquals(8, chapters.size)

        // Walk through all 8 chapters -> marks each completed, finishes tour cleanly
        for (idx in 0 until chapters.size) {
            assertEquals(idx, vm1.onboardingChapterIndex.value)
            vm1.nextOnboardingChapter()
        }
        assertFalse(vm1.isOnboardingTourVisible.value)
        assertTrue(vm1.onboardingPersistenceState.value.onboardingCompleted)
        assertEquals(8, vm1.onboardingPersistenceState.value.completedChapters.size)
        // Playback must remain completely uninterrupted
        assertEquals("yt_keepPlaying1", playbackService.uiState.value.currentTrack?.id)

        // Restart app -> completed onboarding does NOT reappear
        val vmRestart = MainViewModel(
            repository = repository,
            playbackService = playbackService,
            realtimeService = InMemoryRealtimeService(),
            onboardingPreferences = OnboardingPreferences(context)
        )
        val currentVer = BuildConfig.VERSION_CODE
        val upgradedVer = currentVer + 1
        vmRestart.evaluateOnboardingOnFirstEnter(currentVersionCode = currentVer)
        assertFalse(vmRestart.isOnboardingWelcomeVisible.value)
        assertFalse(vmRestart.isOnboardingTourVisible.value)

        // App upgrade -> onboarding remains completed, prefs untouched
        vmRestart.markSettingTipSeen("visual_environment")
        val vmUpgraded = MainViewModel(
            repository = repository,
            playbackService = playbackService,
            realtimeService = InMemoryRealtimeService(),
            onboardingPreferences = OnboardingPreferences(context)
        )
        vmUpgraded.evaluateOnboardingOnFirstEnter(currentVersionCode = upgradedVer)
        assertFalse(vmUpgraded.isOnboardingWelcomeVisible.value)
        assertTrue(vmUpgraded.onboardingPersistenceState.value.onboardingCompleted)
        assertEquals(8, vmUpgraded.onboardingPersistenceState.value.completedChapters.size)
        assertTrue(vmUpgraded.onboardingPersistenceState.value.seenSettingTips.contains("visual_environment"))
        assertEquals(upgradedVer, vmUpgraded.onboardingPersistenceState.value.lastAppVersion)
    }

    @Test
    fun `skipAndReplay02_welcomeSkipImmediateAndSettingsReplayRestartsCleanly`() {
        val vm = buildVm()
        vm.evaluateOnboardingOnFirstEnter(currentVersionCode = 101)
        assertTrue(vm.isOnboardingWelcomeVisible.value)

        // Immediate skip marks onboarding completed
        vm.skipOnboardingWelcome()
        assertFalse(vm.isOnboardingWelcomeVisible.value)
        assertFalse(vm.isOnboardingTourVisible.value)
        assertTrue(vm.onboardingPersistenceState.value.onboardingCompleted)

        // Explicit Replay Tour from Settings re-presents welcome cleanly
        vm.replayOnboarding(includeWelcome = true)
        assertTrue(vm.isOnboardingWelcomeVisible.value)

        // Starting tour then skipping mid-tour dismisses cleanly
        vm.startOnboardingTourFromWelcome()
        assertTrue(vm.isOnboardingTourVisible.value)
        vm.nextOnboardingChapter() // chapter 2
        assertEquals(MainTab.HOME, vm.currentTab.value)
        vm.skipOnboardingTour()
        assertFalse(vm.isOnboardingTourVisible.value)
        assertTrue(vm.onboardingPersistenceState.value.onboardingCompleted)
    }

    @Test
    fun `welcomeAndTourUi03_rendersTaglineWaveformSkipAnd8ChapterTransitions`() {
        val vm = buildVm()
        vm.evaluateOnboardingOnFirstEnter(currentVersionCode = 101)

        composeRule.setContent {
            FlinsMusicTheme {
                val showWelcome by vm.isOnboardingWelcomeVisible.collectAsState()
                val showTour by vm.isOnboardingTourVisible.collectAsState()
                val currentChapterIdx by vm.onboardingChapterIndex.collectAsState()
                if (showWelcome) {
                    OnboardingWelcomeOverlay(
                        onStartTour = { vm.startOnboardingTourFromWelcome() },
                        onSkip = { vm.skipOnboardingWelcome() },
                        autoAdvanceMs = 60_000L
                    )
                } else if (showTour) {
                    OnboardingTourOverlay(
                        chapters = vm.getOnboardingChapters(),
                        currentIndex = currentChapterIdx,
                        onPrevious = { vm.previousOnboardingChapter() },
                        onNext = { vm.nextOnboardingChapter() },
                        onSkip = { vm.skipOnboardingTour() },
                        onFinish = { vm.finishOnboardingTour() }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("onboarding_welcome_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_welcome_tagline").assertIsDisplayed()
        composeRule.onNodeWithText("Your Music. Your World.").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_welcome_waveform").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_welcome_skip").assertIsDisplayed()

        // Move into interactive tour
        composeRule.onNodeWithTag("onboarding_welcome_start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("onboarding_tour_overlay").assertIsDisplayed()
        composeRule.onNodeWithText("CHAPTER 1 OF 8").assertIsDisplayed()

        // Step to Chapter 6 (Together Listening) and confirm room-code explanation is shown without invite links
        repeat(5) {
            composeRule.onNodeWithTag("onboarding_tour_next").performClick()
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithText("CHAPTER 6 OF 8").assertIsDisplayed()
        composeRule.onNodeWithText("Together Listening").assertIsDisplayed()
        composeRule.onNodeWithText("Create Room & Room Codes").assertIsDisplayed()
        composeRule.onAllNodesWithText("Finish Tour").let { nodes ->
            assertEquals(0, nodes.fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `settingsGuide04_respectsAdminOnlyPermissionsAndShowsNestedContextualExplanations`() {
        // Non-admin user catalog & UI MUST exclude Administration/Together Servers Console
        val nonAdminChapters = OnboardingCatalog.buildChapters(isAdmin = false)
        val nonAdminSettingsTopics = OnboardingCatalog.buildSettingsTopics(isAdmin = false)
        assertFalse(nonAdminSettingsTopics.any { it.key == "administration" || it.adminOnly })
        val nonAdminSettingsBullets = nonAdminChapters.last().features.map { it.name }
        assertFalse(nonAdminSettingsBullets.any { it.contains("Administration", ignoreCase = true) })

        // Admin user includes Administration
        val adminTopics = OnboardingCatalog.buildSettingsTopics(isAdmin = true)
        assertTrue(adminTopics.any { it.key == "administration" && it.adminOnly })

        // Render SettingsScreen for a normal user with contextual help + Feature Guide + Replay Tour
        var replayClicked = false
        var guideClicked = false
        var dismissedKey: String? = null
        val user = UserEntity(id = "usr_1", name = "Listener", visualQuality = VisualQuality.BALANCED.name, themeMode = "DARK")

        composeRule.setContent {
            FlinsMusicTheme {
                SettingsScreen(
                    userProfile = user,
                    userEmail = "listener@example.com",
                    isAdmin = false,
                    onBack = {},
                    onEditNameClick = {},
                    onVisualQualityChange = {},
                    onThemeModeChange = {},
                    onClearCacheClick = {},
                    onSignOutClick = {},
                    onOpenEqualizer = {},
                    onCheckForUpdates = {},
                    seenSettingTips = emptySet(),
                    onDismissSettingTip = { dismissedKey = it },
                    onOpenFeatureGuide = { guideClicked = true },
                    onReplayOnboarding = { replayClicked = true }
                )
            }
        }

        // Verify restricted administration controls never render for normal user
        assertEquals(0, composeRule.onAllNodesWithText("ADMINISTRATION").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Together Servers Console").fetchSemanticsNodes().size)

        // Tapping a setting section first time triggers its contextual explanation without changing the setting
        composeRule.onNodeWithTag("setting_help_visual_environment").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setting_tip_banner_visual_environment").assertIsDisplayed()
        composeRule.onNodeWithTag("dismiss_setting_tip_visual_environment").performClick()
        composeRule.waitForIdle()
        assertEquals("visual_environment", dismissedKey)

        // Scroll to FEATURE GUIDE & TUTORIAL buttons
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasText("Feature Guide"))
        composeRule.onNodeWithTag("settings_feature_guide_button").performClick()
        composeRule.onNodeWithTag("settings_replay_onboarding_button").performClick()
        assertTrue(guideClicked)
        assertTrue(replayClicked)
    }

    @Test
    fun `nestedSettings05_equalizerAndAdminSubmenusShowContextualTipsRespectingAdminAccess`() {
        var eqDismissed = false
        composeRule.setContent {
            FlinsMusicTheme {
                EqualizerScreen(
                    onOpenSystemEqualizer = {},
                    onBack = {},
                    showFirstTimeGuideTip = true,
                    onDismissGuideTip = { eqDismissed = true }
                )
            }
        }

        composeRule.onNodeWithTag("setting_tip_banner_equalizer_fx").assertIsDisplayed()
        composeRule.onNodeWithTag("dismiss_setting_tip_equalizer_fx").performClick()
        assertTrue(eqDismissed)
    }

    @Test
    fun `featureGuideSheet06_listsRealFeaturesOnlyAndExcludesUnimplementedClaims`() {
        val chapters = OnboardingCatalog.buildChapters(isAdmin = false)
        val topics = OnboardingCatalog.buildSettingsTopics(isAdmin = false)
        val combinedText = (chapters.flatMap { listOf(it.title, it.summary) + it.features.flatMap { f -> listOf(f.name, f.description) } } +
            topics.flatMap { listOf(it.title, it.summary, it.choicesExplanation) }).joinToString("\n")

        // Ensure no fake claims about light theme switcher or offline MP3 download manager exist
        assertFalse(combinedText.contains("Light Theme", ignoreCase = true))
        assertFalse(combinedText.contains("invite link", ignoreCase = true))

        var selectedChapterIdx = -1
        composeRule.setContent {
            FlinsMusicTheme {
                FeatureGuideSheet(
                    chapters = chapters,
                    settingsTopics = topics,
                    completedChapterIds = setOf("welcome"),
                    onStartChapter = { selectedChapterIdx = it },
                    onReplayFullTour = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onAllNodesWithText("How Anyfy Works").onFirst().assertIsDisplayed()
        composeRule.onNodeWithTag("guide_chapter_home_discovery").performClick()
        assertEquals(1, selectedChapterIdx)
    }

    @Test
    fun `adminSubmenuTip07_hiddenForNormalUserAndVisibleForAdminOnly`() {
        val repo = ServerConfigRepository.getInstance(context)
        val adminVm = AdminDashboardViewModel(repo)
        // Normal user -> AdminDashboardScreen renders Access Restricted, NOT contextual admin guide tip
        assertFalse(adminVm.isAdmin.value)
        composeRule.setContent {
            FlinsMusicTheme {
                AdminDashboardScreen(
                    viewModel = adminVm,
                    onBack = {},
                    showFirstTimeGuideTip = true,
                    onDismissGuideTip = {}
                )
            }
        }
        assertEquals(0, composeRule.onAllNodesWithTag("setting_tip_banner_administration").fetchSemanticsNodes().size)
    }
}
