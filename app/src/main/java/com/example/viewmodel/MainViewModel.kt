package com.example.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.UserEntity
import com.example.data.repository.MusicRepository
import com.example.data.repository.PersistentSearchHistoryRepository
import com.example.data.repository.SearchCache
import com.example.data.repository.SearchHistoryRepository
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.QuickMix
import com.example.model.Room
import com.example.model.SearchCategory
import com.example.model.SearchSortOrder
import com.example.model.Track
import com.example.model.UnifiedSearchResult
import com.example.model.VisualQuality
import com.example.service.PlaybackService
import com.example.service.PlaybackUiState
import com.example.service.integrations.InMemoryRealtimeService
import com.example.service.integrations.RealtimeRoomService
import com.example.service.search.MusicSearchEngine
import com.example.data.repository.PersistentUserPreferencesRepository
import com.example.data.repository.UserGreetingPreferences
import com.example.data.repository.UserPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class MainTab {
    HOME,
    SEARCH,
    LIBRARY,
    TOGETHER
}

data class RemovedTrackInfo(
    val playlistId: String,
    val track: Track,
    val position: Int
)

sealed interface SubScreenDestination {
    data class ArtistScreen(val artist: Artist) : SubScreenDestination
    data class AlbumScreen(val album: Album) : SubScreenDestination
    data class PlaylistScreen(val playlistId: String) : SubScreenDestination
    object ImportPlaylistScreen : SubScreenDestination
}

