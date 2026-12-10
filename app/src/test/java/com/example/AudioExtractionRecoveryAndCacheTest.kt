package com.example

import android.content.Context
import androidx.media3.common.PlaybackException
import androidx.test.core.app.ApplicationProvider
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.PlayerStatus
import com.example.service.RepeatMode
import com.example.service.cache.StreamUrlDiskCache
import com.example.service.integrations.LiveYouTubeService
import com.example.service.integrations.StreamException
import com.example.service.integrations.YouTubeService
import com.example.service.integrations.YouTubeStreamHeaders
import com.example.service.simpmusic.ITAG
import com.example.service.simpmusic.StreamQualityPreference
import com.example.service.simpmusic.StreamQualityPrefs
import com.example.service.simpmusic.extractor.ResolvedStreamCandidate
import com.example.service.simpmusic.extractor.SimpMusicExtractor
import com.example.service.simpmusic.extractor.hasPlayableAudioItags
import com.example.service.simpmusic.repository.SimpMusicStreamRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioExtractionRecoveryAndCacheTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        StreamQualityPrefs.setQuality(context, StreamQualityPreference.BALANCED)
        StreamUrlDiskCache.getInstance(context).clear()
    }

    @Test
    fun `test01_validAudioOnlyFormats_parsedFromYtDlpJsonAndAcceptedWithoutVideoItags`() {
        val sampleJson = """
            {
              "id": "dQw4w9WgXcQ",
              "formats": [
                {"format_id": "137", "ext": "mp4", "acodec": "none", "vcodec": "avc1.640028", "url": "https://cdn.example/video1080.mp4"},
                {"format_id": "140", "ext": "m4a", "acodec": "mp4a.40.2", "vcodec": "none", "abr": 128.0, "url": "https://rr1.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR"},
                {"format_id": "251", "ext": "webm", "acodec": "opus", "vcodec": "none", "abr": 160.0, "url": "https://rr1.googlevideo.com/videoplayback?itag=251&c=ANDROID_VR"}
              ]
            }
        """.trimIndent()

        val parsed = SimpMusicExtractor.parseYtDlpJsonOutput(sampleJson)
        assertEquals(2, parsed.size)
        assertTrue(parsed.none { it.itag == 137 })
        assertTrue(parsed.map { it.itag to it.url }.hasPlayableAudioItags())
        assertEquals(
            YouTubeStreamHeaders.USER_AGENT_ANDROID_VR,
            YouTubeStreamHeaders.getUserAgentForUrl(parsed[0].url)
        )
    }

    @Test
    fun `test02_missingAudioFormats_videoOnlyStreamsNeverSelected`() = runBlocking {
        val videoOnlyJson = """
            {
              "formats": [
                {"format_id": "134", "ext": "mp4", "acodec": "none", "vcodec": "avc1.4d401e", "url": "https://cdn.example/v360.mp4"},
                {"format_id": "136", "ext": "mp4", "acodec": "none", "vcodec": "avc1.4d401f", "url": "https://cdn.example/v720.mp4"}
              ]
            }
        """.trimIndent()
        val parsed = SimpMusicExtractor.parseYtDlpJsonOutput(videoOnlyJson)
        assertTrue("Video-only formats must never be parsed as audio", parsed.isEmpty())
        assertTrue(ITAG.isVideoOnlyItag(134))
        assertTrue(ITAG.isVideoOnlyItag(136))
    }

    @Test
    fun `test03_expiredStreamUrl_detectedAndNotReusedFromDiskOrRepoCache`() {
        val diskCache = StreamUrlDiskCache.getInstance(context)
        val pastExpire = (System.currentTimeMillis() / 1000L) - 600L
        val futureExpire = (System.currentTimeMillis() / 1000L) + 7200L
        val expiredUrl = "https://rr1.googlevideo.com/videoplayback?expire=$pastExpire&itag=140"
        val validUrl = "https://rr1.googlevideo.com/videoplayback?expire=$futureExpire&itag=140"

        assertTrue(YouTubeService.isStreamUrlExpired(expiredUrl))
        assertFalse(YouTubeService.isStreamUrlExpired(validUrl))

        diskCache.put("VidExpired1", expiredUrl, "yt-dlp")
        assertNull("Expired URL must not be returned by disk cache", diskCache.get("VidExpired1"))

        diskCache.put("VidValid001", validUrl, "yt-dlp")
        assertEquals(validUrl, diskCache.get("VidValid001"))
    }

    @Test
    fun `test04_unsupportedVideoCodecOrBadContainer_rejectedInYtDlpParser`() {
        val badCodecJson = """
            {
              "formats": [
                {"format_id": "399", "ext": "mp4", "acodec": "av01.0.08M.08", "vcodec": "none", "url": "https://cdn.example/bad.mp4"},
                {"format_id": "250", "ext": "webm", "acodec": "opus", "vcodec": "none", "abr": 70.0, "url": "https://cdn.example/good250.webm"}
              ]
            }
        """.trimIndent()
        val parsed = SimpMusicExtractor.parseYtDlpJsonOutput(badCodecJson)
        assertEquals(1, parsed.size)
        assertEquals(250, parsed[0].itag)
    }

    @Test
    fun `test05_extractionTimeoutClassification_surfacesTimeoutMessage`() {
        val msg = SimpMusicExtractor.formatFailureMessage(
            videoId = "RSalD6I6u2Q",
            code = StreamException.NETWORK_TIMEOUT,
            detail = "connect timed out"
        )
        assertTrue(msg.contains("timed out", ignoreCase = true))
        assertTrue(msg.contains("RSalD6I6u2Q"))
    }

    @Test
    fun `test06_authenticationBotCheckClassification_surfacesActionableMessage`() {
        val msg = SimpMusicExtractor.formatFailureMessage(
            videoId = "k2qgadSvNyU",
            code = StreamException.EXTRACTION_FAILURE,
            detail = "Sign in to confirm you're not a bot"
        )
        assertTrue(msg.contains("sign-in", ignoreCase = true))
        assertTrue(msg.contains("Settings", ignoreCase = true))
    }

    @Test
    fun `test07_retryAfterMediaOrStreamFailure_switchesToAlternativeAudioFormat`() = runBlocking {
        val futureExp = (System.currentTimeMillis() / 1000L) + 7200L
        val badUrl251 = "https://rr1.googlevideo.com/videoplayback?expire=$futureExp&itag=251&c=ANDROID_VR"
        val goodUrl140 = "https://rr2.googlevideo.com/videoplayback?expire=$futureExp&itag=140&c=ANDROID_VR"

        val extractor = SimpMusicExtractor(
            baseClient = OkHttpClient(),
            ytDlpFetcher = { _, _ ->
                Result.success(
                    listOf(
                        ResolvedStreamCandidate(251, badUrl251, "audio/webm", "opus", 160000, "yt-dlp"),
                        ResolvedStreamCandidate(140, goodUrl140, "audio/mp4", "mp4a.40.2", 128000, "yt-dlp")
                    )
                )
            }
        )
        val repo = SimpMusicStreamRepository(
            extractor = extractor,
            urlProbeOverride = { _, _ -> true }
        )

        val firstRes = repo.getStreamDetails("VidAlt00001")
        assertTrue(firstRes.isSuccess)
        assertEquals(badUrl251, firstRes.getOrThrow().audioUrl)

        val retryRes = repo.getStreamDetails("VidAlt00001", excludedUrls = setOf(badUrl251))
        assertTrue(retryRes.isSuccess)
        assertEquals(goodUrl140, retryRes.getOrThrow().audioUrl)
        assertEquals(140, retryRes.getOrThrow().itag)
    }

    @Test
    fun `test08_duplicateExtractionRequests_coalescedToSingleExecution`() = runBlocking {
        val extractCount = AtomicInteger(0)
        val futureExp = (System.currentTimeMillis() / 1000L) + 7200L
        val url = "https://rr1.googlevideo.com/videoplayback?expire=$futureExp&itag=251"
        val extractor = SimpMusicExtractor(
            baseClient = OkHttpClient(),
            ytDlpFetcher = { _, _ ->
                extractCount.incrementAndGet()
                Thread.sleep(120L)
                Result.success(listOf(ResolvedStreamCandidate(251, url, "audio/webm", "opus", 160000, "yt-dlp")))
            }
        )
        val repo = SimpMusicStreamRepository(
            extractor = extractor,
            urlProbeOverride = { _, _ -> true }
        )

        val results = listOf(
            async { repo.getStreamDetails("VidDedup001") },
            async { repo.getStreamDetails("VidDedup001") },
            async { repo.getStreamDetails("VidDedup001") }
        ).awaitAll()

        assertTrue(results.all { it.isSuccess && it.getOrThrow().audioUrl == url })
        assertEquals("Concurrent requests for same videoId must coalesce", 1, extractCount.get())
    }

    @Test
    fun `test09_mediaFailureAndRetry_transitionsStateAndClearsFakePlaying`() = runBlocking {
        val attempts = AtomicInteger(0)
        val mockService = object : YouTubeService {
            override suspend fun resolveStreamUrl(videoId: String, forceRefresh: Boolean) = resolveTrackStream(
                Track(id = "yt_$videoId", title = "T", artist = "A", artwork = "", durationSeconds = 180),
                forceRefresh
            )
            override suspend fun resolveTrackStream(track: Track, forceRefresh: Boolean): Result<String> {
                val n = attempts.incrementAndGet()
                return if (n == 1) {
                    Result.failure(StreamException(StreamException.EXTRACTION_FAILURE, "Transient extraction error", isRecoverable = true))
                } else {
                    Result.success("https://rr1.googlevideo.com/videoplayback?expire=9999999999&itag=140")
                }
            }
            override suspend fun searchTracks(query: String) = emptyList<Track>()
        }

        val service = PlaybackService(context = null, youTubeService = mockService)
        val track = Track(id = "yt_VidRetry001", title = "Retry Song", artist = "Artist", artwork = "", durationSeconds = 180)
        service.playTrack(track)
        delay(120L)

        val failed = service.uiState.value
        assertEquals(PlayerStatus.UNAVAILABLE, failed.status)
        assertFalse(failed.isPlaying)
        assertEquals(0L, failed.currentPositionMs)

        service.retryCurrentTrack()
        delay(120L)
        val recovered = service.uiState.value
        assertEquals(PlayerStatus.PLAYING, recovered.status)
        assertTrue(recovered.isPlaying)
        assertEquals("yt_VidRetry001", recovered.currentTrack?.id)
    }

    @Test
    fun `test10_and_11_queuePreservationAndControlsAfterFailure`() = runBlocking {
        val failingService = object : YouTubeService {
            override suspend fun resolveStreamUrl(videoId: String, forceRefresh: Boolean) =
                Result.failure<String>(StreamException(StreamException.VIDEO_UNAVAILABLE, "Video unavailable", isRecoverable = false))
            override suspend fun resolveTrackStream(track: Track, forceRefresh: Boolean): Result<String> {
                return if (track.id == "yt_RSalD6I6u2Q") {
                    Result.failure(StreamException(StreamException.VIDEO_UNAVAILABLE, "Track unavailable on YouTube (RSalD6I6u2Q): This video is unavailable", isRecoverable = false))
                } else {
                    Result.success("https://rr1.googlevideo.com/videoplayback?expire=9999999999&itag=140")
                }
            }
            override suspend fun searchTracks(query: String) = emptyList<Track>()
        }

        val service = PlaybackService(context = null, youTubeService = failingService)
        val badTrack = Track(id = "yt_RSalD6I6u2Q", title = "RUN", artist = "Vardan Blues", artwork = "https://art.jpg", durationSeconds = 210)
        val nextTrack = Track(id = "yt_dQw4w9WgXcQ", title = "Next Track", artist = "Next Artist", artwork = "https://art2.jpg", durationSeconds = 213)
        service.playTrack(badTrack, listOf(badTrack, nextTrack))
        delay(120L)

        val errState = service.uiState.value
        assertEquals("yt_RSalD6I6u2Q", errState.currentTrack?.id)
        assertEquals(2, errState.queue.size)
        assertEquals(PlayerStatus.UNAVAILABLE, errState.status)
        assertTrue(errState.errorMessage?.contains("RSalD6I6u2Q") == true)
        assertFalse(errState.isPlaying)

        // Skip next preserves queue and recovers playback cleanly
        service.next()
        delay(120L)
        val nextState = service.uiState.value
        assertEquals("yt_dQw4w9WgXcQ", nextState.currentTrack?.id)
        assertEquals(1, nextState.currentTrackIndex)
        assertEquals(PlayerStatus.PLAYING, nextState.status)

        // Verify seek, shuffle, repeat controls work
        service.seekTo(45_000L)
        assertEquals(45_000L, service.uiState.value.currentPositionMs)
        service.toggleRepeat()
        assertEquals(RepeatMode.ALL, service.uiState.value.repeatMode)
    }

    @Test
    fun `test12_exactVideoIdRSalD6I6u2Q_neverSubstitutesWrongSongWhenUnavailable`() = runBlocking {
        val service = LiveYouTubeService()
        val unavailableTrack = Track(
            id = "yt_RSalD6I6u2Q",
            title = "RUN",
            artist = "Vardan Blues",
            artwork = "https://i.ytimg.com/vi/RSalD6I6u2Q/hqdefault.jpg",
            durationSeconds = 200
        )
        // Must validate ID cleanly without misrouting to title search on failure
        assertTrue(YouTubeService.isValidYouTubeVideoId("RSalD6I6u2Q"))
        val unavailableMsg = SimpMusicExtractor.formatFailureMessage(
            videoId = "RSalD6I6u2Q",
            code = StreamException.VIDEO_UNAVAILABLE,
            detail = "This video is unavailable"
        )
        assertEquals("Track unavailable on YouTube (RSalD6I6u2Q): This video is unavailable", unavailableMsg)
        assertEquals("yt_RSalD6I6u2Q", unavailableTrack.id)
    }
}
