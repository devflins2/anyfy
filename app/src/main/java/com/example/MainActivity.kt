package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.AppDatabase
import com.example.data.repository.MusicRepository
import com.example.model.Album
import com.example.model.Artist
import com.example.model.VisualQuality
import com.example.service.PlaybackService
import com.example.service.MusicPlayerService
import android.content.ServiceConnection
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.core.app.ActivityCompat
import android.os.Build
import com.example.ui.components.AddToPlaylistBottomSheet
import com.example.ui.components.CreatePlaylistBottomSheet
import com.example.ui.components.EditNameBottomSheet
import com.example.ui.components.LoadingSkeleton
import com.example.ui.components.QueueBottomSheet
import com.example.ui.components.TrackOptionsBottomSheet
import com.example.ui.glass.LiquidGlassBackground
import com.example.ui.navigation.GlassTabBar
import com.example.ui.screens.album.AlbumScreen
import com.example.ui.screens.artist.ArtistScreen
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.library.LibraryScreen
import com.example.ui.screens.login.LoginScreen
import com.example.ui.screens.player.FullPlayerScreen
import com.example.ui.screens.player.MiniPlayer
import com.example.ui.screens.playlist.PlaylistDetailScreen
import com.example.ui.screens.search.SearchScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.splash.SplashScreen
import com.example.ui.screens.together.CreateRoomBottomSheet
import com.example.ui.screens.together.JoinRoomBottomSheet
import com.example.ui.screens.together.TogetherMiniSessionBar
import com.example.ui.screens.together.TogetherScreen
import com.example.ui.theme.FlinsCyan
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsMusicTheme
import com.example.ui.theme.FlinsTheme
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import com.example.viewmodel.AuthState
import com.example.viewmodel.AuthViewModel
import com.example.viewmodel.MainTab
import com.example.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    private var musicPlayerService: MusicPlayerService? = null
    private var isBound = false
    private var mainViewModel: MainViewModel? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicPlayerService.MusicBinder
            val s = binder.getService()
            musicPlayerService = s
            isBound = true
            s.setPlaybackService(PlaybackService.getInstance(applicationContext))
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicPlayerService = null
            isBound = false
        }
    }

    private var lastHandledDeepLinkUri: String? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        lastHandledDeepLinkUri = null
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        val raw = uri.toString()
        if (raw == lastHandledDeepLinkUri) return
        val vm = mainViewModel ?: return
        lastHandledDeepLinkUri = raw
        intent.data = null
        vm.handleDeepLinkUri(raw)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        checkNotificationPermission()
        val db = AppDatabase.getInstance(applicationContext)
        val userPrefsRepo = com.example.data.repository.PersistentUserPreferencesRepository.getInstance(applicationContext)
        val repository = MusicRepository(db.musicDao(), userPrefsRepo)
        val updateManager = com.example.service.update.AppUpdateManager.getInstance(applicationContext)
        val playbackService = PlaybackService.getInstance(applicationContext)
        val serverConfigRepo = com.example.data.repository.ServerConfigRepository.getInstance(applicationContext)
        val realtimeService = com.example.service.integrations.DynamicSocketIoRealtimeService.getInstance(
            context = applicationContext,
            configRepository = serverConfigRepo,
            persistentUserIdProvider = {
                val app = applicationContext
                val ytAccount = com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app).activeAccount.value
                if (ytAccount != null && ytAccount.id.isNotBlank()) {
                    "usr_yt_${ytAccount.id.takeLast(12)}"
                } else {
                    val prefs = app.getSharedPreferences("flinsmusic_user_identity", Context.MODE_PRIVATE)
                    var uid = prefs.getString("together_user_id", null)
                    if (uid.isNullOrBlank()) {
                        uid = "usr_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                        prefs.edit().putString("together_user_id", uid).apply()
                    }
                    uid
                }
            }
        )

        // Bind and start MusicPlayerService
        Intent(this, MusicPlayerService::class.java).also { intent ->
            bindService(intent, connection, Context.BIND_AUTO_CREATE)
            try {
                startService(intent)
            } catch (_: Exception) {}
        }

        setContent {
            FlinsMusicTheme {
                val authViewModel: AuthViewModel = viewModel {
                    AuthViewModel(playbackService = playbackService)
                }
                val viewModel: MainViewModel = viewModel {
                    MainViewModel(
                        repository = repository,
                        playbackService = playbackService,
                        realtimeService = realtimeService,
                        searchHistoryRepository = com.example.data.repository.PersistentSearchHistoryRepository(
                            context = applicationContext,
                            dao = repository.dao
                        ),
                        userPreferencesRepository = userPrefsRepo,
                        appUpdateManager = updateManager
                    )
                }
                mainViewModel = viewModel

                // Automatic Update Check on app start & onResume; flush listening telemetry on backgrounding
                val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            updateManager.checkForUpdates(force = false)
                            realtimeService.onForegroundResumed()
                        } else if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                            viewModel.onAppBackgrounded()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                LaunchedEffect(Unit) {
                    handleDeepLink(intent)
                    updateManager.checkForUpdates(force = false)
                }

                FlinsAuthGate(
                    authViewModel = authViewModel,
                    mainViewModel = viewModel
                )

                // Global In-App Update Dialog (Rendered at top-level regardless of auth state once splash completes or when downloading/verifying)
                val updateStatus by updateManager.updateStatus.collectAsState()
                val isSplashCompleted by viewModel.isSplashCompleted.collectAsState()
                val showUpdateDialog = when (val s = updateStatus) {
                    is com.example.service.update.UpdateStatus.UpdateAvailable -> isSplashCompleted && (!s.isDismissed || s.isMandatory)
                    is com.example.service.update.UpdateStatus.Downloading -> true
                    is com.example.service.update.UpdateStatus.Verifying -> true
                    is com.example.service.update.UpdateStatus.ReadyToInstall -> true
                    is com.example.service.update.UpdateStatus.PermissionRequired -> true
                    is com.example.service.update.UpdateStatus.Failed -> s.manifest != null && s.canRetry
                    else -> false
                }

                if (showUpdateDialog) {
                    com.example.ui.components.UpdateDialog(
                        status = updateStatus,
                        onUpdateNow = { manifest -> updateManager.startDownload(manifest) },
                        onInstallNow = { updateManager.installUpdate(this@MainActivity) },
                        onRetry = { updateManager.startDownload() },
                        onDismiss = { updateManager.dismissUpdate() }
                    )
                }
            }
        }
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            musicPlayerService?.updateNotificationForCurrentState()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            unbindService(connection)
            isBound = false
        }
    }
}

/**
 * Top-level auth and navigation gate.
 * Shows Animated SplashScreen upon cold start, then transitions smoothly
 * to either MainAppContent (if signed in) or LoginScreen (if signed out).
 * Once completed, the splash screen is never replayed when returning from background.
 */
@Composable
fun FlinsAuthGate(authViewModel: AuthViewModel, mainViewModel: MainViewModel) {
    val authState by authViewModel.authState.collectAsState()
    val isSigningIn by authViewModel.isSigningIn.collectAsState()
    val errorMessage by authViewModel.errorMessage.collectAsState()
    val isSplashCompleted by mainViewModel.isSplashCompleted.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(authState) {
        val currentUserId = when (val state = authState) {
            is AuthState.SignedIn -> "yt_${state.account.id}"
            else -> ""
        }
        mainViewModel.setCurrentUserId(currentUserId)
        if (authState is AuthState.SignedIn) {
            mainViewModel.retryDeferredInviteIfAny()
        }
    }

    if (!isSplashCompleted) {
        SplashScreen(
            onSplashFinished = { mainViewModel.completeSplash() }
        )
    } else {
        when (authState) {
            is AuthState.SignedIn -> {
                FlinsMusicApp(viewModel = mainViewModel, authViewModel = authViewModel)
            }
            is AuthState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(FlinsDarkBg),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = Color(0xFFBDBDBD),
                        modifier = Modifier.size(40.dp),
                        strokeWidth = 2.5.dp
                    )
                }
            }
            is AuthState.SignedOut -> {
                LoginScreen(
                    isSigningIn = isSigningIn,
                    errorMessage = errorMessage,
                    onSignInWithCookie = { cookie, onFinished ->
                        authViewModel.signInWithCookie(cookie, onFinished)
                    },
                    onErrorDismiss = { authViewModel.clearError() }
                )
            }
        }
    }
}