class MainViewModel(
    val repository: MusicRepository,
    private val playbackService: PlaybackService = PlaybackService(),
    private val realtimeService: RealtimeRoomService = InMemoryRealtimeService(),
    private val searchHistoryRepository: SearchHistoryRepository = PersistentSearchHistoryRepository(dao = repository.dao),
    private val searchEngine: MusicSearchEngine = MusicSearchEngine(repository),
    private val searchCache: SearchCache = SearchCache(),
    val userPreferencesRepository: UserPreferencesRepository = PersistentUserPreferencesRepository(),
    val appUpdateManager: com.example.service.update.AppUpdateManager? = null,
    private val invitePreviewFetcher: suspend (String, List<String>) -> Result<com.example.service.integrations.RoomInvitePreview> = { code, urls ->
        com.example.service.integrations.TogetherInviteLinks.fetchRoomPreview(code, urls)
    },
    private val onboardingPreferences: com.example.service.onboarding.OnboardingPreferences? =
        com.example.FlinsApplication.instance?.let { com.example.service.onboarding.OnboardingPreferences.getInstance(it) }
) : ViewModel() {

    // First-Time Onboarding, Interactive Tour & Settings Feature Guide
    private val _onboardingStateFallback = MutableStateFlow(com.example.service.onboarding.OnboardingPersistenceState())
    val onboardingPersistenceState: StateFlow<com.example.service.onboarding.OnboardingPersistenceState> =
        onboardingPreferences?.state ?: _onboardingStateFallback.asStateFlow()

    private val _isOnboardingWelcomeVisible = MutableStateFlow(false)
    val isOnboardingWelcomeVisible: StateFlow<Boolean> = _isOnboardingWelcomeVisible.asStateFlow()

    private val _isOnboardingTourVisible = MutableStateFlow(false)
    val isOnboardingTourVisible: StateFlow<Boolean> = _isOnboardingTourVisible.asStateFlow()

    private val _onboardingChapterIndex = MutableStateFlow(0)
    val onboardingChapterIndex: StateFlow<Int> = _onboardingChapterIndex.asStateFlow()

    private val _isFeatureGuideOpen = MutableStateFlow(false)
    val isFeatureGuideOpen: StateFlow<Boolean> = _isFeatureGuideOpen.asStateFlow()

    private var hasEvaluatedInitialOnboarding = false

    fun getOnboardingChapters(): List<com.example.service.onboarding.OnboardingChapter> {
        val isAdmin = AdminDashboardViewModel.isAccountAdmin(_activeYtAccount.value)
        return com.example.service.onboarding.OnboardingCatalog.buildChapters(isAdmin = isAdmin)
    }

    fun getSettingsGuideTopics(): List<com.example.service.onboarding.SettingGuideTopic> {
        val isAdmin = AdminDashboardViewModel.isAccountAdmin(_activeYtAccount.value)
        return com.example.service.onboarding.OnboardingCatalog.buildSettingsTopics(isAdmin = isAdmin)
    }

    fun evaluateOnboardingOnFirstEnter(currentVersionCode: Int = com.example.BuildConfig.VERSION_CODE) {
        if (hasEvaluatedInitialOnboarding) return
        hasEvaluatedInitialOnboarding = true
        val prefs = onboardingPreferences ?: return
        val shouldShowWelcome = prefs.resolveFirstLaunchAndUpgrade(currentVersionCode)
        if (shouldShowWelcome) {
            _isOnboardingWelcomeVisible.value = true
        }
    }

    fun startOnboardingTourFromWelcome() {
        onboardingPreferences?.markWelcomeSeen()
        _isOnboardingWelcomeVisible.value = false
        _onboardingChapterIndex.value = 0
        _isOnboardingTourVisible.value = true
        syncTabForChapter(0)
    }

    fun skipOnboardingWelcome() {
        onboardingPreferences?.markOnboardingCompleted(markAllChapters = false)
        _isOnboardingWelcomeVisible.value = false
        _isOnboardingTourVisible.value = false
    }

    fun nextOnboardingChapter() {
        val chapters = getOnboardingChapters()
        val idx = _onboardingChapterIndex.value
        chapters.getOrNull(idx)?.let { onboardingPreferences?.markChapterCompleted(it.id) }
        if (idx + 1 < chapters.size) {
            val nextIdx = idx + 1
            _onboardingChapterIndex.value = nextIdx
            syncTabForChapter(nextIdx)
        } else {
            finishOnboardingTour()
        }
    }

    fun previousOnboardingChapter() {
        val prevIdx = (_onboardingChapterIndex.value - 1).coerceAtLeast(0)
        _onboardingChapterIndex.value = prevIdx
        syncTabForChapter(prevIdx)
    }

    fun skipOnboardingTour() {
        onboardingPreferences?.markOnboardingCompleted(markAllChapters = false)
        _isOnboardingTourVisible.value = false
        _isOnboardingWelcomeVisible.value = false
    }

    fun finishOnboardingTour() {
        val chapters = getOnboardingChapters()
        onboardingPreferences?.markOnboardingCompleted(
            markAllChapters = true,
            allChapterIds = chapters.map { it.id }
        )
        _isOnboardingTourVisible.value = false
        _isOnboardingWelcomeVisible.value = false
    }

    fun startOnboardingChapter(index: Int) {
        val chapters = getOnboardingChapters()
        val safeIdx = index.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
        _isSettingsOpen.value = false
        _isEqualizerOpen.value = false
        _isAdminDashboardOpen.value = false
        _isOnboardingWelcomeVisible.value = false
        _onboardingChapterIndex.value = safeIdx
        _isOnboardingTourVisible.value = true
        syncTabForChapter(safeIdx)
    }

    fun replayOnboarding(includeWelcome: Boolean = true) {
        _isFeatureGuideOpen.value = false
        _isSettingsOpen.value = false
        _isEqualizerOpen.value = false
        _isAdminDashboardOpen.value = false
        _onboardingChapterIndex.value = 0
        if (includeWelcome) {
            _isOnboardingTourVisible.value = false
            _isOnboardingWelcomeVisible.value = true
        } else {
            _isOnboardingWelcomeVisible.value = false
            _isOnboardingTourVisible.value = true
            syncTabForChapter(0)
        }
    }

    fun openFeatureGuide() {
        _isFeatureGuideOpen.value = true
    }

    fun closeFeatureGuide() {
        _isFeatureGuideOpen.value = false
    }

    fun markSettingTipSeen(settingKey: String) {
        onboardingPreferences?.markSettingTipSeen(settingKey)
    }

    private fun syncTabForChapter(index: Int) {
        val chapter = getOnboardingChapters().getOrNull(index) ?: return
        chapter.targetTab?.let { target ->
            if (_currentTab.value != target) {
                _currentTab.value = target
            }
        }
    }

    // Splash animation completion flag
    private val _isSplashCompleted = MutableStateFlow(false)
    val isSplashCompleted: StateFlow<Boolean> = _isSplashCompleted.asStateFlow()

    // Tab Navigation
    private val _currentTab = MutableStateFlow(MainTab.HOME)
    val currentTab: StateFlow<MainTab> = _currentTab.asStateFlow()

    // Sub-Screen Navigation Stack
    private val _subScreenStack = MutableStateFlow<List<SubScreenDestination>>(emptyList())
    val subScreenStack: StateFlow<List<SubScreenDestination>> = _subScreenStack.asStateFlow()
    val currentSubScreen: StateFlow<SubScreenDestination?> = _subScreenStack.map { it.lastOrNull() }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    private val _selectedArtist = MutableStateFlow<Artist?>(null)
    val selectedArtist: StateFlow<Artist?> = _selectedArtist.asStateFlow()

    private val _isLoadingArtist = MutableStateFlow(false)
    val isLoadingArtist: StateFlow<Boolean> = _isLoadingArtist.asStateFlow()
    private var artistLoadJob: kotlinx.coroutines.Job? = null

    private val _selectedAlbum = MutableStateFlow<Album?>(null)
    val selectedAlbum: StateFlow<Album?> = _selectedAlbum.asStateFlow()

    private val _selectedPlaylistId = MutableStateFlow<String?>(null)
    private val _selectedPlaylistOverride = MutableStateFlow<Playlist?>(null)
    val selectedPlaylist: StateFlow<Playlist?> = combine(
        _selectedPlaylistId,
        repository.playlists.onStart { emit(emptyList()) },
        _selectedPlaylistOverride
    ) { id, list, override ->
        if (id == null) null
        else {
            val canon = repository.canonicalPlaylistId(id)
            val fromList = list.find { it.id == id || repository.canonicalPlaylistId(it.id) == canon }
            val dynamic = repository.getDynamicPlaylist(id) ?: repository.getDynamicPlaylist(canon)
            val matchingOverride = override?.takeIf {
                it.id == id || repository.canonicalPlaylistId(it.id) == canon
            }
            when {
                fromList != null -> {
                    val mergedTracks = fromList.trackIds.ifEmpty {
                        dynamic?.trackIds ?: matchingOverride?.trackIds.orEmpty()
                    }
                    fromList.copy(
                        name = com.example.service.integrations.ytmusic.YtPlaylist.pickBestTitle(
                            dynamic?.name,
                            matchingOverride?.name,
                            fromList.name
                        ),
                        trackIds = mergedTracks,
                        trackCount = maxOf(fromList.trackCount, mergedTracks.size, dynamic?.trackCount ?: 0),
                        description = fromList.description.ifBlank { dynamic?.description ?: matchingOverride?.description.orEmpty() },
                        artwork = fromList.artwork.ifBlank { dynamic?.artwork ?: matchingOverride?.artwork.orEmpty() },
                        subtitle = fromList.subtitle.ifBlank { dynamic?.subtitle ?: matchingOverride?.subtitle.orEmpty() },
                        ownerName = fromList.ownerName.ifBlank { dynamic?.ownerName ?: matchingOverride?.ownerName.orEmpty() }
                    )
                }
                else -> dynamic ?: matchingOverride
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    // Settings Screen Navigation
    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    // Equalizer Screen Navigation
    private val _isEqualizerOpen = MutableStateFlow(false)
    val isEqualizerOpen: StateFlow<Boolean> = _isEqualizerOpen.asStateFlow()

    // Browse Charts & Moods/Genres State
    private val _isBrowseOpen = MutableStateFlow(false)
    val isBrowseOpen: StateFlow<Boolean> = _isBrowseOpen.asStateFlow()

    private val _browseCharts = MutableStateFlow<List<com.example.ui.screens.browse.BrowseShelfUiModel>>(emptyList())
    val browseCharts: StateFlow<List<com.example.ui.screens.browse.BrowseShelfUiModel>> = _browseCharts.asStateFlow()

    private val _browseMoodSections = MutableStateFlow<List<com.example.service.integrations.ytmusic.YtMoodGenreSection>>(emptyList())
    val browseMoodSections: StateFlow<List<com.example.service.integrations.ytmusic.YtMoodGenreSection>> = _browseMoodSections.asStateFlow()

    private val _selectedBrowseCategory = MutableStateFlow<com.example.service.integrations.ytmusic.YtBrowseCategory?>(null)
    val selectedBrowseCategory: StateFlow<com.example.service.integrations.ytmusic.YtBrowseCategory?> = _selectedBrowseCategory.asStateFlow()

    private val _browseCategoryShelves = MutableStateFlow<List<com.example.ui.screens.browse.BrowseShelfUiModel>>(emptyList())
    val browseCategoryShelves: StateFlow<List<com.example.ui.screens.browse.BrowseShelfUiModel>> = _browseCategoryShelves.asStateFlow()

    private val _isLoadingBrowse = MutableStateFlow(false)
    val isLoadingBrowse: StateFlow<Boolean> = _isLoadingBrowse.asStateFlow()

    // Listening Analytics, Monthly Recap & Yearly Wrapped State
    private val analyticsRepository = com.example.service.analytics.AnalyticsRepository(repository.dao)
    private val _isAnalyticsOpen = MutableStateFlow(false)
    val isAnalyticsOpen: StateFlow<Boolean> = _isAnalyticsOpen.asStateFlow()
    private val _isMonthlyRecapOpen = MutableStateFlow(false)
    val isMonthlyRecapOpen: StateFlow<Boolean> = _isMonthlyRecapOpen.asStateFlow()
    private val _isWrappedOpen = MutableStateFlow(false)
    val isWrappedOpen: StateFlow<Boolean> = _isWrappedOpen.asStateFlow()
    private val _isRecapHubOpen = MutableStateFlow(false)
    val isRecapHubOpen: StateFlow<Boolean> = _isRecapHubOpen.asStateFlow()

    private val _analyticsRange = MutableStateFlow(com.example.service.analytics.AnalyticsRange.MONTH)
    val analyticsRange: StateFlow<com.example.service.analytics.AnalyticsRange> = _analyticsRange.asStateFlow()
    private val _analyticsReport = MutableStateFlow(com.example.service.analytics.AnalyticsReport(com.example.service.analytics.AnalyticsRange.MONTH))
    val analyticsReport: StateFlow<com.example.service.analytics.AnalyticsReport> = _analyticsReport.asStateFlow()

    private val recapCalendar: java.util.Calendar = java.util.Calendar.getInstance()
    private val _recapYearMonth = MutableStateFlow(recapCalendar.get(java.util.Calendar.YEAR) to recapCalendar.get(java.util.Calendar.MONTH))
    private val _monthlyRecapReport = MutableStateFlow(
        com.example.service.analytics.MonthlyRecapReport(
            year = _recapYearMonth.value.first,
            monthZeroBased = _recapYearMonth.value.second,
            monthLabel = ""
        )
    )
    val monthlyRecapReport: StateFlow<com.example.service.analytics.MonthlyRecapReport> = _monthlyRecapReport.asStateFlow()

    private val _wrappedYear = MutableStateFlow(recapCalendar.get(java.util.Calendar.YEAR))
    private val _wrappedReport = MutableStateFlow(com.example.service.analytics.WrappedReport(year = recapCalendar.get(java.util.Calendar.YEAR)))
    val wrappedReport: StateFlow<com.example.service.analytics.WrappedReport> = _wrappedReport.asStateFlow()

    private val _recapHubSummary = MutableStateFlow(com.example.service.analytics.RecapHubSummary())
    val recapHubSummary: StateFlow<com.example.service.analytics.RecapHubSummary> = _recapHubSummary.asStateFlow()

    // Radio Builder & Replay Mix State
    private val personalizedAutoplayEngine = com.example.service.radio.PersonalizedAutoplayEngine(
        repository = repository,
        analyticsRepository = analyticsRepository,
        ytMusicService = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
    )
    private val _isReplayMixOpen = MutableStateFlow(false)
    val isReplayMixOpen: StateFlow<Boolean> = _isReplayMixOpen.asStateFlow()
    private val _selectedReplayVariant = MutableStateFlow(com.example.service.mix.ReplayMixVariant.HEAVY_ROTATION)
    val selectedReplayVariant: StateFlow<com.example.service.mix.ReplayMixVariant> = _selectedReplayVariant.asStateFlow()
    private val _replayMixResult = MutableStateFlow(
        com.example.service.mix.ReplayMixResult(
            variant = com.example.service.mix.ReplayMixVariant.HEAVY_ROTATION,
            tracks = emptyList(),
            basedOnEventsCount = 0
        )
    )
    val replayMixResult: StateFlow<com.example.service.mix.ReplayMixResult> = _replayMixResult.asStateFlow()
    private val _isRefreshingReplayMix = MutableStateFlow(false)
    val isRefreshingReplayMix: StateFlow<Boolean> = _isRefreshingReplayMix.asStateFlow()

    private val sessionLock = Any()
    private var activeTelemetryTrack: Track? = null
    private var activeTelemetryStartMs: Long = 0L
    private var activeTelemetryListenedMs: Long = 0L
    private var activeTelemetryUserId: String = ""

    // Admin Dashboard Navigation
    private val _isAdminDashboardOpen = MutableStateFlow(false)
    val isAdminDashboardOpen: StateFlow<Boolean> = _isAdminDashboardOpen.asStateFlow()

    // Import Playlist Screen Navigation
    private val _isImportPlaylistOpen = MutableStateFlow(false)
    val isImportPlaylistOpen: StateFlow<Boolean> = _isImportPlaylistOpen.asStateFlow()

    // Player Sheets & Modal States
    private val _isFullPlayerVisible = MutableStateFlow(false)
    val isFullPlayerVisible: StateFlow<Boolean> = _isFullPlayerVisible.asStateFlow()

    private val _isLyricsMode = MutableStateFlow(false)
    val isLyricsMode: StateFlow<Boolean> = _isLyricsMode.asStateFlow()

    private val _isEditingNameSheetVisible = MutableStateFlow(false)
    val isEditingNameSheetVisible: StateFlow<Boolean> = _isEditingNameSheetVisible.asStateFlow()

    private val _isQueueSheetVisible = MutableStateFlow(false)
    val isQueueSheetVisible: StateFlow<Boolean> = _isQueueSheetVisible.asStateFlow()

    private val _activeTrackOptions = MutableStateFlow<Track?>(null)
    val activeTrackOptions: StateFlow<Track?> = _activeTrackOptions.asStateFlow()

    private val _activeSongDetails = MutableStateFlow<Track?>(null)
    val activeSongDetails: StateFlow<Track?> = _activeSongDetails.asStateFlow()

    private val _addToPlaylistTrack = MutableStateFlow<Track?>(null)
    val addToPlaylistTrack: StateFlow<Track?> = _addToPlaylistTrack.asStateFlow()

    private val _undoRemovalState = MutableStateFlow<RemovedTrackInfo?>(null)
    val undoRemovalState: StateFlow<RemovedTrackInfo?> = _undoRemovalState.asStateFlow()
    private var undoExpirationJob: kotlinx.coroutines.Job? = null

    private val _isCreatePlaylistSheetVisible = MutableStateFlow(false)
    val isCreatePlaylistSheetVisible: StateFlow<Boolean> = _isCreatePlaylistSheetVisible.asStateFlow()

    private val _isCreateRoomSheetVisible = MutableStateFlow(false)
    val isCreateRoomSheetVisible: StateFlow<Boolean> = _isCreateRoomSheetVisible.asStateFlow()

    private val _isJoinRoomSheetVisible = MutableStateFlow(false)
    val isJoinRoomSheetVisible: StateFlow<Boolean> = _isJoinRoomSheetVisible.asStateFlow()

    // Transient feedback messages (e.g. Added to queue)
    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()
    private var messageClearJob: kotlinx.coroutines.Job? = null

    fun showUserMessage(message: String) {
        _userMessage.value = message
        messageClearJob?.cancel()
        messageClearJob = viewModelScope.launch {
            kotlinx.coroutines.delay(2200L)
            if (_userMessage.value == message) {
                _userMessage.value = null
            }
        }
    }

    fun clearUserMessage() {
        messageClearJob?.cancel()
        _userMessage.value = null
    }

    private val _joinErrorMessage = MutableStateFlow<String?>(null)
    val joinErrorMessage: StateFlow<String?> = _joinErrorMessage.asStateFlow()

    private val _isValidatingRoomCode = MutableStateFlow(false)
    val isValidatingRoomCode: StateFlow<Boolean> = _isValidatingRoomCode.asStateFlow()

    data class PendingRoomInviteUiState(
        val code: String,
        val preview: com.example.service.integrations.RoomInvitePreview? = null,
        val isLoading: Boolean = false,
        val errorMessage: String? = null,
        val replacingActiveRoomName: String? = null
    )

    private val _pendingRoomInvite = MutableStateFlow<PendingRoomInviteUiState?>(null)
    val pendingRoomInvite: StateFlow<PendingRoomInviteUiState?> = _pendingRoomInvite.asStateFlow()
    private var deferredLegacyNoticeBeforeSignIn: String? = null
    private var lastHandledInviteKey: String? = null

    fun clearJoinError() {
        _joinErrorMessage.value = null
    }

    /**
     * Legacy Together invite URLs are no longer used to auto-create or auto-join rooms.
     * Handle them safely and instruct the user to join via room code instead.
     */
    fun handleDeepLinkUri(
        uriString: String?,
        isSignedIn: Boolean = _activeYtAccount.value != null || repository.currentUserId.value.isNotBlank()
    ) {
        val legacyNotice = com.example.service.integrations.TogetherInviteLinks.parseLegacyInviteNotice(uriString)
        if (legacyNotice == null) {
            if (!uriString.isNullOrBlank() &&
                (uriString.contains("join", ignoreCase = true) || uriString.contains("together", ignoreCase = true))
            ) {
                showUserMessage("Together Listening uses room codes (e.g. FM-2269) instead of invitation links.")
            }
            return
        }

        val message = if (!legacyNotice.hintCode.isNullOrBlank()) {
            "Invitation links are retired. Enter room code ${legacyNotice.hintCode} on the Together tab to join."
        } else {
            "Invitation links are retired. Ask your host for a room code (e.g. FM-2269) on the Together tab."
        }

        if (!isSignedIn) {
            deferredLegacyNoticeBeforeSignIn = message
            showUserMessage(message)
            return
        }

        deferredLegacyNoticeBeforeSignIn = null
        selectTab(MainTab.TOGETHER)
        showUserMessage(message)
    }

    /**
     * Validates a manually entered room code against the backend before showing room preview
     * and connecting via Socket.IO.
     */
    fun lookupRoomByCode(
        rawCode: String,
        isSignedIn: Boolean = _activeYtAccount.value != null || repository.currentUserId.value.isNotBlank()
    ) {
        if (!isSignedIn) {
            _joinErrorMessage.value = "Authentication required: please sign in before joining a room."
            return
        }

        val normalizedCode = com.example.service.integrations.TogetherInviteLinks.normalizeRoomCode(rawCode)
        if (normalizedCode.isBlank()) {
            _joinErrorMessage.value = "Invalid room code. Enter a code like FM-2269."
            return
        }

        val currentRoom = activeRoom.value
        if (currentRoom != null && currentRoom.code.equals(normalizedCode, ignoreCase = true)) {
            _joinErrorMessage.value = null
            closeJoinRoomSheet()
            selectTab(MainTab.TOGETHER)
            showUserMessage("Already in room ${currentRoom.code}")
            return
        }

        if (_isValidatingRoomCode.value) return
        _isValidatingRoomCode.value = true
        _joinErrorMessage.value = null
        lastHandledInviteKey = normalizedCode

        val activeNameIfSwitching = currentRoom?.name?.takeIf { it.isNotBlank() } ?: currentRoom?.code
        viewModelScope.launch {
            try {
                val activeServerUrl = try {
                    com.example.FlinsApplication.instance?.let {
                        com.example.data.repository.ServerConfigRepository.getInstance(it).activeServer.value.url
                    }
                } catch (_: Throwable) {
                    null
                }
                val candidates = listOfNotNull(
                    activeServerUrl,
                    com.example.data.repository.ServerConfigRepository.DEFAULT_ADMIN_BACKEND_URL,
                    com.example.data.repository.ServerConfigRepository.DEFAULT_SERVER_URL
                )
                val result = invitePreviewFetcher(normalizedCode, candidates)
                if (result.isSuccess) {
                    val preview = result.getOrThrow()
                    val errorMsg = when {
                        preview.isLocked -> "Room is currently locked by the host."
                        preview.participantCount >= preview.maxParticipants && preview.maxParticipants > 0 ->
                            "Room is full (${preview.participantCount}/${preview.maxParticipants} listeners)."
                        else -> null
                    }
                    if (errorMsg != null) {
                        _joinErrorMessage.value = errorMsg
                    } else {
                        _joinErrorMessage.value = null
                        closeJoinRoomSheet()
                        _pendingRoomInvite.value = PendingRoomInviteUiState(
                            code = preview.code.ifBlank { normalizedCode },
                            preview = preview,
                            isLoading = false,
                            errorMessage = null,
                            replacingActiveRoomName = activeNameIfSwitching
                        )
                    }
                } else {
                    val errorMsg = result.exceptionOrNull()?.message ?: "Room not found. Check the code and try again."
                    _joinErrorMessage.value = errorMsg
                }
            } finally {
                _isValidatingRoomCode.value = false
            }
        }
    }

    fun retryDeferredInviteIfAny() {
        val pendingMsg = deferredLegacyNoticeBeforeSignIn ?: return
        deferredLegacyNoticeBeforeSignIn = null
        selectTab(MainTab.TOGETHER)
        showUserMessage(pendingMsg)
    }

    fun confirmPendingRoomInvite() {
        val pending = _pendingRoomInvite.value ?: return
        if (pending.isLoading || !pending.errorMessage.isNullOrBlank()) return
        _pendingRoomInvite.value = null
        lastHandledInviteKey = null
        viewModelScope.launch {
            val currentRoom = activeRoom.value
            if (currentRoom != null && !currentRoom.code.equals(pending.code, ignoreCase = true)) {
                realtimeService.leaveRoom()
            }
            selectTab(MainTab.TOGETHER)
            joinRoom(pending.code)
        }
    }

    fun dismissPendingRoomInvite() {
        _pendingRoomInvite.value = null
        lastHandledInviteKey = null
    }

    // Quick Mix filter on Home
    private val _selectedQuickMix = MutableStateFlow<String?>(null)
    val selectedQuickMix: StateFlow<String?> = _selectedQuickMix.asStateFlow()

    // Search State
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedSearchFilter = MutableStateFlow("All")
    val selectedSearchFilter: StateFlow<String> = _selectedSearchFilter.asStateFlow()

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _recentSearchItems = MutableStateFlow<List<com.example.data.repository.SearchHistoryItem>>(emptyList())
    val recentSearchItems: StateFlow<List<com.example.data.repository.SearchHistoryItem>> = _recentSearchItems.asStateFlow()

    private val musicSource: com.example.service.MusicSource = com.example.service.FlinsMusicSource(repository)
    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _unifiedSearchResult = MutableStateFlow(UnifiedSearchResult())
    val unifiedSearchResult: StateFlow<UnifiedSearchResult> = _unifiedSearchResult.asStateFlow()

    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()

    private val _selectedSearchSort = MutableStateFlow(SearchSortOrder.RELEVANCE)
    val selectedSearchSort: StateFlow<SearchSortOrder> = _selectedSearchSort.asStateFlow()

    private val _searchErrorMessage = MutableStateFlow<String?>(null)
    val searchErrorMessage: StateFlow<String?> = _searchErrorMessage.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _isLoadingMoreSearch = MutableStateFlow(false)
    val isLoadingMoreSearch: StateFlow<Boolean> = _isLoadingMoreSearch.asStateFlow()

    private var searchJob: kotlinx.coroutines.Job? = null

    // YouTube Music Account Management (SimpMusic Pattern)
    private val _ytAccounts = MutableStateFlow<List<com.example.service.integrations.ytmusic.YtAccount>>(emptyList())
    val ytAccounts: StateFlow<List<com.example.service.integrations.ytmusic.YtAccount>> = _ytAccounts.asStateFlow()

    private val _activeYtAccount = MutableStateFlow<com.example.service.integrations.ytmusic.YtAccount?>(null)
    val activeYtAccount: StateFlow<com.example.service.integrations.ytmusic.YtAccount?> = _activeYtAccount.asStateFlow()

    private val _isSyncingYtLibrary = MutableStateFlow(false)
    val isSyncingYtLibrary: StateFlow<Boolean> = _isSyncingYtLibrary.asStateFlow()

    private val _librarySyncError = MutableStateFlow<String?>(null)
    val librarySyncError: StateFlow<String?> = _librarySyncError.asStateFlow()

    private val _preferredLibraryTab = MutableStateFlow("Liked Songs")
    val preferredLibraryTab: StateFlow<String> = _preferredLibraryTab.asStateFlow()

    // Catalog & Repository Flows (Dynamic Live Feed + Catalog Fallback)
    val homeTracks: StateFlow<List<Track>> = repository.homeTracks
    val homeArtists: StateFlow<List<Artist>> = repository.homeArtists
    val homeAlbums: StateFlow<List<Album>> = repository.homeAlbums
    val libraryAlbums: StateFlow<List<Album>> = repository.libraryAlbums
    val libraryArtists: StateFlow<List<Artist>> = repository.libraryArtists
    val isLoadingRealData: StateFlow<Boolean> = repository.isLoadingRealData

    val catalogTracks: List<Track> get() = repository.catalogTracks
    val artists: List<Artist> get() = repository.artists
    val albums: List<Album> get() = repository.albums
    val quickMixes: List<QuickMix> get() = repository.quickMixes

    fun getAlbumArtwork(albumId: String): String? {
        if (albumId.isBlank() || albumId == "alb_1" || albumId == "alb_yt") return null
        return repository.getAlbumById(albumId)?.displayArtwork
            ?: albums.find { it.id == albumId }?.displayArtwork
    }

    val userProfile: StateFlow<UserEntity> = repository.userProfile.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserEntity(name = "Gaurav", visualQuality = "BALANCED")
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val greetingPreferences: StateFlow<UserGreetingPreferences> = repository.currentUserId.flatMapLatest { uid ->
        userPreferencesRepository.getGreetingPreferencesFlow(uid)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = userPreferencesRepository.getGreetingPreferences(repository.currentUserId.value)
    )

    val greetingText: StateFlow<String> = greetingPreferences.map { prefs ->
        prefs.resolveGreeting()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = greetingPreferences.value.resolveGreeting()
    )

    val likedTrackIds: StateFlow<Set<String>> = repository.likedTrackIds.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptySet()
    )

    val likedTracks: StateFlow<List<Track>> = repository.likedTracks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val recentlyPlayed: StateFlow<List<Track>> = repository.recentlyPlayedTracks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val playlists: StateFlow<List<Playlist>> = repository.playlists.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val allTracks: StateFlow<List<Track>> = repository.allKnownTracks

    // Playback State Flow
    val playbackState: StateFlow<PlaybackUiState> = playbackService.uiState

    // Listen Together State Flow
    val activeRoom: StateFlow<Room?> = realtimeService.activeRoom.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    private val _publicRooms = MutableStateFlow<List<com.example.model.PublicRoomSummary>>(emptyList())
    val publicRooms: StateFlow<List<com.example.model.PublicRoomSummary>> = _publicRooms.asStateFlow()

    private val _isRefreshingPublicRooms = MutableStateFlow(false)
    val isRefreshingPublicRooms: StateFlow<Boolean> = _isRefreshingPublicRooms.asStateFlow()

    private var isProcessingRemoteSync = false
    private var lastProcessedEventTimestamp: Long = 0L
    private var lastProcessedSequenceNumber: Long = 0L
    private var lastRequestedSyncTrackId: String? = null
    private var lastPeriodicSyncPosition: Long = 0L

    init {
        viewModelScope.launch(Dispatchers.IO) {
            repository.currentUserId.collect { userId ->
                val effectiveUser = userId.takeIf { it.isNotBlank() } ?: "default"
                refreshRecentSearchesState(effectiveUser)
            }
        }
        playbackService.setOnListeningTickListener { track, elapsedMs ->
            recordListeningTick(track, elapsedMs)
        }
        playbackService.setOnTrackDurationResolvedListener { updatedTrack ->
            viewModelScope.launch(Dispatchers.IO) {
                repository.updateTrackDurationIfUnknown(updatedTrack.id, updatedTrack.durationSeconds)
            }
        }
        playbackService.setPersonalizedRecommendationProvider { seedTrack, existingQueueIds ->
            personalizedAutoplayEngine.recommendNextTracks(seedTrack, existingQueueIds)
        }

        realtimeService.onMemberJoinedListener = { _ ->
            if (activeRoom.value != null && realtimeService.isHost() && !isProcessingRemoteSync) {
                syncRoomPlayback(action = "sync")
            }
        }

        viewModelScope.launch {
            activeRoom.collect { room ->
                playbackService.isRoomParticipantSlaved = (room != null && !realtimeService.isHost())
                if (room != null) {
                    isProcessingRemoteSync = true
                    try {
                        handleParticipantSync(room)
                    } finally {
                        isProcessingRemoteSync = false
                    }
                } else {
                    lastProcessedEventTimestamp = 0L
                    lastProcessedSequenceNumber = 0L
                    lastRequestedSyncTrackId = null
                }
            }
        }

        var lastEmittedMemberStatus: com.example.model.MemberStatus? = null
        var lastEmittedStatusRoomCode: String? = null

        viewModelScope.launch {
            playbackService.uiState.collect { state ->
                val currentRoom = activeRoom.value
                if (currentRoom != null) {
                    if (realtimeService.isHost() && state.isPlaying && !isProcessingRemoteSync) {
                        val currentPos = state.currentPositionMs
                        if (kotlin.math.abs(currentPos - lastPeriodicSyncPosition) >= 4000L) {
                            lastPeriodicSyncPosition = currentPos
                            syncRoomPlayback(action = "sync")
                        }
                    }

                    val status = when (state.status) {
                        com.example.service.PlayerStatus.BUFFERING,
                        com.example.service.PlayerStatus.EXTRACTING,
                        com.example.service.PlayerStatus.CONNECTING,
                        com.example.service.PlayerStatus.LOADING -> com.example.model.MemberStatus.BUFFERING
                        com.example.service.PlayerStatus.PLAYING -> com.example.model.MemberStatus.ONLINE
                        com.example.service.PlayerStatus.ERROR, com.example.service.PlayerStatus.UNAVAILABLE -> com.example.model.MemberStatus.RECONNECTING
                        else -> com.example.model.MemberStatus.ONLINE
                    }
                    // Only emit player:status when member state or active room actually changes
                    // (avoid flooding Socket.IO 20x/sec on every 50ms playback position tick).
                    if (status != lastEmittedMemberStatus || currentRoom.code != lastEmittedStatusRoomCode) {
                        lastEmittedMemberStatus = status
                        lastEmittedStatusRoomCode = currentRoom.code
                        realtimeService.updateMemberStatus(status)
                    }
                } else {
                    lastEmittedMemberStatus = null
                    lastEmittedStatusRoomCode = null
                }
            }
        }
    }

    private fun handleParticipantSync(room: Room) {
        // Drop stale events if an event with a newer sequence number or newer timestamp was already processed
        if (room.sequenceNumber > 0L && room.sequenceNumber < lastProcessedSequenceNumber) {
            return
        }
        if (room.sequenceNumber > 0L && room.sequenceNumber == lastProcessedSequenceNumber && room.lastEventTimestamp > 0L && room.lastEventTimestamp <= lastProcessedEventTimestamp) {
            return
        }
        if (room.lastEventTimestamp > 0L && room.lastEventTimestamp < lastProcessedEventTimestamp && (room.sequenceNumber == 0L || room.sequenceNumber <= lastProcessedSequenceNumber)) {
            return
        }
        if (room.sequenceNumber > 0L) {
            lastProcessedSequenceNumber = maxOf(lastProcessedSequenceNumber, room.sequenceNumber)
        }
        if (room.lastEventTimestamp > 0L) {
            lastProcessedEventTimestamp = maxOf(lastProcessedEventTimestamp, room.lastEventTimestamp)
        }

        val targetTrackId = room.currentTrackId
        val currentTrack = playbackService.uiState.value.currentTrack

        // 1. Synchronize track change
        if (!targetTrackId.isNullOrBlank() && targetTrackId != currentTrack?.id) {
            if (targetTrackId == lastRequestedSyncTrackId) {
                // Track resolution already launched; update seek and play/pause state without restarting
                if (room.playbackPositionMs > 0L) {
                    playbackService.seekTo(room.playbackPositionMs)
                }
                if (room.isPlaying != playbackService.uiState.value.isPlaying) {
                    if (room.isPlaying) playbackService.resume() else playbackService.pause()
                }
                return
            }

            lastRequestedSyncTrackId = targetTrackId
            val trackToPlay = repository.getTrackById(targetTrackId)
                ?: room.currentTrack
                ?: Track(
                    id = targetTrackId,
                    title = room.currentTrack?.title ?: "Shared Track",
                    artist = room.currentTrack?.artist ?: "Together Session",
                    artistId = "art_together",
                    album = "Shared",
                    albumId = "alb_together",
                    artwork = room.currentTrack?.artwork ?: "",
                    durationSeconds = room.currentTrack?.durationSeconds ?: 0,
                    audioUrl = null
                )

            repository.registerTrack(trackToPlay)
            playbackService.playTrack(trackToPlay)

            if (room.playbackPositionMs > 0L) {
                playbackService.seekTo(room.playbackPositionMs)
            }
            if (!room.isPlaying) {
                playbackService.pause()
            }
            return
        }

        // 2. Synchronize play/pause state
        if (room.isPlaying != playbackService.uiState.value.isPlaying && currentTrack != null) {
            if (room.isPlaying) {
                playbackService.resume()
            } else {
                playbackService.pause()
            }
        }

        // 3. Synchronize playback position
        if (currentTrack != null && !realtimeService.isHost()) {
            val localPos = playbackService.uiState.value.currentPositionMs
            val drift = kotlin.math.abs(localPos - room.playbackPositionMs)
            if (drift > 2500L) {
                playbackService.seekTo(room.playbackPositionMs)
            }
        }
    }

    init {
        playbackService.setOnTrackPlayedListener { trackId ->
            viewModelScope.launch {
                val current = playbackService.uiState.value.currentTrack
                if (current != null && current.id == trackId) {
                    repository.registerTrack(current)
                }
                repository.recordRecentlyPlayed(trackId)
                if (activeRoom.value != null && realtimeService.isHost() && !isProcessingRemoteSync && trackId != lastRequestedSyncTrackId) {
                    syncRoomPlayback(action = "track_change")
                }
            }
        }
        // Trigger real online music feed loading asynchronously (non-blocking, keeps catalog fallback)
        viewModelScope.launch {
            repository.loadRealMusicFeed(com.example.service.integrations.LiveYouTubeService())
        }
        // Restore saved playback queue after startup safely
        viewModelScope.launch {
            kotlinx.coroutines.delay(200L)
            playbackService.restoreSavedQueue { ids ->
                val all = repository.getAllKnownTracks()
                ids.mapNotNull { id -> all.find { it.id == id } }
            }
        }

        // Restore saved YouTube Music accounts (SimpMusic pattern) & repair any generic cached playlist titles
        com.example.FlinsApplication.instance?.let { app ->
            val accountManager = com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app)
            _ytAccounts.value = accountManager.accounts.value
            _activeYtAccount.value = accountManager.activeAccount.value
        }
        viewModelScope.launch {
            repository.playlists.collect { list ->
                if (list.any { !it.id.startsWith("pl_") && com.example.service.integrations.ytmusic.YtPlaylist.isGenericTitle(it.name) }) {
                    repairGenericLibraryPlaylistTitlesIfNeeded()
                }
            }
        }
        repairGenericLibraryPlaylistTitlesIfNeeded()

        // Automatic synchronized lyrics background fetcher for active playback
        viewModelScope.launch {
            playbackService.uiState
                .map { it.currentTrack }
                .distinctUntilChangedBy { it?.id }
                .collect { track ->
                    if (track != null && track.lyrics.isEmpty()) {
                        val app = com.example.FlinsApplication.instance
                        if (app != null) {
                            try {
                                val lyrics = com.example.service.lyrics.LyricsRepository.getInstance(app).getLyricsForTrack(track)
                                if (lyrics.isNotEmpty()) {
                                    playbackService.updateCurrentTrackLyrics(track.id, lyrics)
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
        }
    }

    fun toggleFollowArtist(artist: Artist) {
        val yt = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
        val currentlyFollowed = repository.libraryArtists.value.any {
            it.id == artist.id || it.name.equals(artist.name, ignoreCase = true)
        }
        if (!yt.isUserAuthenticated()) {
            showUserMessage("Sign in to YouTube Music in Settings to follow artists")
            return
        }
        viewModelScope.launch {
            val ok = repository.toggleSubscribeArtist(artist.id, currentlyFollowed, yt)
            if (ok) {
                repository.updateLibraryArtistState(artist, follow = !currentlyFollowed)
                showUserMessage(if (!currentlyFollowed) "Following ${artist.name}" else "Unfollowed ${artist.name}")
            } else {
                showUserMessage("Unable to update artist subscription on YouTube Music")
            }
        }
    }

    fun toggleSaveAlbum(album: Album) {
        val yt = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
        val currentlySaved = repository.libraryAlbums.value.any {
            it.id == album.id || it.title.equals(album.title, ignoreCase = true)
        }
        if (!yt.isUserAuthenticated()) {
            showUserMessage("Sign in to YouTube Music in Settings to save albums")
            return
        }
        viewModelScope.launch {
            val ok = repository.toggleSaveAlbum(album.id, currentlySaved, yt)
            if (ok) {
                repository.updateLibraryAlbumState(album, save = !currentlySaved)
                showUserMessage(if (!currentlySaved) "Saved '${album.title}' to Library" else "Removed '${album.title}' from Library")
            } else {
                showUserMessage("Unable to update album in YouTube Music Library")
            }
        }
    }

    fun completeSplash() {
        _isSplashCompleted.value = true
    }

    fun openLikedSongs() {
        _preferredLibraryTab.value = "Liked Songs"
        selectTab(MainTab.LIBRARY)
        if (_activeYtAccount.value != null && likedTracks.value.isEmpty()) {
            syncYouTubeMusicLibrary()
        }
    }

    fun selectTab(tab: MainTab) {
        _currentTab.value = tab
        _subScreenStack.value = emptyList()
        _selectedArtist.value = null
        _selectedAlbum.value = null
        _selectedPlaylistId.value = null
        _isImportPlaylistOpen.value = false
        _isSettingsOpen.value = false
        _isEqualizerOpen.value = false
        _isBrowseOpen.value = false
        _isAnalyticsOpen.value = false
        _isMonthlyRecapOpen.value = false
        _isWrappedOpen.value = false
        _isRecapHubOpen.value = false
        _isReplayMixOpen.value = false
        _isAdminDashboardOpen.value = false
        if (tab == MainTab.LIBRARY) {
            repairGenericLibraryPlaylistTitlesIfNeeded()
        }
    }

    private var lastGenericPlaylistRepairAtMs: Long = 0L

    fun repairGenericLibraryPlaylistTitlesIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastGenericPlaylistRepairAtMs < 15_000L) return
        val uid = repository.currentUserId.value
        if (uid.isBlank()) return
        val currentPlaylists = playlists.value
        val needsRepair = currentPlaylists.isEmpty() || currentPlaylists.any {
            !it.id.startsWith("pl_") &&
                com.example.service.integrations.ytmusic.YtPlaylist.isGenericTitle(it.name)
        }
        if (!needsRepair) return
        lastGenericPlaylistRepairAtMs = now
        viewModelScope.launch {
            try {
                repository.repairGenericPlaylistTitles(
                    ytMusicService = com.example.service.integrations.ytmusic.YtMusicService.getInstance(),
                    userId = uid
                )
            } catch (_: Exception) {}
        }
    }

    // Sub-Screen navigation
    fun navigateToArtist(artist: Artist) {
        _isImportPlaylistOpen.value = false
        val cached = repository.getArtistById(artist.id)
            ?: repository.artists.find { it.name.equals(artist.name, ignoreCase = true) }
        val target = if (cached != null && (cached.tracks.isNotEmpty() || cached.albums.isNotEmpty())) cached else artist
        _subScreenStack.update { it + SubScreenDestination.ArtistScreen(target) }
        _selectedArtist.value = target
        _isFullPlayerVisible.value = false
        artistLoadJob?.cancel()
        if (target.id.isNotBlank() || target.name.isNotBlank()) {
            val needsInitialFetch = target.tracks.isEmpty() && target.albums.isEmpty()
            _isLoadingArtist.value = needsInitialFetch
            artistLoadJob = viewModelScope.launch {
                val startMs = android.os.SystemClock.elapsedRealtime()
                try {
                    var resolvedTarget = target
                    if (target.id.isNotBlank()) {
                        val summaryArtist = repository.fetchYtArtistSummary(target.id, target.name)
                        if (summaryArtist != null) {
                            resolvedTarget = summaryArtist
                            applyUpdatedArtistToNav(target, summaryArtist)
                            android.util.Log.d(
                                "AnyfyPerf",
                                "Artist summary loaded for '${summaryArtist.name}' in ${android.os.SystemClock.elapsedRealtime() - startMs}ms (tracks=${summaryArtist.tracks.size})"
                            )
                        }
                    }
                    val fullArtist = repository.fetchYtArtist(resolvedTarget.id, resolvedTarget.name)
                    if (fullArtist != null) {
                        applyUpdatedArtistToNav(resolvedTarget, fullArtist)
                        android.util.Log.d(
                            "AnyfyPerf",
                            "Artist full loaded for '${fullArtist.name}' in ${android.os.SystemClock.elapsedRealtime() - startMs}ms (tracks=${fullArtist.tracks.size}, albums=${fullArtist.albums.size}, singles=${fullArtist.singles.size})"
                        )
                    }
                } finally {
                    _isLoadingArtist.value = false
                }
            }
        } else {
            _isLoadingArtist.value = false
        }
    }

    private fun applyUpdatedArtistToNav(previous: Artist, updated: Artist) {
        val currentSelected = _selectedArtist.value
        if (currentSelected == null ||
            currentSelected.id == previous.id ||
            currentSelected.id == updated.id ||
            currentSelected.name.equals(previous.name, ignoreCase = true)
        ) {
            _selectedArtist.value = updated
        }
        _subScreenStack.update { stack ->
            stack.map { dest ->
                if (dest is SubScreenDestination.ArtistScreen &&
                    (dest.artist.id == previous.id ||
                        dest.artist.id == updated.id ||
                        dest.artist.name.equals(previous.name, ignoreCase = true))
                ) {
                    SubScreenDestination.ArtistScreen(updated)
                } else dest
            }
        }
    }

    fun navigateToArtistByName(name: String, artistId: String = "") {
        if (name.isBlank()) return
        val lowerName = name.trim().lowercase()
        if (lowerName == "youtube music" || lowerName == "unknown artist") return
        _isFullPlayerVisible.value = false
        val allArtists = repository.artists
        val existing = (if (artistId.isNotBlank() && !artistId.startsWith("art_")) allArtists.find { it.id == artistId } else null)
            ?: allArtists.find { it.name.equals(name, ignoreCase = true) }
        val targetArtist = existing ?: Artist(
            id = if (artistId.isNotBlank()) artistId else "art_${name.lowercase().replace(" ", "_")}",
            name = name,
            artwork = ""
        )
        navigateToArtist(targetArtist)
    }

    private fun isGenericAlbumTitle(title: String): Boolean {
        val lower = title.trim().lowercase()
        return lower.isBlank() || lower == "unknown album" || lower == "single" || lower == "ep" || lower == "album" || lower == "youtube stream"
    }

    private fun isPlaylistLikeId(id: String): Boolean {
        val clean = id.trim()
        return clean.startsWith("VL", ignoreCase = true) ||
            clean.startsWith("PL", ignoreCase = true) ||
            clean.startsWith("RD", ignoreCase = true)
    }

    fun navigateToAlbum(album: Album) {
        _isImportPlaylistOpen.value = false
        if (isPlaylistLikeId(album.id)) {
            navigateToPlaylist(
                Playlist(
                    id = album.id,
                    name = album.title.ifBlank { "Playlist" },
                    artwork = album.artwork
                )
            )
            return
        }
        val hasRealAlbumId = album.id.startsWith("MPRE") || album.id.startsWith("OLAK")
        if (isGenericAlbumTitle(album.title) && !hasRealAlbumId) {
            return
        }
        val cached = repository.getAlbumById(album.id)
            ?: (if (!isGenericAlbumTitle(album.title)) repository.albums.find { it.title.equals(album.title, ignoreCase = true) && (album.artist.isBlank() || it.artist.equals(album.artist, ignoreCase = true)) } else null)
        val isCachedValid = cached != null && cached.tracks.isNotEmpty() &&
            !isGenericAlbumTitle(cached.title) &&
            cached.artist.isNotBlank() && cached.artist != "Various Artists"
        val target = if (isCachedValid) cached!! else album
        _subScreenStack.update { it + SubScreenDestination.AlbumScreen(target) }
        _selectedAlbum.value = target
        _isFullPlayerVisible.value = false
        if (hasRealAlbumId || !isGenericAlbumTitle(target.title)) {
            viewModelScope.launch {
                val fullAlbum = repository.fetchYtAlbum(target.id, target.title, fallbackAlbum = target)
                if (fullAlbum != null) {
                    _selectedAlbum.value = fullAlbum
                    _subScreenStack.update { stack ->
                        stack.map { dest ->
                            if (dest is SubScreenDestination.AlbumScreen &&
                                (dest.album.id == target.id || dest.album.title.equals(target.title, ignoreCase = true))
                            ) {
                                SubScreenDestination.AlbumScreen(fullAlbum)
                            } else dest
                        }
                    }
                }
            }
        }
    }

    fun navigateToAlbumByTitle(title: String, artist: String = "", albumId: String = "") {
        if (isPlaylistLikeId(albumId)) {
            navigateToPlaylist(
                Playlist(
                    id = albumId,
                    name = title.ifBlank { "Playlist" }
                )
            )
            return
        }
        val hasRealAlbumId = albumId.startsWith("MPRE") || albumId.startsWith("OLAK")
        if (title.isBlank() || (isGenericAlbumTitle(title) && !hasRealAlbumId)) return
        _isFullPlayerVisible.value = false
        val allAlbums = repository.albums
        val existing = (if (albumId.isNotBlank() && !albumId.startsWith("alb_")) allAlbums.find { it.id == albumId } else null)
            ?: (if (!isGenericAlbumTitle(title)) allAlbums.find { it.title.equals(title, ignoreCase = true) && (artist.isBlank() || it.artist.equals(artist, ignoreCase = true)) } else null)
        val targetAlbum = existing ?: Album(
            id = if (albumId.isNotBlank()) albumId else "alb_${title.lowercase().replace(" ", "_")}",
            title = title,
            artist = artist,
            artwork = ""
        )
        navigateToAlbum(targetAlbum)
    }

    fun navigateToPlaylist(playlist: Playlist) {
        _isImportPlaylistOpen.value = false
        _subScreenStack.update { it + SubScreenDestination.PlaylistScreen(playlist.id) }
        _selectedPlaylistId.value = playlist.id
        _selectedPlaylistOverride.value = playlist
        if (playlist.id.isNotBlank()) {
            viewModelScope.launch {
                val fullPl = repository.fetchYtPlaylist(playlist.id, forceRefresh = true)
                if (fullPl != null) {
                    val resolvedCount = maxOf(fullPl.trackCount, fullPl.trackIds.size)
                    if (resolvedCount > 0) {
                        updateBrowsePlaylistCount(fullPl.id, resolvedCount)
                    }
                    if (_selectedPlaylistId.value == playlist.id) {
                        _selectedPlaylistOverride.value = fullPl
                    }
                }
            }
        }
    }

    fun refreshPlaylist(playlistId: String) {
        viewModelScope.launch {
            val fullPl = repository.fetchYtPlaylist(playlistId, forceRefresh = true)
            if (fullPl != null) {
                val resolvedCount = maxOf(fullPl.trackCount, fullPl.trackIds.size)
                if (resolvedCount > 0) {
                    updateBrowsePlaylistCount(fullPl.id, resolvedCount)
                }
                if (_selectedPlaylistId.value == playlistId) {
                    _selectedPlaylistOverride.value = fullPl
                    showUserMessage("Playlist refreshed")
                }
            }
        }
    }

    fun openImportPlaylistScreen() {
        _isImportPlaylistOpen.value = true
        _subScreenStack.update { stack ->
            if (stack.none { it is SubScreenDestination.ImportPlaylistScreen }) {
                stack + SubScreenDestination.ImportPlaylistScreen
            } else stack
        }
    }

    fun closeImportPlaylistScreen() {
        _isImportPlaylistOpen.value = false
        _subScreenStack.update { stack ->
            stack.filterNot { it is SubScreenDestination.ImportPlaylistScreen }
        }
    }

    fun navigateBack() {
        when {
            _isEqualizerOpen.value -> _isEqualizerOpen.value = false
            _isWrappedOpen.value -> _isWrappedOpen.value = false
            _isMonthlyRecapOpen.value -> _isMonthlyRecapOpen.value = false
            _isAnalyticsOpen.value -> _isAnalyticsOpen.value = false
            _isRecapHubOpen.value -> _isRecapHubOpen.value = false
            _isReplayMixOpen.value -> _isReplayMixOpen.value = false
            _isFullPlayerVisible.value -> _isFullPlayerVisible.value = false
            _isAdminDashboardOpen.value -> _isAdminDashboardOpen.value = false
            _isSettingsOpen.value -> _isSettingsOpen.value = false
            _isImportPlaylistOpen.value -> closeImportPlaylistScreen()
            _subScreenStack.value.isNotEmpty() -> {
                val next = _subScreenStack.value.dropLast(1)
                _subScreenStack.value = next
                val top = next.lastOrNull()
                _selectedArtist.value = (top as? SubScreenDestination.ArtistScreen)?.artist
                _selectedAlbum.value = (top as? SubScreenDestination.AlbumScreen)?.album
                _selectedPlaylistId.value = (top as? SubScreenDestination.PlaylistScreen)?.playlistId
                if (top !is SubScreenDestination.ImportPlaylistScreen) {
                    _isImportPlaylistOpen.value = false
                }
                if (_selectedPlaylistId.value == null) {
                    _selectedPlaylistOverride.value = null
                }
            }
            _isBrowseOpen.value -> {
                if (_selectedBrowseCategory.value != null) {
                    clearBrowseCategory()
                } else {
                    _isBrowseOpen.value = false
                }
            }
            _selectedArtist.value != null -> _selectedArtist.value = null
            _selectedAlbum.value != null -> _selectedAlbum.value = null
            _selectedPlaylistId.value != null -> {
                _selectedPlaylistId.value = null
                _selectedPlaylistOverride.value = null
            }
            _isFullPlayerVisible.value -> _isFullPlayerVisible.value = false
            else -> {}
        }
    }

    // Quick mix filter
    fun toggleQuickMix(mixId: String) {
        _selectedQuickMix.update { current ->
            if (current == mixId) null else mixId
        }
    }

    // Playback controls
    fun playTrack(track: Track, queue: List<Track> = emptyList()) {
        val currentRoom = activeRoom.value
        if (currentRoom != null && !realtimeService.isHost()) {
            showUserMessage("Only the party host can change tracks")
            return
        }
        lastRequestedSyncTrackId = null
        repository.registerTrack(track)
        if (queue.isNotEmpty()) repository.registerTracks(queue)
        playbackService.playTrack(track, queue)
        syncRoomPlayback(action = "track_change")
    }

    fun playTrackAtIndex(index: Int) {
        val currentRoom = activeRoom.value
        if (currentRoom != null && !realtimeService.isHost()) {
            showUserMessage("Only the party host can change tracks")
            return
        }
        lastRequestedSyncTrackId = null
        playbackService.playTrackAtIndex(index, isUserInitiated = true)
        syncRoomPlayback(action = "track_change")
    }

    fun togglePlayPause() {
        val currentRoom = activeRoom.value
        if (currentRoom != null && !realtimeService.isHost()) {
            showUserMessage("Only the party host controls playback")
            return
        }
        val wasPlaying = playbackService.uiState.value.isPlaying
        playbackService.togglePlayPause()
        syncRoomPlayback(action = if (wasPlaying) "pause" else "play")
    }

    fun retryCurrentTrack() = playbackService.retryCurrentTrack()

    fun seekTo(positionMs: Long) {
        val currentRoom = activeRoom.value
        if (currentRoom != null && !realtimeService.isHost()) {
            showUserMessage("Only the party host controls playback position")
            return
        }
        playbackService.seekTo(positionMs)
        syncRoomPlayback(action = "seek", explicitPosition = positionMs)
    }

    fun next() {
        val currentRoom = activeRoom.value
        if (currentRoom != null && !realtimeService.isHost()) {
            showUserMessage("Only the party host can skip tracks")
            return
        }
        playbackService.next()
        syncRoomPlayback(action = "track_change")
    }

    fun previous() {
        val currentRoom = activeRoom.value
        if (currentRoom != null && !realtimeService.isHost()) {
            showUserMessage("Only the party host can change tracks")
            return
        }
        playbackService.previous()
        syncRoomPlayback(action = "track_change")
    }

    private fun syncRoomPlayback(action: String = "sync", explicitPosition: Long? = null) {
        if (isProcessingRemoteSync) return
        val room = activeRoom.value ?: return
        if (!realtimeService.isHost()) return

        val state = playbackService.uiState.value
        val track = state.currentTrack ?: return
        if (action == "track_change" && track.id == lastRequestedSyncTrackId) {
            // Echo loop prevention: do not echo back track changes received from remote room state
            return
        }
        val pos = explicitPosition ?: state.currentPositionMs
        viewModelScope.launch {
            realtimeService.syncPlayback(
                com.example.service.integrations.RemotePlaybackState(
                    trackId = track.id,
                    position = pos,
                    playing = state.isPlaying,
                    track = track,
                    action = action
                )
            )
        }
    }
    fun toggleShuffle() = playbackService.toggleShuffle()
    fun toggleAutoplay() = playbackService.toggleAutoplay()
    fun toggleRepeat() = playbackService.toggleRepeat()
    fun setPlaybackSpeed(speed: Float) = playbackService.setPlaybackSpeed(speed)
    fun setSleepTimer(minutes: Int) {
        playbackService.setSleepTimer(minutes)
        if (minutes > 0) showUserMessage("Sleep timer set for $minutes min")
    }
    fun setSleepTimerEndOfSong() {
        playbackService.setSleepTimerEndOfSong()
        showUserMessage("Playback will pause after this track")
    }
    fun cancelSleepTimer() {
        playbackService.cancelSleepTimer()
        showUserMessage("Sleep timer turned off")
    }
    fun setSponsorBlockEnabled(enabled: Boolean) = playbackService.setSponsorBlockEnabled(enabled)
    fun openAudioEqualizer(context: Context) = playbackService.openAudioEqualizer(context)

    fun selectAudioOutputDevice(context: Context, device: com.example.service.audio.AudioOutputDevice): Boolean {
        return playbackService.selectAudioOutputDevice(device)
    }

    fun refreshAudioOutputDevices(context: Context) {
        com.example.service.audio.AudioEffectsManager.getInstance(context).refreshOutputDevices()
    }

    fun openSystemMediaOutputPicker(context: Context): Boolean {
        return com.example.service.audio.AudioEffectsManager.getInstance(context).openSystemMediaOutputPicker(context)
    }
    fun openEqualizer() {
        _isFullPlayerVisible.value = false
        _isEqualizerOpen.value = true
    }
    fun closeEqualizer() { _isEqualizerOpen.value = false }

    fun openBrowse() {
        _isBrowseOpen.value = true
        if (_browseCharts.value.isEmpty() && _browseMoodSections.value.isEmpty()) {
            loadBrowseHome(force = false)
        }
    }

    fun closeBrowse() {
        _isBrowseOpen.value = false
        _selectedBrowseCategory.value = null
        _browseCategoryShelves.value = emptyList()
    }

    fun clearBrowseCategory() {
        _selectedBrowseCategory.value = null
        _browseCategoryShelves.value = emptyList()
    }

    fun loadBrowseHome(force: Boolean = true) {
        val currentCat = _selectedBrowseCategory.value
        if (currentCat != null && force) {
            openBrowseCategory(currentCat)
            return
        }
        viewModelScope.launch {
            _isLoadingBrowse.value = true
            try {
                val yt = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                val (rawCharts, rawMoods) = coroutineScope {
                    val chartsDeferred = async { yt.getCharts().getOrNull() ?: emptyList() }
                    val moodsDeferred = async { yt.getMoodsAndGenres().getOrNull() ?: emptyList() }
                    chartsDeferred.await() to moodsDeferred.await()
                }
                val mappedCharts = mapBrowseShelves(rawCharts)
                _browseCharts.value = mappedCharts
                _browseMoodSections.value = rawMoods
                enrichBrowsePlaylistCounts(mappedCharts, isCategory = false)
            } catch (_: Exception) {
                showUserMessage("Failed to load charts & moods")
            } finally {
                _isLoadingBrowse.value = false
            }
        }
    }

    fun openBrowseCategory(category: com.example.service.integrations.ytmusic.YtBrowseCategory) {
        _selectedBrowseCategory.value = category
        _browseCategoryShelves.value = emptyList()
        viewModelScope.launch {
            _isLoadingBrowse.value = true
            try {
                val yt = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                val raw = yt.getBrowseCategory(category.browseId, category.params).getOrNull() ?: emptyList()
                val mappedCategory = mapBrowseShelves(raw)
                _browseCategoryShelves.value = mappedCategory
                enrichBrowsePlaylistCounts(mappedCategory, isCategory = true)
            } catch (_: Exception) {
                showUserMessage("Failed to load ${category.title}")
            } finally {
                _isLoadingBrowse.value = false
            }
        }
    }

    private fun enrichBrowsePlaylistCounts(
        shelves: List<com.example.ui.screens.browse.BrowseShelfUiModel>,
        isCategory: Boolean
    ) {
        val missingIds = shelves
            .flatMap { it.playlists }
            .filter { maxOf(it.trackCount, it.trackIds.size) == 0 && it.id.isNotBlank() }
            .map { it.id }
            .distinct()
            .take(24)
        if (missingIds.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            missingIds.forEach { plId ->
                launch {
                    gate.acquire()
                    try {
                        val resolvedCount = repository.resolvePlaylistTrackCount(plId)
                        if (resolvedCount != null && resolvedCount > 0) {
                            updateBrowsePlaylistCount(plId, resolvedCount, targetCategoryOnly = isCategory)
                        }
                    } finally {
                        gate.release()
                    }
                }
            }
        }
    }

    private fun updateBrowsePlaylistCount(
        playlistId: String,
        count: Int,
        targetCategoryOnly: Boolean? = null
    ) {
        if (count <= 0 || playlistId.isBlank()) return
        val targetCanon = repository.canonicalPlaylistId(playlistId)
        val updater: (List<com.example.ui.screens.browse.BrowseShelfUiModel>) -> List<com.example.ui.screens.browse.BrowseShelfUiModel> = { shelves ->
            shelves.map { shelf ->
                var changed = false
                val updatedPlaylists = shelf.playlists.map { pl ->
                    if (repository.canonicalPlaylistId(pl.id) == targetCanon && maxOf(pl.trackCount, pl.trackIds.size) < count) {
                        changed = true
                        pl.copy(trackCount = count)
                    } else pl
                }
                if (changed) shelf.copy(playlists = updatedPlaylists) else shelf
            }
        }
        if (targetCategoryOnly != true) {
            _browseCharts.update(updater)
        }
        if (targetCategoryOnly != false) {
            _browseCategoryShelves.update(updater)
        }
    }

    private fun mapBrowseShelves(
        raw: List<com.example.service.integrations.ytmusic.YtHomeShelf>
    ): List<com.example.ui.screens.browse.BrowseShelfUiModel> {
        val allTracks = mutableListOf<Track>()
        val mapped = raw.map { shelf ->
            val tracks = shelf.items.map { it.toTrack() }
            allTracks.addAll(tracks)
            com.example.ui.screens.browse.BrowseShelfUiModel(
                title = shelf.title,
                subtitle = shelf.subtitle,
                tracks = tracks,
                albums = shelf.albums.map { it.toAlbum() },
                artists = shelf.artists.map { it.toArtist() },
                playlists = shelf.playlists.map { ytPl ->
                    val pl = ytPl.toPlaylist()
                    val cachedCount = repository.getCachedPlaylistTrackCount(pl.id)
                    val bestCount = maxOf(pl.trackCount, pl.trackIds.size, cachedCount)
                    if (bestCount > pl.trackCount) pl.copy(trackCount = bestCount) else pl
                }
            )
        }
        if (allTracks.isNotEmpty()) {
            repository.registerTracks(allTracks.distinctBy { it.id })
        }
        return mapped
    }
    fun playNext(track: Track) {
        repository.registerTrack(track)
        playbackService.playNext(track)
        showUserMessage("Will play next: ${track.title}")
    }
    fun addToQueue(track: Track) {
        repository.registerTrack(track)
        playbackService.addToQueue(track)
        showUserMessage("Added to queue: ${track.title}")
    }
    fun addListToQueue(tracks: List<Track>, label: String = "tracks") {
        if (tracks.isEmpty()) return
        repository.registerTracks(tracks)
        playbackService.addListToQueue(tracks)
        showUserMessage("Added ${tracks.size} $label to queue")
    }
    fun playPlaylistNext(tracks: List<Track>, label: String = "tracks") {
        if (tracks.isEmpty()) return
        repository.registerTracks(tracks)
        playbackService.playPlaylistNext(tracks)
        showUserMessage("Playing ${tracks.size} $label next")
    }
    fun saveQueueAsPlaylist(name: String) {
        val qTracks = playbackService.uiState.value.queue
        if (qTracks.isEmpty() || name.isBlank()) return
        viewModelScope.launch {
            showUserMessage("Saving queue as '$name'...")
            repository.persistTracksMetadata(qTracks)
            val res = repository.createPlaylistResult(
                name = name.trim(),
                description = "Saved from Anyfy queue",
                artwork = qTracks.firstOrNull()?.displayArtwork ?: "",
                privacyStatus = "PRIVATE",
                initialTrackIds = qTracks.map { it.id }
            )
            if (res.isSuccess) {
                showUserMessage("Saved playlist '${name.trim()}' (${qTracks.size} tracks)")
                runCatching { repository.fetchUserPlaylists(forceRefresh = true) }
            } else {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to save queue as playlist")
            }
        }
    }
    fun removeFromQueue(index: Int) = playbackService.removeFromQueue(index)
    fun reorderQueue(fromIndex: Int, toIndex: Int) = playbackService.reorderQueue(fromIndex, toIndex)
    fun clearQueue() {
        playbackService.clearQueue()
        showUserMessage("Queue cleared")
    }
    fun getAllTracks(): List<Track> = repository.getAllKnownTracks()

    // Full Player & Sheet visibility
    fun openFullPlayer() { _isFullPlayerVisible.value = true }
    fun closeFullPlayer() { _isFullPlayerVisible.value = false }
    fun toggleLyricsMode() { _isLyricsMode.update { !it } }
    fun openEditNameSheet() { _isEditingNameSheetVisible.value = true }
    fun closeEditNameSheet() { _isEditingNameSheetVisible.value = false }
    fun openQueueSheet() { _isQueueSheetVisible.value = true }
    fun closeQueueSheet() { _isQueueSheetVisible.value = false }
    fun openTrackOptions(track: Track) { _activeTrackOptions.value = track }
    fun closeTrackOptions() { _activeTrackOptions.value = null }
    fun openCreatePlaylistSheet() { _isCreatePlaylistSheetVisible.value = true }
    fun closeCreatePlaylistSheet() { _isCreatePlaylistSheetVisible.value = false }
    fun openCreateRoomSheet() { _isCreateRoomSheetVisible.value = true }
    fun closeCreateRoomSheet() { _isCreateRoomSheetVisible.value = false }
    fun openJoinRoomSheet() {
        _joinErrorMessage.value = null
        _isValidatingRoomCode.value = false
        _isJoinRoomSheetVisible.value = true
    }
    fun closeJoinRoomSheet() { _isJoinRoomSheetVisible.value = false }

    fun setCurrentUserId(userId: String?) {
        val previousUserId = repository.currentUserId.value
        repository.setCurrentUserId(userId)
        if (userId.isNullOrBlank()) {
            stopAndClearPlayback()
        } else if (userId != previousUserId) {
            if (userId.startsWith("yt_")) {
                // New YouTube Music account signed in or switched!
                // Automatically sync their YouTube Music cloud library (liked songs, playlists, history)
                // and refresh the home music feed with personalized InnerTube recommendations.
                syncYouTubeMusicLibrary()
                refreshHomeFeed(force = true)
            } else {
                repairGenericLibraryPlaylistTitlesIfNeeded()
            }
        }
    }

    fun refreshHomeFeed(force: Boolean = false) {
        viewModelScope.launch {
            repository.loadRealMusicFeed(
                youTubeService = com.example.service.integrations.LiveYouTubeService(),
                force = force
            )
        }
    }

    fun stopAndClearPlayback() {
        playbackService.stopAndClearPlayback()
        _isFullPlayerVisible.value = false
        _isQueueSheetVisible.value = false
        _activeTrackOptions.value = null
        _addToPlaylistTrack.value = null
        _subScreenStack.value = emptyList()
        _selectedArtist.value = null
        _selectedAlbum.value = null
        _selectedPlaylistId.value = null
    }

    // User Profile Actions
    fun updateUserName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val uid = repository.currentUserId.value
            userPreferencesRepository.saveDisplayName(uid, trimmed)
            repository.updateUserName(trimmed)
            showUserMessage("Greeting preference saved")
            closeEditNameSheet()
        }
    }

    fun updateCustomGreeting(greeting: String) {
        val trimmed = greeting.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val uid = repository.currentUserId.value
            userPreferencesRepository.saveCustomGreeting(uid, trimmed)
            showUserMessage("Custom greeting saved")
            closeEditNameSheet()
        }
    }

    fun resetGreetingToDefault() {
        viewModelScope.launch {
            val uid = repository.currentUserId.value
            userPreferencesRepository.resetToDefault(uid)
            repository.updateUserName(UserGreetingPreferences.DEFAULT_NAME)
            showUserMessage("Default name restored")
            closeEditNameSheet()
        }
    }

    fun checkForUpdates(force: Boolean = true) {
        if (appUpdateManager != null) {
            appUpdateManager.checkForUpdates(force = force)
        } else {
            showUserMessage("Update manager unavailable")
        }
    }

    fun updateVisualQuality(quality: VisualQuality) {
        viewModelScope.launch {
            repository.updateVisualQuality(quality)
        }
    }

    // Like Action
    fun toggleLike(trackId: String) {
        viewModelScope.launch {
            val res = repository.toggleLikeResult(trackId)
            if (res.isFailure) {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to sync like with YouTube Music")
            }
        }
    }

    // Playlist Actions (YouTube Music is the single authoritative source of truth)
    fun createPlaylist(name: String, description: String = "", artwork: String = "", privacyStatus: String = "PRIVATE") {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            showUserMessage("Playlist name cannot be empty")
            return
        }
        viewModelScope.launch {
            showUserMessage("Creating playlist on YouTube Music...")
            val result = repository.createPlaylistResult(trimmed, description.trim(), artwork.trim(), privacyStatus)
            if (result.isSuccess) {
                showUserMessage("Created '$trimmed' on YouTube Music")
                closeCreatePlaylistSheet()
                try {
                    repository.fetchUserPlaylists(forceRefresh = true)
                } catch (_: Exception) {}
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not create playlist"
                showUserMessage(msg)
            }
        }
    }

    private fun syncSelectedPlaylistOverride(playlistId: String) {
        val currentId = _selectedPlaylistId.value ?: return
        if (currentId == playlistId || repository.canonicalPlaylistId(currentId) == repository.canonicalPlaylistId(playlistId)) {
            _selectedPlaylistOverride.value = repository.getDynamicPlaylist(playlistId)
                ?: _selectedPlaylistOverride.value
        }
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) {
            showUserMessage("Playlist name cannot be empty")
            return
        }
        viewModelScope.launch {
            val result = repository.renamePlaylistResult(playlistId, trimmed)
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlistId)
                showUserMessage("Renamed to '$trimmed'")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not rename playlist"
                showUserMessage(msg)
            }
        }
    }

    fun updatePlaylist(playlistId: String, name: String, description: String, artwork: String = "") {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) {
            showUserMessage("Playlist name cannot be empty")
            return
        }
        viewModelScope.launch {
            val result = repository.updatePlaylistResult(playlistId, trimmedName, description.trim(), artwork.trim())
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlistId)
                showUserMessage("Playlist updated on YouTube Music")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not update playlist"
                showUserMessage(msg)
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            showUserMessage("Deleting playlist from YouTube Music...")
            val result = repository.deletePlaylistResult(playlistId)
            if (result.isSuccess) {
                if (_selectedPlaylistId.value == playlistId ||
                    repository.canonicalPlaylistId(_selectedPlaylistId.value.orEmpty()) == repository.canonicalPlaylistId(playlistId)
                ) {
                    _selectedPlaylistId.value = null
                    _selectedPlaylistOverride.value = null
                    navigateBack()
                }
                showUserMessage("Playlist deleted from YouTube Music")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not delete playlist"
                showUserMessage(msg)
            }
        }
    }

    fun addPlaylistToLibrary(playlist: Playlist) {
        viewModelScope.launch {
            val result = repository.addPlaylistToLibraryResult(playlist)
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlist.id)
                showUserMessage("Added '${playlist.name}' to Library")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not add playlist to Library"
                showUserMessage(msg)
            }
        }
    }

    fun removePlaylistFromLibrary(playlistId: String) {
        viewModelScope.launch {
            val result = repository.removePlaylistFromLibraryResult(playlistId)
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlistId)
                showUserMessage("Removed from Library")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not remove playlist from Library"
                showUserMessage(msg)
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, track: Track, position: Int? = null) {
        val pos = position ?: try {
            (selectedPlaylist.value?.takeIf { it.id == playlistId } ?: playlists.value.find { it.id == playlistId })
                ?.trackIds?.indexOf(track.id)?.takeIf { it >= 0 } ?: 0
        } catch (_: Exception) { 0 }

        val targetPl = selectedPlaylist.value?.takeIf { it.id == playlistId }
            ?: playlists.value.find { it.id == playlistId }
        if (targetPl != null && !targetPl.isEditable) {
            showUserMessage("Read-only playlist cannot be modified")
            return
        }

        _undoRemovalState.value = RemovedTrackInfo(playlistId, track, pos)
        undoExpirationJob?.cancel()
        undoExpirationJob = viewModelScope.launch {
            kotlinx.coroutines.delay(5000L)
            if (_undoRemovalState.value?.track?.id == track.id) {
                _undoRemovalState.value = null
            }
        }
        showUserMessage("Removing '${track.title}'...")

        viewModelScope.launch {
            val result = repository.removeTrackFromPlaylistResult(
                playlistId = playlistId,
                trackId = track.id,
                userId = repository.currentUserId.value,
                position = position
            )
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlistId)
                showUserMessage("Removed '${track.title}' from playlist")
            } else {
                _undoRemovalState.value = null
                undoExpirationJob?.cancel()
                val msg = result.exceptionOrNull()?.message ?: "Could not remove song"
                showUserMessage(msg)
            }
        }
    }

    fun removeMultipleTracksFromPlaylist(playlistId: String, trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        viewModelScope.launch {
            val result = repository.removeTracksFromPlaylistResult(playlistId, trackIds)
            _undoRemovalState.value = null
            undoExpirationJob?.cancel()
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlistId)
                val count = trackIds.size
                showUserMessage("Removed $count ${if (count == 1) "song" else "songs"} from playlist")
            } else {
                val msg = result.exceptionOrNull()?.message ?: "Could not remove songs"
                showUserMessage(msg)
            }
        }
    }

    fun reorderPlaylistTracks(playlistId: String, trackIds: List<String>) {
        viewModelScope.launch {
            val result = repository.reorderPlaylistTracks(
                playlistId = playlistId,
                trackIds = trackIds,
                ytMusicService = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
            )
            syncSelectedPlaylistOverride(playlistId)
            if (result.isFailure) {
                val msg = result.exceptionOrNull()?.message ?: "Could not reorder playlist on YouTube Music"
                showUserMessage(msg)
            }
        }
    }

    suspend fun searchTracksForPicker(query: String): List<Track> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        return try {
            val yt = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
            val tracks = yt.searchTracks(clean).getOrNull()?.map { it.toTrack() } ?: emptyList()
            if (tracks.isNotEmpty()) repository.registerTracks(tracks)
            tracks
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun syncLocalPlaylistToYouTube(playlistId: String) {
        viewModelScope.launch {
            showUserMessage("Syncing playlist to YouTube Music...")
            val yt = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
            val res = repository.syncLocalPlaylistToYouTubeMusic(playlistId, ytMusicService = yt)
            if (res.isSuccess) {
                val remoteId = res.getOrThrow()
                if (_selectedPlaylistId.value == playlistId) {
                    _selectedPlaylistId.value = remoteId
                }
                runCatching { repository.fetchUserPlaylists(forceRefresh = true) }
                showUserMessage("Playlist synced to YouTube Music")
            } else {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to sync playlist")
            }
        }
    }

    fun undoRemoveTrack() {
        val info = _undoRemovalState.value
        if (info == null) {
            showUserMessage("Undo is no longer available")
            return
        }
        _undoRemovalState.value = null
        undoExpirationJob?.cancel()
        viewModelScope.launch {
            val restored = repository.restoreTrackToPlaylist(info.playlistId, info.track, info.position)
            if (restored) {
                syncSelectedPlaylistOverride(info.playlistId)
                showUserMessage("Restored '${info.track.title}'")
            } else {
                showUserMessage("Could not restore song")
            }
        }
    }

    fun dismissUndo() {
        _undoRemovalState.value = null
        undoExpirationJob?.cancel()
    }

    fun getPlaylistTracks(playlistId: String): Flow<List<Track>> {
        return repository.getPlaylistTracks(playlistId)
    }

    fun openAddToPlaylist(track: Track) {
        _addToPlaylistTrack.value = track
        _activeTrackOptions.value = null
        viewModelScope.launch {
            repository.fetchUserPlaylists()
        }
    }

    fun closeAddToPlaylist() {
        _addToPlaylistTrack.value = null
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch {
            val plName = playlists.value.find { it.id == playlistId }?.name ?: "playlist"
            showUserMessage("Adding to $plName...")
            val result = repository.addTrackToPlaylistResult(playlistId, track)
            if (result.isSuccess) {
                syncSelectedPlaylistOverride(playlistId)
                showUserMessage("Added to $plName")
                try {
                    repository.fetchUserPlaylists(forceRefresh = true)
                    syncSelectedPlaylistOverride(playlistId)
                } catch (_: Exception) {}
            } else {
                val err = result.exceptionOrNull()
                if (err is IllegalStateException && err.message?.contains("already in playlist", ignoreCase = true) == true) {
                    showUserMessage("Already in $plName")
                } else {
                    val msg = err?.message ?: "Could not add to playlist"
                    showUserMessage(msg)
                }
            }
            closeAddToPlaylist()
        }
    }

    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        val track = repository.getTrackById(trackId)
        if (track != null) {
            addTrackToPlaylist(playlistId, track)
        } else {
            viewModelScope.launch {
                val plName = playlists.value.find { it.id == playlistId }?.name ?: "playlist"
                showUserMessage("Adding to $plName...")
                val result = repository.addTrackToPlaylistResult(playlistId, trackId)
                if (result.isSuccess) {
                    syncSelectedPlaylistOverride(playlistId)
                    showUserMessage("Added to $plName")
                    try {
                        repository.fetchUserPlaylists(forceRefresh = true)
                        syncSelectedPlaylistOverride(playlistId)
                    } catch (_: Exception) {}
                } else {
                    val err = result.exceptionOrNull()
                    if (err is IllegalStateException && err.message?.contains("already in playlist", ignoreCase = true) == true) {
                        showUserMessage("Already in $plName")
                    } else {
                        val msg = err?.message ?: "Could not add to playlist"
                        showUserMessage(msg)
                    }
                }
                closeAddToPlaylist()
            }
        }
    }

    fun createPlaylistAndAddTrack(name: String, description: String = "", track: Track, privacyStatus: String = "PRIVATE") {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            showUserMessage("Playlist name cannot be empty")
            return
        }
        viewModelScope.launch {
            showUserMessage("Creating playlist on YouTube Music...")
            repository.persistTrackMetadata(track)
            val createRes = repository.createPlaylistResult(
                name = trimmed,
                description = description.trim(),
                privacyStatus = privacyStatus,
                initialTrackIds = listOf(track.id)
            )
            if (createRes.isSuccess) {
                showUserMessage("Created '$trimmed' and added '${track.title}'")
                try {
                    repository.fetchUserPlaylists(forceRefresh = true)
                } catch (_: Exception) {}
            } else {
                val msg = createRes.exceptionOrNull()?.message ?: "Could not create playlist"
                showUserMessage(msg)
            }
            closeAddToPlaylist()
        }
    }

    fun createPlaylistAndAddTrack(name: String, description: String = "", trackId: String, privacyStatus: String = "PRIVATE") {
        val track = repository.getTrackById(trackId)
        if (track != null) {
            createPlaylistAndAddTrack(name, description, track, privacyStatus)
        } else {
            val trimmed = name.trim()
            if (trimmed.isBlank()) {
                showUserMessage("Playlist name cannot be empty")
                return
            }
            viewModelScope.launch {
                showUserMessage("Creating playlist on YouTube Music...")
                val createRes = repository.createPlaylistResult(
                    name = trimmed,
                    description = description.trim(),
                    privacyStatus = privacyStatus,
                    initialTrackIds = listOf(trackId)
                )
                if (createRes.isSuccess) {
                    showUserMessage("Created '$trimmed' and added track")
                    try {
                        repository.fetchUserPlaylists(forceRefresh = true)
                    } catch (_: Exception) {}
                } else {
                    val msg = createRes.exceptionOrNull()?.message ?: "Could not create playlist"
                    showUserMessage(msg)
                }
                closeAddToPlaylist()
            }
        }
    }

    // Search Actions
    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _unifiedSearchResult.value = UnifiedSearchResult()
            _searchSuggestions.value = emptyList()
            _searchErrorMessage.value = null
            _isSearching.value = false
        } else {
            // Immediate suggestions preview
            _searchSuggestions.value = searchEngine.generateSuggestions(
                query = query,
                recentSearches = _recentSearches.value
            )
            executeSearch(query, _selectedSearchFilter.value, isFilterChange = false)
        }
    }

    fun setSearchFilter(filter: String) {
        if (_selectedSearchFilter.value == filter) return
        _selectedSearchFilter.value = filter
        val currentQuery = _searchQuery.value.trim()
        if (currentQuery.isNotBlank()) {
            executeSearch(currentQuery, filter, isFilterChange = true)
        }
    }

    private fun executeSearch(query: String, filter: String, isFilterChange: Boolean) {
        searchJob?.cancel()
        val cacheKey = "${query.trim().lowercase()}_${filter.lowercase()}"
        val cached = searchCache.get(cacheKey)
        if (cached != null) {
            val sortedCached = cached.applySorting(_selectedSearchSort.value)
            _unifiedSearchResult.value = sortedCached
            _searchResults.value = sortedCached.tracks
            _isSearching.value = false
            if (!isFilterChange) return
        }

        searchJob = viewModelScope.launch {
            if (cached == null) {
                _isSearching.value = true
            }
            if (!isFilterChange) {
                kotlinx.coroutines.delay(300L) // 300ms debounce when typing
            }
            try {
                val userId = repository.currentUserId.value.takeIf { it.isNotBlank() } ?: "default"
                val category = SearchCategory.fromLabel(filter)
                val result = searchEngine.search(query, userId, category)
                if (_searchQuery.value != query || _selectedSearchFilter.value != filter) return@launch

                searchCache.put(cacheKey, result)
                val sortedResult = result.applySorting(_selectedSearchSort.value)
                _unifiedSearchResult.value = sortedResult
                _searchResults.value = sortedResult.tracks
                _searchSuggestions.value = searchEngine.generateSuggestions(
                    query = query,
                    tracks = result.tracks,
                    artists = result.artists,
                    albums = result.albums,
                    recentSearches = _recentSearches.value
                )
                _searchErrorMessage.value = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_unifiedSearchResult.value.isEmpty && _searchQuery.value == query) {
                    _searchErrorMessage.value = e.localizedMessage ?: "Failed to complete search. Tap retry."
                }
            } finally {
                if (_searchQuery.value == query && _selectedSearchFilter.value == filter) {
                    _isSearching.value = false
                }
            }
        }
    }

    fun loadMoreSearchResults() {
        val currentToken = _unifiedSearchResult.value.continuationToken
        if (currentToken.isNullOrBlank() || _isSearching.value || _isLoadingMoreSearch.value) return
        val currentQuery = _searchQuery.value
        val currentFilter = _selectedSearchFilter.value

        viewModelScope.launch {
            _isLoadingMoreSearch.value = true
            try {
                val category = SearchCategory.fromLabel(currentFilter)
                val pageResult = searchEngine.searchContinuation(currentToken, category)
                if (_searchQuery.value != currentQuery || _selectedSearchFilter.value != currentFilter) return@launch

                val current = _unifiedSearchResult.value
                val combinedTracks = (current.tracks + pageResult.tracks).distinctBy { it.id }
                val combinedArtists = (current.artists + pageResult.artists).distinctBy { it.id }
                val combinedAlbums = (current.albums + pageResult.albums).distinctBy { it.id }
                val combinedPlaylists = (current.playlists + pageResult.playlists).distinctBy { it.id }

                val updated = current.copy(
                    tracks = combinedTracks,
                    artists = combinedArtists,
                    albums = combinedAlbums,
                    playlists = combinedPlaylists,
                    continuationToken = pageResult.continuationToken
                )
                _unifiedSearchResult.value = updated
                _searchResults.value = combinedTracks
            } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "Failed to load more search results", e)
            } finally {
                _isLoadingMoreSearch.value = false
            }
        }
    }

    fun setSearchSort(sort: SearchSortOrder) {
        _selectedSearchSort.value = sort
        _unifiedSearchResult.update { it.applySorting(sort) }
        _searchResults.value = _unifiedSearchResult.value.tracks
    }

    fun setSearchSort(sortLabel: String) {
        setSearchSort(SearchSortOrder.fromLabel(sortLabel))
    }

    private fun refreshRecentSearchesState(userId: String) {
        val items = runCatching { searchHistoryRepository.getRecentSearchItems(userId) }.getOrDefault(emptyList())
        _recentSearchItems.value = items
        _recentSearches.value = items.map { it.query }
    }

    fun addRecentSearch(query: String, category: String = _selectedSearchFilter.value) {
        if (query.isNotBlank()) {
            val userId = repository.currentUserId.value.takeIf { it.isNotBlank() } ?: "default"
            searchHistoryRepository.addRecentSearch(userId, query, category)
            refreshRecentSearchesState(userId)
        }
    }

    fun selectRecentSearchItem(item: com.example.data.repository.SearchHistoryItem) {
        val validFilters = setOf("All", "Songs", "Videos", "Artists", "Albums", "Playlists")
        if (item.category in validFilters) {
            _selectedSearchFilter.value = item.category
        }
        onSearchQueryChanged(item.query)
    }

    fun removeRecentSearch(query: String) {
        val userId = repository.currentUserId.value.takeIf { it.isNotBlank() } ?: "default"
        searchHistoryRepository.removeRecentSearch(userId, query)
        refreshRecentSearchesState(userId)
    }

    fun clearRecentSearches() {
        val userId = repository.currentUserId.value.takeIf { it.isNotBlank() } ?: "default"
        searchHistoryRepository.clearRecentSearches(userId)
        _recentSearchItems.value = emptyList()
        _recentSearches.value = emptyList()
    }

    fun retrySearch() {
        val currentQuery = _searchQuery.value
        if (currentQuery.isNotBlank()) {
            onSearchQueryChanged(currentQuery)
        }
    }

    fun addYouTubeAccount(name: String, email: String, cookie: String, avatarUrl: String = "") {
        val account = com.example.service.integrations.ytmusic.YtAccount(
            id = "yt_acc_${System.currentTimeMillis()}",
            name = name,
            email = email,
            cookie = cookie,
            avatarUrl = avatarUrl,
            isActive = true
        )
        val current = _ytAccounts.value.toMutableList()
        current.removeAll { it.email == email && email.isNotBlank() }
        current.add(account)
        val mapped = current.map { it.copy(isActive = it.id == account.id) }
        _ytAccounts.value = mapped
        _activeYtAccount.value = account
        com.example.FlinsApplication.instance?.let { app ->
            com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app).addOrUpdateAccount(account)
        }
        showUserMessage("Linked YouTube Music: $name")
        syncYouTubeMusicLibrary()
    }

    fun switchYouTubeAccount(accountId: String) {
        val current = _ytAccounts.value
        val target = current.firstOrNull { it.id == accountId } ?: return
        val mapped = current.map { it.copy(isActive = it.id == target.id) }
        _ytAccounts.value = mapped
        _activeYtAccount.value = target.copy(isActive = true)
        com.example.FlinsApplication.instance?.let { app ->
            com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app).switchAccount(accountId)
        }
        showUserMessage("Switched to ${target.name}")
        syncYouTubeMusicLibrary()
    }

    fun removeYouTubeAccount(accountId: String) {
        val current = _ytAccounts.value.toMutableList()
        current.removeAll { it.id == accountId }
        val nextActive = current.firstOrNull()?.copy(isActive = true)
        _ytAccounts.value = current.map { it.copy(isActive = it.id == nextActive?.id) }
        _activeYtAccount.value = nextActive
        com.example.FlinsApplication.instance?.let { app ->
            com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app).removeAccount(accountId)
        }
        showUserMessage("Account removed")
    }

    fun addYouTubeAccountFromCookie(cookie: String, onResult: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch {
            val app = com.example.FlinsApplication.instance
            if (app == null) {
                onResult?.invoke(false, "Application context unavailable")
                return@launch
            }
            val mgr = com.example.service.integrations.ytmusic.YtAccountManager.getInstance(app)
            val result = mgr.addAccountFromCookie(cookie)
            if (result.isSuccess) {
                val acc = result.getOrThrow()
                _ytAccounts.value = mgr.accounts.value
                _activeYtAccount.value = acc
                showUserMessage("Linked YouTube Music: ${acc.name}")
                syncYouTubeMusicLibrary()
                onResult?.invoke(true, acc.name)
            } else {
                val err = result.exceptionOrNull()?.message ?: "Authentication failed"
                showUserMessage("Sign-in failed: $err")
                onResult?.invoke(false, err)
            }
        }
    }

    fun syncYouTubeMusicLibrary() {
        if (_isSyncingYtLibrary.value) return
        viewModelScope.launch {
            _isSyncingYtLibrary.value = true
            _librarySyncError.value = null
            try {
                val service = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                val targetUserId = repository.currentUserId.value.takeIf { it.isNotBlank() } ?: run {
                    _librarySyncError.value = "Sign in to sync your YouTube Music library"
                    return@launch
                }
                val result = repository.syncYouTubeMusicLibrary(service, targetUserId)
                if (result.isSuccess) {
                    val count = result.getOrNull() ?: 0
                    if (count > 0) {
                        showUserMessage("Synced $count items from YouTube Music")
                    } else {
                        showUserMessage("YouTube Music library up to date")
                    }
                } else {
                    val msg = result.exceptionOrNull()?.message ?: "Failed to sync YouTube Music library"
                    _librarySyncError.value = msg
                    showUserMessage(msg)
                }
            } catch (e: Exception) {
                val msg = e.message ?: "YouTube Music sync failed"
                _librarySyncError.value = msg
                android.util.Log.w("MainViewModel", "syncYouTubeMusicLibrary failed: $msg")
            } finally {
                _isSyncingYtLibrary.value = false
            }
        }
    }

    // Listen Together Actions
    fun createRoom(name: String, isPublic: Boolean) {
        viewModelScope.launch {
            val hostName = userProfile.value.name
            val result = realtimeService.createRoom(name, isPublic, hostName)
            if (result.isSuccess) {
                closeCreateRoomSheet()
            }
        }
    }

    private var joinRoomJob: kotlinx.coroutines.Job? = null

    fun joinRoom(code: String) {
        if (joinRoomJob?.isActive == true) return
        joinRoomJob = viewModelScope.launch {
            val participantName = userProfile.value.name
            val result = realtimeService.joinRoom(code, participantName)
            if (result.isSuccess) {
                _joinErrorMessage.value = null
                closeJoinRoomSheet()
            } else {
                _joinErrorMessage.value = result.exceptionOrNull()?.message ?: "Room not found. Check the code and try again."
            }
        }
    }

    fun leaveRoom() {
        android.util.Log.i("MainViewModel", "[TOGETHER_DIAG] Explicit leaveRoom triggered by user")
        viewModelScope.launch {
            realtimeService.leaveRoom()
        }
    }

    fun endRoom() {
        android.util.Log.i("MainViewModel", "[TOGETHER_DIAG] Host deliberate endRoom triggered by user")
        viewModelScope.launch {
            realtimeService.endRoom()
            showUserMessage("Party ended for everyone")
        }
    }

    fun addTrackToRoomQueue(track: Track) {
        viewModelScope.launch {
            repository.registerTrack(track)
            val res = realtimeService.addToQueue(track)
            if (res.isSuccess) {
                showUserMessage("Added to party queue: ${track.title}")
            }
        }
    }

    fun removeTrackFromRoomQueue(opId: String) {
        viewModelScope.launch {
            realtimeService.removeFromQueue(opId)
        }
    }

    fun reorderRoomQueue(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            realtimeService.reorderQueue(fromIndex, toIndex)
        }
    }

    fun sendChatMessage(text: String, shareCurrentTrack: Boolean = false) {
        viewModelScope.launch {
            val trackToShare = if (shareCurrentTrack) playbackService.uiState.value.currentTrack else null
            val res = realtimeService.sendChatMessage(text, trackToShare)
            if (res.isFailure) {
                val errorMsg = res.exceptionOrNull()?.message ?: "Failed to send chat message"
                showUserMessage(errorMsg)
            }
        }
    }

    fun sendReaction(type: String) {
        viewModelScope.launch {
            realtimeService.sendReaction(type)
        }
    }

    fun refreshPublicRooms(query: String = "") {
        viewModelScope.launch {
            _isRefreshingPublicRooms.value = true
            val result = realtimeService.getPublicRooms(query)
            if (result.isSuccess) {
                _publicRooms.value = result.getOrDefault(emptyList())
            }
            _isRefreshingPublicRooms.value = false
        }
    }

    fun createRoomAdvanced(
        name: String,
        description: String = "",
        visibility: String = "PUBLIC",
        coverUrl: String = "",
        maxParticipants: Int = 20
    ) {
        viewModelScope.launch {
            val hostName = userProfile.value.name
            val result = realtimeService.createRoomAdvanced(
                name = name,
                description = description,
                visibility = visibility,
                coverUrl = coverUrl,
                maxParticipants = maxParticipants,
                hostName = hostName
            )
            if (result.isSuccess) {
                closeCreateRoomSheet()
                showUserMessage("Room created: ${result.getOrNull()?.name}")
            } else {
                showUserMessage(result.exceptionOrNull()?.message ?: "Failed to create room")
            }
        }
    }

    fun transferRoomHost(targetUserId: String) {
        viewModelScope.launch {
            val res = realtimeService.transferHost(targetUserId)
            if (res.isSuccess) {
                showUserMessage("Host privileges transferred")
            } else {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to transfer host")
            }
        }
    }

    fun kickRoomParticipant(targetUserId: String) {
        viewModelScope.launch {
            val res = realtimeService.kickParticipant(targetUserId)
            if (res.isSuccess) {
                showUserMessage("Participant removed from room")
            } else {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to remove participant")
            }
        }
    }

    fun toggleRoomLock() {
        val room = activeRoom.value ?: return
        val newLock = !room.isLocked
        viewModelScope.launch {
            val res = realtimeService.setRoomLock(newLock)
            if (res.isSuccess) {
                showUserMessage(if (newLock) "Room locked: new participants cannot join" else "Room unlocked")
            }
        }
    }

    fun toggleChatMute() {
        val room = activeRoom.value ?: return
        val newMute = !room.isChatMuted
        viewModelScope.launch {
            val res = realtimeService.setChatMuted(newMute)
            if (res.isSuccess) {
                showUserMessage(if (newMute) "Chat muted for participants" else "Chat unmuted")
            }
        }
    }

    fun deleteRoomChatMessage(messageId: String) {
        viewModelScope.launch {
            realtimeService.deleteChatMessage(messageId)
        }
    }

    fun submitSongRequest(track: Track) {
        viewModelScope.launch {
            val res = realtimeService.submitSongRequest(track)
            if (res.isSuccess) {
                showUserMessage("Song requested: ${track.title}")
            } else {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to request song")
            }
        }
    }

    fun reviewSongRequest(requestId: String, approved: Boolean) {
        viewModelScope.launch {
            val res = realtimeService.reviewSongRequest(requestId, approved)
            if (res.isSuccess) {
                showUserMessage(if (approved) "Song request approved" else "Song request rejected")
            }
        }
    }

    fun setRoomPlaybackModes(repeatMode: String, shuffleMode: Boolean) {
        viewModelScope.launch {
            realtimeService.setPlaybackModes(repeatMode, shuffleMode)
        }
    }

    fun isRoomHost(): Boolean = realtimeService.isHost()

    fun nextInRoomOrLocal() {
        val room = activeRoom.value
        if (room != null && room.sharedQueue.isNotEmpty()) {
            val nextQueueItem = room.sharedQueue.first()
            playTrack(nextQueueItem.track)
            viewModelScope.launch {
                realtimeService.advanceQueue()
            }
        } else {
            next()
        }
    }

    fun selectTrackInRoom(track: Track, opId: String? = null) {
        android.util.Log.i("MainViewModel", "[TOGETHER_DIAG] selectTrackInRoom requested: trackId=${track.id}, opId=$opId")
        viewModelScope.launch {
            repository.registerTrack(track)
            playbackService.playTrack(track)
            lastRequestedSyncTrackId = track.id
            realtimeService.changeTrack(track, opId)
        }
    }


    // Settings Navigation & Preferences
    fun openAdminDashboard() {
        val account = _activeYtAccount.value
        val authorized = AdminDashboardViewModel.isAccountAdmin(account)
        if (!authorized) {
            android.util.Log.w(
                "AdminAudit",
                "Rejected admin dashboard access for id=${account?.id ?: "none"} handleOrEmail=${account?.email ?: "none"}"
            )
            _isAdminDashboardOpen.value = false
            showUserMessage("Admin access requires an authorized verified account")
            return
        }
        android.util.Log.i(
            "AdminAudit",
            "Granted admin dashboard access for id=${account?.id} handleOrEmail=${account?.email}"
        )
        _isImportPlaylistOpen.value = false
        _isAdminDashboardOpen.value = true
    }

    fun closeAdminDashboard() {
        _isAdminDashboardOpen.value = false
    }

    fun openSettings() {
        _isImportPlaylistOpen.value = false
        _isSettingsOpen.value = true
    }

    fun closeSettings() {
        _isSettingsOpen.value = false
    }

    fun updateThemeMode(mode: String) {
        viewModelScope.launch {
            repository.updateThemeMode(mode)
        }
    }

    fun updateActiveTrackLyrics(trackId: String, lines: List<com.example.model.LyricsLine>) {
        playbackService.updateCurrentTrackLyrics(trackId, lines)
        showUserMessage("Updated track lyrics")
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearAppCache(context: Context? = null) {
        repository.clearCache()
        if (context != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { com.example.service.cache.StreamUrlDiskCache.getInstance(context).clear() }
                runCatching {
                    java.io.File(context.cacheDir, "lyrics_cache").deleteRecursively()
                    java.io.File(context.cacheDir, "shares").deleteRecursively()
                    java.io.File(context.cacheDir, "autoeq_index.md").delete()
                }
                runCatching {
                    com.example.service.cache.AudioCacheManager.release()
                    java.io.File(context.cacheDir, "media3_audio_cache").deleteRecursively()
                }
                runCatching {
                    val loader = coil.Coil.imageLoader(context)
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
            }
        }
    }

    // --- Real Listening Telemetry, Analytics, Monthly Recap & Yearly Wrapped ---

    private fun recordListeningTick(track: Track, elapsedMs: Long) {
        val safeElapsedMs = elapsedMs.coerceIn(0L, 2_000L)
        if (safeElapsedMs <= 0L || track.id.isBlank()) return
        val uid = repository.currentUserId.value.ifBlank { "guest_local" }
        var toFlush: Triple<String, Track, Pair<Long, Long>>? = null
        synchronized(sessionLock) {
            if (activeTelemetryTrack?.id != track.id || activeTelemetryUserId != uid) {
                val prev = activeTelemetryTrack
                if (prev != null && activeTelemetryListenedMs >= 10_000L && activeTelemetryUserId.isNotBlank()) {
                    toFlush = Triple(activeTelemetryUserId, prev, activeTelemetryStartMs to activeTelemetryListenedMs)
                }
                activeTelemetryTrack = track
                activeTelemetryStartMs = System.currentTimeMillis()
                activeTelemetryListenedMs = safeElapsedMs
                activeTelemetryUserId = uid
            } else {
                activeTelemetryTrack = track
                activeTelemetryListenedMs += safeElapsedMs
            }
        }
        toFlush?.let { (u, tr, timing) ->
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    analyticsRepository.recordListeningSession(u, tr, timing.first, timing.second)
                }
            }
        }
    }

    fun onAppBackgrounded() {
        flushActiveTelemetrySnapshot()
    }

    private fun flushActiveTelemetrySnapshot() {
        var toFlush: Triple<String, Track, Pair<Long, Long>>? = null
        synchronized(sessionLock) {
            val prev = activeTelemetryTrack
            if (prev != null && activeTelemetryListenedMs >= 10_000L && activeTelemetryUserId.isNotBlank()) {
                toFlush = Triple(activeTelemetryUserId, prev, activeTelemetryStartMs to activeTelemetryListenedMs)
            }
        }
        toFlush?.let { (u, tr, timing) ->
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { analyticsRepository.recordListeningSession(u, tr, timing.first, timing.second) }
            }
        }
    }

    private fun effectiveAnalyticsUserId(): String = repository.currentUserId.value.ifBlank { "guest_local" }

    private fun enrichSongStats(
        stats: List<com.example.service.analytics.RankedItemStat>,
        knownTracksById: Map<String, Track>
    ): List<com.example.service.analytics.RankedItemStat> = stats.map { s ->
        if (s.artwork.isNotBlank()) s else s.copy(artwork = knownTracksById[s.id]?.displayArtwork.orEmpty())
    }

    private fun enrichArtistStats(
        stats: List<com.example.service.analytics.RankedItemStat>,
        knownArtists: List<Artist>
    ): List<com.example.service.analytics.RankedItemStat> = stats.map { s ->
        // Never substitute track cover artwork onto artists when no verified artist portrait exists
        val portrait = repository.getArtistById(s.id)?.displayArtwork?.takeIf { it.isNotBlank() }
            ?: knownArtists.find {
                (s.id.isNotBlank() && !s.id.startsWith("art_") && it.id == s.id) ||
                    it.name.equals(s.title, ignoreCase = true)
            }?.displayArtwork?.takeIf { it.isNotBlank() }
            ?: ""
        if (portrait.isNotBlank()) s.copy(artwork = portrait) else s.copy(artwork = "")
    }

    private fun enrichAlbumStats(
        stats: List<com.example.service.analytics.RankedItemStat>,
        knownAlbums: List<Album>
    ): List<com.example.service.analytics.RankedItemStat> = stats.map { s ->
        if (s.artwork.isNotBlank()) {
            s
        } else {
            val albumArt = repository.getAlbumById(s.id)?.displayArtwork?.takeIf { it.isNotBlank() }
                ?: knownAlbums.find {
                    it.id == s.id || it.title.equals(s.title, ignoreCase = true)
                }?.displayArtwork?.takeIf { it.isNotBlank() }
                ?: ""
            s.copy(artwork = albumArt)
        }
    }

    fun refreshAnalyticsReports() {
        flushActiveTelemetrySnapshot()
        viewModelScope.launch(Dispatchers.IO) {
            val uid = effectiveAnalyticsUserId()
            val events = runCatching { analyticsRepository.getAllEvents(uid) }.getOrDefault(emptyList())
            val curRange = _analyticsRange.value
            val (ry, rm) = _recapYearMonth.value
            val nowYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

            val knownTracksById = repository.getAllKnownTracks().associateBy { it.id }
            val knownArtists = repository.artists
            val knownAlbums = repository.albums

            val rawAnalytics = com.example.service.analytics.AnalyticsEngine.buildAnalyticsReport(events, curRange)
            _analyticsReport.value = rawAnalytics.copy(
                topSongs = enrichSongStats(rawAnalytics.topSongs, knownTracksById),
                topArtists = enrichArtistStats(rawAnalytics.topArtists, knownArtists),
                topAlbums = enrichAlbumStats(rawAnalytics.topAlbums, knownAlbums)
            )

            val rawRecap = com.example.service.analytics.AnalyticsEngine.buildMonthlyRecap(events, ry, rm)
            val ytHistory = if (_isMonthlyRecapOpen.value && _activeYtAccount.value != null) {
                runCatching {
                    com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                        .getUserHistory()
                        .getOrNull()
                        .orEmpty()
                        .map { it.toTrack() }
                }.getOrDefault(emptyList())
            } else {
                _monthlyRecapReport.value.ytHistoryTracks
            }
            _monthlyRecapReport.value = rawRecap.copy(
                topTracks = enrichSongStats(rawRecap.topTracks, knownTracksById),
                topArtists = enrichArtistStats(rawRecap.topArtists, knownArtists),
                topAlbums = enrichAlbumStats(rawRecap.topAlbums, knownAlbums),
                ytHistoryTracks = ytHistory
            )

            val rawWrapped = com.example.service.analytics.AnalyticsEngine.buildWrappedReport(events, _wrappedYear.value)
            val wSongs = enrichSongStats(rawWrapped.topSongs, knownTracksById)
            val wArtists = enrichArtistStats(rawWrapped.topArtists, knownArtists)
            val wAlbums = enrichAlbumStats(rawWrapped.topAlbums, knownAlbums)
            _wrappedReport.value = rawWrapped.copy(
                topSongs = wSongs,
                topArtists = wArtists,
                topArtist = wArtists.firstOrNull(),
                topAlbums = wAlbums,
                topAlbum = wAlbums.firstOrNull()
            )

            val rawHub = com.example.service.analytics.AnalyticsEngine.buildRecapHubSummary(events)
            val hubOverall = rawHub.overallReport.copy(
                topSongs = enrichSongStats(rawHub.overallReport.topSongs, knownTracksById),
                topArtists = enrichArtistStats(rawHub.overallReport.topArtists, knownArtists),
                topAlbums = enrichAlbumStats(rawHub.overallReport.topAlbums, knownAlbums)
            )
            _recapHubSummary.value = rawHub.copy(
                overallReport = hubOverall,
                recentlyDiscovered = enrichSongStats(rawHub.recentlyDiscovered, knownTracksById)
            )
        }
    }

    fun openRecapHub() {
        _isRecapHubOpen.value = true
        refreshAnalyticsReports()
    }

    fun closeRecapHub() {
        _isRecapHubOpen.value = false
    }

    fun openMonthlyRecapFor(year: Int, monthZeroBased: Int) {
        _recapYearMonth.value = year to monthZeroBased
        openMonthlyRecap()
    }

    fun openWrappedFor(year: Int) {
        _wrappedYear.value = year
        openWrapped()
    }

    fun openLikedSongsPlaylist() {
        _isImportPlaylistOpen.value = false
        _subScreenStack.update { it + SubScreenDestination.PlaylistScreen("liked_songs_virtual") }
        _isFullPlayerVisible.value = false
    }

    fun openAnalytics() {
        _isAnalyticsOpen.value = true
        refreshAnalyticsReports()
    }

    fun closeAnalytics() { _isAnalyticsOpen.value = false }

    fun setAnalyticsRange(range: com.example.service.analytics.AnalyticsRange) {
        _analyticsRange.value = range
        refreshAnalyticsReports()
    }

    fun openMonthlyRecap() {
        _isMonthlyRecapOpen.value = true
        refreshAnalyticsReports()
    }

    fun closeMonthlyRecap() { _isMonthlyRecapOpen.value = false }

    fun stepRecapMonth(deltaMonths: Int) {
        val (yr, mo) = _recapYearMonth.value
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.YEAR, yr)
            set(java.util.Calendar.MONTH, mo)
            add(java.util.Calendar.MONTH, deltaMonths)
        }
        _recapYearMonth.value = cal.get(java.util.Calendar.YEAR) to cal.get(java.util.Calendar.MONTH)
        refreshAnalyticsReports()
    }

    fun playRecapPlaylist(shuffle: Boolean) {
        val stats = _monthlyRecapReport.value.topTracks
        if (stats.isEmpty()) return
        val known = repository.getAllKnownTracks().associateBy { it.id }
        val resolved = stats.map { s ->
            known[s.id] ?: Track(id = s.id, title = s.title, artist = s.subtitle, artwork = s.artwork, durationSeconds = 0)
        }
        val queue = if (shuffle) resolved.shuffled() else resolved
        if (queue.isNotEmpty()) {
            repository.registerTracks(queue)
            playbackService.playTrack(queue.first(), queue)
        }
    }

    fun openSongDetails(trackId: String) {
        if (trackId.isBlank()) return
        val known = repository.getTrackById(trackId) ?: repository.getAllKnownTracks().find { it.id == trackId }
        val stat = (
            _monthlyRecapReport.value.topTracks +
            _wrappedReport.value.topSongs +
            _analyticsReport.value.topSongs +
            _recapHubSummary.value.overallReport.topSongs +
            _recapHubSummary.value.recentlyDiscovered
        ).find { it.id == trackId }
        val target = known ?: stat?.let {
            Track(id = it.id, title = it.title, artist = it.subtitle, artwork = it.artwork, durationSeconds = 0)
        } ?: _monthlyRecapReport.value.ytHistoryTracks.find { it.id == trackId }
        _activeSongDetails.value = target
    }

    fun closeSongDetails() {
        _activeSongDetails.value = null
    }

    fun playStatTrack(trackId: String) {
        if (trackId.isBlank()) return
        val known = repository.getAllKnownTracks().find { it.id == trackId }
        val stat = (
            _monthlyRecapReport.value.topTracks +
            _wrappedReport.value.topSongs +
            _analyticsReport.value.topSongs +
            _recapHubSummary.value.overallReport.topSongs +
            _recapHubSummary.value.recentlyDiscovered
        ).find { it.id == trackId }
        val target = known ?: stat?.let {
            Track(id = it.id, title = it.title, artist = it.subtitle, artwork = it.artwork, durationSeconds = 0)
        } ?: return
        repository.registerTracks(listOf(target))
        playbackService.playTrack(target, listOf(target))
    }

    fun saveRecapAsPlaylist() {
        val recap = _monthlyRecapReport.value
        if (recap.topTracks.isEmpty()) return
        val trackIds = recap.topTracks.map { it.id }
        viewModelScope.launch {
            val res = repository.createPlaylistResult(
                name = "${recap.monthLabel} Recap",
                description = "Top tracks from ${recap.monthLabel} on Anyfy",
                artwork = recap.topTracks.firstOrNull()?.artwork ?: "",
                privacyStatus = "PRIVATE",
                initialTrackIds = trackIds
            )
            if (res.isSuccess) {
                showUserMessage("Saved '${recap.monthLabel} Recap' playlist")
                runCatching { repository.fetchUserPlaylists(forceRefresh = true) }
            } else {
                showUserMessage(res.exceptionOrNull()?.message ?: "Failed to save Recap playlist")
            }
        }
    }

    fun openWrapped() {
        _isWrappedOpen.value = true
        refreshAnalyticsReports()
    }

    fun closeWrapped() { _isWrappedOpen.value = false }

    fun shareListeningReceipt(context: Context) {
        val report = _analyticsReport.value
        if (report.totalPlays == 0) {
            showUserMessage("Listen to some tracks first to generate your receipt")
            return
        }
        val bmp = com.example.ui.screens.analytics.ReceiptBitmapExporter.renderReceiptBitmap(report, userProfile.value.name)
        val ok = com.example.ui.screens.analytics.ReceiptBitmapExporter.shareBitmap(
            context = context,
            bitmap = bmp,
            filename = "anyfy_listening_receipt.png",
            title = "Share Anyfy Listening Receipt"
        )
        if (!ok) showUserMessage("Unable to share listening receipt")
    }

    fun shareWrappedCard(context: Context, slideIndex: Int? = null, slideKind: String? = null) {
        val report = _wrappedReport.value
        if (!report.hasEnoughData) return
        val userName = userProfile.value.name
        viewModelScope.launch {
            val bmp = com.example.ui.screens.analytics.ReceiptBitmapExporter.renderWrappedCardWithArtworkBitmap(
                context = context,
                report = report,
                userName = userName,
                slideKind = slideKind,
                slideIndex = slideIndex
            )
            val suffix = if (slideIndex != null) "_slide${slideIndex + 1}" else ""
            val ok = com.example.ui.screens.analytics.ReceiptBitmapExporter.shareBitmap(
                context = context,
                bitmap = bmp,
                filename = "anyfy_wrapped_${report.year}${suffix}.png",
                title = "Share Anyfy Wrapped ${report.year}"
            )
            if (!ok) showUserMessage("Unable to share Wrapped card")
        }
    }

    fun shareMonthlyRecapCard(context: Context) {
        val recap = _monthlyRecapReport.value
        if (recap.totalPlays == 0) {
            showUserMessage("No listening history for ${recap.monthLabel}")
            return
        }
        val bmp = com.example.ui.screens.analytics.ReceiptBitmapExporter.renderMonthlyRecapBitmap(
            recap = recap,
            userName = userProfile.value.name
        )
        val ok = com.example.ui.screens.analytics.ReceiptBitmapExporter.shareBitmap(
            context = context,
            bitmap = bmp,
            filename = "anyfy_recap_${recap.year}_${recap.monthZeroBased + 1}.png",
            title = "Share ${recap.monthLabel} Recap"
        )
        if (!ok) showUserMessage("Unable to share Monthly Recap")
    }

    fun clearAnalyticsOlderThanDays(days: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = analyticsRepository.pruneOlderThanDays(effectiveAnalyticsUserId(), days)
            refreshAnalyticsReports()
            showUserMessage("Removed $removed older listening events")
        }
    }

    fun clearAllAnalytics() {
        viewModelScope.launch(Dispatchers.IO) {
            analyticsRepository.clearAllHistory(effectiveAnalyticsUserId())
            synchronized(sessionLock) {
                activeTelemetryTrack = null
                activeTelemetryListenedMs = 0L
            }
            refreshAnalyticsReports()
            showUserMessage("Cleared listening analytics history")
        }
    }

    // --- Replay Mix Controls ---

    fun openReplayMix() {
        _isReplayMixOpen.value = true
        loadReplayMix(enrichRemote = false)
    }

    fun closeReplayMix() {
        _isReplayMixOpen.value = false
    }

    fun selectReplayVariant(variant: com.example.service.mix.ReplayMixVariant) {
        _selectedReplayVariant.value = variant
        loadReplayMix(enrichRemote = false)
    }

    fun refreshReplayMix() {
        loadReplayMix(enrichRemote = true)
    }

    private fun loadReplayMix(enrichRemote: Boolean) {
        flushActiveTelemetrySnapshot()
        viewModelScope.launch(Dispatchers.IO) {
            _isRefreshingReplayMix.value = true
            try {
                val uid = effectiveAnalyticsUserId()
                val events = runCatching { analyticsRepository.getAllEvents(uid) }.getOrDefault(emptyList())
                val knownList = repository.getAllKnownTracks()
                val knownMap = knownList.associateBy { it.id }
                val likedIdsSet = likedTrackIds.value
                val liked = knownList.filter { likedIdsSet.contains(it.id) }
                val base = com.example.service.mix.ReplayMixEngine.generateFromHistory(
                    events = events,
                    recentlyPlayed = recentlyPlayed.value,
                    likedTracks = liked,
                    knownTracksById = knownMap,
                    variant = _selectedReplayVariant.value
                )
                val finalMix = if (enrichRemote && base.tracks.isNotEmpty()) {
                    com.example.service.mix.ReplayMixEngine.enrichWithRelatedTracks(
                        baseResult = base,
                        ytMusicService = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                    )
                } else base
                if (finalMix.tracks.isNotEmpty()) {
                    repository.registerTracks(finalMix.tracks)
                }
                _replayMixResult.value = finalMix
            } finally {
                _isRefreshingReplayMix.value = false
            }
        }
    }

    fun playReplayMix(shuffle: Boolean) {
        val list = _replayMixResult.value.tracks
        if (list.isEmpty()) return
        val q = if (shuffle) list.shuffled() else list
        playbackService.playTrack(q.first(), q)
    }

    fun addReplayMixToQueue() {
        val list = _replayMixResult.value.tracks
        if (list.isEmpty()) return
        addListToQueue(list, "Replay Mix tracks")
    }
}
