package com.example.service

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.example.model.Track
import com.example.service.diagnostics.PlaybackDiagnosticLogger
import com.example.service.diagnostics.PlaybackLatencyTracker
import com.example.service.integrations.LiveYouTubeService
import com.example.service.integrations.YouTubeService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

enum class PlayerStatus {
    IDLE,
    EXTRACTING,
    CONNECTING,
    BUFFERING,
    READY,
    PLAYING,
    PAUSED,
    RECONNECTING,
    ERROR,
    UNAVAILABLE,
    LOADING; // Preserved for backwards compatibility

    val isPlayingState: Boolean
        get() = this == PLAYING

    val isLoadingState: Boolean
        get() = this == EXTRACTING || this == CONNECTING || this == BUFFERING || this == RECONNECTING || this == LOADING
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val status: PlayerStatus = PlayerStatus.IDLE,
    val errorMessage: String? = null,
    val retryAttempt: Int = 0,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isShuffle: Boolean = false,
    val isAutoplay: Boolean = true,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingSeconds: Int? = null,
    val sleepTimerEndOfSong: Boolean = false,
    val audioSessionId: Int = 0,
    val isSponsorBlockEnabled: Boolean = true,
    val queue: List<Track> = emptyList(),
    val currentTrackIndex: Int = 0,
    // Audio-reactive dynamics for Liquid Glass environment
    val bassPulse: Float = 0.1f,
    val beatDeformation: Float = 0.05f,
    val energyLevel: Float = 0.5f
) {
    val isRepeat: Boolean
        get() = repeatMode != RepeatMode.OFF
}