@Composable
fun FlinsMusicApp(viewModel: MainViewModel, authViewModel: AuthViewModel) {
    MainAppContent(viewModel = viewModel, authViewModel = authViewModel)
}

@Composable
fun MainAppContent(viewModel: MainViewModel, authViewModel: AuthViewModel) {
    val context = LocalContext.current
    val currentTab by viewModel.currentTab.collectAsState()
    val userProfile by viewModel.userProfile.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()
    val likedTrackIds by viewModel.likedTrackIds.collectAsState()
    val likedTracks by viewModel.likedTracks.collectAsState()
    val preferredLibraryTab by viewModel.preferredLibraryTab.collectAsState()
    val librarySyncError by viewModel.librarySyncError.collectAsState()
    val allTracks by viewModel.allTracks.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val recentlyPlayed by viewModel.recentlyPlayed.collectAsState()
    val activeRoom by viewModel.activeRoom.collectAsState()
    val publicRooms by viewModel.publicRooms.collectAsState()
    val isRefreshingPublicRooms by viewModel.isRefreshingPublicRooms.collectAsState()
    val currentSubScreen by viewModel.currentSubScreen.collectAsState()
    val selectedArtist by viewModel.selectedArtist.collectAsState()
    val selectedAlbum by viewModel.selectedAlbum.collectAsState()
    val selectedPlaylist by viewModel.selectedPlaylist.collectAsState()
    val isFullPlayerVisible by viewModel.isFullPlayerVisible.collectAsState()
    val isLyricsMode by viewModel.isLyricsMode.collectAsState()
    val isEditingNameVisible by viewModel.isEditingNameSheetVisible.collectAsState()
    val isQueueVisible by viewModel.isQueueSheetVisible.collectAsState()
    val activeTrackOptions by viewModel.activeTrackOptions.collectAsState()
    val activeSongDetails by viewModel.activeSongDetails.collectAsState()
    val addToPlaylistTrack by viewModel.addToPlaylistTrack.collectAsState()
    val undoRemovalState by viewModel.undoRemovalState.collectAsState()
    val userMessage by viewModel.userMessage.collectAsState()
    val isCreatePlaylistVisible by viewModel.isCreatePlaylistSheetVisible.collectAsState()
    val isCreateRoomVisible by viewModel.isCreateRoomSheetVisible.collectAsState()
    val isJoinRoomVisible by viewModel.isJoinRoomSheetVisible.collectAsState()
    val joinErrorMessage by viewModel.joinErrorMessage.collectAsState()
    val isValidatingRoomCode by viewModel.isValidatingRoomCode.collectAsState()
    val isSettingsOpen by viewModel.isSettingsOpen.collectAsState()
    val isEqualizerOpen by viewModel.isEqualizerOpen.collectAsState()
    val isOnboardingWelcomeVisible by viewModel.isOnboardingWelcomeVisible.collectAsState()
    val isOnboardingTourVisible by viewModel.isOnboardingTourVisible.collectAsState()
    val onboardingChapterIndex by viewModel.onboardingChapterIndex.collectAsState()
    val isFeatureGuideOpen by viewModel.isFeatureGuideOpen.collectAsState()
    val onboardingPersistence by viewModel.onboardingPersistenceState.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.evaluateOnboardingOnFirstEnter()
    }
    val isBrowseOpen by viewModel.isBrowseOpen.collectAsState()
    val isAnalyticsOpen by viewModel.isAnalyticsOpen.collectAsState()
    val isRecapHubOpen by viewModel.isRecapHubOpen.collectAsState()
    val isMonthlyRecapOpen by viewModel.isMonthlyRecapOpen.collectAsState()
    val isWrappedOpen by viewModel.isWrappedOpen.collectAsState()
    val isReplayMixOpen by viewModel.isReplayMixOpen.collectAsState()
    val isAdminDashboardOpen by viewModel.isAdminDashboardOpen.collectAsState()

    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showOutputSheet by remember { mutableStateOf(false) }
    var showSaveQueuePlaylistDialog by remember { mutableStateOf(false) }
    val isImportPlaylistOpen by viewModel.isImportPlaylistOpen.collectAsState()
    val homeTracks by viewModel.homeTracks.collectAsState()
    val homeArtists by viewModel.homeArtists.collectAsState()
    val homeAlbums by viewModel.homeAlbums.collectAsState()
    val libraryAlbums by viewModel.libraryAlbums.collectAsState()
    val libraryArtists by viewModel.libraryArtists.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchFilter by viewModel.selectedSearchFilter.collectAsState()
    val recentSearches by viewModel.recentSearches.collectAsState()
    val selectedQuickMix by viewModel.selectedQuickMix.collectAsState()
    val ytAccounts by viewModel.ytAccounts.collectAsState()
    val activeYtAccount by viewModel.activeYtAccount.collectAsState()
    val isSyncingYtLibrary by viewModel.isSyncingYtLibrary.collectAsState()

    val currentQuality = remember(userProfile.visualQuality) {
        try {
            VisualQuality.valueOf(userProfile.visualQuality)
        } catch (_: Exception) {
            VisualQuality.BALANCED
        }
    }

    val density = LocalDensity.current
    var floatingOverlayHeightPx by remember { mutableIntStateOf(0) }
    val showFloatingTogetherBanner = activeRoom != null &&
        currentTab != MainTab.TOGETHER &&
        !isFullPlayerVisible &&
        !isSettingsOpen &&
        !isEqualizerOpen &&
        !isAdminDashboardOpen
    val showFloatingMiniPlayer = playbackState.currentTrack != null &&
        !isFullPlayerVisible &&
        !isSettingsOpen &&
        !isEqualizerOpen &&
        !isAdminDashboardOpen
    val baselineBottomPadding = when {
        showFloatingTogetherBanner && showFloatingMiniPlayer -> 228.dp
        showFloatingTogetherBanner || showFloatingMiniPlayer -> 156.dp
        else -> 96.dp
    }
    val dynamicBottomContentPadding = if (floatingOverlayHeightPx > 0) {
        (with(density) { floatingOverlayHeightPx.toDp() } + 16.dp).coerceAtLeast(baselineBottomPadding)
    } else {
        baselineBottomPadding
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(FlinsDarkBg)
    ) {
        // Living Liquid Glass Environment (Active application backdrop; paused when FullPlayer is covering the screen)
        if (!isFullPlayerVisible) {
            LiquidGlassBackground(
                primaryColorHex = playbackState.currentTrack?.paletteColorHex ?: "#00F0FF",
                isPlaying = playbackState.isPlaying,
                bassPulse = playbackState.bassPulse,
                beatDeformation = playbackState.beatDeformation,
                energyLevel = playbackState.energyLevel,
                quality = currentQuality
            )
        }

        val isAnyBackHandled = isFullPlayerVisible || isAdminDashboardOpen || isEqualizerOpen || isSettingsOpen || isImportPlaylistOpen || currentSubScreen != null
        BackHandler(enabled = isAnyBackHandled) {
            viewModel.navigateBack()
        }

        // Sub-screen Navigation Layer (Admin Dashboard, Equalizer, Settings, Artist, Album, Playlist Detail)
        when {
            isEqualizerOpen -> {
                com.example.ui.screens.settings.EqualizerScreen(
                    onOpenSystemEqualizer = { viewModel.openAudioEqualizer(context) },
                    onBack = { viewModel.closeEqualizer() },
                    showFirstTimeGuideTip = !onboardingPersistence.seenSettingTips.contains("equalizer_fx"),
                    onDismissGuideTip = { viewModel.markSettingTipSeen("equalizer_fx") }
                )
            }
            isWrappedOpen -> {
                val wrappedReport by viewModel.wrappedReport.collectAsState()
                com.example.ui.screens.analytics.WrappedScreen(
                    report = wrappedReport,
                    onShareCard = { viewModel.shareWrappedCard(context) },
                    onClose = { viewModel.closeWrapped() },
                    onTrackClick = { trackId -> viewModel.playStatTrack(trackId) },
                    onTrackDetailsClick = { trackId -> viewModel.openSongDetails(trackId) },
                    onArtistClick = { name, artistId ->
                        viewModel.closeWrapped()
                        viewModel.closeAnalytics()
                        viewModel.navigateToArtistByName(name, artistId)
                    },
                    onAlbumClick = { title, artist, albumId ->
                        viewModel.closeWrapped()
                        viewModel.closeAnalytics()
                        viewModel.navigateToAlbumByTitle(title, artist, albumId)
                    },
                    onOpenAnalytics = {
                        viewModel.closeWrapped()
                        viewModel.openAnalytics()
                    },
                    onShareSlide = { slideIdx -> viewModel.shareWrappedCard(context, slideIdx) },
                    onShareSlideCard = { slideIdx, kind -> viewModel.shareWrappedCard(context, slideIdx, kind) }
                )
            }
            isMonthlyRecapOpen -> {
                val recap by viewModel.monthlyRecapReport.collectAsState()
                com.example.ui.screens.analytics.MonthlyRecapScreen(
                    recap = recap,
                    onPreviousMonth = { viewModel.stepRecapMonth(-1) },
                    onNextMonth = { viewModel.stepRecapMonth(1) },
                    onPlayAll = { viewModel.playRecapPlaylist(shuffle = false) },
                    onShuffleAll = { viewModel.playRecapPlaylist(shuffle = true) },
                    onSaveAsPlaylist = { viewModel.saveRecapAsPlaylist() },
                    onBack = { viewModel.closeMonthlyRecap() },
                    onTrackClick = { trackId -> viewModel.playStatTrack(trackId) },
                    onArtistClick = { name, artistId ->
                        viewModel.closeMonthlyRecap()
                        viewModel.closeAnalytics()
                        viewModel.navigateToArtistByName(name, artistId)
                    },
                    onAlbumClick = { title, artist, albumId ->
                        viewModel.closeMonthlyRecap()
                        viewModel.closeAnalytics()
                        viewModel.navigateToAlbumByTitle(title, artist, albumId)
                    },
                    onShareRecap = { viewModel.shareMonthlyRecapCard(context) }
                )
            }
            isAnalyticsOpen -> {
                val analyticsReport by viewModel.analyticsReport.collectAsState()
                val analyticsRange by viewModel.analyticsRange.collectAsState()
                com.example.ui.screens.analytics.AnalyticsScreen(
                    report = analyticsReport,
                    selectedRange = analyticsRange,
                    onRangeChange = { viewModel.setAnalyticsRange(it) },
                    onOpenMonthlyRecap = { viewModel.openMonthlyRecap() },
                    onOpenWrapped = { viewModel.openWrapped() },
                    onShareReceipt = { viewModel.shareListeningReceipt(context) },
                    onClearOlderThanDays = { viewModel.clearAnalyticsOlderThanDays(it) },
                    onClearAllHistory = { viewModel.clearAllAnalytics() },
                    onBack = { viewModel.closeAnalytics() }
                )
            }
            isRecapHubOpen -> {
                val recapHubSummary by viewModel.recapHubSummary.collectAsState()
                val monthlyReport by viewModel.monthlyRecapReport.collectAsState()
                val wrappedReport by viewModel.wrappedReport.collectAsState()
                com.example.ui.screens.analytics.RecapHubScreen(
                    summary = recapHubSummary,
                    monthlyRecap = monthlyReport,
                    wrappedReport = wrappedReport,
                    onOpenMonthlyRecap = { yr, mo -> viewModel.openMonthlyRecapFor(yr, mo) },
                    onOpenWrapped = { yr -> viewModel.openWrappedFor(yr) },
                    onOpenAnalytics = { viewModel.openAnalytics() },
                    onOpenReplayMix = { viewModel.openReplayMix() },
                    onTrackClick = { trackId -> viewModel.openSongDetails(trackId) },
                    onArtistClick = { name, artistId ->
                        viewModel.closeRecapHub()
                        viewModel.navigateToArtistByName(name, artistId)
                    },
                    onAlbumClick = { title, artist, albumId ->
                        viewModel.closeRecapHub()
                        viewModel.navigateToAlbumByTitle(title, artist, albumId)
                    },
                    onBack = { viewModel.closeRecapHub() },
                    bottomContentPadding = dynamicBottomContentPadding
                )
            }
            isReplayMixOpen -> {
                val mix by viewModel.replayMixResult.collectAsState()
                val variant by viewModel.selectedReplayVariant.collectAsState()
                val refreshingMix by viewModel.isRefreshingReplayMix.collectAsState()
                com.example.ui.screens.mix.ReplayMixScreen(
                    mix = mix,
                    selectedVariant = variant,
                    isRefreshing = refreshingMix,
                    currentPlayingTrack = playbackState.currentTrack,
                    likedTrackIds = likedTrackIds,
                    onSelectVariant = { viewModel.selectReplayVariant(it) },
                    onRefresh = { viewModel.refreshReplayMix() },
                    onPlayAll = { viewModel.playReplayMix(shuffle = false) },
                    onShuffleAll = { viewModel.playReplayMix(shuffle = true) },
                    onAddMixToQueue = { viewModel.addReplayMixToQueue() },
                    onTrackClick = { tr, q -> viewModel.playTrack(tr, q) },
                    onLikeToggle = { viewModel.toggleLike(it) },
                    onTrackOptionsClick = { viewModel.openTrackOptions(it) },
                    onBack = { viewModel.closeReplayMix() }
                )
            }
            isAdminDashboardOpen -> {
                val isAdmin = com.example.viewmodel.AdminDashboardViewModel.isAccountAdmin(activeYtAccount)

                if (!isAdmin) {
                    // Block unauthorized navigation into the dashboard immediately
                    viewModel.closeAdminDashboard()
                } else {
                    val serverConfigRepo = remember { com.example.data.repository.ServerConfigRepository.getInstance(context) }
                    val adminViewModel: com.example.viewmodel.AdminDashboardViewModel = viewModel {
                        com.example.viewmodel.AdminDashboardViewModel(serverConfigRepo)
                    }
                    com.example.ui.screens.admin.AdminDashboardScreen(
                        viewModel = adminViewModel,
                        onBack = { viewModel.closeAdminDashboard() },
                        showFirstTimeGuideTip = !onboardingPersistence.seenSettingTips.contains("administration"),
                        onDismissGuideTip = { viewModel.markSettingTipSeen("administration") }
                    )
                }
            }
            isSettingsOpen -> {
                val verifiedIdentifier = activeYtAccount?.email?.takeIf { it.isNotBlank() }
                    ?: activeYtAccount?.id?.takeIf { it.isNotBlank() }
                val isAdmin = com.example.viewmodel.AdminDashboardViewModel.isAccountAdmin(activeYtAccount)
                SettingsScreen(
                    userProfile = userProfile,
                    userEmail = verifiedIdentifier,
                    isAdmin = isAdmin,
                    onBack = { viewModel.closeSettings() },
                    onEditNameClick = { viewModel.openEditNameSheet() },
                    onVisualQualityChange = { viewModel.updateVisualQuality(it) },
                    onThemeModeChange = { viewModel.updateThemeMode(it) },
                    onClearCacheClick = { viewModel.clearAppCache(context) },
                    onSignOutClick = {
                        viewModel.closeSettings()
                        viewModel.stopAndClearPlayback()
                        authViewModel.signOut()
                    },
                    onOpenAdminDashboard = {
                        if (isAdmin) {
                            viewModel.openAdminDashboard()
                        }
                    },
                    ytAccounts = ytAccounts,
                    activeYtAccount = activeYtAccount,
                    isSyncingYtLibrary = isSyncingYtLibrary,
                    onAddYouTubeAccount = { cookie, onFinished ->
                        viewModel.addYouTubeAccountFromCookie(cookie, onFinished)
                    },
                    onSwitchYouTubeAccount = { id ->
                        viewModel.switchYouTubeAccount(id)
                    },
                    onRemoveYouTubeAccount = { id ->
                        viewModel.removeYouTubeAccount(id)
                    },
                    onSyncYouTubeLibrary = {
                        viewModel.syncYouTubeMusicLibrary()
                    },
                    isSponsorBlockEnabled = playbackState.isSponsorBlockEnabled,
                    onToggleSponsorBlock = { enabled ->
                        viewModel.setSponsorBlockEnabled(enabled)
                    },
                    onOpenEqualizer = {
                        viewModel.openEqualizer()
                    },
                    onCheckForUpdates = {
                        viewModel.checkForUpdates(force = true)
                    },
                    seenSettingTips = onboardingPersistence.seenSettingTips,
                    onDismissSettingTip = { key -> viewModel.markSettingTipSeen(key) },
                    onOpenFeatureGuide = { viewModel.openFeatureGuide() },
                    onReplayOnboarding = { viewModel.replayOnboarding(includeWelcome = true) }
                )
            }
            isImportPlaylistOpen || currentSubScreen is com.example.viewmodel.SubScreenDestination.ImportPlaylistScreen -> {
                val importViewModel: com.example.viewmodel.PlaylistImportViewModel = viewModel {
                    com.example.viewmodel.PlaylistImportViewModel(viewModel.repository)
                }
                val currentUserId = (authViewModel.authState.value as? com.example.viewmodel.AuthState.SignedIn)
                    ?.account?.id?.takeIf { it.isNotBlank() }?.let { "yt_$it" } ?: ""
                com.example.ui.screens.importer.ImportPlaylistScreen(
                    viewModel = importViewModel,
                    userId = currentUserId,
                    onBack = {
                        importViewModel.cancelImport()
                        viewModel.closeImportPlaylistScreen()
                    },
                    onNavigateToPlaylist = { plId ->
                        importViewModel.reset()
                        viewModel.closeImportPlaylistScreen()
                        val pl = playlists.find { it.id == plId }
                        if (pl != null) {
                            viewModel.navigateToPlaylist(pl)
                        }
                    },
                    bottomBarHeight = dynamicBottomContentPadding
                )
            }
            currentSubScreen != null -> {
                when (val sub = currentSubScreen) {
                    is com.example.viewmodel.SubScreenDestination.ArtistScreen -> {
                        val libArtists by viewModel.libraryArtists.collectAsState()
                        val isLoadingArtist by viewModel.isLoadingArtist.collectAsState()
                        val isFollowingArtist = libArtists.any {
                            it.id == sub.artist.id || it.name.equals(sub.artist.name, ignoreCase = true)
                        }
                        ArtistScreen(
                            artist = sub.artist,
                            allTracks = viewModel.getAllTracks(),
                            allAlbums = if (homeAlbums.isNotEmpty()) homeAlbums else viewModel.albums,
                            allArtists = if (homeArtists.isNotEmpty()) homeArtists else viewModel.artists,
                            likedTrackIds = likedTrackIds,
                            currentPlayingTrack = playbackState.currentTrack,
                            onTrackClick = { track, queue -> viewModel.playTrack(track, queue) },
                            onLikeToggle = { trackId -> viewModel.toggleLike(trackId) },
                            onTrackOptionsClick = { track -> viewModel.openTrackOptions(track) },
                            onAlbumClick = { album -> viewModel.navigateToAlbum(album) },
                            onRelatedArtistClick = { artist -> viewModel.navigateToArtist(artist) },
                            onBack = { viewModel.navigateBack() },
                            isLoading = isLoadingArtist,
                            isFollowing = isFollowingArtist,
                            onFollowToggle = { viewModel.toggleFollowArtist(sub.artist) },
                            onAddToQueue = { track -> viewModel.addToQueue(track) },
                            onPlaylistClick = { playlist -> viewModel.navigateToPlaylist(playlist) }
                        )
                    }
                    is com.example.viewmodel.SubScreenDestination.AlbumScreen -> {
                        val libAlbums by viewModel.libraryAlbums.collectAsState()
                        val isAlbumSaved = libAlbums.any {
                            it.id == sub.album.id || it.title.equals(sub.album.title, ignoreCase = true)
                        }
                        AlbumScreen(
                            album = sub.album,
                            allTracks = allTracks,
                            likedTrackIds = likedTrackIds,
                            currentPlayingTrack = playbackState.currentTrack,
                            onTrackClick = { track, queue -> viewModel.playTrack(track, queue) },
                            onLikeToggle = { trackId -> viewModel.toggleLike(trackId) },
                            onTrackOptionsClick = { track -> viewModel.openTrackOptions(track) },
                            onArtistClick = { artistName -> viewModel.navigateToArtistByName(artistName, sub.album.artistId) },
                            onBack = { viewModel.navigateBack() },
                            isSaved = isAlbumSaved,
                            onSaveToggle = { viewModel.toggleSaveAlbum(sub.album) },
                            onAddAlbumToQueue = { albumTracks -> viewModel.addListToQueue(albumTracks, "album tracks") }
                        )
                    }
                    is com.example.viewmodel.SubScreenDestination.PlaylistScreen -> {
                        val isLikedSongsVirtual = sub.playlistId == "liked_songs_virtual"
                        val canonSubId = viewModel.repository.canonicalPlaylistId(sub.playlistId)
                        val playlist = if (isLikedSongsVirtual) {
                            com.example.model.Playlist(
                                id = "liked_songs_virtual",
                                name = "Liked Songs",
                                description = if (activeYtAccount != null) "Your liked songs • YouTube Music" else "Your saved liked songs",
                                artwork = likedTracks.firstOrNull()?.displayArtwork.orEmpty(),
                                trackIds = likedTracks.map { it.id },
                                trackCount = likedTracks.size,
                                sourceType = com.example.model.PlaylistSourceType.LIKED_SONGS,
                                isEditable = true,
                                isSavedInLibrary = true
                            )
                        } else {
                            selectedPlaylist?.takeIf {
                                viewModel.repository.canonicalPlaylistId(it.id) == canonSubId
                            } ?: playlists.find {
                                viewModel.repository.canonicalPlaylistId(it.id) == canonSubId
                            }
                        }
                        if (playlist != null) {
                            PlaylistDetailScreen(
                                playlist = playlist,
                                allTracks = allTracks,
                                likedTrackIds = likedTrackIds,
                                currentPlayingTrack = playbackState.currentTrack,
                                onTrackClick = { track, queue -> viewModel.playTrack(track, queue) },
                                onLikeToggle = { trackId -> viewModel.toggleLike(trackId) },
                                onTrackOptionsClick = { track -> viewModel.openTrackOptions(track) },
                                onDeletePlaylist = { id ->
                                    if (!isLikedSongsVirtual) viewModel.deletePlaylist(id)
                                },
                                onUpdatePlaylist = { id, name, desc, art ->
                                    if (!isLikedSongsVirtual) viewModel.updatePlaylist(id, name, desc, art)
                                },
                                onRemoveTrack = { track ->
                                    if (isLikedSongsVirtual) viewModel.toggleLike(track.id)
                                    else viewModel.removeTrackFromPlaylist(playlist.id, track)
                                },
                                onRemoveTrackAt = { track, index ->
                                    if (isLikedSongsVirtual) viewModel.toggleLike(track.id)
                                    else viewModel.removeTrackFromPlaylist(playlist.id, track, index)
                                },
                                onRemoveMultipleTracks = { trackIds ->
                                    if (isLikedSongsVirtual) trackIds.forEach { viewModel.toggleLike(it) }
                                    else viewModel.removeMultipleTracksFromPlaylist(playlist.id, trackIds)
                                },
                                onReorderTracks = { trackIds ->
                                    if (!isLikedSongsVirtual) viewModel.reorderPlaylistTracks(playlist.id, trackIds)
                                },
                                onPlayNext = { track -> viewModel.playNext(track) },
                                onAddToQueue = { track -> viewModel.addToQueue(track) },
                                onAddPlaylistToQueue = { plTracks -> viewModel.addListToQueue(plTracks, "playlist tracks") },
                                onAddTrackToPlaylist = { plId, track -> viewModel.addTrackToPlaylist(plId, track) },
                                onAddToLibrary = { pl -> viewModel.addPlaylistToLibrary(pl) },
                                onRemoveFromLibrary = { id -> viewModel.removePlaylistFromLibrary(id) },
                                undoRemovalState = undoRemovalState,
                                onUndoRemove = { viewModel.undoRemoveTrack() },
                                onDismissUndo = { viewModel.dismissUndo() },
                                onRefresh = {
                                    if (isLikedSongsVirtual) viewModel.syncYouTubeMusicLibrary()
                                    else viewModel.refreshPlaylist(playlist.id)
                                },
                                onArtistClick = { artist -> viewModel.navigateToArtist(artist) },
                                onAlbumClick = { album -> viewModel.navigateToAlbum(album) },
                                onSearchTracks = { q -> viewModel.searchTracksForPicker(q) },
                                onSyncToYouTube = { viewModel.syncLocalPlaylistToYouTube(playlist.id) },
                                onBack = { viewModel.navigateBack() }
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                                LoadingSkeleton(itemCount = 6)
                            }
                        }
                    }
                    is com.example.viewmodel.SubScreenDestination.ImportPlaylistScreen -> {}
                    null -> {}
                }
            }
            isBrowseOpen -> {
                val charts by viewModel.browseCharts.collectAsState()
                val moodSections by viewModel.browseMoodSections.collectAsState()
                val selectedBrowseCat by viewModel.selectedBrowseCategory.collectAsState()
                val categoryShelves by viewModel.browseCategoryShelves.collectAsState()
                val isBrowseLoading by viewModel.isLoadingBrowse.collectAsState()
                com.example.ui.screens.browse.BrowseScreen(
                    charts = charts,
                    moodSections = moodSections,
                    selectedCategory = selectedBrowseCat,
                    categoryShelves = categoryShelves,
                    isLoading = isBrowseLoading,
                    currentPlayingTrack = playbackState.currentTrack,
                    likedTrackIds = likedTrackIds,
                    onTrackClick = { track, q -> viewModel.playTrack(track, q) },
                    onLikeToggle = { viewModel.toggleLike(it) },
                    onTrackOptionsClick = { viewModel.openTrackOptions(it) },
                    onAlbumClick = { album -> viewModel.navigateToAlbum(album) },
                    onArtistClick = { artist -> viewModel.navigateToArtist(artist) },
                    onPlaylistClick = { pl -> viewModel.navigateToPlaylist(pl) },
                    onSelectCategory = { cat -> viewModel.openBrowseCategory(cat) },
                    onClearCategory = { viewModel.clearBrowseCategory() },
                    onRefresh = { viewModel.loadBrowseHome(force = true) },
                    onBack = { viewModel.closeBrowse() }
                )
            }
            else -> {
                // Primary Tab Content
                when (currentTab) {
                    MainTab.HOME -> {
                        val greetingText by viewModel.greetingText.collectAsState()
                        HomeScreen(
                            userName = userProfile.name,
                            visualQuality = currentQuality,
                            tracks = homeTracks,
                            artists = homeArtists,
                            albums = homeAlbums,
                            quickMixes = viewModel.quickMixes,
                            selectedQuickMix = selectedQuickMix,
                            likedTrackIds = likedTrackIds,
                            recentlyPlayed = recentlyPlayed,
                            currentPlayingTrack = playbackState.currentTrack,
                            isPlaying = playbackState.isPlaying,
                            onTrackClick = { track, queue -> viewModel.playTrack(track, queue) },
                            onLikeToggle = { trackId -> viewModel.toggleLike(trackId) },
                            onTrackOptionsClick = { track -> viewModel.openTrackOptions(track) },
                            onArtistClick = { artist -> viewModel.navigateToArtist(artist) },
                            onAlbumClick = { album -> viewModel.navigateToAlbum(album) },
                            onEditNameClick = { viewModel.openEditNameSheet() },
                            onQuickMixToggle = { mixId -> viewModel.toggleQuickMix(mixId) },
                            onCycleVisualQuality = {
                                val qualities = VisualQuality.entries
                                val nextIndex = (currentQuality.ordinal + 1) % qualities.size
                                viewModel.updateVisualQuality(qualities[nextIndex])
                            },
                            onOpenSettingsClick = { viewModel.openSettings() },
                            onNavigateToLibrary = { viewModel.selectTab(MainTab.LIBRARY) },
                            onOpenLikedSongs = { viewModel.openLikedSongs() },
                            onOpenBrowse = { viewModel.openBrowse() },
                            greetingText = greetingText,
                            bottomContentPadding = dynamicBottomContentPadding
                        )
                    }
                    MainTab.SEARCH -> {
                        val searchResults by viewModel.searchResults.collectAsState()
                        val unifiedResult by viewModel.unifiedSearchResult.collectAsState()
                        val searchSuggestions by viewModel.searchSuggestions.collectAsState()
                        val searchSort by viewModel.selectedSearchSort.collectAsState()
                        val searchError by viewModel.searchErrorMessage.collectAsState()
                        val isSearching by viewModel.isSearching.collectAsState()
                        val isLoadingMoreSearch by viewModel.isLoadingMoreSearch.collectAsState()
                        val recentSearchItems by viewModel.recentSearchItems.collectAsState()
                        SearchScreen(
                            query = searchQuery,
                            onQueryChange = { viewModel.onSearchQueryChanged(it) },
                            selectedFilter = searchFilter,
                            onFilterChange = { viewModel.setSearchFilter(it) },
                            recentSearches = recentSearches,
                            recentSearchItems = recentSearchItems,
                            onSelectRecentSearch = { viewModel.onSearchQueryChanged(it) },
                            onSelectRecentSearchItem = { viewModel.selectRecentSearchItem(it) },
                            onSearchSubmit = { submitted -> viewModel.addRecentSearch(submitted, searchFilter) },
                            onRemoveRecentSearch = { viewModel.removeRecentSearch(it) },
                            onClearRecentSearches = { viewModel.clearRecentSearches() },
                            allTracks = allTracks,
                            allArtists = viewModel.artists,
                            allAlbums = viewModel.albums,
                            likedTrackIds = likedTrackIds,
                            currentPlayingTrack = playbackState.currentTrack,
                            searchResults = if (unifiedResult.tracks.isNotEmpty()) unifiedResult.tracks else searchResults,
                            isSearching = isSearching,
                            searchArtists = unifiedResult.artists,
                            searchAlbums = unifiedResult.albums,
                            searchPlaylists = unifiedResult.playlists,
                            hasMoreResults = !unifiedResult.continuationToken.isNullOrBlank(),
                            isLoadingMore = isLoadingMoreSearch,
                            onLoadMore = { viewModel.loadMoreSearchResults() },
                            directMatchLabel = unifiedResult.directMatchLabel,
                            onOpenBrowse = { viewModel.openBrowse() },
                            bottomContentPadding = dynamicBottomContentPadding,
                            onPlaylistClick = { playlist ->
                                viewModel.addRecentSearch(playlist.name, "Playlists")
                                viewModel.navigateToPlaylist(playlist)
                            },
                            selectedSort = searchSort.label,
                            onSortChange = { viewModel.setSearchSort(it) },
                            suggestions = searchSuggestions,
                            errorMessage = searchError,
                            onRetry = { viewModel.retrySearch() },
                            onTrackClick = { track, queue ->
                                viewModel.addRecentSearch(track.title, "Songs")
                                viewModel.playTrack(track, queue)
                            },
                            onLikeToggle = { trackId -> viewModel.toggleLike(trackId) },
                            onTrackOptionsClick = { track -> viewModel.openTrackOptions(track) },
                            onArtistClick = { artist ->
                                viewModel.addRecentSearch(artist.name, "Artists")
                                viewModel.navigateToArtist(artist)
                            },
                            onAlbumClick = { album ->
                                viewModel.addRecentSearch(album.title, "Albums")
                                viewModel.navigateToAlbum(album)
                            }
                        )
                    }
                    MainTab.LIBRARY -> {
                        LibraryScreen(
                            likedTrackIds = likedTrackIds,
                            likedTracksOrdered = likedTracks,
                            preferredCategory = preferredLibraryTab,
                            isSyncingLibrary = isSyncingYtLibrary,
                            syncErrorMessage = librarySyncError,
                            isYtAuthenticated = activeYtAccount != null,
                            onRefreshLibrarySync = { viewModel.syncYouTubeMusicLibrary() },
                            allTracks = allTracks,
                            playlists = playlists,
                            albums = if (libraryAlbums.isNotEmpty()) libraryAlbums else homeAlbums,
                            artists = if (libraryArtists.isNotEmpty()) libraryArtists else homeArtists,
                            recentlyPlayed = recentlyPlayed,
                            currentPlayingTrack = playbackState.currentTrack,
                            onTrackClick = { track, queue -> viewModel.playTrack(track, queue) },
                            onLikeToggle = { trackId -> viewModel.toggleLike(trackId) },
                            onTrackOptionsClick = { track -> viewModel.openTrackOptions(track) },
                            onArtistClick = { artist -> viewModel.navigateToArtist(artist) },
                            onAlbumClick = { album -> viewModel.navigateToAlbum(album) },
                            onPlaylistClick = { playlist -> viewModel.navigateToPlaylist(playlist) },
                            onCreatePlaylistClick = { viewModel.openCreatePlaylistSheet() },
                            onImportPlaylistClick = { viewModel.openImportPlaylistScreen() },
                            onDeletePlaylist = { id -> viewModel.deletePlaylist(id) },
                            onSignOut = {
                                viewModel.stopAndClearPlayback()
                                authViewModel.signOut()
                            },
                            onOpenSettingsClick = { viewModel.openSettings() },
                            onOpenSearchClick = { viewModel.selectTab(com.example.viewmodel.MainTab.SEARCH) },
                            onOpenLikedSongs = { viewModel.openLikedSongsPlaylist() },
                            onOpenRecapHub = { viewModel.openRecapHub() },
                            bottomContentPadding = dynamicBottomContentPadding
                        )
                    }
                    MainTab.TOGETHER -> {
                        TogetherScreen(
                            activeRoom = activeRoom,
                            publicRooms = publicRooms,
                            isRefreshingPublicRooms = isRefreshingPublicRooms,
                            currentTrack = playbackState.currentTrack,
                            queue = playbackState.queue,
                            userName = userProfile.name,
                            isPlaying = playbackState.isPlaying,
                            playbackPositionMs = playbackState.currentPositionMs,
                            durationMs = playbackState.durationMs,
                            isHost = viewModel.isRoomHost(),
                            availableTracks = allTracks,
                            joinErrorMessage = joinErrorMessage,
                            isValidatingRoomCode = isValidatingRoomCode,
                            onLookupRoomCode = { viewModel.lookupRoomByCode(it) },
                            onClearJoinError = { viewModel.clearJoinError() },
                            onCreateRoomClick = { viewModel.openCreateRoomSheet() },
                            onJoinRoomClick = { viewModel.openJoinRoomSheet() },
                            onRefreshPublicRooms = { viewModel.refreshPublicRooms() },
                            onJoinDirect = { viewModel.joinRoom(it) },
                            onLeaveRoom = { viewModel.leaveRoom() },
                            onEndRoom = { viewModel.endRoom() },
                            onStartListening = { viewModel.openFullPlayer() },
                            onTogglePlayPause = { viewModel.togglePlayPause() },
                            onNextTrack = { viewModel.nextInRoomOrLocal() },
                            onSeekTo = { viewModel.seekTo(it) },
                            onAddToRoomQueue = { viewModel.addTrackToRoomQueue(it) },
                            onRemoveFromRoomQueue = { viewModel.removeTrackFromRoomQueue(it) },
                            onReorderRoomQueue = { from, to -> viewModel.reorderRoomQueue(from, to) },
                            onSendChatMessage = { text, sharePlaying -> viewModel.sendChatMessage(text, sharePlaying) },
                            onSendReaction = { viewModel.sendReaction(it) },
                            onSelectTrack = { track, opId -> viewModel.selectTrackInRoom(track, opId) },
                            onTransferHost = { viewModel.transferRoomHost(it) },
                            onKickParticipant = { viewModel.kickRoomParticipant(it) },
                            onToggleRoomLock = { viewModel.toggleRoomLock() },
                            onToggleChatMute = { viewModel.toggleChatMute() },
                            onDeleteChatMessage = { viewModel.deleteRoomChatMessage(it) },
                            onSubmitSongRequest = { viewModel.submitSongRequest(it) },
                            onReviewSongRequest = { id, approved -> viewModel.reviewSongRequest(id, approved) },
                            onSetPlaybackModes = { mode, shuffle -> viewModel.setRoomPlaybackModes(mode, shuffle) },
                            onImportPlaylistClick = { viewModel.openImportPlaylistScreen() },
                            onSearchTracks = { query -> viewModel.searchTracksForPicker(query) },
                            bottomContentPadding = dynamicBottomContentPadding
                        )
                    }
                }
            }
        }

        // Floating Bottom Stack: TogetherMiniSessionBar + MiniPlayer + GlassTabBar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { size -> floatingOverlayHeightPx = size.height },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Persistent Together Mini Session Bar (when in active room but on another tab)
            AnimatedVisibility(
                visible = showFloatingTogetherBanner && activeRoom != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                activeRoom?.let { room ->
                    TogetherMiniSessionBar(
                        room = room,
                        onReturnToRoom = { viewModel.selectTab(MainTab.TOGETHER) },
                        onLeaveRoom = { viewModel.leaveRoom() }
                    )
                }
            }

            // Floating MiniPlayer (Section 20)
            if (showFloatingMiniPlayer) {
                MiniPlayer(
                    currentTrack = playbackState.currentTrack!!,
                    isPlaying = playbackState.isPlaying,
                    currentPositionMs = playbackState.currentPositionMs,
                    durationMs = playbackState.durationMs,
                    playerStatus = playbackState.status,
                    onExpandFullPlayer = { viewModel.openFullPlayer() },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onNext = { viewModel.next() },
                    onArtistClick = { artistName -> viewModel.navigateToArtistByName(artistName) }
                )
            }

            // Glass Tab Bar (Section 12)
            if (!isFullPlayerVisible && !isSettingsOpen && !isEqualizerOpen && !isAdminDashboardOpen) {
                GlassTabBar(
                    selectedTab = currentTab,
                    onTabSelected = { viewModel.selectTab(it) }
                )
            }
        }

        // Full Screen Cinematic Player (Section 19)
        AnimatedVisibility(
            visible = isFullPlayerVisible && playbackState.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
        ) {
            playbackState.currentTrack?.let { track ->
                FullPlayerScreen(
                    track = track,
                    isPlaying = playbackState.isPlaying,
                    playerStatus = playbackState.status,
                    errorMessage = playbackState.errorMessage,
                    currentPositionMs = playbackState.currentPositionMs,
                    durationMs = playbackState.durationMs,
                    isShuffle = playbackState.isShuffle,
                    isRepeat = playbackState.isRepeat,
                    repeatMode = playbackState.repeatMode,
                    isLiked = likedTrackIds.contains(track.id),
                    bassPulse = playbackState.bassPulse,
                    beatDeformation = playbackState.beatDeformation,
                    energyLevel = playbackState.energyLevel,
                    visualQuality = currentQuality,
                    isLyricsMode = isLyricsMode,
                    onToggleLyricsMode = { viewModel.toggleLyricsMode() },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onRetry = { viewModel.retryCurrentTrack() },
                    onSeekTo = { pos -> viewModel.seekTo(pos) },
                    onNext = { viewModel.next() },
                    onPrevious = { viewModel.previous() },
                    onToggleShuffle = { viewModel.toggleShuffle() },
                    onToggleRepeat = { viewModel.toggleRepeat() },
                    onToggleLike = { viewModel.toggleLike(track.id) },
                    onOpenQueue = { viewModel.openQueueSheet() },
                    onOpenTrackOptions = { viewModel.openTrackOptions(track) },
                    onClose = { viewModel.closeFullPlayer() },
                    onArtistClick = { artistName -> viewModel.navigateToArtistByName(artistName) },
                    albumArtworkProvider = { albumId -> viewModel.getAlbumArtwork(albumId) },
                    playbackSpeed = playbackState.playbackSpeed,
                    sleepTimerRemainingSeconds = playbackState.sleepTimerRemainingSeconds,
                    isSleepTimerEndOfSong = playbackState.sleepTimerEndOfSong,
                    onOpenEqualizer = { viewModel.openEqualizer() },
                    onOpenSleepTimer = { showSleepTimerSheet = true },
                    onOpenPlaybackSpeed = { showSpeedSheet = true },
                    onOpenAudioOutput = { showOutputSheet = true },
                    onUpdateLyrics = { tid, lines -> viewModel.updateActiveTrackLyrics(tid, lines) }
                )
            }
        }

        // --- Bottom Sheets & Modals ---

        // Edit Name Bottom Sheet (Section 9)
        if (isEditingNameVisible) {
            val greetingPrefs by viewModel.greetingPreferences.collectAsState()
            EditNameBottomSheet(
                currentName = greetingPrefs.displayName,
                currentGreeting = greetingPrefs.customGreeting,
                isCustomGreeting = greetingPrefs.isCustomGreetingMode,
                onSaveName = { newName -> viewModel.updateUserName(newName) },
                onSaveCustomGreeting = { customGreeting -> viewModel.updateCustomGreeting(customGreeting) },
                onRestoreDefault = { viewModel.resetGreetingToDefault() },
                onDismiss = { viewModel.closeEditNameSheet() }
            )
        }

        // Queue Bottom Sheet (Section 21)
        if (isQueueVisible) {
            QueueBottomSheet(
                currentTrack = playbackState.currentTrack,
                currentTrackIndex = playbackState.currentTrackIndex,
                queue = playbackState.queue,
                isPlaying = playbackState.isPlaying,
                isShuffle = playbackState.isShuffle,
                onToggleShuffle = { viewModel.toggleShuffle() },
                onSaveQueueAsPlaylist = { showSaveQueuePlaylistDialog = true },
                onSelectTrack = { track ->
                    viewModel.playTrack(track, playbackState.queue)
                    viewModel.closeQueueSheet()
                },
                onSelectTrackIndex = { index, _ ->
                    viewModel.playTrackAtIndex(index)
                    viewModel.closeQueueSheet()
                },
                onRemoveFromQueue = { index -> viewModel.removeFromQueue(index) },
                onReorderQueue = { from, to -> viewModel.reorderQueue(from, to) },
                onClearQueue = { viewModel.clearQueue() },
                onDismiss = { viewModel.closeQueueSheet() }
            )
        }

        if (showSleepTimerSheet) {
            com.example.ui.components.SleepTimerBottomSheet(
                remainingSeconds = playbackState.sleepTimerRemainingSeconds,
                isEndOfSong = playbackState.sleepTimerEndOfSong,
                onSelectMinutes = { mins -> viewModel.setSleepTimer(mins) },
                onSelectEndOfSong = { viewModel.setSleepTimerEndOfSong() },
                onCancelTimer = { viewModel.cancelSleepTimer() },
                onDismiss = { showSleepTimerSheet = false }
            )
        }

        if (showSpeedSheet) {
            com.example.ui.components.PlaybackSpeedBottomSheet(
                currentSpeed = playbackState.playbackSpeed,
                onSpeedChange = { speed -> viewModel.setPlaybackSpeed(speed) },
                onDismiss = { showSpeedSheet = false }
            )
        }

        if (showOutputSheet) {
            val fxMgr = remember { com.example.service.audio.AudioEffectsManager.getInstance(context) }
            val devices by fxMgr.outputDevices.collectAsState()
            val volFrac by fxMgr.musicVolumeFraction.collectAsState()
            val routeStatus by fxMgr.routeStatusMessage.collectAsState()
            LaunchedEffect(showOutputSheet) {
                viewModel.refreshAudioOutputDevices(context)
            }
            com.example.ui.components.AudioOutputBottomSheet(
                devices = devices,
                volumeFraction = volFrac,
                onVolumeChange = { fxMgr.setMusicStreamVolumeFraction(it) },
                onOpenEqualizer = { viewModel.openEqualizer() },
                onDismiss = { showOutputSheet = false },
                onSelectDevice = { dev -> viewModel.selectAudioOutputDevice(context, dev) },
                routeStatusMessage = routeStatus,
                onOpenSystemOutputPicker = { viewModel.openSystemMediaOutputPicker(context) }
            )
        }

        if (showSaveQueuePlaylistDialog) {
            com.example.ui.components.SaveQueueAsPlaylistDialog(
                trackCount = playbackState.queue.size,
                onConfirmSave = { name -> viewModel.saveQueueAsPlaylist(name) },
                onDismiss = { showSaveQueuePlaylistDialog = false }
            )
        }

        if (activeSongDetails != null) {
            com.example.ui.components.SongDetailsDialog(
                track = activeSongDetails!!,
                onDismiss = { viewModel.closeSongDetails() }
            )
        }

        // Track Options Bottom Sheet
        if (activeTrackOptions != null) {
            val track = activeTrackOptions!!
            TrackOptionsBottomSheet(
                track = track,
                isLiked = likedTrackIds.contains(track.id),
                onLikeToggle = { viewModel.toggleLike(track.id) },
                onPlayNext = { viewModel.playNext(track) },
                onAddToQueue = { viewModel.addToQueue(track) },
                onAddToPlaylist = {
                    viewModel.openAddToPlaylist(track)
                },
                onGoToArtist = {
                    val artist = viewModel.artists.find { it.id == track.artistId || it.name == track.artist }
                        ?: com.example.model.Artist(
                            id = track.artistId.ifBlank { "art_${track.artist.lowercase().replace(" ", "_")}" },
                            name = track.artist,
                            artwork = track.artwork
                        )
                    viewModel.navigateToArtist(artist)
                },
                onGoToAlbum = {
                    val album = viewModel.albums.find { it.id == track.albumId || it.title == track.album }
                        ?: com.example.model.Album(
                            id = track.albumId.ifBlank { "alb_${track.album.lowercase().replace(" ", "_")}" },
                            title = track.album,
                            artist = track.artist,
                            artwork = track.artwork
                        )
                    viewModel.navigateToAlbum(album)
                },
                onDismiss = { viewModel.closeTrackOptions() }
            )
        }

        // Add to Playlist Bottom Sheet (Spotify-style)
        if (addToPlaylistTrack != null) {
            val track = addToPlaylistTrack!!
            AddToPlaylistBottomSheet(
                track = track,
                playlists = playlists.filter { it.isEditable && it.sourceType != com.example.model.PlaylistSourceType.LIKED_SONGS },
                onSelectPlaylist = { playlistId ->
                    viewModel.addTrackToPlaylist(playlistId, track)
                },
                onCreateNewPlaylist = { name, desc, privacy ->
                    viewModel.createPlaylistAndAddTrack(name, desc, track, privacyStatus = privacy)
                },
                onDismiss = { viewModel.closeAddToPlaylist() }
            )
        }

        // Create Playlist Bottom Sheet (Section 18)
        if (isCreatePlaylistVisible) {
            CreatePlaylistBottomSheet(
                onCreatePlaylist = { name, desc, privacy ->
                    viewModel.createPlaylist(name, desc, privacyStatus = privacy)
                },
                onDismiss = { viewModel.closeCreatePlaylistSheet() }
            )
        }

        // Create Room Bottom Sheet (Section 24)
        if (isCreateRoomVisible) {
            CreateRoomBottomSheet(
                defaultHostName = userProfile.name,
                onCreateRoom = { name, isPublic ->
                    viewModel.createRoom(name, isPublic)
                },
                onCreateAdvancedRoom = { name, desc, isPublic, maxParticipants ->
                    viewModel.createRoomAdvanced(
                        name = name,
                        description = desc,
                        visibility = if (isPublic) "PUBLIC" else "PRIVATE",
                        maxParticipants = maxParticipants
                    )
                },
                onDismiss = { viewModel.closeCreateRoomSheet() }
            )
        }

        // Join Room Bottom Sheet (Room Code Only)
        if (isJoinRoomVisible) {
            JoinRoomBottomSheet(
                errorMessage = joinErrorMessage,
                isValidating = isValidatingRoomCode,
                onJoinRoom = { code ->
                    viewModel.lookupRoomByCode(code)
                },
                onDismiss = { viewModel.closeJoinRoomSheet() }
            )
        }

        // Validated Room Preview Confirmation Dialog (after backend room code lookup)
        val pendingInvite by viewModel.pendingRoomInvite.collectAsState()
        pendingInvite?.let { invite ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { viewModel.dismissPendingRoomInvite() },
                containerColor = Color(0xFF1A1A1A),
                titleContentColor = Color(0xFFF5F5F5),
                textContentColor = Color(0xFFD0D0D0),
                title = {
                    Text(
                        text = invite.preview?.name ?: "Room ${invite.code}",
                        style = FlinsTheme.typography.title
                    )
                },
                text = {
                    Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Room Code: ${invite.code}",
                            style = FlinsTheme.typography.label,
                            color = Color(0xFFE0E0E0)
                        )
                        when {
                            invite.isLoading -> {
                                Text("Validating room code...", style = FlinsTheme.typography.bodyMedium)
                            }
                            !invite.errorMessage.isNullOrBlank() -> {
                                Text(
                                    text = invite.errorMessage,
                                    style = FlinsTheme.typography.bodyMedium,
                                    color = Color(0xFFE57373)
                                )
                            }
                            invite.preview != null -> {
                                val p = invite.preview
                                if (p.hostName.isNotBlank()) {
                                    Text(
                                        text = "Host: ${p.hostName} • ${p.participantCount}/${p.maxParticipants} listeners",
                                        style = FlinsTheme.typography.bodyMedium
                                    )
                                }
                                if (!p.currentTrackTitle.isNullOrBlank()) {
                                    Text(
                                        text = "Playing: ${p.currentTrackTitle}${p.currentTrackArtist?.let { " — $it" } ?: ""}",
                                        style = FlinsTheme.typography.metadata,
                                        color = Color(0xFFBDBDBD)
                                    )
                                }
                                if (!invite.replacingActiveRoomName.isNullOrBlank()) {
                                    Text(
                                        text = "Notice: Joining leaves your current room (${invite.replacingActiveRoomName}).",
                                        style = FlinsTheme.typography.metadata,
                                        color = Color(0xFFFFB74D)
                                    )
                                }
                                Text(
                                    text = "Joining syncs you with the host without interrupting their playback.",
                                    style = FlinsTheme.typography.metadata,
                                    color = Color(0xFF9E9E9E)
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    if (!invite.isLoading && invite.errorMessage.isNullOrBlank()) {
                        androidx.compose.material3.TextButton(
                            onClick = { viewModel.confirmPendingRoomInvite() }
                        ) {
                            Text("Join Room", color = Color(0xFFF5F5F5))
                        }
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { viewModel.dismissPendingRoomInvite() }
                    ) {
                        Text(
                            text = if (invite.errorMessage.isNullOrBlank()) "Cancel" else "Close",
                            color = Color(0xFFBDBDBD)
                        )
                    }
                }
            )
        }

        // In-App Update Feedback Listener
        val updateMgr = viewModel.appUpdateManager
        if (updateMgr != null) {

            LaunchedEffect(updateMgr) {
                updateMgr.updateStatus.collect { status ->
                    if (status is com.example.service.update.UpdateStatus.UpToDate) {
                        viewModel.showUserMessage("Anyfy is up to date (v${status.versionName})")
                    }
                }
            }
        }

        // Settings Feature & Reference Guide Sheet
        if (isFeatureGuideOpen) {
            com.example.ui.components.FeatureGuideSheet(
                chapters = viewModel.getOnboardingChapters(),
                settingsTopics = viewModel.getSettingsGuideTopics(),
                completedChapterIds = onboardingPersistence.completedChapters,
                onStartChapter = { chapterIndex -> viewModel.startOnboardingChapter(chapterIndex) },
                onReplayFullTour = { viewModel.replayOnboarding(includeWelcome = true) },
                onDismiss = { viewModel.closeFeatureGuide() }
            )
        }

        // First-Launch Welcome Animation & 8-Chapter Feature Tour (Non-blocking over playback)
        if (isOnboardingWelcomeVisible) {
            com.example.ui.components.OnboardingWelcomeOverlay(
                onStartTour = { viewModel.startOnboardingTourFromWelcome() },
                onSkip = { viewModel.skipOnboardingWelcome() }
            )
        } else if (isOnboardingTourVisible) {
            com.example.ui.components.OnboardingTourOverlay(
                chapters = viewModel.getOnboardingChapters(),
                currentIndex = onboardingChapterIndex,
                onPrevious = { viewModel.previousOnboardingChapter() },
                onNext = { viewModel.nextOnboardingChapter() },
                onSkip = { viewModel.skipOnboardingTour() },
                onFinish = { viewModel.finishOnboardingTour() }
            )
        }

        // Floating User Feedback Toast/Banner (Section 21)
        AnimatedVisibility(
            visible = userMessage != null,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 16.dp)
                .zIndex(100f)
        ) {
            userMessage?.let { msg ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(FlinsTheme.radii.pill))
                        .background(Color(0xF0181818))
                        .border(
                            1.dp,
                            Brush.horizontalGradient(listOf(Color(0xFFBDBDBD), Color(0xFF454545))),
                            RoundedCornerShape(FlinsTheme.radii.pill)
                        )
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = msg,
                        style = FlinsTheme.typography.label,
                        color = FlinsTheme.colors.textPrimary
                    )
                }
            }
        }
    }
}