class PlaybackService(
    private val context: Context? = null,
    private val youTubeService: YouTubeService = LiveYouTubeService()
) {
    companion object {
        @Volatile
        private var instance: PlaybackService? = null

        fun getInstance(context: Context): PlaybackService {
            return instance ?: synchronized(this) {
                instance ?: PlaybackService(context.applicationContext).also { instance = it }
            }
        }

        private const val PREFS_NAME = "flinsmusic_playback_prefs"
        private const val KEY_SAVED_TRACK_IDS = "saved_queue_track_ids"
        private const val KEY_SAVED_QUEUE_JSON = "saved_queue_tracks_json"
        private const val KEY_SAVED_CURRENT_TRACK_ID = "saved_current_track_id"
        private const val KEY_SAVED_INDEX = "saved_current_track_index"
        private const val KEY_SAVED_POSITION_MS = "saved_current_position_ms"
        private const val KEY_SAVED_SPEED = "saved_playback_speed"
        private const val KEY_SAVED_SHUFFLE = "saved_is_shuffle"
        private const val KEY_SAVED_AUTOPLAY = "saved_is_autoplay"
        private const val KEY_SAVED_REPEAT = "saved_is_repeat"
        private const val KEY_SAVED_REPEAT_MODE = "saved_repeat_mode"
        private const val KEY_SAVED_SPONSOR_BLOCK = "saved_sponsor_block_enabled"
    }

    private val coroutineExceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e("PlaybackService", "Unhandled playback coroutine error: ${throwable.message}", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + coroutineExceptionHandler)
    private var playbackLoopJob: Job? = null
    private var reactiveLoopJob: Job? = null
    private var streamResolutionJob: Job? = null
    private var connectionTimeoutJob: Job? = null
    private var playbackWatchdogJob: Job? = null
    private var nextTrackPreloadJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var sponsorBlockJob: Job? = null
    private var upNextJob: Job? = null
    private var continuousAutoplayJob: Job? = null
    private var originalQueueBeforeShuffle: List<Track>? = null
    private val manualTrackIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var currentSponsorSegments: List<com.example.service.sponsorblock.SponsorSegment> = emptyList()
    private var lastSkippedSegmentStartMs = -1L

    // YouTube Music listening history CPN and reporting session state
    private var activeCpn: String? = null
    private var reportedStartCpn: String? = null
    private var reportedProgress30sCpn: String? = null
    private var reportedEndCpn: String? = null

    private fun getCleanVideoId(track: Track?): String? {
        if (track == null) return null
        val candidate = track.id.removePrefix("yt_").trim()
        return if (YouTubeService.isValidYouTubeVideoId(candidate)) candidate else null
    }

    // Monotonic request counter to completely prevent race conditions
    private val activeRequestId = AtomicLong(0L)
    @Volatile
    private var lastCompletedRequestId = -1L
    @Volatile
    private var consecutiveAutoplayFailures = 0

    @Volatile
    private var exoPlayer: ExoPlayer? = null
    @Volatile
    private var isPrepared = false
    @Volatile
    private var isStreaming = false
    @Volatile
    var isRoomParticipantSlaved: Boolean = false
    @Volatile
    private var pendingSeekPositionMs: Long? = null
    @Volatile
    private var isAutoTransition = false
    @Volatile
    private var consecutiveAutoSkipCount = 0
    @Volatile
    private var currentPreparedStreamUrl: String? = null
    private val failedStreamUrls = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    // Double-tap debounce trackers
    private var lastAddToQueueTime = 0L
    private var lastAddToQueueTrackId: String? = null
    private var lastPlayNextTime = 0L

    // Dedicated clean OkHttpClient for Media3 audio streaming with dual-stack DNS & clean connection pool
    private val streamingHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .dns(com.example.service.integrations.NetworkResilientDns)
            .connectionPool(okhttp3.ConnectionPool(8, 5, java.util.concurrent.TimeUnit.MINUTES))
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var lastActiveNetworkHandle: Long = -1L

    private val streamingLoadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(3) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            var cause: Throwable? = loadErrorInfo.exception
            while (cause != null) {
                if (cause is HttpDataSource.InvalidResponseCodeException) {
                    return when (cause.responseCode) {
                        // Fail fast on expired/IP-locked/range-mismatched URLs so handlePlayerError
                        // immediately refreshes the stream URL instead of retrying a dead URL.
                        403, 410, 416 -> C.TIME_UNSET
                        429 -> 2500L
                        else -> super.getRetryDelayMsFor(loadErrorInfo)
                    }
                }
                cause = cause.cause
            }
            return (loadErrorInfo.errorCount * 1000L).coerceAtMost(4000L)
        }
    }
    private var lastPlayNextTrackId: String? = null

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    private var onTrackPlayedListener: ((String) -> Unit)? = null
    private var onListeningTickListener: ((Track, Long) -> Unit)? = null
    private var onTrackDurationResolvedListener: ((Track) -> Unit)? = null
    private var personalizedRecommendationProvider: (suspend (Track, Set<String>) -> List<Track>)? = null
    var onShutdownRequested: (() -> Unit)? = null

    init {
        context?.let { ctx ->
            youTubeService.setContext(ctx)
            com.example.service.sponsorblock.SponsorBlockRepository.getInstance().bindContext(ctx)
            try {
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val savedSponsor = prefs.getBoolean(KEY_SAVED_SPONSOR_BLOCK, true)
                val savedSpeed = prefs.getFloat(KEY_SAVED_SPEED, 1.0f).coerceIn(0.25f, 3.0f)
                _uiState.update { it.copy(isSponsorBlockEnabled = savedSponsor, playbackSpeed = savedSpeed) }
            } catch (_: Exception) {}
            registerNetworkCallback(ctx)
        }
        startReactiveEngine()
    }

    private fun registerNetworkCallback(ctx: Context) {
        if (networkCallback != null) return
        try {
            val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val handle = try { network.networkHandle } catch (_: Throwable) { network.hashCode().toLong() }
                    val prev = lastActiveNetworkHandle
                    lastActiveNetworkHandle = handle
                    if (prev != -1L && prev != handle) {
                        onActiveNetworkChanged()
                    }
                }

                override fun onLost(network: Network) {
                    runCatching { streamingHttpClient.connectionPool.evictAll() }
                }
            }
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        } catch (_: Throwable) {
            // Safe no-op in restricted/test environments
        }
    }

    internal fun onActiveNetworkChanged() {
        android.util.Log.i("PlaybackService", "[NETWORK] Active network changed: evicting HTTP pool & stale stream caches")
        runCatching { streamingHttpClient.connectionPool.evictAll() }
        youTubeService.onNetworkChanged()
        // Clear pre-resolved googlevideo URLs from unplayed tracks so upcoming songs re-resolve on the new IP
        _uiState.update { state ->
            val currentId = state.currentTrack?.id
            val clearedQueue = state.queue.map { t ->
                if (t.id != currentId && t.audioUrl?.contains("googlevideo.com", ignoreCase = true) == true) {
                    t.copy(audioUrl = null)
                } else t
            }
            state.copy(queue = clearedQueue)
        }
        val state = _uiState.value
        val activeTrack = state.currentTrack
        if (activeTrack != null && state.isPlaying &&
            (state.status == PlayerStatus.BUFFERING || state.status == PlayerStatus.RECONNECTING)
        ) {
            val livePos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: state.currentPositionMs
            if (livePos > 0L) pendingSeekPositionMs = livePos
            val reqId = activeRequestId.incrementAndGet()
            scope.launch {
                prepareAudioSource(activeTrack, null, reqId, isForceRefresh = true)
            }
        }
    }

    fun setOnListeningTickListener(listener: (Track, Long) -> Unit) {
        onListeningTickListener = listener
    }

    fun setOnTrackDurationResolvedListener(listener: (Track) -> Unit) {
        onTrackDurationResolvedListener = listener
    }

    fun setPersonalizedRecommendationProvider(provider: (suspend (Track, Set<String>) -> List<Track>)?) {
        personalizedRecommendationProvider = provider
    }

    private fun propagateResolvedTrackDuration(durationMs: Long) {
        if (durationMs <= 1000L || durationMs == C.TIME_UNSET) return
        val resolvedSec = (durationMs / 1000L).toInt()
        if (resolvedSec <= 0) return
        val currentTrack = _uiState.value.currentTrack ?: return
        if (currentTrack.durationSeconds <= 0 || kotlin.math.abs(currentTrack.durationSeconds - resolvedSec) >= 2) {
            val updated = currentTrack.copy(durationSeconds = resolvedSec)
            _uiState.update { state ->
                val newQueue = state.queue.map { if (it.id == updated.id) updated else it }
                state.copy(
                    currentTrack = if (state.currentTrack?.id == updated.id) updated else state.currentTrack,
                    queue = newQueue
                )
            }
            onTrackDurationResolvedListener?.invoke(updated)
        }
    }

    private suspend fun ensurePlayer(): ExoPlayer? {
        val ctx = context ?: return null
        if (exoPlayer != null) return exoPlayer
        return kotlinx.coroutines.withContext(Dispatchers.Main) {
            if (exoPlayer == null) {
                val audioAttributes = Media3AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build()

                val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        15000, // minBufferMs (resilient cellular buffering)
                        45000, // maxBufferMs
                        1500,  // bufferForPlaybackMs (prevents cellular micro-rebuffer jitter)
                        2500   // bufferForPlaybackAfterRebufferMs
                    )
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .setBackBuffer(15000, false)
                    .build()

                val player = ExoPlayer.Builder(ctx)
                    .setAudioAttributes(audioAttributes, true)
                    .setHandleAudioBecomingNoisy(true)
                    .setLoadControl(loadControl)
                    .build()

                player.playbackParameters = androidx.media3.common.PlaybackParameters(_uiState.value.playbackSpeed)
                player.addListener(createPlayerListener())
                player.addAnalyticsListener(createAnalyticsListener())
                val sessionId = player.audioSessionId
                if (sessionId > 0) {
                    _uiState.update { it.copy(audioSessionId = sessionId) }
                    val fxMgr = com.example.service.audio.AudioEffectsManager.getInstance(ctx)
                    fxMgr.attachToAudioSession(sessionId)
                    fxMgr.onPreferredDeviceFallbackListener = {
                        scope.launch(Dispatchers.Main) {
                            runCatching { exoPlayer?.setPreferredAudioDevice(null) }
                        }
                    }
                    fxMgr.resolvePreferredAudioDeviceInfo()?.let { preferredInfo ->
                        runCatching { player.setPreferredAudioDevice(preferredInfo) }
                    }
                }
                exoPlayer = player
            }
            exoPlayer
        }
    }

    private fun createAnalyticsListener() = object : AnalyticsListener {
        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            val reqId = activeRequestId.get()
            PlaybackDiagnosticLogger.logHttpResponse(
                requestId = reqId,
                statusCode = loadEventInfo.responseHeaders.get("status")?.firstOrNull()?.toIntOrNull() ?: 200,
                headers = loadEventInfo.responseHeaders
            )
            if (loadEventInfo.bytesLoaded > 0) {
                PlaybackDiagnosticLogger.logFirstBytes(reqId, loadEventInfo.bytesLoaded)
            }
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: java.io.IOException,
            wasCanceled: Boolean
        ) {
            val reqId = activeRequestId.get()
            if (!wasCanceled) {
                var httpCode: Int? = null
                var respHeaders: Map<String, List<String>>? = loadEventInfo.responseHeaders
                var curr: Throwable? = error
                while (curr != null) {
                    if (curr is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                        httpCode = curr.responseCode
                        if (curr.headerFields.isNotEmpty()) {
                            respHeaders = curr.headerFields
                        }
                        break
                    }
                    curr = curr.cause
                }
                if (httpCode == null) {
                    httpCode = loadEventInfo.responseHeaders.get("status")?.firstOrNull()?.toIntOrNull()
                }
                if (httpCode != null) {
                    PlaybackDiagnosticLogger.logHttpResponse(reqId, httpCode, respHeaders)
                }
                val isRejectedBeforeBytes = (loadEventInfo.bytesLoaded == 0L)
                PlaybackDiagnosticLogger.logStreamReadFailure(
                    requestId = reqId,
                    error = "${error.javaClass.simpleName}: ${error.message}",
                    rejectedBeforeBytes = isRejectedBeforeBytes
                )
            }
        }

        override fun onDownstreamFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            mediaLoadData: MediaLoadData
        ) {
            val reqId = activeRequestId.get()
            val format = mediaLoadData.trackFormat
            if (format != null) {
                PlaybackDiagnosticLogger.logFormatDetails(
                    requestId = reqId,
                    itag = format.id?.toIntOrNull(),
                    mimeType = format.sampleMimeType ?: format.containerMimeType,
                    codecs = format.codecs,
                    bitrate = if (format.bitrate != androidx.media3.common.Format.NO_VALUE) format.bitrate else null,
                    sampleRate = if (format.sampleRate != androidx.media3.common.Format.NO_VALUE) format.sampleRate else null
                )
            }
        }
    }

    private fun createPlayerListener() = object : Player.Listener {
        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            val reqId = activeRequestId.get()
            for (group in tracks.groups) {
                for (i in 0 until group.length) {
                    if (group.isTrackSelected(i)) {
                        val f = group.getTrackFormat(i)
                        PlaybackDiagnosticLogger.logFormatDetails(
                            requestId = reqId,
                            itag = f.id?.toIntOrNull(),
                            mimeType = f.sampleMimeType ?: f.containerMimeType,
                            codecs = f.codecs,
                            bitrate = if (f.bitrate != androidx.media3.common.Format.NO_VALUE) f.bitrate else null,
                            sampleRate = if (f.sampleRate != androidx.media3.common.Format.NO_VALUE) f.sampleRate else null
                        )
                    }
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val reqId = activeRequestId.get()
            val mediaId = mediaItem?.mediaId ?: return
            val currentUiTrack = _uiState.value.currentTrack
            android.util.Log.d("PlaybackService", "[#$reqId] onMediaItemTransition mediaId=$mediaId reason=$reason currentUiTrack=${currentUiTrack?.id}")
            if (currentUiTrack != null && mediaId != currentUiTrack.id) {
                val queue = _uiState.value.queue
                val matchedIdx = queue.indexOfFirst { it.id == mediaId }
                if (matchedIdx >= 0) {
                    _uiState.update { it.copy(currentTrack = queue[matchedIdx], currentTrackIndex = matchedIdx) }
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val reqId = activeRequestId.get()
            val stateName = when (playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN"
            }
            PlaybackDiagnosticLogger.logStateTransition(reqId, _uiState.value.status.name, stateName)
            when (playbackState) {
                Player.STATE_IDLE -> {
                    // Idle state
                }
                Player.STATE_BUFFERING -> {
                    val isPlayingNow = exoPlayer?.isPlaying == true || exoPlayer?.playWhenReady == true
                    val livePos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: _uiState.value.currentPositionMs
                    PlaybackDiagnosticLogger.trace10_PlaybackState(reqId, "BUFFERING", isPlayingNow, livePos)
                    _uiState.update { current ->
                        if (current.status != PlayerStatus.EXTRACTING && current.status != PlayerStatus.CONNECTING) {
                            current.copy(status = PlayerStatus.BUFFERING)
                        } else current
                    }
                    if (isPlayingNow && !isRoomParticipantSlaved && isPrepared) {
                        val activeTrack = _uiState.value.currentTrack
                        if (activeTrack != null) {
                            startBufferingWatchdog(activeTrack, reqId, livePos)
                        }
                    }
                }
                Player.STATE_READY -> {
                    val player = exoPlayer
                    val currentMediaId = player?.currentMediaItem?.mediaId
                    val currentUiTrack = _uiState.value.currentTrack

                    // Strict track identity verification: If player holds a stale media item from an obsolete request, discard it!
                    if (currentMediaId != null && currentUiTrack != null && currentMediaId != currentUiTrack.id) {
                        android.util.Log.w("PlaybackService", "[#$reqId] Discarding STATE_READY for stale player media: player=$currentMediaId vs active=${currentUiTrack.id}")
                        player?.stop()
                        player?.clearMediaItems()
                        return
                    }

                    isPrepared = true
                    consecutiveAutoSkipCount = 0
                    connectionTimeoutJob?.cancel()
                    playbackWatchdogJob?.cancel()
                    val liveDur = player?.duration?.takeIf { it > 0 && it != C.TIME_UNSET } ?: _uiState.value.durationMs
                    val livePos = player?.currentPosition?.coerceAtLeast(0L) ?: _uiState.value.currentPositionMs

                    val shouldPlay = player?.playWhenReady == true || _uiState.value.isPlaying
                    if (shouldPlay && player?.isPlaying == false) {
                        try {
                            player.play()
                        } catch (_: Exception) {}
                    }
                    val isPlayingNow = player?.isPlaying == true || player?.playWhenReady == true || shouldPlay

                    PlaybackDiagnosticLogger.trace10_PlaybackState(reqId, "READY", isPlayingNow, livePos)
                    _uiState.update { current ->
                        current.copy(
                            status = if (isPlayingNow) PlayerStatus.PLAYING else PlayerStatus.READY,
                            isPlaying = isPlayingNow,
                            currentPositionMs = livePos,
                            durationMs = if (liveDur > 0) liveDur else current.durationMs,
                            errorMessage = null
                        )
                    }
                    if (liveDur > 1000L) {
                        propagateResolvedTrackDuration(liveDur)
                    }
                    PlaybackLatencyTracker.markStateReady(reqId)
                    PlaybackDiagnosticLogger.printFullDiagnosticReport(reqId)
                    if (isPlayingNow) {
                        PlaybackLatencyTracker.markFirstAudio(reqId)
                        scheduleNextTrackPreload(reqId)
                        startPlaybackLoop()

                        val cpn = activeCpn
                        val vid = getCleanVideoId(_uiState.value.currentTrack)
                        if (cpn != null && vid != null && reportedStartCpn != cpn) {
                            reportedStartCpn = cpn
                            scope.launch(Dispatchers.IO) {
                                com.example.service.integrations.ytmusic.YtMusicService.getInstance().reportPlaybackStart(vid, cpn)
                            }
                        }
                    }
                    startReactiveEngine()
                }
                Player.STATE_ENDED -> {
                    isPrepared = false
                    playbackLoopJob?.cancel()
                    _uiState.update { it.copy(currentPositionMs = it.durationMs) }
                    val state = _uiState.value

                    val cpn = activeCpn
                    val vid = getCleanVideoId(state.currentTrack)
                    if (cpn != null && vid != null && reportedEndCpn != cpn) {
                        reportedEndCpn = cpn
                        val durSec = (state.durationMs / 1000f).coerceAtLeast(1f)
                        scope.launch(Dispatchers.IO) {
                            com.example.service.integrations.ytmusic.YtMusicService.getInstance().reportPlaybackCompletion(vid, cpn, durSec)
                        }
                    }
                    if (isRoomParticipantSlaved) {
                        android.util.Log.d("PlaybackService", "[TOGETHER_SYNC] Slaved participant track ended; holding in BUFFERING awaiting room state transition from host")
                        _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.BUFFERING, currentPositionMs = it.durationMs) }
                    } else if (state.sleepTimerEndOfSong) {
                        android.util.Log.i("PlaybackService", "Sleep timer (End of Song) triggered at track completion")
                        exoPlayer?.volume = 1.0f
                        _uiState.update {
                            it.copy(
                                isPlaying = false,
                                status = PlayerStatus.PAUSED,
                                currentPositionMs = 0L,
                                sleepTimerEndOfSong = false,
                                sleepTimerRemainingSeconds = null
                            )
                        }
                        saveQueueState()
                    } else {
                        exoPlayer?.volume = 1.0f
                        when (state.repeatMode) {
                            RepeatMode.ONE -> {
                                seekTo(0L)
                                exoPlayer?.play()
                            }
                            RepeatMode.ALL -> {
                                if (reqId != lastCompletedRequestId) {
                                    lastCompletedRequestId = reqId
                                    advanceToNextTrack(isUserInitiated = false)
                                }
                            }
                            RepeatMode.OFF -> {
                                if (state.currentTrackIndex < state.queue.lastIndex || (state.isAutoplay && consecutiveAutoplayFailures < 3)) {
                                    if (reqId != lastCompletedRequestId) {
                                        lastCompletedRequestId = reqId
                                        advanceToNextTrack(isUserInitiated = false)
                                    }
                                } else {
                                    _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.IDLE, currentPositionMs = 0L) }
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            val player = exoPlayer ?: return
            val livePos = player.currentPosition.coerceAtLeast(0L)
            _uiState.update { it.copy(currentPositionMs = livePos) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { current ->
                val isTransitioning = current.status == PlayerStatus.EXTRACTING ||
                        current.status == PlayerStatus.CONNECTING ||
                        current.status == PlayerStatus.BUFFERING ||
                        current.status == PlayerStatus.LOADING
                val resolvedIsPlaying = if (!isPlaying && isTransitioning) current.isPlaying else isPlaying
                val resolvedStatus = if (resolvedIsPlaying) {
                    PlayerStatus.PLAYING
                } else {
                    if (current.status == PlayerStatus.PLAYING) PlayerStatus.PAUSED else current.status
                }
                current.copy(
                    isPlaying = resolvedIsPlaying,
                    status = resolvedStatus
                )
            }
            if (isPlaying) {
                val reqId = activeRequestId.get()
                PlaybackLatencyTracker.markFirstAudio(reqId)
                scheduleNextTrackPreload(reqId)
                startPlaybackLoop()

                val cpn = activeCpn
                val vid = getCleanVideoId(_uiState.value.currentTrack)
                if (cpn != null && vid != null && reportedStartCpn != cpn) {
                    reportedStartCpn = cpn
                    scope.launch(Dispatchers.IO) {
                        com.example.service.integrations.ytmusic.YtMusicService.getInstance().reportPlaybackStart(vid, cpn)
                    }
                }
            } else {
                val isTransitioning = _uiState.value.status == PlayerStatus.EXTRACTING ||
                        _uiState.value.status == PlayerStatus.CONNECTING ||
                        _uiState.value.status == PlayerStatus.BUFFERING ||
                        _uiState.value.status == PlayerStatus.LOADING
                if (!isTransitioning) {
                    playbackLoopJob?.cancel()
                    val cpn = activeCpn
                    val vid = getCleanVideoId(_uiState.value.currentTrack)
                    if (cpn != null && vid != null && reportedStartCpn == cpn) {
                        val posSec = (_uiState.value.currentPositionMs / 1000f)
                        scope.launch(Dispatchers.IO) {
                            com.example.service.integrations.ytmusic.YtMusicService.getInstance().reportPlaybackProgress(vid, cpn, posSec, "paused")
                        }
                    }
                }
            }
            startReactiveEngine()
        }

        override fun onPlayerError(error: PlaybackException) {
            playbackWatchdogJob?.cancel()
            connectionTimeoutJob?.cancel()
            var curr: Throwable? = error
            while (curr != null) {
                if (curr is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                    PlaybackDiagnosticLogger.logHttpResponse(
                        requestId = activeRequestId.get(),
                        statusCode = curr.responseCode,
                        headers = curr.headerFields
                    )
                    break
                }
                curr = curr.cause
            }
            PlaybackDiagnosticLogger.logPlaybackException(activeRequestId.get(), error)
            PlaybackDiagnosticLogger.printFullDiagnosticReport(activeRequestId.get())
            handlePlayerError(error)
        }
    }

    fun setOnTrackPlayedListener(listener: (String) -> Unit) {
        onTrackPlayedListener = listener
    }

    fun playTrack(track: Track, newQueue: List<Track> = emptyList()) {
        isAutoTransition = false
        consecutiveAutoSkipCount = 0
        consecutiveAutoplayFailures = 0
        lastCompletedRequestId = -1L
        currentPreparedStreamUrl = null
        failedStreamUrls.clear()
        val isShortOrSinglePlay = newQueue.size <= 2
        manualTrackIds.clear()
        originalQueueBeforeShuffle = null

        val requestId = activeRequestId.incrementAndGet()
        activeCpn = com.example.service.integrations.ytmusic.YtPlaybackReporter.generateCpn()
        reportedStartCpn = null
        reportedProgress30sCpn = null
        reportedEndCpn = null
        PlaybackLatencyTracker.startSession(requestId, track.id, track.title)
        val queueToUse = if (newQueue.isNotEmpty()) {
            if (newQueue.any { it.id == track.id }) newQueue else listOf(track) + newQueue
        } else {
            listOf(track)
        }
        val targetIndex = queueToUse.indexOfFirst { it.id == track.id }.coerceAtLeast(0)

        streamResolutionJob?.cancel()
        connectionTimeoutJob?.cancel()
        nextTrackPreloadJob?.cancel()
        sponsorBlockJob?.cancel()
        lastSkippedSegmentStartMs = -1L
        if (track.id.startsWith("yt_")) {
            sponsorBlockJob = scope.launch {
                currentSponsorSegments = com.example.service.sponsorblock.SponsorBlockRepository.getInstance().getSkipSegments(track.id)
            }
        } else {
            currentSponsorSegments = emptyList()
        }

        val rawAudioUrl = track.audioUrl
        val isYtTrack = track.id.startsWith("yt_")
        val isOnlineTrack = track.id.startsWith("online_") || track.id.startsWith("api_")
        val isCatalogTrack = track.id.startsWith("trk_")
        val isItunesTrack = track.id.startsWith("itunes_")
        val isPreview = isAudioPreviewUrl(rawAudioUrl)
        val isExpired = YouTubeService.isStreamUrlExpired(rawAudioUrl)
        val isFullStreamNeeded = rawAudioUrl.isNullOrBlank() || isPreview || isExpired
        val isRemoteStreaming = isYtTrack || isOnlineTrack || isCatalogTrack || isItunesTrack || !rawAudioUrl.isNullOrBlank()

        val cleanVid = if (track.id.startsWith("yt_")) track.id.removePrefix("yt_").trim() else null
        PlaybackDiagnosticLogger.startSession(requestId, track.id, track.title, cleanVid)
        PlaybackDiagnosticLogger.trace1_SongSelection(requestId, track.id, track.title)
        PlaybackDiagnosticLogger.trace2_PlayRequest(requestId, track.id, isRemoteStreaming)

        context?.let { ctx ->
            try {
                val mgr = com.example.service.integrations.ytmusic.YtAccountManager.getInstance(ctx)
                val active = mgr.activeAccount.value
                PlaybackDiagnosticLogger.logAccountStatus(
                    requestId = requestId,
                    hasAccount = active != null,
                    accountName = active?.name,
                    hasCookies = !active?.cookie.isNullOrBlank()
                )
            } catch (_: Throwable) {}
        }

        playbackWatchdogJob?.cancel()
        playbackWatchdogJob = scope.launch {
            delay(22000L) // 22-second hard watchdog timeout allowing multi-tier yt-dlp fallback
            if (requestId == activeRequestId.get() && !isPrepared &&
                (_uiState.value.status == PlayerStatus.EXTRACTING ||
                 _uiState.value.status == PlayerStatus.CONNECTING ||
                 _uiState.value.status == PlayerStatus.BUFFERING ||
                 _uiState.value.status == PlayerStatus.LOADING)
            ) {
                android.util.Log.w("PlaybackService", "[#$requestId] Playback Watchdog timed out after 22s in status=${_uiState.value.status}")
                PlaybackDiagnosticLogger.logStateTransition(requestId, _uiState.value.status.name, "WATCHDOG_TIMEOUT_22S")
                PlaybackDiagnosticLogger.logStreamReadFailure(requestId, "Watchdog timed out after 22s in status ${_uiState.value.status.name}", rejectedBeforeBytes = true)
                streamResolutionJob?.cancel()
                handlePlaybackTimeout(track, requestId)
            }
        }

        _uiState.update { current ->
            current.copy(
                currentTrack = track,
                currentTrackIndex = targetIndex,
                isPlaying = true,
                status = if (isRemoteStreaming) {
                    if (isFullStreamNeeded) PlayerStatus.EXTRACTING else PlayerStatus.CONNECTING
                } else PlayerStatus.PLAYING,
                errorMessage = null,
                retryAttempt = 0,
                currentPositionMs = 0L,
                durationMs = track.durationSeconds * 1000L,
                queue = queueToUse,
                energyLevel = track.energy
            )
        }
        saveQueueState()
        startReactiveEngine()
        onTrackPlayedListener?.invoke(track.id)

        context?.let { ctx ->
            try {
                val serviceIntent = Intent(ctx, MusicPlayerService::class.java)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    androidx.core.content.ContextCompat.startForegroundService(ctx, serviceIntent)
                } else {
                    ctx.startService(serviceIntent)
                }
            } catch (e: Throwable) {
                android.util.Log.w("PlaybackService", "Unable to start MusicPlayerService: ${e.message}")
            }
        }

        stopAndResetPlayer()

        if (isShortOrSinglePlay && _uiState.value.isAutoplay && !isRoomParticipantSlaved && getCleanVideoId(track) != null) {
            fetchUpNextRecommendations(track.id)
        }

        if (isRemoteStreaming) {
            isStreaming = true
            streamResolutionJob = scope.launch {
                prepareAudioSource(track, rawAudioUrl, requestId, isForceRefresh = false)
            }
        } else {
            isStreaming = false
            startPlaybackLoop()
        }
    }

    private fun isAudioPreviewUrl(url: String?): Boolean = YouTubeService.isAudioPreviewUrl(url)

    private suspend fun prepareAudioSource(
        track: Track,
        initialUrl: String?,
        requestId: Long,
        isForceRefresh: Boolean
    ) {
        if (requestId != activeRequestId.get() || _uiState.value.currentTrack?.id != track.id) return
        val logTag = "PlaybackService"
        val sanitizedTitle = track.title.take(25).replace("\"", "")
        val logId = "req=$requestId trk=${track.id.take(14)} title=\"$sanitizedTitle\""
        context?.let { youTubeService.setContext(it) }

        var targetUrl = initialUrl
        val isPreview = isAudioPreviewUrl(targetUrl)
        val isExpired = YouTubeService.isStreamUrlExpired(targetUrl)
        val isFullStreamNeeded = targetUrl.isNullOrBlank() || isPreview || isForceRefresh || isExpired
        android.util.Log.d(logTag, "[$logId] prepareAudioSource start isForceRefresh=$isForceRefresh isExpired=$isExpired isFullStreamNeeded=$isFullStreamNeeded")

        if (isFullStreamNeeded) {
            if (requestId != activeRequestId.get() || _uiState.value.currentTrack?.id != track.id || !_uiState.value.isPlaying) return
            _uiState.update { current ->
                if (requestId != activeRequestId.get() || !current.isPlaying) current else current.copy(status = PlayerStatus.EXTRACTING)
            }
            PlaybackDiagnosticLogger.logUrlExpiryCheck(requestId, targetUrl, isExpired)
            PlaybackDiagnosticLogger.logExtractionStart(requestId, if (track.id.startsWith("yt_")) "on-device-yt-dlp" else "stream-resolution")
            PlaybackLatencyTracker.markExtractionStart(requestId, if (track.id.startsWith("yt_")) "yt-dlp" else "stream-resolution")
            PlaybackDiagnosticLogger.trace3_StreamResolutionStart(requestId, track.id)
            try {
                val excludedSnapshot = synchronized(failedStreamUrls) { failedStreamUrls.toSet() }
                val cleanVid = getCleanVideoId(track)
                val resolveResult = kotlinx.coroutines.withTimeoutOrNull(18000L) {
                    if (cleanVid != null && excludedSnapshot.isNotEmpty()) {
                        youTubeService.resolveStreamWithFallback(
                            videoId = cleanVid,
                            forceRefresh = isForceRefresh,
                            excludedUrls = excludedSnapshot,
                            requestId = requestId
                        )
                    } else {
                        youTubeService.resolveTrackStream(track, forceRefresh = isForceRefresh, requestId = requestId)
                    }
                }
                if (requestId != activeRequestId.get() || _uiState.value.currentTrack?.id != track.id) return

                if (resolveResult != null && resolveResult.isSuccess) {
                    targetUrl = resolveResult.getOrNull()
                    val detailedSource = youTubeService.getLastResolutionSource()
                        ?: if (targetUrl?.contains("googlevideo") == true) "yt-dlp" else "other"
                    PlaybackDiagnosticLogger.logExtractionComplete(
                        requestId = requestId,
                        success = true,
                        url = targetUrl,
                        error = null,
                        detailedSource = detailedSource
                    )
                    PlaybackLatencyTracker.markExtractionEnd(requestId, success = true, details = "source=$detailedSource")
                    PlaybackDiagnosticLogger.trace6_ExtractionComplete(requestId, detailedSource, success = true, durationMs = 0L)
                    android.util.Log.d(logTag, "[$logId] resolveTrackStream OK source=$detailedSource")
                } else {
                    val reason = if (resolveResult == null) "TIMEOUT_18s" else {
                        resolveResult.exceptionOrNull()?.message?.take(80) ?: "UNKNOWN"
                    }
                    val failedSource = youTubeService.getLastResolutionSource() ?: "failed"
                    PlaybackDiagnosticLogger.logExtractionComplete(
                        requestId = requestId,
                        success = false,
                        url = null,
                        error = reason,
                        detailedSource = failedSource
                    )
                    PlaybackLatencyTracker.markExtractionEnd(requestId, success = false, details = "resolveResult failure/null ($failedSource)")
                    PlaybackDiagnosticLogger.trace6_ExtractionComplete(requestId, failedSource, success = false, durationMs = 0L, error = reason)
                    android.util.Log.w(logTag, "[$logId] resolveTrackStream FAILED cat=$reason source=$failedSource")

                    if (!initialUrl.isNullOrBlank() && !isAudioPreviewUrl(initialUrl) && !YouTubeService.isStreamUrlExpired(initialUrl) && initialUrl !in excludedSnapshot) {
                        android.util.Log.d(logTag, "[$logId] using initialUrl fallback")
                        targetUrl = initialUrl
                    } else {
                        if (requestId != activeRequestId.get()) return
                        playbackWatchdogJob?.cancel()
                        if (isAutoTransition && consecutiveAutoSkipCount < 3) {
                            consecutiveAutoSkipCount++
                            android.util.Log.w(logTag, "[$logId] Auto-skipping unavailable track: '${track.title}', skip #$consecutiveAutoSkipCount")
                            scope.launch {
                                delay(400L)
                                advanceToNextTrack(isUserInitiated = false)
                            }
                            return
                        }
                        val errorReason = if (resolveResult == null) {
                            "Playback connection timed out. Please tap retry."
                        } else {
                            resolveResult.exceptionOrNull()?.message
                                ?: "Playback connection timed out. Please tap retry."
                        }
                        _uiState.update { current ->
                            if (requestId != activeRequestId.get()) current else current.copy(
                                isPlaying = false,
                                status = PlayerStatus.UNAVAILABLE,
                                errorMessage = errorReason
                            )
                        }
                        startReactiveEngine()
                        return
                    }
                }
            } catch (e: Exception) {
                if (requestId != activeRequestId.get()) return
                android.util.Log.w(logTag, "[$logId] resolveTrackStream exception cat=${e.javaClass.simpleName}")
                if (isAutoTransition && consecutiveAutoSkipCount < 3) {
                        consecutiveAutoSkipCount++
                        android.util.Log.w(logTag, "[$logId] Auto-skipping errored track: '${track.title}', skip #$consecutiveAutoSkipCount")
                        scope.launch {
                            delay(400L)
                            advanceToNextTrack(isUserInitiated = false)
                        }
                        return
                    }
                _uiState.update { current ->
                    if (requestId != activeRequestId.get()) current else current.copy(
                        isPlaying = false,
                        status = PlayerStatus.UNAVAILABLE,
                        errorMessage = e.message ?: "Could not connect to streaming service"
                    )
                }
                return
            }
        }

        val resolvedUrl = targetUrl
        val isUrlExpired = YouTubeService.isStreamUrlExpired(resolvedUrl)
        val isUrlPreview = isAudioPreviewUrl(resolvedUrl)
        val isValidUrl = !resolvedUrl.isNullOrBlank() && !isUrlExpired && !isUrlPreview
        val urlHost = try { java.net.URI(resolvedUrl).host } catch (_: Throwable) { null }
        PlaybackDiagnosticLogger.trace7_PlayableUrlValidation(requestId, isValidUrl, isUrlExpired, isUrlPreview, urlHost)

        if (resolvedUrl.isNullOrBlank()) {
            android.util.Log.w(logTag, "[$logId] resolvedUrl is blank - UNAVAILABLE")
            if (requestId == activeRequestId.get()) {
                if (isAutoTransition && consecutiveAutoSkipCount < 3) {
                    consecutiveAutoSkipCount++
                    android.util.Log.w(logTag, "[$logId] Auto-skipping blank stream track: '${track.title}', skip #$consecutiveAutoSkipCount")
                    scope.launch {
                        delay(400L)
                        advanceToNextTrack(isUserInitiated = false)
                    }
                    return
                }
                _uiState.update { current ->
                    if (requestId != activeRequestId.get()) current else current.copy(
                        isPlaying = false,
                        status = PlayerStatus.UNAVAILABLE,
                        errorMessage = "Stream could not be found for this track"
                    )
                }
            }
            return
        }
        if (requestId != activeRequestId.get()) return

        val streamSource = when {
            resolvedUrl.contains("googlevideo") -> "YouTube Music (yt-dlp)"
            else -> "YouTube Music (Direct)"
        }
        PlaybackLatencyTracker.markStreamResolved(requestId, resolvedUrl, streamSource)

        _uiState.update { current ->
            if (requestId != activeRequestId.get()) current else current.copy(status = PlayerStatus.CONNECTING)
        }

        try {
            val player = ensurePlayer()
            if (player != null && context != null) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (requestId != activeRequestId.get() || _uiState.value.currentTrack?.id != track.id) {
                        android.util.Log.w(logTag, "[$logId] Aborting media setup: request obsolete (req=$requestId vs active=${activeRequestId.get()}) or track changed")
                        return@withContext
                    }

                    val requestHeaders = youTubeService.getHeadersForResolvedUrl(resolvedUrl)
                    val userAgent = requestHeaders["User-Agent"]
                        ?: com.example.service.integrations.YouTubeStreamHeaders.getUserAgentForUrl(resolvedUrl)

                    PlaybackDiagnosticLogger.logUserAgentSent(requestId, userAgent, requestHeaders)
                    PlaybackDiagnosticLogger.trace8_MediaItemCreation(requestId, track.id, userAgent)

                    val baseDataSourceFactory: androidx.media3.datasource.DataSource.Factory =
                        androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(streamingHttpClient)
                            .setUserAgent(userAgent)
                            .setDefaultRequestProperties(requestHeaders)

                    val cachedDataSourceFactory = com.example.service.cache.AudioCacheManager.createCacheDataSourceFactory(
                        context,
                        baseDataSourceFactory
                    )

                    val mediaSourceFactory = DefaultMediaSourceFactory(context)
                        .setDataSourceFactory(cachedDataSourceFactory)
                        .setLoadErrorHandlingPolicy(streamingLoadErrorPolicy)

                    val artworkUri = when {
                        track.displayBannerArtwork.isNotBlank() -> Uri.parse(track.displayBannerArtwork)
                        track.displayArtwork.isNotBlank() -> Uri.parse(track.displayArtwork)
                        track.artwork.isNotBlank() -> Uri.parse(track.artwork)
                        else -> null
                    }

                    val mediaMetadata = androidx.media3.common.MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.artist)
                        .setAlbumTitle(track.album)
                        .setArtworkUri(artworkUri)
                        .build()

                    val mediaItemBuilder = MediaItem.Builder()
                        .setUri(Uri.parse(resolvedUrl))
                        .setMediaId(track.id)
                        .setMediaMetadata(mediaMetadata)
                    if (resolvedUrl.contains(".m3u8") || resolvedUrl.contains("manifest/hls")) {
                        mediaItemBuilder.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                    }
                    val mediaItem = mediaItemBuilder.build()

                    val mediaSource = mediaSourceFactory.createMediaSource(mediaItem)
                    isPrepared = false
                    currentPreparedStreamUrl = resolvedUrl
                    PlaybackLatencyTracker.markExoPlayerPrepareStart(requestId)
                    player.setMediaSource(mediaSource, /* resetPosition = */ true)
                    player.prepare()
                    PlaybackDiagnosticLogger.trace9_ExoPlayerPrepare(requestId)

                    if (requestId == activeRequestId.get() && _uiState.value.currentTrack?.id == track.id) {
                        player.playWhenReady = true
                    } else {
                        android.util.Log.w(logTag, "[$logId] Discarding prepared media: active track or request changed")
                        player.stop()
                        player.clearMediaItems()
                        return@withContext
                    }

                    pendingSeekPositionMs?.let { seekPos ->
                        player.seekTo(seekPos)
                        pendingSeekPositionMs = null
                    }
                }

                // Connection Timeout Guard: 15s max to reach STATE_READY
                connectionTimeoutJob?.cancel()
                connectionTimeoutJob = scope.launch {
                    delay(15000L)
                    if (requestId == activeRequestId.get() && !isPrepared &&
                        (_uiState.value.status == PlayerStatus.CONNECTING ||
                         _uiState.value.status == PlayerStatus.BUFFERING ||
                         _uiState.value.status == PlayerStatus.LOADING)
                    ) {
                        android.util.Log.w(logTag, "[$logId] Stream connection timed out after 15s")
                        handlePlaybackTimeout(track, requestId)
                    }
                }
            } else {
                // Simulation mode for tests without Android Context
                isPrepared = true
                isStreaming = false
                PlaybackDiagnosticLogger.trace8_MediaItemCreation(requestId, track.id, "Simulated")
                PlaybackDiagnosticLogger.trace9_ExoPlayerPrepare(requestId)
                PlaybackDiagnosticLogger.trace10_PlaybackState(requestId, "READY", true, 0L)
                _uiState.update { it.copy(status = PlayerStatus.PLAYING, isPlaying = true) }
                startPlaybackLoop()
            }
        } catch (e: Exception) {
            isPrepared = false
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    status = PlayerStatus.UNAVAILABLE,
                    errorMessage = e.message ?: "This song is temporarily unavailable"
                )
            }
        }
    }

    private fun startBufferingWatchdog(track: Track, requestId: Long, initialPositionMs: Long) {
        playbackWatchdogJob?.cancel()
        playbackWatchdogJob = scope.launch {
            var lastPos = initialPositionMs
            var stalledMs = 0L
            while (isActive && requestId == activeRequestId.get()) {
                delay(2000L)
                if (requestId != activeRequestId.get()) return@launch
                val snapshot = withContext(Dispatchers.Main) {
                    val p = exoPlayer
                    Triple(p?.playbackState, p?.currentPosition ?: 0L, p?.playWhenReady == true)
                }
                val (pState, curPos, playWhenReady) = snapshot
                if (pState != Player.STATE_BUFFERING || !playWhenReady) {
                    return@launch
                }
                if (curPos > lastPos + 200L) {
                    lastPos = curPos
                    stalledMs = 0L
                } else {
                    stalledMs += 2000L
                    if (stalledMs >= 14000L) {
                        android.util.Log.w("PlaybackService", "[Watchdog] Mid-stream buffering stalled 14s at pos=${curPos}ms; triggering stream refresh")
                        if (curPos > 0L) pendingSeekPositionMs = curPos
                        currentPreparedStreamUrl?.let { badUrl ->
                            failedStreamUrls.add(badUrl)
                            youTubeService.invalidateCachedStream(track.id, badUrl)
                        }
                        handlePlaybackTimeout(track, requestId)
                        return@launch
                    }
                }
            }
        }
    }

    private fun handlePlaybackTimeout(track: Track, requestId: Long) {
        if (requestId != activeRequestId.get()) return
        streamResolutionJob?.cancel()
        connectionTimeoutJob?.cancel()
        playbackWatchdogJob?.cancel()
        val currentAttempts = _uiState.value.retryAttempt
        if (currentAttempts < 2) {
            val livePos = _uiState.value.currentPositionMs
            if (livePos > 0L && pendingSeekPositionMs == null) {
                pendingSeekPositionMs = livePos
            }
            _uiState.update {
                it.copy(
                    status = PlayerStatus.RECONNECTING,
                    retryAttempt = currentAttempts + 1,
                    errorMessage = "Network slow. Reconnecting stream..."
                )
            }
            scope.launch {
                delay(800L)
                if (requestId == activeRequestId.get()) {
                    prepareAudioSource(track, null, requestId, isForceRefresh = true)
                }
            }
        } else {
            stopAndResetPlayer()
            isPrepared = false
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    status = PlayerStatus.ERROR,
                    errorMessage = "Network stalled while buffering. Check your connection and tap play to retry."
                )
            }
            PlaybackDiagnosticLogger.logStreamReadFailure(requestId, "Connection timed out or stalled in status ${_uiState.value.status.name}", rejectedBeforeBytes = true)
            PlaybackDiagnosticLogger.printFullDiagnosticReport(requestId)
        }
    }

    private fun handleConnectionTimeout(track: Track, requestId: Long) {
        handlePlaybackTimeout(track, requestId)
    }

    private fun handlePlayerError(error: PlaybackException) {
        val requestId = activeRequestId.get()
        isPrepared = false
        playbackLoopJob?.cancel()
        playbackWatchdogJob?.cancel()
        val currentAttempts = _uiState.value.retryAttempt
        val track = _uiState.value.currentTrack
        val failedUrl = currentPreparedStreamUrl
        if (!failedUrl.isNullOrBlank()) {
            failedStreamUrls.add(failedUrl)
            if (track != null) {
                youTubeService.invalidateCachedStream(track.id, failedUrl)
            }
        }

        var httpStatusCode: Int? = null
        var isTimeoutOrDns = false
        var curr: Throwable? = error
        while (curr != null) {
            if (curr is HttpDataSource.InvalidResponseCodeException) {
                httpStatusCode = curr.responseCode
                break
            }
            if (curr is java.net.SocketTimeoutException || curr is java.net.UnknownHostException || curr is java.net.ConnectException) {
                isTimeoutOrDns = true
            }
            curr = curr.cause
        }

        if (httpStatusCode == 416 && !failedUrl.isNullOrBlank()) {
            context?.let { ctx ->
                runCatching { com.example.service.cache.AudioCacheManager.getCache(ctx).removeResource(failedUrl) }
            }
        }
        if (httpStatusCode == 403 || httpStatusCode == 410 || isTimeoutOrDns) {
            runCatching { streamingHttpClient.connectionPool.evictAll() }
        }

        android.util.Log.e("PlaybackService", "ExoPlayer playback error: ${error.errorCodeName} http=$httpStatusCode - ${error.message}")

        val maxAttempts = if (httpStatusCode == 429) 1 else 3
        if (track != null && currentAttempts < maxAttempts) {
            val lastPos = _uiState.value.currentPositionMs.takeIf { it > 0L }
            if (lastPos != null) {
                pendingSeekPositionMs = lastPos
            }
            val reconnectMsg = when (httpStatusCode) {
                403, 410 -> "Stream expired or blocked on current network (HTTP $httpStatusCode). Refreshing..."
                416 -> "Refreshing stream range..."
                429 -> "Rate limited (HTTP 429). Retrying shortly..."
                else -> "Trying alternative stream... (attempt ${currentAttempts + 2})"
            }
            _uiState.update {
                it.copy(
                    status = PlayerStatus.RECONNECTING,
                    retryAttempt = currentAttempts + 1,
                    errorMessage = reconnectMsg
                )
            }
            scope.launch {
                delay(if (httpStatusCode == 429) 2500L else 1000L)
                if (requestId == activeRequestId.get()) {
                    prepareAudioSource(track, null, requestId, isForceRefresh = true)
                }
            }
        } else {
            val finalMsg = when {
                httpStatusCode == 403 || httpStatusCode == 410 ->
                    "Stream rejected by CDN (HTTP $httpStatusCode). Tap retry to refresh."
                httpStatusCode == 429 ->
                    "Too many requests on this network (HTTP 429). Tap retry in a moment."
                isTimeoutOrDns ->
                    "Network connection timed out. Check mobile data/Wi-Fi and tap retry."
                else ->
                    "Playback error (${error.errorCodeName}). Tap to retry."
            }
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    status = PlayerStatus.ERROR,
                    errorMessage = finalMsg
                )
            }
            startReactiveEngine()
        }
    }

    fun retryCurrentTrack() {
        val current = _uiState.value.currentTrack ?: return
        val queue = _uiState.value.queue
        val targetIndex = queue.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        val requestId = activeRequestId.incrementAndGet()
        failedStreamUrls.clear()
        currentPreparedStreamUrl = null
        youTubeService.invalidateCachedStream(current.id, null)
        PlaybackDiagnosticLogger.startSession(requestId, current.id, current.title, current.cleanVideoId)
        _uiState.update {
            it.copy(
                status = PlayerStatus.EXTRACTING,
                errorMessage = null,
                retryAttempt = it.retryAttempt + 1,
                currentTrackIndex = targetIndex,
                isPlaying = true
            )
        }
        stopAndResetPlayer()
        streamResolutionJob = scope.launch {
            prepareAudioSource(current, null, requestId, isForceRefresh = true)
        }
    }

    fun pause() {
        if (!isPrepared) {
            streamResolutionJob?.cancel()
            connectionTimeoutJob?.cancel()
        }
        val player = exoPlayer
        if (player != null && isPrepared) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                try {
                    player.pause()
                    player.volume = 1.0f
                } catch (_: Exception) {}
            } else {
                scope.launch(Dispatchers.Main) {
                    try {
                        player.pause()
                        player.volume = 1.0f
                    } catch (_: Exception) {}
                }
            }
        }
        _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.PAUSED) }
        playbackLoopJob?.cancel()
        saveQueueState()
        startReactiveEngine()
    }

    fun resume() {
        val current = _uiState.value
        val track = current.currentTrack ?: return
        val player = exoPlayer

        // Check if player or track is in a completed/ended state
        val isCompleted = (player != null && player.playbackState == Player.STATE_ENDED) ||
                (!current.isPlaying && current.status == PlayerStatus.IDLE && player != null && player.playbackState == Player.STATE_ENDED) ||
                (current.durationMs > 0L && current.currentPositionMs >= current.durationMs - 250L)

        if (isCompleted) {
            isPrepared = true
            _uiState.update { it.copy(currentPositionMs = 0L, isPlaying = true, status = PlayerStatus.PLAYING) }
            if (player != null) {
                val restartAction = {
                    try {
                        player.volume = 1.0f
                        if (player.mediaItemCount > 0) {
                            player.seekTo(0L)
                            player.prepare()
                            player.play()
                        } else {
                            playTrack(track, current.queue)
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("PlaybackService", "Error restarting ended track: ${e.message}")
                        playTrack(track, current.queue)
                    }
                }
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                    restartAction()
                } else {
                    scope.launch(Dispatchers.Main) { restartAction() }
                }
            }
            startPlaybackLoop()
            startReactiveEngine()
            return
        }

        if (player != null && isPrepared) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                try {
                    player.volume = 1.0f
                    player.play()
                } catch (_: Exception) {}
            } else {
                scope.launch(Dispatchers.Main) {
                    try {
                        player.volume = 1.0f
                        player.play()
                    } catch (_: Exception) {}
                }
            }
            _uiState.update { it.copy(isPlaying = true, status = PlayerStatus.PLAYING) }
            startPlaybackLoop()
        } else if (context != null && player == null) {
            val isRemoteTrack = track.id.startsWith("yt_") ||
                track.id.startsWith("online_") ||
                track.id.startsWith("api_") ||
                track.id.startsWith("trk_") ||
                track.id.startsWith("itunes_") ||
                !track.audioUrl.isNullOrBlank()
            if (isRemoteTrack) {
                // App restarted and restored queue/position without preparing ExoPlayer yet
                val savedPos = current.currentPositionMs
                val requestId = activeRequestId.incrementAndGet()
                streamResolutionJob?.cancel()
                pendingSeekPositionMs = if (savedPos > 1000L && (current.durationMs <= 0L || savedPos < current.durationMs - 3000L)) savedPos else null
                isStreaming = true
                _uiState.update {
                    it.copy(
                        isPlaying = true,
                        status = PlayerStatus.EXTRACTING,
                        errorMessage = null
                    )
                }
                try {
                    val serviceIntent = Intent(context, MusicPlayerService::class.java)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        androidx.core.content.ContextCompat.startForegroundService(context, serviceIntent)
                    } else {
                        context.startService(serviceIntent)
                    }
                } catch (_: Throwable) {}
                streamResolutionJob = scope.launch {
                    prepareAudioSource(track, track.audioUrl, requestId, isForceRefresh = false)
                }
            } else {
                val startPos = if (current.durationMs > 0 && current.currentPositionMs >= current.durationMs) 0L else current.currentPositionMs
                _uiState.update { it.copy(isPlaying = true, status = PlayerStatus.PLAYING, currentPositionMs = startPos) }
                startPlaybackLoop()
            }
        } else if (!isStreaming) {
            val startPos = if (current.durationMs > 0 && current.currentPositionMs >= current.durationMs) 0L else current.currentPositionMs
            _uiState.update { it.copy(isPlaying = true, status = PlayerStatus.PLAYING, currentPositionMs = startPos) }
            startPlaybackLoop()
        } else {
            if (player != null) {
                val playAction = {
                    try {
                        player.volume = 1.0f
                        player.prepare()
                        player.play()
                    } catch (_: Exception) {}
                }
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                    playAction()
                } else {
                    scope.launch(Dispatchers.Main) { playAction() }
                }
            }
            _uiState.update { it.copy(isPlaying = true, status = PlayerStatus.PLAYING) }
            startPlaybackLoop()
        }
        startReactiveEngine()
    }

    fun togglePlayPause() {
        val current = _uiState.value
        if (current.currentTrack == null) return
        if (current.isPlaying) {
            pause()
        } else {
            resume()
        }
    }

    fun seekTo(positionMs: Long) {
        val current = _uiState.value
        val clamped = positionMs.coerceIn(0L, current.durationMs.coerceAtLeast(1000L))
        _uiState.update { it.copy(currentPositionMs = clamped) }

        val player = exoPlayer
        if (player != null) {
            if (player.playbackState == Player.STATE_ENDED) {
                isPrepared = true
            }
            if (isPrepared) {
                val seekAction = {
                    try {
                        player.seekTo(clamped)
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.prepare()
                        }
                    } catch (_: Exception) {}
                }
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                    seekAction()
                } else {
                    scope.launch(Dispatchers.Main) { seekAction() }
                }
            } else if (isStreaming) {
                pendingSeekPositionMs = clamped
            }
        } else if (isStreaming) {
            pendingSeekPositionMs = clamped
        }
    }

    fun next() {
        advanceToNextTrack(isUserInitiated = true)
    }

    fun previous() {
        val state = _uiState.value
        if (state.currentPositionMs > 3000L) {
            seekTo(0L)
            return
        }
        val queue = state.queue
        if (queue.isEmpty() || state.currentTrack == null) return

        val currentIdx = if (state.currentTrackIndex in queue.indices && queue[state.currentTrackIndex].id == state.currentTrack.id) {
            state.currentTrackIndex
        } else {
            queue.indexOfFirst { it.id == state.currentTrack.id }.coerceAtLeast(0)
        }

        val prevIdx = if (currentIdx > 0) {
            currentIdx - 1
        } else if (state.repeatMode == RepeatMode.ALL || state.isShuffle) {
            queue.lastIndex
        } else {
            0
        }
        playTrackAtIndex(prevIdx, isUserInitiated = true)
    }

    fun advanceToNextTrack(isUserInitiated: Boolean) {
        val state = _uiState.value
        val queue = state.queue
        if (queue.isEmpty() || state.currentTrack == null) return

        val currentIdx = if (state.currentTrackIndex in queue.indices && queue[state.currentTrackIndex].id == state.currentTrack.id) {
            state.currentTrackIndex
        } else {
            queue.indexOfFirst { it.id == state.currentTrack.id }.coerceAtLeast(0)
        }

        // Sequential stepping through queue (which is already ordered when shuffle is toggled on)
        // guarantees QueueBottomSheet Up Next, next-track preload, next(), and previous() stay 100% consistent.
        if (currentIdx < queue.lastIndex) {
            playTrackAtIndex(currentIdx + 1, isUserInitiated = isUserInitiated)
        } else {
            if (state.repeatMode == RepeatMode.ALL) {
                playTrackAtIndex(0, isUserInitiated = isUserInitiated)
            } else if (state.isShuffle && queue.size > 1 && isUserInitiated) {
                val nextIdx = (0 until queue.size).filter { it != currentIdx }.randomOrNull() ?: 0
                playTrackAtIndex(nextIdx, isUserInitiated = true)
            } else if (state.isAutoplay && !isRoomParticipantSlaved && consecutiveAutoplayFailures < 3) {
                _uiState.update { it.copy(status = PlayerStatus.LOADING) }
                scope.launch {
                    checkAndFetchContinuousAutoplay(force = true)
                    continuousAutoplayJob?.join()
                    val updated = _uiState.value
                    if (currentIdx < updated.queue.lastIndex) {
                        playTrackAtIndex(currentIdx + 1, isUserInitiated = isUserInitiated)
                    } else {
                        if (isUserInitiated) {
                            playTrackAtIndex(0, isUserInitiated = true)
                        } else {
                            _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.IDLE, currentPositionMs = 0L) }
                            playbackLoopJob?.cancel()
                        }
                    }
                }
            } else {
                if (isUserInitiated) {
                    playTrackAtIndex(0, isUserInitiated = true)
                } else {
                    _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.IDLE, currentPositionMs = 0L) }
                    playbackLoopJob?.cancel()
                }
            }
        }
    }

    fun playTrackAtIndex(index: Int, isUserInitiated: Boolean = true) {
        val state = _uiState.value
        if (index !in state.queue.indices) return
        val targetTrack = state.queue[index]

        isAutoTransition = !isUserInitiated
        lastCompletedRequestId = -1L
        currentPreparedStreamUrl = null
        failedStreamUrls.clear()
        if (isUserInitiated) {
            consecutiveAutoSkipCount = 0
            consecutiveAutoplayFailures = 0
        }

        if (state.isAutoplay && !isRoomParticipantSlaved && index >= state.queue.size - 3) {
            checkAndFetchContinuousAutoplay()
        }

        val requestId = activeRequestId.incrementAndGet()
        activeCpn = com.example.service.integrations.ytmusic.YtPlaybackReporter.generateCpn()
        reportedStartCpn = null
        reportedProgress30sCpn = null
        reportedEndCpn = null
        PlaybackLatencyTracker.startSession(requestId, targetTrack.id, targetTrack.title)
        streamResolutionJob?.cancel()
        connectionTimeoutJob?.cancel()
        nextTrackPreloadJob?.cancel()
        sponsorBlockJob?.cancel()
        lastSkippedSegmentStartMs = -1L
        if (targetTrack.id.startsWith("yt_")) {
            sponsorBlockJob = scope.launch {
                currentSponsorSegments = com.example.service.sponsorblock.SponsorBlockRepository.getInstance().getSkipSegments(targetTrack.id)
            }
        } else {
            currentSponsorSegments = emptyList()
        }

        val rawAudioUrl = targetTrack.audioUrl
        val isYtTrack = targetTrack.id.startsWith("yt_")
        val isOnlineTrack = targetTrack.id.startsWith("online_") || targetTrack.id.startsWith("api_")
        val isCatalogTrack = targetTrack.id.startsWith("trk_")
        val isItunesTrack = targetTrack.id.startsWith("itunes_")
        val isPreview = isAudioPreviewUrl(rawAudioUrl)
        val isFullStreamNeeded = rawAudioUrl.isNullOrBlank() || isPreview || isYtTrack
        val isRemoteStreaming = isYtTrack || isOnlineTrack || isCatalogTrack || isItunesTrack || !rawAudioUrl.isNullOrBlank()

        _uiState.update { current ->
            current.copy(
                currentTrack = targetTrack,
                currentTrackIndex = index,
                isPlaying = true,
                status = if (isRemoteStreaming) {
                    if (isFullStreamNeeded) PlayerStatus.EXTRACTING else PlayerStatus.CONNECTING
                } else PlayerStatus.PLAYING,
                errorMessage = null,
                retryAttempt = 0,
                currentPositionMs = 0L,
                durationMs = targetTrack.durationSeconds * 1000L,
                energyLevel = targetTrack.energy
            )
        }
        saveQueueState()
        startReactiveEngine()
        onTrackPlayedListener?.invoke(targetTrack.id)

        context?.let { ctx ->
            try {
                val serviceIntent = Intent(ctx, MusicPlayerService::class.java)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    androidx.core.content.ContextCompat.startForegroundService(ctx, serviceIntent)
                } else {
                    ctx.startService(serviceIntent)
                }
            } catch (e: Throwable) {
                android.util.Log.w("PlaybackService", "Unable to start MusicPlayerService: ${e.message}")
            }
        }

        stopAndResetPlayer()

        if (isRemoteStreaming) {
            isStreaming = true
            streamResolutionJob = scope.launch {
                prepareAudioSource(targetTrack, rawAudioUrl, requestId, isForceRefresh = false)
            }
        } else {
            isStreaming = false
            startPlaybackLoop()
        }
    }

    fun toggleShuffle() {
        _uiState.update { current ->
            val newShuffle = !current.isShuffle
            if (newShuffle) {
                originalQueueBeforeShuffle = current.queue
                val currentTrack = current.currentTrack
                val queue = current.queue
                if (queue.size > 1 && currentTrack != null) {
                    val currentIdx = current.currentTrackIndex
                    val remaining = queue.filterIndexed { idx, _ -> idx != currentIdx }.shuffled()
                    val newQueue = listOf(currentTrack) + remaining
                    current.copy(isShuffle = true, queue = newQueue, currentTrackIndex = 0)
                } else {
                    current.copy(isShuffle = true)
                }
            } else {
                val original = originalQueueBeforeShuffle
                if (original != null && current.currentTrack != null) {
                    val newIdx = original.indexOfFirst { it.id == current.currentTrack.id }.coerceAtLeast(0)
                    current.copy(isShuffle = false, queue = original, currentTrackIndex = newIdx)
                } else {
                    current.copy(isShuffle = false)
                }
            }
        }
        saveQueueState()
    }

    fun toggleAutoplay() {
        _uiState.update { it.copy(isAutoplay = !it.isAutoplay) }
        saveQueueState()
    }

    fun toggleRepeat() {
        _uiState.update { current ->
            val nextMode = when (current.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            current.copy(repeatMode = nextMode)
        }
        saveQueueState()
    }

    fun setPlaybackSpeed(speed: Float) {
        val safeSpeed = speed.coerceIn(0.25f, 3.0f)
        _uiState.update { it.copy(playbackSpeed = safeSpeed) }
        val player = exoPlayer
        if (player != null) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                player.playbackParameters = androidx.media3.common.PlaybackParameters(safeSpeed)
            } else {
                scope.launch(Dispatchers.Main) {
                    player.playbackParameters = androidx.media3.common.PlaybackParameters(safeSpeed)
                }
            }
        }
        saveQueueState()
    }

    fun setSleepTimer(minutes: Int, fadeOut: Boolean = true) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _uiState.update { it.copy(sleepTimerRemainingSeconds = null, sleepTimerEndOfSong = false) }
            exoPlayer?.let { p -> scope.launch(Dispatchers.Main) { p.volume = 1.0f } }
            return
        }
        var remaining = minutes * 60
        _uiState.update { it.copy(sleepTimerRemainingSeconds = remaining, sleepTimerEndOfSong = false) }
        sleepTimerJob = scope.launch {
            while (isActive && remaining > 0) {
                delay(1000L)
                remaining--
                _uiState.update { it.copy(sleepTimerRemainingSeconds = remaining) }
                if (fadeOut && remaining in 1..10) {
                    val targetVolume = (remaining / 10f).coerceIn(0.05f, 1.0f)
                    exoPlayer?.let { p ->
                        withContext(Dispatchers.Main) { p.volume = targetVolume }
                    }
                }
            }
            if (isActive && remaining <= 0) {
                pause()
                _uiState.update { it.copy(sleepTimerRemainingSeconds = null, sleepTimerEndOfSong = false) }
            }
        }
    }

    fun setSleepTimerEndOfSong() {
        sleepTimerJob?.cancel()
        _uiState.update { it.copy(sleepTimerRemainingSeconds = null, sleepTimerEndOfSong = true) }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _uiState.update { it.copy(sleepTimerRemainingSeconds = null, sleepTimerEndOfSong = false) }
        exoPlayer?.let { p ->
            scope.launch(Dispatchers.Main) {
                try { p.volume = 1.0f } catch (_: Exception) {}
            }
        }
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isSponsorBlockEnabled = enabled) }
        val ctx = context ?: return
        try {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(KEY_SAVED_SPONSOR_BLOCK, enabled).apply()
        } catch (_: Exception) {}
    }

    fun selectAudioOutputDevice(device: com.example.service.audio.AudioOutputDevice): Boolean {
        val ctx = context
        val fxMgr = com.example.service.audio.AudioEffectsManager.getInstance(ctx)
        if (ctx == null) {
            fxMgr.persistSelectedOutputRoute(device)
            return true
        }
        if (!device.supportsMediaRouting || device.id <= 0) {
            fxMgr.reportRouteSelectionError("Use System Output Picker to switch to ${device.name}")
            return false
        }
        val targetInfo = fxMgr.resolveAudioDeviceInfo(device)
        if (targetInfo == null) {
            fxMgr.reportRouteSelectionError("${device.name} is no longer available")
            fxMgr.refreshOutputDevices()
            return false
        }

        val player = exoPlayer
        if (player != null) {
            val applyAction = Runnable {
                try {
                    player.setPreferredAudioDevice(targetInfo)
                } catch (e: Throwable) {
                    android.util.Log.w("PlaybackService", "setPreferredAudioDevice failed: ${e.message}")
                }
            }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                applyAction.run()
            } else {
                scope.launch(Dispatchers.Main) { applyAction.run() }
            }
        }
        fxMgr.persistSelectedOutputRoute(device, statusMessage = null)
        return true
    }

    fun openAudioEqualizer(context: Context) {
        try {
            val audioSessionId = exoPlayer?.audioSessionId ?: 0
            val intent = Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            android.util.Log.w("PlaybackService", "System equalizer not available: ${e.message}")
        }
    }

    fun updateCurrentTrackLyrics(trackId: String, lyrics: List<com.example.model.LyricsLine>) {
        _uiState.update { current ->
            if (current.currentTrack?.id == trackId) {
                current.copy(currentTrack = current.currentTrack.copy(lyrics = lyrics))
            } else current
        }
    }

    fun playNext(track: Track) {
        val now = System.currentTimeMillis()
        if (lastPlayNextTrackId == track.id && now - lastPlayNextTime < 800L) {
            return
        }
        lastPlayNextTime = now
        lastPlayNextTrackId = track.id
        manualTrackIds.add(track.id)

        val state = _uiState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(track, listOf(track))
            return
        }

        _uiState.update { current ->
            val list = current.queue.toMutableList()
            val currentIdx = if (current.currentTrackIndex in list.indices && list[current.currentTrackIndex].id == current.currentTrack?.id) {
                current.currentTrackIndex
            } else {
                list.indexOfFirst { it.id == current.currentTrack?.id }.coerceAtLeast(0)
            }
            val insertAt = currentIdx + 1
            if (list.getOrNull(insertAt)?.id != track.id) {
                list.add(insertAt, track)
            }
            current.copy(queue = list, currentTrackIndex = currentIdx)
        }
        saveQueueState()
    }

    fun addToQueue(track: Track) {
        val now = System.currentTimeMillis()
        if (lastAddToQueueTrackId == track.id && now - lastAddToQueueTime < 800L) {
            return
        }
        lastAddToQueueTime = now
        lastAddToQueueTrackId = track.id
        manualTrackIds.add(track.id)

        val state = _uiState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(track, listOf(track))
            return
        }

        _uiState.update { current ->
            val list = current.queue.toMutableList()
            if (list.lastOrNull()?.id != track.id) {
                list.add(track)
            }
            current.copy(queue = list)
        }
        saveQueueState()
    }

    fun addListToQueue(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val distinctNew = tracks.distinctBy { it.id }
        val state = _uiState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(distinctNew.first(), distinctNew)
            return
        }
        _uiState.update { current ->
            val list = current.queue.toMutableList()
            val existingIds = list.map { it.id }.toSet()
            val append = distinctNew.filter { it.id !in existingIds }
            if (append.isNotEmpty()) {
                list.addAll(append)
            }
            current.copy(queue = list)
        }
        saveQueueState()
    }

    fun playPlaylistNext(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val distinctNew = tracks.distinctBy { it.id }
        val state = _uiState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(distinctNew.first(), distinctNew)
            return
        }
        _uiState.update { current ->
            val list = current.queue.toMutableList()
            val currentIdx = if (current.currentTrackIndex in list.indices && list[current.currentTrackIndex].id == current.currentTrack?.id) {
                current.currentTrackIndex
            } else {
                list.indexOfFirst { it.id == current.currentTrack?.id }.coerceAtLeast(0)
            }
            val insertAt = (currentIdx + 1).coerceAtMost(list.size)
            val filtered = distinctNew.filter { it.id != current.currentTrack?.id }
            list.addAll(insertAt, filtered)
            current.copy(queue = list, currentTrackIndex = currentIdx)
        }
        saveQueueState()
    }

    fun moveQueueItem(index: Int, delta: Int) {
        val target = index + delta
        reorderQueue(index, target)
    }

    fun removeFromQueue(index: Int) {
        _uiState.update { current ->
            val list = current.queue.toMutableList()
            if (index !in list.indices) return@update current
            list.removeAt(index)
            val newCurrentIdx = when {
                index < current.currentTrackIndex -> (current.currentTrackIndex - 1).coerceAtLeast(0)
                index == current.currentTrackIndex -> current.currentTrackIndex.coerceAtMost(list.lastIndex.coerceAtLeast(0))
                else -> current.currentTrackIndex
            }
            val newCurrentTrack = if (index == current.currentTrackIndex) {
                list.getOrNull(newCurrentIdx)
            } else {
                current.currentTrack
            }
            current.copy(queue = list, currentTrackIndex = newCurrentIdx, currentTrack = newCurrentTrack)
        }
        saveQueueState()
    }

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        _uiState.update { current ->
            val list = current.queue.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@update current
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)

            var newIdx = current.currentTrackIndex
            if (fromIndex == current.currentTrackIndex) {
                newIdx = toIndex
            } else if (fromIndex < current.currentTrackIndex && toIndex >= current.currentTrackIndex) {
                newIdx--
            } else if (fromIndex > current.currentTrackIndex && toIndex <= current.currentTrackIndex) {
                newIdx++
            }
            current.copy(queue = list, currentTrackIndex = newIdx)
        }
        saveQueueState()
    }

    fun clearQueue() {
        _uiState.update { state ->
            val current = state.currentTrack
            state.copy(
                queue = if (current != null) listOf(current) else emptyList(),
                currentTrackIndex = 0
            )
        }
        saveQueueState()
    }

    fun stopAndClearPlayback() {
        activeRequestId.incrementAndGet()
        streamResolutionJob?.cancel()
        streamResolutionJob = null
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        playbackLoopJob?.cancel()
        playbackLoopJob = null
        reactiveLoopJob?.cancel()
        reactiveLoopJob = null

        stopAndResetPlayer()

        _uiState.value = PlaybackUiState(
            currentTrack = null,
            isPlaying = false,
            status = PlayerStatus.IDLE,
            errorMessage = null,
            retryAttempt = 0,
            currentPositionMs = 0L,
            durationMs = 0L,
            isShuffle = false,
            repeatMode = RepeatMode.OFF,
            queue = emptyList(),
            currentTrackIndex = 0,
            bassPulse = 0.1f,
            beatDeformation = 0.05f,
            energyLevel = 0.5f
        )

        try {
            onShutdownRequested?.invoke()
        } catch (_: Exception) {}

        val ctx = context
        if (ctx != null) {
            try {
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().clear().apply()
            } catch (_: Exception) {}

            try {
                val shutdownIntent = Intent(ctx, MusicPlayerService::class.java).apply {
                    action = MusicPlayerService.ACTION_SHUTDOWN
                }
                ctx.startService(shutdownIntent)
            } catch (_: Exception) {}
        }
    }

    private fun saveQueueState() {
        val ctx = context ?: return
        try {
            val state = _uiState.value
            val trackIds = state.queue.joinToString(",") { it.id }
            val jsonArr = org.json.JSONArray()
            state.queue.take(250).forEach { tr ->
                jsonArr.put(org.json.JSONObject().apply {
                    put("id", tr.id)
                    put("title", tr.title)
                    put("artist", tr.artist)
                    put("artistId", tr.artistId)
                    put("album", tr.album)
                    put("albumId", tr.albumId)
                    put("artwork", tr.artwork)
                    put("bannerArtwork", tr.bannerArtwork)
                    put("durationSeconds", tr.durationSeconds)
                    put("genre", tr.genre)
                })
            }
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_SAVED_TRACK_IDS, trackIds)
                .putString(KEY_SAVED_QUEUE_JSON, jsonArr.toString())
                .putString(KEY_SAVED_CURRENT_TRACK_ID, state.currentTrack?.id ?: "")
                .putInt(KEY_SAVED_INDEX, state.currentTrackIndex)
                .putLong(KEY_SAVED_POSITION_MS, state.currentPositionMs.coerceAtLeast(0L))
                .putFloat(KEY_SAVED_SPEED, state.playbackSpeed)
                .putBoolean(KEY_SAVED_SHUFFLE, state.isShuffle)
                .putBoolean(KEY_SAVED_AUTOPLAY, state.isAutoplay)
                .putBoolean(KEY_SAVED_REPEAT, state.isRepeat)
                .putString(KEY_SAVED_REPEAT_MODE, state.repeatMode.name)
                .putBoolean(KEY_SAVED_SPONSOR_BLOCK, state.isSponsorBlockEnabled)
                .apply()
        } catch (_: Exception) {}
    }

    fun restoreSavedQueue(tracksProvider: (List<String>) -> List<Track>) {
        val ctx = context ?: return
        if (_uiState.value.queue.isNotEmpty() && _uiState.value.currentTrack != null) return
        try {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val rawIds = prefs.getString(KEY_SAVED_TRACK_IDS, null) ?: return
            if (rawIds.isBlank()) return
            val idList = rawIds.split(",").filter { it.isNotBlank() }
            if (idList.isEmpty()) return

            val providedTracks = tracksProvider(idList).associateBy { it.id }
            val serializedTracks = mutableMapOf<String, Track>()
            val rawJson = prefs.getString(KEY_SAVED_QUEUE_JSON, null)
            if (!rawJson.isNullOrBlank()) {
                try {
                    val arr = org.json.JSONArray(rawJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                        serializedTracks[id] = Track(
                            id = id,
                            title = obj.optString("title", "Unknown Track"),
                            artist = obj.optString("artist", "Unknown Artist"),
                            artistId = obj.optString("artistId", "art_1"),
                            album = obj.optString("album", "Single"),
                            albumId = obj.optString("albumId", "alb_1"),
                            artwork = obj.optString("artwork", ""),
                            bannerArtwork = obj.optString("bannerArtwork", ""),
                            durationSeconds = obj.optInt("durationSeconds", 0),
                            genre = obj.optString("genre", "Music")
                        )
                    }
                } catch (_: Exception) {}
            }

            val tracks = idList.mapNotNull { id -> providedTracks[id] ?: serializedTracks[id] }
            if (tracks.isEmpty()) return

            val savedTrackId = prefs.getString(KEY_SAVED_CURRENT_TRACK_ID, "") ?: ""
            val savedIndex = prefs.getInt(KEY_SAVED_INDEX, 0)
            val savedPositionMs = prefs.getLong(KEY_SAVED_POSITION_MS, 0L).coerceAtLeast(0L)
            val savedSpeed = prefs.getFloat(KEY_SAVED_SPEED, 1.0f).coerceIn(0.25f, 3.0f)
            val savedShuffle = prefs.getBoolean(KEY_SAVED_SHUFFLE, false)
            val savedAutoplay = prefs.getBoolean(KEY_SAVED_AUTOPLAY, true)
            val savedRepeat = prefs.getBoolean(KEY_SAVED_REPEAT, false)
            val savedRepeatModeStr = prefs.getString(KEY_SAVED_REPEAT_MODE, null)
            val savedRepeatMode = if (savedRepeatModeStr != null) {
                try { RepeatMode.valueOf(savedRepeatModeStr) } catch (_: Exception) { RepeatMode.OFF }
            } else {
                if (savedRepeat) RepeatMode.ALL else RepeatMode.OFF
            }
            val savedSponsorBlock = prefs.getBoolean(KEY_SAVED_SPONSOR_BLOCK, true)

            val resolvedCurrent = tracks.find { it.id == savedTrackId }
                ?: tracks.getOrNull(savedIndex)
                ?: tracks.firstOrNull()

            val finalIndex = if (resolvedCurrent != null) tracks.indexOfFirst { it.id == resolvedCurrent.id }.coerceAtLeast(0) else 0
            val durMs = (resolvedCurrent?.durationSeconds ?: 0) * 1000L
            val clampedSavedPos = if (durMs > 0L) savedPositionMs.coerceIn(0L, (durMs - 1000L).coerceAtLeast(0L)) else savedPositionMs

            _uiState.update {
                it.copy(
                    queue = tracks,
                    currentTrack = resolvedCurrent,
                    currentTrackIndex = finalIndex,
                    isPlaying = false,
                    status = PlayerStatus.IDLE,
                    currentPositionMs = clampedSavedPos,
                    playbackSpeed = savedSpeed,
                    isShuffle = savedShuffle,
                    isAutoplay = savedAutoplay,
                    repeatMode = savedRepeatMode,
                    isSponsorBlockEnabled = savedSponsorBlock,
                    durationMs = durMs
                )
            }
        } catch (_: Exception) {}
    }

    private fun stopAndResetPlayer() {
        nextTrackPreloadJob?.cancel()
        val player = exoPlayer
        if (player != null) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                try {
                    player.stop()
                    player.clearMediaItems()
                } catch (_: Exception) {}
            } else {
                scope.launch(Dispatchers.Main) {
                    try {
                        player.stop()
                        player.clearMediaItems()
                    } catch (_: Exception) {}
                }
            }
        }
        isPrepared = false
        isStreaming = false
        pendingSeekPositionMs = null
    }

    private fun scheduleNextTrackPreload(requestId: Long) {
        nextTrackPreloadJob?.cancel()
        nextTrackPreloadJob = scope.launch {
            delay(1500L)
            if (requestId != activeRequestId.get()) return@launch
            if (_uiState.value.status != PlayerStatus.PLAYING) return@launch

            val state = _uiState.value
            val nextIndex = state.currentTrackIndex + 1
            if (nextIndex in state.queue.indices) {
                val nextTrack = state.queue[nextIndex]
                try {
                    val resolveResult = youTubeService.resolveTrackStream(nextTrack, forceRefresh = false)
                    val nextStreamUrl = resolveResult.getOrNull()
                    if (!nextStreamUrl.isNullOrBlank()) {
                        // Attach pre-resolved URL to matching next track in queue for instant 0ms transition
                        _uiState.update { curr ->
                            val actualIndex = curr.queue.indexOfFirst { it.id == nextTrack.id }
                            if (actualIndex >= 0) {
                                val updatedQueue = curr.queue.toMutableList()
                                updatedQueue[actualIndex] = curr.queue[actualIndex].copy(audioUrl = nextStreamUrl)
                                curr.copy(queue = updatedQueue)
                            } else curr
                        }

                        if (context != null) {
                            android.util.Log.i("PlaybackService", "[Preload] Next track resolved, pre-buffering audio chunk: '${nextTrack.title}'")
                            val reqHeaders = com.example.service.integrations.YouTubeStreamHeaders.buildRequestHeadersForUrl(nextStreamUrl)
                            val userAgent = com.example.service.integrations.YouTubeStreamHeaders.getUserAgentForUrl(nextStreamUrl)
                            val baseFactory: androidx.media3.datasource.DataSource.Factory =
                                androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(streamingHttpClient)
                                    .setUserAgent(userAgent)
                                    .setDefaultRequestProperties(reqHeaders)
                            com.example.service.cache.AudioCacheManager.preloadTrackChunk(context, baseFactory, nextStreamUrl)
                        }
                    }
                } catch (e: Throwable) {
                    android.util.Log.w("PlaybackService", "[Preload] Failed to preload next track: ${e.message}")
                }
            }
        }
    }

    fun release() {
        networkCallback?.let { cb ->
            context?.let { ctx ->
                runCatching {
                    val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    cm?.unregisterNetworkCallback(cb)
                }
            }
        }
        networkCallback = null
        playbackLoopJob?.cancel()
        playbackLoopJob = null
        playbackWatchdogJob?.cancel()
        playbackWatchdogJob = null
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        context?.let { com.example.service.audio.AudioEffectsManager.getInstance(it).releaseHardwareEffects() }
        stopAndResetPlayer()
        val player = exoPlayer
        exoPlayer = null
        if (player != null) {
            scope.launch(Dispatchers.Main) {
                try {
                    player.release()
                } catch (_: Exception) {}
            }
        }
    }

    private fun startPlaybackLoop() {
        playbackLoopJob?.cancel()
        playbackLoopJob = scope.launch(Dispatchers.Main) {
            var lastWallMs = System.currentTimeMillis()
            var lastCheckpointMs = System.currentTimeMillis()
            while (isActive && _uiState.value.isPlaying) {
                delay(50L)
                val nowWall = System.currentTimeMillis()
                val elapsedWall = (nowWall - lastWallMs).coerceIn(0L, 500L)
                lastWallMs = nowWall

                val current = _uiState.value
                if (current.status == PlayerStatus.ERROR || current.status == PlayerStatus.UNAVAILABLE) {
                    break
                }
                val player = exoPlayer
                if (isStreaming && player != null && isPrepared) {
                    if (player.playbackState == Player.STATE_ENDED) {
                        continue
                    }
                    try {
                        val livePos = player.currentPosition.coerceAtLeast(0L)
                        val liveDur = player.duration
                        val validDur = if (liveDur > 0 && liveDur != C.TIME_UNSET) liveDur else current.durationMs
                        _uiState.update {
                            it.copy(
                                currentPositionMs = livePos,
                                durationMs = if (validDur > 0) validDur else it.durationMs
                            )
                        }

                        // Record genuine active playback time (never counts buffering or paused state)
                        val activeTrack = current.currentTrack
                        if (player.isPlaying && activeTrack != null && elapsedWall > 0L) {
                            onListeningTickListener?.invoke(activeTrack, elapsedWall)
                        }

                        // Periodic position checkpoint every 5 seconds
                        if (nowWall - lastCheckpointMs >= 5000L) {
                            lastCheckpointMs = nowWall
                            saveQueueState()
                        }

                        // Optional Crossfade smooth gain attenuation near end of track
                        val fxState = com.example.service.audio.AudioEffectsManager.getInstance(context).state.value
                        if (fxState.crossfadeEnabled && current.repeatMode != RepeatMode.ONE && !current.sleepTimerEndOfSong && validDur > 10_000L) {
                            val fadeMs = fxState.crossfadeDurationSec * 1000L
                            val remainingMs = (validDur - livePos).coerceAtLeast(0L)
                            if (remainingMs in 1L..fadeMs) {
                                val fadeVol = (remainingMs.toFloat() / fadeMs.toFloat()).coerceIn(0.08f, 1.0f)
                                if (current.sleepTimerRemainingSeconds == null || current.sleepTimerRemainingSeconds > 10) {
                                    player.volume = fadeVol
                                }
                            } else if (livePos < 1500L) {
                                val inVol = (livePos.toFloat() / 1500f).coerceIn(0.15f, 1.0f)
                                if (current.sleepTimerRemainingSeconds == null || current.sleepTimerRemainingSeconds > 10) {
                                    player.volume = inVol
                                }
                            } else if (current.sleepTimerRemainingSeconds == null || current.sleepTimerRemainingSeconds > 10) {
                                player.volume = 1.0f
                            }
                        } else if (current.sleepTimerRemainingSeconds == null || current.sleepTimerRemainingSeconds > 10) {
                            if (player.volume < 0.99f) player.volume = 1.0f
                        }

                        if (current.isSponsorBlockEnabled && currentSponsorSegments.isNotEmpty()) {
                            val match = currentSponsorSegments.firstOrNull { seg ->
                                livePos in seg.startMs until seg.endMs && seg.startMs != lastSkippedSegmentStartMs
                            }
                            if (match != null) {
                                lastSkippedSegmentStartMs = match.startMs
                                val targetMs = (match.endMs + 100L).coerceAtMost(validDur)
                                android.util.Log.d("PlaybackService", "SponsorBlock auto-skipped [${match.startMs}..${match.endMs}] to $targetMs ms")
                                seekTo(targetMs)
                            }
                        }

                        // Autoplay prefetch check: when remaining time is < 20s and nearing queue end
                        if (current.isAutoplay && !isRoomParticipantSlaved && validDur > 20_000L && livePos >= validDur - 20_000L) {
                            checkAndFetchContinuousAutoplay()
                        }

                        // YouTube Music listening history 30s milestone reporting
                        val cpn = activeCpn
                        val vid = getCleanVideoId(current.currentTrack)
                        if (cpn != null && vid != null && reportedProgress30sCpn != cpn && (livePos >= 30_000L || (validDur > 0 && livePos >= validDur * 0.3f))) {
                            reportedProgress30sCpn = cpn
                            val posSec = (livePos / 1000f)
                            scope.launch(Dispatchers.IO) {
                                com.example.service.integrations.ytmusic.YtMusicService.getInstance().reportPlaybackProgress(vid, cpn, posSec, "playing")
                            }
                        }

                        if (validDur > 2000L && livePos >= validDur - 150L && !player.isPlaying && player.playbackState != Player.STATE_BUFFERING) {
                            val reqIdNow = activeRequestId.get()
                            if (reqIdNow == lastCompletedRequestId) {
                                continue
                            }
                            lastCompletedRequestId = reqIdNow
                            if (current.sleepTimerEndOfSong) {
                                player.volume = 1.0f
                                _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.PAUSED, currentPositionMs = 0L, sleepTimerEndOfSong = false, sleepTimerRemainingSeconds = null) }
                            } else {
                                when (current.repeatMode) {
                                    RepeatMode.ONE -> {
                                        seekTo(0L)
                                        player.play()
                                    }
                                    RepeatMode.ALL -> {
                                        advanceToNextTrack(isUserInitiated = false)
                                    }
                                    RepeatMode.OFF -> {
                                        if (current.currentTrackIndex < current.queue.lastIndex || current.isAutoplay) {
                                            advanceToNextTrack(isUserInitiated = false)
                                        } else {
                                            _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.IDLE, currentPositionMs = 0L) }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("PlaybackService", "Error reading player position: ${e.message}")
                    }
                } else if (!isStreaming && player == null) {
                    val activeTrack = current.currentTrack
                    if (activeTrack != null && elapsedWall > 0L && current.status == PlayerStatus.PLAYING) {
                        onListeningTickListener?.invoke(activeTrack, elapsedWall)
                    }
                    val newPos = current.currentPositionMs + 50L
                    if (newPos >= current.durationMs && current.durationMs > 0) {
                        if (current.sleepTimerEndOfSong) {
                            _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.PAUSED, currentPositionMs = 0L, sleepTimerEndOfSong = false, sleepTimerRemainingSeconds = null) }
                        } else {
                            when (current.repeatMode) {
                                RepeatMode.ONE -> {
                                    seekTo(0L)
                                }
                                RepeatMode.ALL -> {
                                    advanceToNextTrack(isUserInitiated = false)
                                }
                                RepeatMode.OFF -> {
                                    if (current.currentTrackIndex < current.queue.lastIndex || current.isAutoplay) {
                                        advanceToNextTrack(isUserInitiated = false)
                                    } else {
                                        _uiState.update { it.copy(isPlaying = false, status = PlayerStatus.IDLE, currentPositionMs = 0L) }
                                    }
                                }
                            }
                        }
                    } else {
                        _uiState.update { it.copy(currentPositionMs = newPos) }
                    }
                }
            }
        }
    }

    private fun fetchUpNextRecommendations(trackId: String) {
        if (isRoomParticipantSlaved || !_uiState.value.isAutoplay) return
        upNextJob?.cancel()
        val seedTrack = _uiState.value.currentTrack?.takeIf { it.id == trackId }
        val cleanVid = getCleanVideoId(seedTrack) ?: trackId.removePrefix("yt_").trim().takeIf { it.length == 11 }
        if (seedTrack == null && cleanVid == null) return

        upNextJob = scope.launch(Dispatchers.IO) {
            try {
                val existingIds = _uiState.value.queue.map { it.id }.toSet()
                val fetched = if (personalizedRecommendationProvider != null && seedTrack != null) {
                    personalizedRecommendationProvider!!.invoke(seedTrack, existingIds)
                } else if (cleanVid != null) {
                    val ytService = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                    ytService.getRadioTracks(cleanVid).getOrNull()?.map { it.toTrack() } ?: emptyList()
                } else emptyList()

                if (fetched.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        if (_uiState.value.currentTrack?.id != trackId) return@withContext
                        _uiState.update { current ->
                            if (current.currentTrack?.id != trackId) return@update current
                            val liveExistingIds = current.queue.map { it.id }.toSet()
                            val newTracks = fetched.filter { it.id !in liveExistingIds }.distinctBy { it.id }
                            if (newTracks.isNotEmpty()) {
                                consecutiveAutoplayFailures = 0
                                current.copy(queue = current.queue + newTracks)
                            } else current
                        }
                        saveQueueState()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("PlaybackService", "Up Next fetch error: ${e.message}")
            }
        }
    }

    private fun checkAndFetchContinuousAutoplay(force: Boolean = false) {
        if (isRoomParticipantSlaved) return
        if (continuousAutoplayJob?.isActive == true) return
        val state = _uiState.value
        if (!state.isAutoplay || consecutiveAutoplayFailures >= 3) return
        val currentIdx = state.currentTrackIndex
        val queue = state.queue
        if (!force && currentIdx < queue.lastIndex - 2 && queue.size > 2) return

        val seedTrack = queue.lastOrNull() ?: state.currentTrack ?: return
        val cleanVid = getCleanVideoId(seedTrack) ?: getCleanVideoId(state.currentTrack)
        if (personalizedRecommendationProvider == null && cleanVid == null) return

        continuousAutoplayJob = scope.launch(Dispatchers.IO) {
            try {
                val existingIds = queue.map { it.id }.toSet()
                val fetched = if (personalizedRecommendationProvider != null) {
                    personalizedRecommendationProvider!!.invoke(seedTrack, existingIds)
                } else if (cleanVid != null) {
                    val ytService = com.example.service.integrations.ytmusic.YtMusicService.getInstance()
                    ytService.getRadioTracks(cleanVid).getOrNull()?.map { it.toTrack() } ?: emptyList()
                } else emptyList()

                if (fetched.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        var addedAny = false
                        _uiState.update { current ->
                            val liveExistingIds = current.queue.map { it.id }.toSet()
                            val newTracks = fetched.filter { it.id !in liveExistingIds }.distinctBy { it.id }
                            if (newTracks.isNotEmpty()) {
                                addedAny = true
                                consecutiveAutoplayFailures = 0
                                android.util.Log.d("PlaybackService", "Continuous autoplay added ${newTracks.size} personalized tracks")
                                current.copy(queue = current.queue + newTracks)
                            } else current
                        }
                        if (!addedAny) {
                            consecutiveAutoplayFailures++
                        }
                        saveQueueState()
                    }
                } else {
                    consecutiveAutoplayFailures++
                }
            } catch (e: Exception) {
                consecutiveAutoplayFailures++
                android.util.Log.w("PlaybackService", "Continuous autoplay fetch error: ${e.message}")
            }
        }
    }

    private fun startReactiveEngine() {
        reactiveLoopJob?.cancel()
        val state = _uiState.value
        val energy = state.currentTrack?.energy ?: 0.5f
        val isActuallyPlaying = state.isPlaying && state.status == PlayerStatus.PLAYING
        _uiState.update {
            it.copy(
                bassPulse = if (isActuallyPlaying) 0.5f * energy else 0.1f,
                beatDeformation = if (isActuallyPlaying) 0.35f * energy else 0.05f,
                energyLevel = if (isActuallyPlaying) energy else 0.15f
            )
        }
    }
}
